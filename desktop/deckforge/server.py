"""WebSocket server: pairing, authentication, display switching, recording, PC readings, prices and hand frames."""

from __future__ import annotations

import asyncio
import hashlib
import hmac
import json
import logging
import re
import secrets
import socket
import time
from pathlib import Path

from websockets.asyncio.server import broadcast, serve
from websockets.exceptions import ConnectionClosed

log = logging.getLogger("deckforge")
PORT = 8771
POLL_S = 1.0
PRICES_EVERY_S, TICKER_SEND_S = 60, 5
CODE_LIFETIME_S = 300
CODE_ATTEMPTS = 5
CARD_ID = re.compile(r"[0-9A-F]{8,32}")


class Devices:
    """Paired phones. Only a hash of each token is stored."""

    def __init__(self, path: Path) -> None:
        self.path = Path(path)
        try:
            self._hashes = set(json.loads(self.path.read_text(encoding="utf-8")))
        except (OSError, ValueError):
            self._hashes = set()

    def __len__(self) -> int:
        return len(self._hashes)

    @staticmethod
    def _hash(token: str) -> str:
        return hashlib.sha256(token.encode()).hexdigest()

    def add(self) -> str:
        token = secrets.token_urlsafe(32)
        self._hashes.add(self._hash(token))
        self.path.parent.mkdir(parents=True, exist_ok=True)
        self.path.write_text(json.dumps(sorted(self._hashes)), encoding="utf-8")
        return token

    def knows(self, token: object) -> bool:
        return isinstance(token, str) and self._hash(token) in self._hashes


class PairingCode:
    """A single-use 6-digit code that expires with time or too many wrong tries."""

    def __init__(self, clock=time.monotonic) -> None:
        self.code = f"{secrets.randbelow(1_000_000):06d}"
        self._clock = clock
        self._expires = clock() + CODE_LIFETIME_S
        self._tries = CODE_ATTEMPTS

    def claim(self, code: object) -> bool:
        if self._tries <= 0 or self._clock() > self._expires or not isinstance(code, str):
            return False
        if hmac.compare_digest(code.encode(), self.code.encode()):
            self._tries = 0
            return True
        self._tries -= 1
        return False


def _message(kind: str, **fields) -> str:
    return json.dumps({"v": 1, "type": kind, **fields})


class Server:
    def __init__(self, screens, devices: Devices, pairing: PairingCode | None = None, recorder=None,
                 stats=None, market=None, hub=None, local_port: int = 8773, games=None,
                 assistant=None) -> None:
        self.games, self.assistant = games, assistant
        self.hub, self.local_port = hub, local_port
        self.stats, self.market = stats, market
        self.screens, self.devices, self.pairing = screens, devices, pairing
        self.clients: set = set()
        self.active, self.busy, self.error = "other", False, ""
        self._jobs: set = set()
        self.recorder = recorder
        self.recording = {"state": "unavailable", "seconds": 0, "detail": ""}

    async def refresh_recording(self) -> None:
        if self.recorder:
            self.recording = await asyncio.to_thread(self.recorder.status)

    async def _record(self, action, ws) -> None:
        try:
            await asyncio.to_thread(action)
        except Exception as exc:
            log.exception("OBS command failed")
            try:
                await ws.send(_message("error", code="OBS", message=f"Recording: {exc}"[:150]))
            except ConnectionClosed:
                pass
        await self.refresh_recording()
        broadcast(self.clients, _message("recording", **self.recording))

    def _spawn(self, coroutine) -> None:
        job = asyncio.get_running_loop().create_task(coroutine)
        self._jobs.add(job)
        job.add_done_callback(self._jobs.discard)

    def _hand_state(self) -> str:
        return _message("handstate", target=self.hub.target, frozen=self.hub.frozen)

    def _state(self) -> dict:
        return {"active": self.active, "busy": self.busy, "error": self.error}

    def _changed(self) -> None:
        broadcast(self.clients, _message("display", **self._state()))

    async def refresh(self) -> None:
        try:
            now = await asyncio.to_thread(self.screens.active)
        except Exception:
            log.exception("could not read the displays")
            now = "other"
        if now != self.active:
            self.active = now
            self._changed()

    def request(self, target: str) -> bool:
        """Start switching. False if a switch is already running."""
        if self.busy:
            return False
        self.busy, self.error = True, ""
        self._changed()
        self._spawn(self._switch(target))
        return True

    async def _switch(self, target: str) -> None:
        try:
            await asyncio.to_thread(self.screens.show, target)
        except Exception as exc:
            log.exception("could not switch to %s", target)
            self.error = str(exc)
        await self.refresh()
        self.busy = False
        self._changed()

    async def _cards(self, kind: str, command: dict, ws) -> None:
        """Answers go only to the phone that asked."""
        uid = command.get("uid")
        try:
            if kind == "games.list":
                reply = _message("games", items=await asyncio.to_thread(self.games.listing))
            else:
                if not isinstance(uid, str) or not CARD_ID.fullmatch(uid):
                    raise ValueError("Card not understood")
                if kind == "card.read":
                    reply = _message("card", **await asyncio.to_thread(self.games.lookup, uid))
                elif kind == "card.link":
                    result, fields = await asyncio.to_thread(
                        self.games.link, uid, command.get("appid"), command.get("replace") is True)
                    reply = _message(result, **fields)
                else:
                    reply = _message("launched", name=await asyncio.to_thread(self.games.launch, uid))
        except Exception as exc:
            if not isinstance(exc, ValueError):
                log.exception("%s failed", kind)
            reply = _message("error", code="GAMES", message=str(exc)[:150])
        try:
            await ws.send(reply)
        except ConnectionClosed:
            pass

    async def _assist(self, ws) -> None:
        try:
            await ws.send(_message("assistant", state="opening"))
            try:
                await asyncio.to_thread(self.assistant.open)
                reply = _message("assistant", state="open")
            except Exception as exc:
                if not isinstance(exc, ValueError):
                    log.exception("could not open the assistant")
                reply = _message("error", code="ASSISTANT", message=str(exc)[:150])
            await ws.send(reply)
        except ConnectionClosed:
            pass

    def _command(self, text, ws=None) -> tuple[str, str] | None:
        try:
            command = json.loads(text)
            kind = command["type"] if command["v"] == 1 else None
            target = command.get("target")
        except (ValueError, KeyError, TypeError, AttributeError):
            return "BAD_MESSAGE", "Message not understood"
        if self.hub and kind == "hands":
            try:
                self.hub.handle(command)
            except ValueError:
                return "BAD_MESSAGE", "Hand data not understood"
            return None
        if self.hub and kind in ("hands.recenter", "hands.freeze"):
            if kind == "hands.recenter":
                self.hub.recenter()
            else:
                self.hub.freeze(command.get("on") is True)
            broadcast(self.clients, self._hand_state())
            return None
        if kind in ("games.list", "card.read", "card.link", "game.launch") and self.games:
            self._spawn(self._cards(kind, command, ws))
            return None
        if kind == "assistant.open" and self.assistant:
            self._spawn(self._assist(ws))
            return None
        if kind in ("record.start", "record.stop") and self.recorder:
            action = self.recorder.start if kind == "record.start" else self.recorder.stop
            self._spawn(self._record(action, ws))
            return None
        if kind != "display.show" or target not in ("desk", "playseat"):
            return "UNSUPPORTED", "Not available yet"
        return None if self.request(target) else ("BUSY", "Already switching")

    async def handle(self, ws) -> None:
        try:
            if not await self._authenticate(ws):
                return
            snapshot = _message("snapshot", **self._state())
            self.clients.add(ws)
            await ws.send(snapshot)
            await ws.send(_message("recording", **self.recording))
            if self.market:
                await ws.send(_message("ticker", items=self.market.items()))
            log.info("phone connected")
            async for text in ws:
                refused = self._command(text, ws)
                if refused:
                    await ws.send(_message("error", code=refused[0], message=refused[1]))
        except ConnectionClosed:
            pass
        finally:
            if ws in self.clients:
                self.clients.discard(ws)
                log.info("phone disconnected")

    async def _authenticate(self, ws) -> bool:
        try:
            first = json.loads(await asyncio.wait_for(ws.recv(), timeout=5))
            kind = first.get("type") if first.get("v") == 1 else None
        except (asyncio.TimeoutError, ValueError, AttributeError, TypeError):
            return False
        if kind == "hello":
            if self.devices.knows(first.get("token")):
                return True
            await ws.send(_message("error", code="BAD_TOKEN", message="Pair this phone again"))
        elif kind == "pair":
            if self.pairing and self.pairing.claim(first.get("code")):
                await ws.send(_message("paired", token=self.devices.add()))
                log.info("new phone paired")
                return True
            await ws.send(_message("error", code="BAD_CODE", message="Wrong or expired code"))
        return False

    async def publish(self) -> None:
        while True:
            await self.refresh()
            # Sent every time, so the phone can tell a quiet link from a dead one.
            broadcast(self.clients, _message("display", **self._state()))
            if self.hub:
                broadcast(self.clients, self._hand_state())
            await asyncio.sleep(POLL_S)

    async def publish_recording(self) -> None:
        # Its own loop, so that a slow or closed OBS never delays the display state.
        while True:
            await self.refresh_recording()
            broadcast(self.clients, _message("recording", **self.recording))
            await asyncio.sleep(POLL_S)

    async def publish_stats(self) -> None:
        while True:
            if self.clients:
                try:
                    broadcast(self.clients, _message("stats", **await asyncio.to_thread(self.stats.read)))
                except Exception:
                    log.exception("could not read the PC")
            await asyncio.sleep(POLL_S)

    async def fetch_prices(self) -> None:
        while True:
            if self.clients:
                await asyncio.to_thread(self.market.refresh)
                broadcast(self.clients, _message("ticker", items=self.market.items()))
                await asyncio.sleep(PRICES_EVERY_S)
            else:
                await asyncio.sleep(POLL_S)

    async def publish_ticker(self) -> None:
        while True:
            broadcast(self.clients, _message("ticker", items=self.market.items()))
            await asyncio.sleep(TICKER_SEND_S)

    async def run(self, host: str = "0.0.0.0", port: int = PORT, stop: asyncio.Event | None = None) -> None:
        # origins=[None] refuses web pages; the app sends no Origin header.
        async with serve(self.handle, host, port, origins=[None], max_size=16384):
            jobs = [asyncio.create_task(self.publish()), asyncio.create_task(self.publish_recording())]
            if self.hub:
                jobs.append(asyncio.create_task(self.hub.serve_local(self.local_port)))
            if self.stats:
                jobs.append(asyncio.create_task(self.publish_stats()))
            if self.market:
                jobs += [asyncio.create_task(self.fetch_prices()), asyncio.create_task(self.publish_ticker())]
            try:
                await (stop or asyncio.Event()).wait()
            finally:
                for job in jobs:
                    job.cancel()


def lan_address() -> str:
    with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as s:
        try:
            s.connect(("10.255.255.255", 1))  # sends nothing; only picks the outgoing interface
            return s.getsockname()[0]
        except OSError:
            return "this PC's IP address"
