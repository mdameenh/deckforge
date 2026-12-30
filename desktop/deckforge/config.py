"""Settings in config/deckforge.json (optional)."""

from __future__ import annotations

import json
from pathlib import Path

# GridPilot uses 8770, so DeckForge uses 8771.
DEFAULTS = {"port": 8771, "desk_monitor_id": "G70D", "playseat_monitor_id": "T27",
            "flip_x": False,
            "steam_path": "", "assistant_url": "http://localhost:8080", "assistant_app": "",
            "obs_port": 4455, "obs_password": "",
            "obs_path": r"C:\Program Files\obs-studio\bin\64bit\obs64.exe", "recording_folder": "",
            "watchlist": [{"symbol": "^AEX", "name": "AEX"}, {"symbol": "^GSPC", "name": "S&P 500"},
                          {"symbol": "^IXIC", "name": "Nasdaq"}, {"symbol": "NVDA", "name": "NVIDIA"},
                          {"symbol": "EURUSD=X", "name": "EUR/USD"}, {"symbol": "BTC-EUR", "name": "Bitcoin EUR"}]}


def load_config(folder: Path) -> dict:
    path = Path(folder) / "deckforge.json"
    settings = dict(DEFAULTS)
    if path.exists():
        try:
            given = json.loads(path.read_text(encoding="utf-8-sig"))
            settings.update({k: v for k, v in given.items() if v not in ("", None)})
        except (ValueError, AttributeError) as exc:
            raise ValueError(f"{path.name} is not valid JSON: {exc}") from exc
    return settings
