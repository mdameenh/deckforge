"""The icon next to the clock."""

from __future__ import annotations

import logging
import os
import subprocess
import sys
import threading
from pathlib import Path

from deckforge.hands import TARGETS

log = logging.getLogger("deckforge")


def message(text: str) -> None:
    """A window with a message, without holding up the caller."""
    if sys.platform != "win32":
        log.info(text)
        return
    import ctypes

    show = ctypes.windll.user32.MessageBoxW
    threading.Thread(target=show, args=(None, text, "DeckForge", 0x40 | 0x40000)).start()  # info, on top


def _picture():
    """The DF mark, on the same 96 x 96 grid as the phone app's icon."""
    from PIL import Image, ImageDraw

    size, s = 512, 512 / 96
    image = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    draw = ImageDraw.Draw(image)
    dark, white, mint = (16, 19, 27, 255), (242, 244, 248, 255), (94, 230, 200, 255)

    def box(*corners) -> list:
        return [value * s for value in corners]

    draw.rounded_rectangle((0, 0, size - 1, size - 1), radius=22 * s, fill=dark)
    # D: a straight stem and a half circle, with the same shape cut out of it.
    draw.rectangle(box(17, 26, 27, 70), fill=white)
    draw.pieslice(box(5, 26, 49, 70), -90, 90, fill=white)
    draw.pieslice(box(15, 36, 39, 60), -90, 90, fill=dark)
    # F
    for part in ((55, 26, 65, 70), (55, 26, 80, 36), (55, 43, 76, 53)):
        draw.rectangle(box(*part), fill=mint)
    return image.resize((64, 64), Image.LANCZOS)


def build_icon(agent):
    import pystray

    def pair() -> None:
        code = agent.new_pairing_code()
        message(f"On the phone, enter\n\nPC address:  {agent.address}\nCode:  {code}\n\n"
                "The code works once, for 5 minutes.")

    def quit_app(icon) -> None:
        agent.stop()
        icon.stop()

    def restore() -> None:
        agent.restore_desk()

    def open_logs() -> None:
        from deckforge.agent import LOG_FILE

        os.startfile(LOG_FILE.parent)  # type: ignore[attr-defined]

    def open_viewer() -> None:
        agent.select_hands("local")
        subprocess.Popen([sys.executable, str(Path(__file__).resolve().parent.parent / "hand_viewer.py")])

    def state(_) -> str:
        return f"Showing: {agent.server.active}"

    def choose(key):
        def action(icon, _) -> None:
            agent.select_hands(key)
        return action

    def chosen(key):
        return lambda _: agent.hub.target == key

    item = pystray.MenuItem
    return pystray.Icon("DeckForge", _picture(), "DeckForge", pystray.Menu(
        item(lambda _: f"PC address: {agent.address}", None, enabled=False),
        item(state, None, enabled=False),
        item("Hand data goes to", pystray.Menu(*[
            item(label, choose(key), checked=chosen(key), radio=True) for key, label in TARGETS.items()])),
        item("Open hand viewer (demo)", open_viewer),
        item("Pair a phone", pair),
        item("Restore desk screen", restore),
        item("Open log folder", open_logs),
        item("Quit", quit_app),
    ))


def run_tray() -> None:
    from deckforge.agent import Agent, set_up_logging

    set_up_logging()
    try:
        agent = Agent()
        icon = build_icon(agent)
    except Exception as exc:
        log.exception("could not start")
        message(f"DeckForge could not start:\n{exc}")
        return

    def serve() -> None:
        try:
            agent.run()
        except Exception as exc:  # for example the port is taken: say so, do not sit there dead
            log.exception("stopped by an error")
            message(f"DeckForge stopped:\n{exc}")
            icon.stop()

    worker = threading.Thread(target=serve, name="agent")

    def ready(shown) -> None:
        shown.visible = True
        worker.start()
        if agent.pairing:
            message(f"Pair your phone:\n\nPC address:  {agent.address}\nCode:  {agent.pairing.code}")

    try:
        icon.run(setup=ready)
    finally:
        agent.stop()
        if worker.is_alive():
            worker.join(15)
