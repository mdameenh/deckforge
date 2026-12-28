"""Enable exactly one monitor through the Windows display configuration API, and verify it."""

from __future__ import annotations

import ctypes
import time
from dataclasses import dataclass

_U16 = ctypes.c_uint16
_U32 = ctypes.c_uint32
_I32 = ctypes.c_int32

QDC_ALL_PATHS, QDC_ONLY_ACTIVE_PATHS = 1, 2
SDC_TOPOLOGY_SUPPLIED, SDC_USE_SUPPLIED = 0x10, 0x20
SDC_APPLY, SDC_SAVE_TO_DATABASE, SDC_ALLOW_CHANGES = 0x80, 0x200, 0x400
SDC_ALLOW_PATH_ORDER_CHANGES = 0x2000
PATH_ACTIVE, INVALID_IDX = 1, 0xFFFFFFFF
GET_TARGET_NAME = 2


class LUID(ctypes.Structure):
    _fields_ = [("low", _U32), ("high", _I32)]


class SourceInfo(ctypes.Structure):
    _fields_ = [("adapterId", LUID), ("id", _U32), ("modeInfoIdx", _U32), ("statusFlags", _U32)]


class TargetInfo(ctypes.Structure):
    _fields_ = [("adapterId", LUID), ("id", _U32), ("modeInfoIdx", _U32), ("outputTechnology", _U32),
                ("rotation", _U32), ("scaling", _U32), ("refreshNum", _U32), ("refreshDen", _U32),
                ("scanLineOrdering", _U32), ("targetAvailable", _I32), ("statusFlags", _U32)]


class PathInfo(ctypes.Structure):
    _fields_ = [("source", SourceInfo), ("target", TargetInfo), ("flags", _U32)]


class ModeInfo(ctypes.Structure):
    _fields_ = [("infoType", _U32), ("id", _U32), ("adapterId", LUID), ("data", ctypes.c_uint64 * 6)]


class TargetName(ctypes.Structure):
    _fields_ = [("type", _U32), ("size", _U32), ("adapterId", LUID), ("id", _U32), ("flags", _U32),
                ("outputTechnology", _U32), ("edidManufactureId", _U16), ("edidProductCodeId", _U16),
                ("connectorInstance", _U32), ("friendly", _U16 * 64), ("devicePath", _U16 * 128)]


@dataclass(frozen=True)
class Monitor:
    name: str
    device_path: str
    active: bool
    width: int = 0
    height: int = 0
    refresh_hz: float = 0.0

    def matches(self, text: str) -> bool:
        text = text.lower()
        return text in self.name.lower() or text in self.device_path.lower()


class DisplayError(RuntimeError):
    pass


def _text(array) -> str:
    return bytes(array).decode("utf-16-le", errors="replace").split("\x00", 1)[0]


def _query(api, flags: int):
    n_paths, n_modes = _U32(), _U32()
    code = api.GetDisplayConfigBufferSizes(flags, ctypes.byref(n_paths), ctypes.byref(n_modes))
    if code:
        raise DisplayError(f"GetDisplayConfigBufferSizes failed ({code})")
    paths = (PathInfo * n_paths.value)()
    modes = (ModeInfo * n_modes.value)()
    code = api.QueryDisplayConfig(flags, ctypes.byref(n_paths), paths, ctypes.byref(n_modes), modes, None)
    if code:
        raise DisplayError(f"QueryDisplayConfig failed ({code})")
    return list(paths[: n_paths.value]), modes


def _target_name(api, path: PathInfo) -> tuple[str, str]:
    info = TargetName(type=GET_TARGET_NAME, size=ctypes.sizeof(TargetName),
                      adapterId=path.target.adapterId, id=path.target.id)
    if api.DisplayConfigGetDeviceInfo(ctypes.byref(info)):
        return "", ""
    return _text(info.friendly), _text(info.devicePath)


def _api():
    return ctypes.WinDLL("user32")


def monitors(api=None) -> list[Monitor]:
    """Connected monitors, with resolution and refresh rate for the active ones."""
    api = api or _api()
    found: dict[str, Monitor] = {}
    active, modes = _query(api, QDC_ONLY_ACTIVE_PATHS)
    for path in active:
        name, device = _target_name(api, path)
        width = height = 0
        idx = path.source.modeInfoIdx
        if idx < len(modes):
            packed = modes[idx].data[0]  # source mode: width, then height
            width, height = packed & 0xFFFFFFFF, packed >> 32
        hz = path.target.refreshNum / path.target.refreshDen if path.target.refreshDen else 0.0
        found[device] = Monitor(name, device, True, width, height, hz)
    for path in _query(api, QDC_ALL_PATHS)[0]:
        if path.target.targetAvailable:
            name, device = _target_name(api, path)
            if device and device not in found:
                found[device] = Monitor(name, device, False)
    return list(found.values())


def use_only(text: str, api=None, settle_s: float = 3.0, sleep=time.sleep) -> Monitor:
    """Make the monitor matching ``text`` (name or device path) the only active one."""
    api = api or _api()
    wanted = [m for m in monitors(api) if m.matches(text)]
    if len(wanted) != 1:
        raise DisplayError(f"{len(wanted)} connected monitors match {text!r}; need exactly one")
    device = wanted[0].device_path
    path = next(p for p in _query(api, QDC_ALL_PATHS)[0]
                if p.target.targetAvailable and _target_name(api, p)[1] == device)
    path.flags |= PATH_ACTIVE
    path.source.modeInfoIdx = path.target.modeInfoIdx = INVALID_IDX
    one = (PathInfo * 1)(path)
    # First ask Windows for the settings it remembers for this monitor alone; else let it choose.
    code = api.SetDisplayConfig(1, one, 0, None, SDC_APPLY | SDC_TOPOLOGY_SUPPLIED | SDC_ALLOW_PATH_ORDER_CHANGES)
    if code:
        code = api.SetDisplayConfig(1, one, 0, None,
                                    SDC_APPLY | SDC_USE_SUPPLIED | SDC_ALLOW_CHANGES | SDC_SAVE_TO_DATABASE)
    if code:
        raise DisplayError(f"SetDisplayConfig failed ({code})")
    sleep(settle_s)
    active = [m for m in monitors(api) if m.active]
    if len(active) != 1 or active[0].device_path != device:
        raise DisplayError(f"switch not confirmed; active now: {[m.name for m in active]}")
    return active[0]


class Displays:
    """What the session needs: make one monitor the only active one."""

    def is_only(self, text: str) -> bool:
        active = [m for m in monitors() if m.active]
        return len(active) == 1 and active[0].matches(text)

    def switch(self, text: str) -> None:
        if self.is_only(text):
            return  # already so; avoid a needless black flash
        use_only(text)
