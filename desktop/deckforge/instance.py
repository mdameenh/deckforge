"""Stops two copies of the agent running at once."""

from __future__ import annotations

import sys


def only_instance(name: str = "Local\\DeckForgeAgent") -> bool:
    """True for the first copy. The handle is kept until the process ends."""
    if sys.platform != "win32":
        return True
    import ctypes

    k32 = ctypes.WinDLL("kernel32", use_last_error=True)
    k32.CreateMutexW.restype = ctypes.c_void_p
    handle = k32.CreateMutexW(None, False, name)
    return bool(handle) and ctypes.get_last_error() != 183  # 183: already exists
