import asyncio
import json

import pytest
from websockets.asyncio.client import connect

from deckforge.games import Games, installed_games
from deckforge.screens import DemoScreens
from deckforge.server import Devices, PairingCode, Server


def manifest(library, appid, name, flags=4):
    (library / "steamapps").mkdir(parents=True, exist_ok=True)
    (library / "steamapps" / f"appmanifest_{appid}.acf").write_text(
        f'"AppState"\n{{\n\t"appid"\t\t"{appid}"\n\t"name"\t\t"{name}"\n\t"StateFlags"\t\t"{flags}"\n}}\n')


def test_finds_installed_games_in_all_libraries(tmp_path):
    steam, other = tmp_path / "Steam", tmp_path / "Other Games"
    manifest(steam, 10, "beta")
    manifest(steam, 228980, "Steamworks Common Redistributables")
    manifest(other, 20, "Alpha", flags=6)  # installed, update waiting
    manifest(other, 30, "Half downloaded", flags=1026)
    escaped = str(other).replace("\\", "\\\\")
    (steam / "steamapps" / "libraryfolders.vdf").write_text(
        f'"libraryfolders"\n{{\n "0"\n {{\n  "path"\t\t"{escaped}"\n }}\n "1"\n {{\n  "path"\t\t"Z:\\\\gone"\n }}\n}}\n')
    assert installed_games(steam) == [{"appid": 20, "name": "Alpha"}, {"appid": 10, "name": "beta"}]


def test_link_replace_launch_and_persist(tmp_path):
    started, games = [], [{"appid": 1, "name": "One"}, {"appid": 2, "name": "Two"}]
    make = lambda: Games(tmp_path / "cards.json", find=lambda _: games, start=started.append)
    cards = make()
    assert cards.lookup("04AABBCC")["known"] is False
    assert cards.link("04AABBCC", 1)[0] == "card.linked"
    assert cards.link("04AABBCC", 2)[0] == "card.conflict"
    assert make().lookup("04AABBCC")["name"] == "One"
    assert cards.link("04AABBCC", 2, replace=True)[0] == "card.linked"
    assert make().launch("04AABBCC") == "Two" and started == ["steam://rungameid/2"]
    with pytest.raises(ValueError):
        cards.link("04AABBCC", "2; calc")
    games.pop()  # uninstalled
    with pytest.raises(ValueError, match="not installed"):
        cards.launch("04AABBCC")


def test_damaged_card_file_is_not_overwritten(tmp_path):
    (tmp_path / "cards.json").write_text("{oops")
    with pytest.raises(ValueError):
        Games(tmp_path / "cards.json")


def test_phone_links_and_launches(tmp_path):
    started = []
    games = Games(tmp_path / "cards.json", find=lambda _: [{"appid": 7, "name": "Seven"}], start=started.append)
    pairing = PairingCode()
    server = Server(DemoScreens(), Devices(tmp_path / "devices.json"), pairing, games=games)

    async def main():
        stop = asyncio.Event()
        job = asyncio.create_task(server.run("127.0.0.1", 18776, stop))
        await asyncio.sleep(0.2)
        async with connect("ws://127.0.0.1:18776") as ws:
            async def ask(kind, expect, **fields):
                await ws.send(json.dumps({"v": 1, "type": kind, **fields}))
                while True:
                    message = json.loads(await asyncio.wait_for(ws.recv(), 5))
                    if message["type"] == expect:
                        return message

            await ask("pair", "paired", code=pairing.code)
            assert (await ask("games.list", "games"))["items"] == [{"appid": 7, "name": "Seven", "cards": 0}]
            assert (await ask("card.read", "card", uid="04A1B2C3"))["known"] is False
            assert (await ask("card.link", "card.linked", uid="04A1B2C3", appid=7))["name"] == "Seven"
            assert (await ask("game.launch", "launched", uid="04A1B2C3"))["name"] == "Seven"
            assert (await ask("game.launch", "error", uid="../x"))["code"] == "GAMES"
        stop.set()
        await job

    asyncio.run(main())
    assert started == ["steam://rungameid/7"]
