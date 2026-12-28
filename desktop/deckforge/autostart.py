"""Start the tray app when you sign in to Windows (a "Run" entry for this user only)."""

from __future__ import annotations

import sys
from pathlib import Path

KEY = r"Software\Microsoft\Windows\CurrentVersion\Run"
NAME = "DeckForge"


def command(executable: str = sys.executable) -> str:
    windowless = Path(executable).with_name("pythonw.exe")
    python = windowless if windowless.is_file() else Path(executable)
    return f'"{python}" "{Path(__file__).resolve().parent.parent / "DeckForge.pyw"}"'


def set_autostart(on: bool) -> None:
    import winreg

    with winreg.CreateKey(winreg.HKEY_CURRENT_USER, KEY) as key:
        if on:
            winreg.SetValueEx(key, NAME, 0, winreg.REG_SZ, command())
        else:
            try:
                winreg.DeleteValue(key, NAME)
            except FileNotFoundError:
                pass
