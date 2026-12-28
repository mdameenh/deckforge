"""The hand hub: takes frames from the phone and passes them to one chosen application.

Nothing here knows about a particular application. Adapters are in separate modules.
"""

from __future__ import annotations

import asyncio
import json
import math
import secrets
from pathlib import Path

from websockets.asyncio.server import broadcast, serve
from websockets.exceptions import ConnectionClosed

TARGETS = {"none": "None", "local": "Other apps (local stream)"}
GAP_S = 0.3
LOCAL_PORT = 8773


class OneEuro:
    """Smooths a lot when the value is still and little when it moves fast."""

    def __init__(self, min_cutoff: float = 1.0, beta: float = 5.0) -> None:
        self.min_cutoff, self.beta = min_cutoff, beta
        self.value = self.speed = self.time = None

    @staticmethod
    def _alpha(cutoff: float, dt: float) -> float:
        return 1.0 / (1.0 + 1.0 / (2 * math.pi * cutoff * dt))

    def __call__(self, value: float, t: float) -> float:
        if self.time is None or not 0 < t - self.time <= GAP_S:
            self.value, self.speed, self.time = value, 0.0, t
            return value
        dt, self.time = t - self.time, t
        a = self._alpha(1.0, dt)
        self.speed = a * (value - self.value) / dt + (1 - a) * self.speed
        a = self._alpha(self.min_cutoff + self.beta * abs(self.speed), dt)
        self.value = a * value + (1 - a) * self.value
        return self.value


def check(frame: dict) -> dict:
    """The fields that are used, or ValueError."""
    try:
        t = float(frame["t"]) / 1000
        width, height = float(frame["image"]["width"]), float(frame["image"]["height"])
        hands = []
        for hand in frame["hands"][:2]:
            side = hand["side"].lower()
            image = [[float(v) for v in p[:3]] for p in hand["image"]]
            world = [[float(v) for v in p[:3]] for p in hand["world"]]
            if side not in ("left", "right") or len(image) != 21 or len(world) != 21:
                raise ValueError("bad hand")
            if not all(math.isfinite(v) for p in image + world for v in p):
                raise ValueError("bad number")
            hands.append({"side": side, "score": float(hand["score"]), "image": image, "world": world})
        if not (width > 0 and height > 0 and math.isfinite(t)):
            raise ValueError("bad frame")
    except (KeyError, TypeError, IndexError, AttributeError) as exc:
        raise ValueError("bad frame") from exc
    return {"t": t, "width": width, "height": height, "hands": hands}


class Hub:
    def __init__(self, adapters: dict | None = None, target: str = "local", token_file: Path | None = None,
                 flip_x: bool = False) -> None:
        self.flip_x = flip_x
        self.adapters = adapters or {}
        self.target, self.frozen = target, False
        self.local: set = set()
        self._filters: dict = {}
        self.token = self._token(Path(token_file)) if token_file else secrets.token_urlsafe(24)

    @staticmethod
    def _token(path: Path) -> str:
        if not path.exists():
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_text(secrets.token_urlsafe(24), encoding="utf-8")
        return path.read_text(encoding="utf-8").strip()

    def _adapter(self):
        return self.adapters.get(self.target)

    def select(self, target: str) -> None:
        if target in TARGETS and target != self.target:
            self.target = target
            self.recenter()

    def recenter(self) -> None:
        if self._adapter():
            self._adapter().recenter()

    def freeze(self, on: bool) -> None:
        if self.frozen and not on:
            self.recenter()  # carry on from where the hand was left, without a jump
        self.frozen = on

    def handle(self, frame: dict) -> None:
        now = check(frame)
        for hand in now["hands"]:
            if self.flip_x:  # for a camera that delivers the picture the other way round
                hand["image"] = [[1 - p[0], p[1], p[2]] for p in hand["image"]]
                hand["world"] = [[-p[0], p[1], p[2]] for p in hand["world"]]
            hand["smooth_world"] = [
                [self._filters.setdefault((hand["side"], "w", i, axis), OneEuro(1.5, 20))(point[axis], now["t"])
                 for axis in range(3)]
                for i, point in enumerate(hand["world"])]
            hand["smooth"] = [
                [self._filters.setdefault((hand["side"], i, axis), OneEuro())(point[axis], now["t"])
                 for axis in range(3)]
                for i, point in enumerate(hand["image"])]
        if self.frozen:
            if hasattr(self._adapter(), "hold"):
                self._adapter().hold()
            return
        if self._adapter():
            self._adapter().update(now)
        elif self.target == "local":
            broadcast(self.local, json.dumps({"v": 1, "type": "hands", "mirrored": True, **now}))

    async def _subscriber(self, ws) -> None:
        try:
            first = json.loads(await asyncio.wait_for(ws.recv(), timeout=5))
            if not secrets.compare_digest(str(first["token"]).encode(), self.token.encode()):
                return
            self.local.add(ws)
            await ws.wait_closed()
        except (asyncio.TimeoutError, ValueError, KeyError, TypeError, ConnectionClosed):
            pass
        finally:
            self.local.discard(ws)

    async def serve_local(self, port: int = LOCAL_PORT) -> None:
        """For other programs on this PC. Web pages are refused."""
        async with serve(self._subscriber, "127.0.0.1", port, origins=[None], max_size=1024):
            await asyncio.Future()
