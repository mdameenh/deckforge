import asyncio
import json

from websockets.asyncio.client import connect

from deckforge.market import DemoMarket
from deckforge.recording import DemoRecorder
from deckforge.screens import DemoScreens
from deckforge.server import Devices, PairingCode, Server
from deckforge.stats import DemoStats


def test_pair_switch_and_reconnect(tmp_path):
    screens = DemoScreens()
    pairing = PairingCode()
    server = Server(screens, Devices(tmp_path / "devices.json"), pairing)

    async def until(ws, check):
        while True:
            message = json.loads(await asyncio.wait_for(ws.recv(), 5))
            if check(message):
                return message

    async def main():
        stop = asyncio.Event()
        job = asyncio.create_task(server.run("127.0.0.1", 18771, stop))
        await asyncio.sleep(0.2)
        url = "ws://127.0.0.1:18771"
        async with connect(url) as ws:
            await ws.send(json.dumps({"v": 1, "type": "pair", "code": pairing.code}))
            token = (await until(ws, lambda m: m["type"] == "paired"))["token"]
            await ws.send(json.dumps({"v": 1, "type": "display.show", "target": "playseat"}))
            await until(ws, lambda m: m.get("active") == "playseat" and not m["busy"])
            await ws.send(json.dumps({"v": 1, "type": "display.show", "target": "moon"}))
            assert (await until(ws, lambda m: m["type"] == "error"))["code"] == "UNSUPPORTED"
        screens.now = "desk"  # changed by something else, such as GridPilot
        async with connect(url) as ws:
            await ws.send(json.dumps({"v": 1, "type": "hello", "token": token}))
            await until(ws, lambda m: m.get("active") == "desk")
        async with connect(url) as ws:
            await ws.send(json.dumps({"v": 1, "type": "hello", "token": "wrong"}))
            assert (await until(ws, lambda m: True))["code"] == "BAD_TOKEN"
        stop.set()
        await job

    asyncio.run(main())


def test_recording_commands(tmp_path):
    pairing = PairingCode()
    server = Server(DemoScreens(), Devices(tmp_path / "devices.json"), pairing, DemoRecorder())

    async def main():
        stop = asyncio.Event()
        job = asyncio.create_task(server.run("127.0.0.1", 18778, stop))
        await asyncio.sleep(0.2)
        async with connect("ws://127.0.0.1:18778") as ws:
            await ws.send(json.dumps({"v": 1, "type": "pair", "code": pairing.code}))
            for command, state in (("record.start", "active"), ("record.stop", "idle")):
                await ws.send(json.dumps({"v": 1, "type": command}))
                while True:
                    m = json.loads(await asyncio.wait_for(ws.recv(), 5))
                    if m["type"] == "recording" and m["state"] == state:
                        break
        stop.set()
        await job

    asyncio.run(main())


def test_stats_and_ticker_reach_the_phone(tmp_path):
    pairing = PairingCode()
    server = Server(DemoScreens(), Devices(tmp_path / "devices.json"), pairing,
                    stats=DemoStats(), market=DemoMarket())

    async def main():
        stop = asyncio.Event()
        job = asyncio.create_task(server.run("127.0.0.1", 18773, stop))
        await asyncio.sleep(0.2)
        async with connect("ws://127.0.0.1:18773") as ws:
            await ws.send(json.dumps({"v": 1, "type": "pair", "code": pairing.code}))
            seen = set()
            while seen != {"stats", "ticker"}:
                m = json.loads(await asyncio.wait_for(ws.recv(), 8))
                if m["type"] == "stats" or (m["type"] == "ticker" and m["items"]):
                    seen.add(m["type"])
        stop.set()
        await job

    asyncio.run(main())
