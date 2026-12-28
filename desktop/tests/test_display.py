import ctypes

import pytest

from deckforge import display as d


def test_structure_sizes_match_windows():
    assert [ctypes.sizeof(c) for c in (d.PathInfo, d.ModeInfo, d.TargetName)] == [72, 64, 420]


class FakeUser32:
    names = {1: "Odyssey G70D", 2: "T27hv-20"}

    def __init__(self, obey=True):
        self.active, self.obey, self.flags = 1, obey, []

    def _paths(self, flags):
        return [self.active] if flags == d.QDC_ONLY_ACTIVE_PATHS else [1, 2]

    def GetDisplayConfigBufferSizes(self, flags, n_paths, n_modes):
        n_paths._obj.value, n_modes._obj.value = len(self._paths(flags)), 1
        return 0

    def QueryDisplayConfig(self, flags, n_paths, paths, n_modes, modes, _):
        for i, target in enumerate(self._paths(flags)):
            paths[i].target.id, paths[i].target.targetAvailable = target, 1
            paths[i].target.refreshNum, paths[i].target.refreshDen = 60, 1
        modes[0].data[0] = 2560 | (1440 << 32)
        return 0

    def DisplayConfigGetDeviceInfo(self, ref):
        info = ref._obj
        for field, text in (("friendly", self.names[info.id]), ("devicePath", f"path{info.id}")):
            array = getattr(info, field)
            raw = text.encode("utf-16-le")
            ctypes.memmove(array, raw, len(raw))
        return 0

    def SetDisplayConfig(self, n, paths, n_modes, modes, flags):
        self.flags.append(flags)
        if self.obey:
            self.active = paths[0].target.id
        return 0


def test_switch_is_verified():
    api = FakeUser32()
    monitor = d.use_only("t27", api, sleep=lambda s: None)
    assert (monitor.name, monitor.width, monitor.height, monitor.refresh_hz) == ("T27hv-20", 2560, 1440, 60)


def test_unconfirmed_switch_fails():
    with pytest.raises(d.DisplayError, match="not confirmed"):
        d.use_only("t27", FakeUser32(obey=False), sleep=lambda s: None)


def test_ambiguous_name_is_rejected_before_switching():
    api = FakeUser32()
    with pytest.raises(d.DisplayError, match="need exactly one"):
        d.use_only("path", api, sleep=lambda s: None)
    assert not api.flags
