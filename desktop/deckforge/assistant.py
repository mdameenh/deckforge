"""The assistant button: shows the Open WebUI desktop app if it is installed, otherwise opens the chat
page in its own browser window.

DeckForge does not run the server; the desktop app or Windows does.
"""

from __future__ import annotations

import logging
import os
import subprocess
import urllib.error
import urllib.request
import webbrowser
from pathlib import Path

log = logging.getLogger("deckforge")


def reachable(url: str) -> bool:
    opener = urllib.request.build_opener(urllib.request.ProxyHandler({}))  # it is on this PC
    try:
        with opener.open(url, timeout=3):
            return True
    except urllib.error.HTTPError:  # a sign-in page or similar: the server is there
        return True
    except (OSError, ValueError):
        return False


def open_window(url: str) -> None:
    """Edge or Chrome in app mode, so there are no tabs or address bar. Otherwise the default browser."""
    for base in ("PROGRAMFILES(X86)", "PROGRAMFILES", "LOCALAPPDATA"):
        for browser in (r"Microsoft\Edge\Application\msedge.exe", r"Google\Chrome\Application\chrome.exe"):
            exe = Path(os.environ.get(base, "?")) / browser
            if exe.is_file():
                subprocess.Popen([str(exe), f"--app={url}"])
                return
    webbrowser.open(url)


def desktop_app(configured: str = "") -> str:
    """What to launch for the desktop app: the setting, or its Start menu entry. "" if there is none."""
    if configured.lower() == "none":
        return ""
    if configured:
        return configured
    for base in ("APPDATA", "PROGRAMDATA"):
        entry = Path(os.environ.get(base, "?")) / r"Microsoft\Windows\Start Menu\Programs" / "Open WebUI.lnk"
        if entry.is_file():
            return str(entry)
    return ""


def launch_app(path: str) -> None:
    """Launching it while it runs in the tray brings its window forward."""
    try:
        os.startfile(path)  # type: ignore[attr-defined]
    except OSError:
        raise ValueError(f"Could not start {Path(path).name}") from None


class Assistant:
    def __init__(self, url: str, probe=reachable, window=open_window, app: str = "", launch=launch_app) -> None:
        self.app, self._launch = app, launch
        if not url.lower().startswith(("http://", "https://")):
            raise ValueError('"assistant_url" must start with http:// or https://')
        self.url = url
        self._probe, self._window = probe, window

    def open(self) -> str:
        """Raises ValueError if there is nothing to open."""
        if self.app:
            self._launch(self.app)
            return self.app
        if not self._probe(self.url):
            raise ValueError(f"Nothing is running at {self.url}. Is Open WebUI started?")
        self._window(self.url)
        return self.url


class DemoAssistant(Assistant):
    """Pretend PC: nothing is opened."""

    def __init__(self) -> None:
        super().__init__("http://localhost:8080", probe=lambda _: True,
                         window=lambda url: log.info("demo: %s", url))
