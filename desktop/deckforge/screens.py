"""Which of the two setups is showing, and switching between them."""

from __future__ import annotations

from deckforge.display import monitors, use_only


class Screens:
    def __init__(self, desk: str, playseat: str) -> None:
        self.ids = {"desk": desk, "playseat": playseat}

    def active(self) -> str:
        """Read from Windows every time, because GridPilot may also switch."""
        on = [m for m in monitors() if m.active]
        if len(on) == 1:
            for name, text in self.ids.items():
                if on[0].matches(text):
                    return name
        return "other"

    def show(self, target: str) -> None:
        if self.active() != target:
            use_only(self.ids[target])


class DemoScreens:
    """Pretend PC: nothing is switched."""

    def __init__(self) -> None:
        self.now = "desk"

    def active(self) -> str:
        return self.now

    def show(self, target: str) -> None:
        self.now = target
