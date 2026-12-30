"""Installed Steam games, the NFC cards linked to them, and starting them."""

from __future__ import annotations

import json
import logging
import os
import re
from pathlib import Path

log = logging.getLogger("deckforge")
DEFAULT_STEAM = r"C:\Program Files (x86)\Steam"
FULLY_INSTALLED = 4  # bit in StateFlags
# Listed by Steam like games, but they are parts of Steam itself.
NOT_GAMES = ("Steamworks Common Redistributables", "Proton ", "Steam Linux Runtime")
_PAIR = re.compile(r'"((?:\\.|[^"\\])*)"[ \t]+"((?:\\.|[^"\\])*)"')


def _pairs(text: str):
    """The "key" "value" lines of Steam's text files."""
    for key, value in _PAIR.findall(text):
        yield key.lower(), re.sub(r"\\(.)", r"\1", value)


def steam_folder(configured: str = "") -> Path:
    if configured:
        return Path(configured)
    try:
        import winreg

        with winreg.OpenKey(winreg.HKEY_CURRENT_USER, r"Software\Valve\Steam") as key:
            return Path(winreg.QueryValueEx(key, "SteamPath")[0])
    except (ImportError, OSError):
        return Path(DEFAULT_STEAM)


def installed_games(steam: Path) -> list[dict]:
    """[{"appid": 244210, "name": "Assetto Corsa"}], sorted by name, from every Steam library."""
    libraries = [Path(steam)]
    try:
        text = (Path(steam) / "steamapps" / "libraryfolders.vdf").read_text(encoding="utf-8", errors="replace")
        libraries += [Path(value) for key, value in _pairs(text) if key == "path"]
    except OSError:
        log.warning("no Steam library list in %s", steam)
    games = {}
    for library in libraries:
        try:
            manifests = list((library / "steamapps").glob("appmanifest_*.acf"))
        except OSError:  # for example a drive that is not connected
            continue
        for manifest in manifests:
            try:
                fields = dict(_pairs(manifest.read_text(encoding="utf-8", errors="replace")))
                appid, name = int(fields["appid"]), fields["name"]
                installed = int(fields.get("stateflags", "0")) & FULLY_INSTALLED
            except (OSError, KeyError, ValueError):
                continue
            if installed and not name.startswith(NOT_GAMES):
                games[appid] = {"appid": appid, "name": name}
    return sorted(games.values(), key=lambda g: g["name"].casefold())


def _start(uri: str) -> None:
    os.startfile(uri)  # type: ignore[attr-defined]


class Games:
    """Card IDs are stored with the game they start, in cards.json."""

    def __init__(self, cards_file: Path, steam: Path | None = None, find=installed_games, start=_start) -> None:
        self.path, self.steam = Path(cards_file), steam
        self._find, self._start = find, start
        self.cards: dict = {}
        if self.path.exists():
            try:
                self.cards = dict(json.loads(self.path.read_text(encoding="utf-8")))
            except (OSError, ValueError, TypeError) as exc:
                # Do not carry on with an empty list: the next link would overwrite the file.
                raise ValueError(f"{self.path.name} is damaged: {exc}") from exc

    def installed(self) -> list[dict]:
        return self._find(self.steam)

    def listing(self) -> list[dict]:
        linked = [card["appid"] for card in self.cards.values()]
        return [{**game, "cards": linked.count(game["appid"])} for game in self.installed()]

    def _game(self, appid: object) -> dict | None:
        return next((g for g in self.installed() if g["appid"] == appid), None)

    def lookup(self, uid: str) -> dict:
        card = self.cards.get(uid)
        if not card:
            return {"uid": uid, "known": False}
        game = self._game(card["appid"])
        return {"uid": uid, "known": True, "appid": card["appid"], "name": (game or card)["name"],
                "installed": game is not None}

    def link(self, uid: str, appid: object, replace: bool = False) -> tuple[str, dict]:
        """("card.linked", ...) or, if the card starts another game, ("card.conflict", ...)."""
        game = self._game(appid)
        if game is None:
            raise ValueError("That game is not installed")
        old = self.cards.get(uid)
        if old and old["appid"] != appid and not replace:
            return "card.conflict", {"uid": uid, "appid": appid, "name": game["name"], "current": old["name"]}
        cards = {**self.cards, uid: {"appid": game["appid"], "name": game["name"]}}
        self.path.parent.mkdir(parents=True, exist_ok=True)
        part = self.path.with_suffix(".part")
        part.write_text(json.dumps(cards, indent=2), encoding="utf-8")
        os.replace(part, self.path)
        self.cards = cards
        log.info("card %s now starts %s", uid, game["name"])
        return "card.linked", {"uid": uid, "appid": appid, "name": game["name"]}

    def launch(self, uid: str) -> str:
        card = self.lookup(uid)
        if not card["known"]:
            raise ValueError("Unknown card")
        if not card["installed"]:
            raise ValueError(f"{card['name']} is not installed")
        self._start(f"steam://rungameid/{int(card['appid'])}")  # only ever a number from our own list
        log.info("starting %s", card["name"])
        return card["name"]


class DemoGames(Games):
    """Pretend PC: two made-up games, nothing is started."""

    def __init__(self, cards_file: Path) -> None:
        demo = [{"appid": 1, "name": "Demo Racer"}, {"appid": 2, "name": "Demo Quest"}]
        super().__init__(cards_file, find=lambda _: demo, start=lambda uri: log.info("demo: %s", uri))
