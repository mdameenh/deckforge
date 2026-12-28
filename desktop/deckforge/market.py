"""Prices for the ticker from Yahoo Finance's public chart address.

It needs no account, but it is unofficial: it can change, limit requests or stop working.
Everything specific to it is in this file, so another source can replace it.
"""

from __future__ import annotations

import json
import logging
import time
import urllib.parse
import urllib.request

log = logging.getLogger("deckforge")
URL = "https://query1.finance.yahoo.com/v8/finance/chart/{}?range=1d&interval=1d"


def _fetch(symbol: str) -> dict:
    request = urllib.request.Request(URL.format(urllib.parse.quote(symbol, safe="")),
                                     headers={"User-Agent": "Mozilla/5.0"})
    with urllib.request.urlopen(request, timeout=8) as response:
        return json.load(response)


def parse(data: dict) -> tuple[float, float | None, float]:
    """(price, change in percent, time of the quote)."""
    meta = data["chart"]["result"][0]["meta"]
    price = float(meta["regularMarketPrice"])
    before = meta.get("chartPreviousClose") or meta.get("previousClose")
    change = round((price / float(before) - 1) * 100, 2) if before else None
    return price, change, float(meta.get("regularMarketTime") or time.time())


class Market:
    def __init__(self, watchlist: list, fetch=_fetch, clock=time.time) -> None:
        # Each entry is "SYMBOL" or {"symbol": ..., "name": ...}.
        self.watchlist = [(e, e) if isinstance(e, str) else (e["symbol"], e.get("name") or e["symbol"])
                          for e in watchlist]
        self._fetch, self._clock = fetch, clock
        self._quotes: dict = {}  # symbol -> (price, change, quote time, time fetched)

    def refresh(self) -> None:
        """Blocks. A symbol that fails keeps its old value, which then ages."""
        for symbol, _ in self.watchlist:
            try:
                self._quotes[symbol] = (*parse(self._fetch(symbol)), self._clock())
            except Exception as exc:
                log.warning("no price for %s: %s", symbol, exc)

    def items(self) -> list[dict]:
        now = self._clock()
        out = []
        for symbol, name in self.watchlist:
            if symbol in self._quotes:
                price, change, quoted, fetched = self._quotes[symbol]
                out.append({"name": name, "price": price, "change": change,
                            "age": max(0, int(now - quoted)), "fetched": max(0, int(now - fetched))})
        return out


class DemoMarket(Market):
    def __init__(self) -> None:
        super().__init__([{"symbol": "^AEX", "name": "AEX"}], fetch=lambda s: {"chart": {"result": [{"meta": {
            "regularMarketPrice": 101.0, "chartPreviousClose": 100.0}}]}})
