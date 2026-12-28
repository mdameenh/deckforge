"""Hand viewer: draws the hands the phone sees, to check that tracking works.

Open it from the tray menu ("Open hand viewer"), or run:
    python -m deckforge serve --hands local
    python hand_viewer.py          (in a second window)
"""

import asyncio
import json
import threading
import time
import tkinter as tk
from pathlib import Path

from websockets.asyncio.client import connect

TOKEN_FILE = Path(__file__).resolve().parent / "config" / "hub_token.txt"
URL = "ws://127.0.0.1:8773"
BONES = [(0, 1), (1, 2), (2, 3), (3, 4), (0, 5), (5, 6), (6, 7), (7, 8), (5, 9), (9, 10), (10, 11), (11, 12),
         (9, 13), (13, 14), (14, 15), (15, 16), (13, 17), (17, 18), (18, 19), (19, 20), (0, 17)]
COLOURS = {"right": "#ffb020", "left": "#3d8bff"}
latest = {"frame": None, "time": 0.0, "count": 0, "connected": False}


async def listen() -> None:
    while True:
        try:
            token = TOKEN_FILE.read_text(encoding="utf-8").strip()
            async with connect(URL) as ws:
                await ws.send(json.dumps({"token": token}))
                latest["connected"] = True
                async for text in ws:
                    latest.update(frame=json.loads(text), time=time.monotonic(), count=latest["count"] + 1)
        except Exception:  # DeckForge not running yet, or restarted: keep trying
            pass
        latest["connected"] = False
        await asyncio.sleep(1)


def pinching(points, width, height) -> bool:
    """Thumb tip close to index tip, compared with the size of the palm."""
    def distance(a, b):
        return ((points[a][0] - points[b][0]) * width) ** 2 + ((points[a][1] - points[b][1]) * height) ** 2
    return distance(4, 8) < 0.09 * distance(0, 9)


def main() -> None:
    root = tk.Tk()
    root.title("DeckForge hand viewer")
    root.geometry("800x640")
    canvas = tk.Canvas(root, bg="#10131b", highlightthickness=0)
    canvas.pack(fill="both", expand=True)
    rate = {"since": time.monotonic(), "count": 0, "fps": 0}

    def text(x, y, words, colour="#e8ecf4", size=13, anchor="nw") -> None:
        canvas.create_text(x, y, text=words, fill=colour, font=("Segoe UI", size), anchor=anchor)

    def draw() -> None:
        now, frame = time.monotonic(), latest["frame"]
        if now - rate["since"] >= 1:
            rate.update(fps=round((latest["count"] - rate["count"]) / (now - rate["since"])),
                        since=now, count=latest["count"])
        canvas.delete("all")
        width, height = canvas.winfo_width(), canvas.winfo_height()
        live = frame is not None and now - latest["time"] < 1
        if not live:
            words = ("Waiting for DeckForge to start..." if not latest["connected"] else
                     "Connected, but no hand data.\n\n1. On the PC, set \"Hand data goes to\" to Other apps.\n"
                     "2. On the phone, turn HANDS on.\n3. Check that FREEZE is off.")
            text(width / 2, height / 2, words, anchor="center", size=15)
        else:
            picture = frame["width"] / frame["height"]
            w, h = min(width, height * picture), min(height, width / picture)
            left, top = (width - w) / 2, (height - h) / 2
            canvas.create_rectangle(left, top, left + w, top + h, outline="#2b3245")
            for hand in frame["hands"]:
                colour = COLOURS[hand["side"]]
                points = [(left + p[0] * w, top + p[1] * h) for p in hand["smooth"]]
                for a, b in BONES:
                    canvas.create_line(*points[a], *points[b], fill=colour, width=5, capstyle="round")
                for x, y in points:
                    canvas.create_oval(x - 4, y - 4, x + 4, y + 4, fill="#e8ecf4", outline="")
                label = hand["side"].upper()
                if pinching(hand["smooth"], frame["width"], frame["height"]):
                    label += "  PINCH"
                    x, y = (points[4][0] + points[8][0]) / 2, (points[4][1] + points[8][1]) / 2
                    canvas.create_oval(x - 18, y - 18, x + 18, y + 18, outline=colour, width=3)
                text(points[0][0], points[0][1] + 10, label, colour, anchor="n")
            seen = len(frame["hands"])
            text(12, 10, f"{rate['fps']} frames/s    {seen} hand{'' if seen == 1 else 's'}")
        root.after(15, draw)

    threading.Thread(target=lambda: asyncio.run(listen()), daemon=True).start()
    root.after(100, draw)
    root.mainloop()


if __name__ == "__main__":
    main()
