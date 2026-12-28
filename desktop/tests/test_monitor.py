from deckforge.market import Market, parse
from deckforge.stats import Stats, parse_gpu


def test_gpu_line():
    assert parse_gpu("2, 48, 2035, 16303") == {"gpu": 2, "gpuTemp": 48, "vramUsed": 2.0, "vramTotal": 15.9}
    assert parse_gpu("[N/A], 48")["gpu"] is None


def test_missing_nvidia_smi_keeps_cpu_and_ram():
    def missing():
        raise FileNotFoundError

    now = Stats(missing).read()
    assert now["gpu"] is None and now["ramTotal"] > 0


def quote(price):
    return {"chart": {"result": [{"meta": {"regularMarketPrice": price, "chartPreviousClose": 100,
                                           "regularMarketTime": 900}}]}}


def test_failed_refresh_keeps_the_old_price_and_ages_it():
    now, prices = [1000.0], [110]
    market = Market(["X"], fetch=lambda s: quote(prices.pop()), clock=lambda: now[0])
    market.refresh()
    now[0] += 300
    market.refresh()  # fails: nothing left to pop
    assert market.items() == [{"name": "X", "price": 110.0, "change": 10.0, "age": 400, "fetched": 300}]
    assert parse(quote(90))[1] == -10.0
