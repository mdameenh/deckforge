"""Put the parts together and run them. Used by the command line and the tray."""

from __future__ import annotations

import asyncio
import logging
import logging.handlers
import sys
from pathlib import Path

from deckforge.assistant import Assistant, DemoAssistant, desktop_app
from deckforge.config import load_config
from deckforge.games import DemoGames, Games, steam_folder
from deckforge.hands import Hub
from deckforge.instance import only_instance
from deckforge.market import DemoMarket, Market
from deckforge.recording import DemoRecorder, Recorder
from deckforge.screens import DemoScreens, Screens
from deckforge.server import Devices, PairingCode, Server, lan_address
from deckforge.stats import DemoStats, Stats

DESKTOP = Path(__file__).resolve().parent.parent
LOG_FILE = DESKTOP / "logs" / "deckforge.log"
log = logging.getLogger("deckforge")


def set_up_logging() -> None:
    LOG_FILE.parent.mkdir(parents=True, exist_ok=True)
    handlers: list[logging.Handler] = [
        logging.handlers.RotatingFileHandler(LOG_FILE, maxBytes=500_000, backupCount=2, encoding="utf-8")]
    if sys.stderr is not None:
        handlers.append(logging.StreamHandler())
    logging.basicConfig(level=logging.INFO, format="%(asctime)s %(message)s", handlers=handlers)
    logging.getLogger("websockets").setLevel(logging.WARNING)


class Agent:
    def __init__(self, demo: bool = False, pair: bool = False) -> None:
        if not only_instance():
            raise RuntimeError("DeckForge is already running (look for its icon next to the clock)")
        config = load_config(DESKTOP / "config")
        screens = DemoScreens() if demo else Screens(config["desk_monitor_id"], config["playseat_monitor_id"])
        recorder = DemoRecorder() if demo else Recorder(
            config["obs_port"], config["obs_password"], obs_path=config["obs_path"],
            folder=config["recording_folder"])
        self.port = config["port"]
        devices = Devices(DESKTOP / "config" / "devices.json")
        self.pairing = PairingCode() if pair or not len(devices) else None
        self.hub = Hub(flip_x=config["flip_x"] is True,
                       token_file=DESKTOP / "config" / "hub_token.txt")
        cards = DESKTOP / "config" / "cards.json"
        games = DemoGames(cards) if demo else Games(cards, steam_folder(config["steam_path"]))
        assistant = DemoAssistant() if demo else Assistant(
            config["assistant_url"], app=desktop_app(config["assistant_app"]))
        self.server = Server(screens, devices, self.pairing, recorder,
                             stats=DemoStats() if demo else Stats(),
                             market=DemoMarket() if demo else Market(config["watchlist"]),
                             hub=self.hub, games=games, assistant=assistant)
        self._loop: asyncio.AbstractEventLoop | None = None
        self._stop: asyncio.Event | None = None
        self._stop_wanted = False

    @property
    def address(self) -> str:
        return lan_address()

    def new_pairing_code(self) -> str:
        self.pairing = self.server.pairing = PairingCode()
        return self.pairing.code

    def run(self) -> None:
        async def main() -> None:
            self._loop, self._stop = asyncio.get_running_loop(), asyncio.Event()
            if not self._stop_wanted:
                await self.server.run(port=self.port, stop=self._stop)

        log.info("listening on %s port %s", self.address, self.port)
        asyncio.run(main())

    # Safe to call from another thread (the tray).

    def _call(self, action, *args) -> None:
        if self._loop and not self._loop.is_closed():
            self._loop.call_soon_threadsafe(action, *args)

    def restore_desk(self) -> None:
        self._call(self.server.request, "desk")

    def select_hands(self, target: str) -> None:
        self._call(self.hub.select, target)

    def stop(self) -> None:
        self._stop_wanted = True
        if self._stop:
            self._call(self._stop.set)
