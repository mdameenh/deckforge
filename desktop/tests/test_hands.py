import asyncio
import json

import pytest
from websockets.asyncio.client import connect

from deckforge.hands import Hub, OneEuro, check
from deckforge.screens import DemoScreens
from deckforge.server import Devices, PairingCode, Server


def frame(x, y, t, side="Right", hands=True):
    points = [[x, y, 0.0]] * 21
    return {"v": 1, "type": "hands", "t": t, "image": {"width": 640, "height": 480},
            "hands": [{"side": side, "score": 0.9, "image": points, "world": points}] if hands else []}


def test_filter_damps_jitter_and_restarts_after_a_gap():
    f = OneEuro()
    out = [f(0.5 + (0.004 if i % 2 else -0.004), i / 30) for i in range(60)]
    assert max(out[30:]) - min(out[30:]) < 0.004
    assert f(0.9, 10) == 0.9


def test_bad_frames_are_refused():
    for bad in ({}, frame(float("nan"), 0, 0), {"t": 0, "image": {"width": 0, "height": 1}, "hands": []}):
        with pytest.raises(ValueError):
            check(bad)


def test_phone_to_a_local_subscriber(tmp_path):
    hub = Hub(token_file=tmp_path / "token")
    pairing = PairingCode()
    server = Server(DemoScreens(), Devices(tmp_path / "devices.json"), pairing, hub=hub, local_port=18775)

    async def main():
        stop = asyncio.Event()
        job = asyncio.create_task(server.run("127.0.0.1", 18774, stop))
        await asyncio.sleep(0.3)
        async with connect("ws://127.0.0.1:18774") as phone, connect("ws://127.0.0.1:18775") as app:
            await phone.send(json.dumps({"v": 1, "type": "pair", "code": pairing.code}))
            await app.send(json.dumps({"token": hub.token}))
            await asyncio.sleep(0.1)
            await phone.send(json.dumps(frame(0.5, 0.5, 100)))
            got = json.loads(await asyncio.wait_for(app.recv(), 3))
            assert got["hands"][0]["side"] == "right" and len(got["hands"][0]["smooth"]) == 21
            hub.freeze(True)
            await phone.send(json.dumps(frame(0.5, 0.5, 200)))
            with pytest.raises(asyncio.TimeoutError):
                await asyncio.wait_for(app.recv(), 0.5)
        stop.set()
        await job

    asyncio.run(main())


def test_flip_x_mirrors_the_picture():
    got = []

    class Adapter:
        def update(self, frame):
            got.append(frame["hands"][0]["image"][0][0])

        def recenter(self):
            pass

    Hub({"test": Adapter()}, target="test", flip_x=True).handle(frame(0.25, 0.5, 0))
    assert got == [0.75]
