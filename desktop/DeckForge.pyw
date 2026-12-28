"""Double-click to start DeckForge in the tray, without a console window."""

import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))

from deckforge.tray import run_tray

run_tray()
