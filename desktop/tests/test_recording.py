from types import SimpleNamespace

import pytest

from deckforge.recording import Recorder


class FakeOBS:
    def __init__(self):
        self.active = self.paused = False
        self.calls = []

    def get_record_status(self):
        return SimpleNamespace(output_active=self.active, output_paused=self.paused, output_duration=65_400)

    def start_record(self):
        self.calls.append("start")
        self.active = True

    def stop_record(self):
        self.calls.append("stop")
        self.active = False


def test_follows_obs_and_never_repeats_a_command():
    obs = FakeOBS()
    recorder = Recorder(connect=lambda: obs)
    recorder.stop()
    recorder.start()
    recorder.start()
    obs.paused = True  # changed inside OBS
    assert recorder.status() == {"state": "paused", "seconds": 65, "detail": ""}
    recorder.stop()
    assert obs.calls == ["start", "stop"]


def test_closed_obs_then_reopened():
    obs, running = FakeOBS(), []

    def connect():
        if not running:
            raise ConnectionRefusedError
        return obs

    recorder = Recorder(connect=connect)
    assert recorder.status()["detail"] == "OBS is not running"
    running.append(True)
    assert recorder.status()["state"] == "idle"


def test_opens_obs_and_sets_the_folder(tmp_path):
    obs, running = FakeOBS(), []
    obs.set_record_directory = lambda folder: obs.calls.append(folder)
    exe = tmp_path / "obs64.exe"
    exe.touch()

    def connect():
        if not running:
            raise ConnectionRefusedError
        return obs

    folder = str(tmp_path / "videos")
    recorder = Recorder(connect=connect, obs_path=str(exe), folder=folder,
                        running=lambda: False, opener=lambda path: running.append(path))
    assert recorder.status()["state"] == "closed"
    recorder.start()
    assert running == [str(exe)]
    assert obs.calls == [folder, "start"]


def test_does_not_open_a_second_obs(tmp_path):
    exe = tmp_path / "obs64.exe"
    exe.touch()

    def refuse():
        raise ConnectionRefusedError

    recorder = Recorder(connect=refuse, obs_path=str(exe), running=lambda: True, opener=None)
    with pytest.raises(RuntimeError, match="WebSocket server is off"):
        recorder.start()
