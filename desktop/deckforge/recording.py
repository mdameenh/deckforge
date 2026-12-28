"""OBS recording through the WebSocket server built into OBS 28 and later."""

from __future__ import annotations

import logging
import subprocess
import sys
import threading
import time
from pathlib import Path

# The library logs a full traceback each time OBS is closed; the state says enough.
logging.getLogger("obsws_python").setLevel(logging.CRITICAL)


def _connector(port: int, password: str):
    def connect():
        import obsws_python

        return obsws_python.ReqClient(host="127.0.0.1", port=port, password=password, timeout=3)

    return connect


def _obs_running() -> bool:
    if sys.platform != "win32":
        return False
    out = subprocess.run(["tasklist", "/FI", "IMAGENAME eq obs64.exe", "/NH"], capture_output=True,
                         text=True, errors="replace", creationflags=subprocess.CREATE_NO_WINDOW).stdout
    return "obs64.exe" in out.lower()


def _open_obs(path: str) -> None:
    # OBS has to be started from its own folder, or it cannot find its files.
    subprocess.Popen([path, "--minimize-to-tray"], cwd=str(Path(path).parent))


class Recorder:
    """All methods block, so call them off the event loop."""

    def __init__(self, port: int = 4455, password: str = "", connect=None, obs_path: str = "",
                 folder: str = "", running=_obs_running, opener=_open_obs, wait_s: float = 20.0) -> None:
        self.obs_path, self.folder, self.wait_s = obs_path, folder, wait_s
        self._running, self._opener = running, opener
        self._starting = threading.Lock()
        self._connect = connect or _connector(port, password)
        self._client = None
        self._lock = threading.Lock()

    def _call(self, name: str, *args):
        with self._lock:
            try:
                if self._client is None:
                    self._client = self._connect()
                return getattr(self._client, name)(*args)
            except Exception:
                self._client = None  # connect afresh next time
                raise

    def status(self) -> dict:
        """Asked from OBS every time, so changes made in OBS show on the deck."""
        if self._starting.locked():
            return {"state": "starting", "seconds": 0, "detail": ""}
        return self._ask()

    def _ask(self) -> dict:
        try:
            now = self._call("get_record_status")
        except ConnectionRefusedError:
            # "closed" means a tap on the deck can open it.
            state = "closed" if self.obs_path and Path(self.obs_path).is_file() else "unavailable"
            return {"state": state, "seconds": 0, "detail": "OBS is not running"}
        except Exception as exc:
            return {"state": "unavailable", "seconds": 0, "detail": f"Cannot reach OBS: {exc}"[:120]}
        state = "idle"
        if now.output_active:
            state = "paused" if now.output_paused else "active"
        return {"state": state, "seconds": int(now.output_duration // 1000), "detail": ""}

    def start(self) -> None:
        """Start recording, opening OBS first if needed. A second tap meanwhile does nothing."""
        if not self._starting.acquire(blocking=False):
            return
        try:
            now = self._ask()
            if now["state"] == "closed":
                if self._running():
                    raise RuntimeError("OBS is open, but its WebSocket server is off")
                self._opener(self.obs_path)
                deadline = time.monotonic() + self.wait_s
                while now["state"] in ("closed", "unavailable"):
                    if time.monotonic() > deadline:
                        raise RuntimeError("OBS opened but did not answer; check it for a pop-up")
                    time.sleep(0.5)
                    now = self._ask()
            if now["state"] == "unavailable":
                raise RuntimeError(now["detail"])
            if now["state"] == "idle":
                if self.folder:
                    Path(self.folder).mkdir(parents=True, exist_ok=True)
                    self._call("set_record_directory", self.folder)
                self._call("start_record")
        finally:
            self._starting.release()

    def stop(self) -> None:
        if self.status()["state"] in ("active", "paused"):
            self._call("stop_record")


class DemoRecorder:
    def __init__(self) -> None:
        self.state = "idle"

    def status(self) -> dict:
        return {"state": self.state, "seconds": 0, "detail": ""}

    def start(self) -> None:
        self.state = "active"

    def stop(self) -> None:
        self.state = "idle"
