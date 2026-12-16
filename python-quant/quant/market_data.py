"""Delayed/live market data adapters for Indian (NSE/BSE) stocks.

Two providers, both standard-library only:

1. **Yahoo Finance (default, no keys)** -- delayed quotes and history
   for NSE (``RELIANCE.NS``) and BSE (``RELIANCE.BO``) symbols via
   Yahoo's public chart endpoint. This endpoint is unofficial: it can
   rate-limit, change shape, or stop working without notice, quotes
   are delayed (typically seconds to ~15 minutes), and Yahoo's terms
   restrict redistribution/commercial use. Fine for learning and
   paper trading; not a production data feed.

2. **Angel One SmartAPI (adapter stub, env keys)** -- Angel One offers
   free real-time market data to its demat account holders through
   SmartAPI. This module only reads credentials from environment
   variables and builds request payloads; it does **not** log in or
   fetch live ticks. Wiring the real login (client code + MPIN + TOTP,
   daily token expiry) and the websocket feed is left as an exercise,
   and must only ever use your own account. Never commit keys.

Nothing here places orders. Prices are for display/backtest input;
the exchange simulation stays paper-only.

CLI:
    python3 -m quant.market_data RELIANCE TCS --exchange NSE
    python3 -m quant.market_data RELIANCE --history 1mo
"""

from __future__ import annotations

import argparse
import json
import os
import urllib.error
import urllib.parse
import urllib.request
from dataclasses import dataclass
from typing import Callable, Iterable, Mapping, Optional, Sequence

YAHOO_CHART_URL = "https://query1.finance.yahoo.com/v8/finance/chart/{symbol}"
_EXCHANGE_SUFFIX = {"NSE": ".NS", "BSE": ".BO"}
_USER_AGENT = "stock-exchange-platform/0.1 (educational paper trading)"


class MarketDataError(RuntimeError):
    """Raised when a provider cannot return usable market data."""


@dataclass(frozen=True)
class Quote:
    symbol: str                 # provider symbol, e.g. RELIANCE.NS
    exchange: str               # NSE / BSE / unknown
    price: float
    currency: str = "INR"
    previous_close: Optional[float] = None
    day_high: Optional[float] = None
    day_low: Optional[float] = None
    volume: Optional[int] = None
    timestamp: Optional[int] = None   # epoch seconds, provider clock
    source: str = "yahoo"
    delayed: bool = True

    @property
    def change(self) -> Optional[float]:
        if self.previous_close in (None, 0):
            return None
        return self.price - self.previous_close

    @property
    def change_pct(self) -> Optional[float]:
        if self.previous_close in (None, 0):
            return None
        return 100.0 * (self.price - self.previous_close) / self.previous_close


@dataclass(frozen=True)
class Bar:
    timestamp: int              # epoch seconds
    open: Optional[float]
    high: Optional[float]
    low: Optional[float]
    close: Optional[float]
    volume: Optional[int]


def normalize_symbol(symbol: str, exchange: str = "NSE") -> str:
    """Return the Yahoo symbol for an Indian stock.

    >>> normalize_symbol("reliance")
    'RELIANCE.NS'
    >>> normalize_symbol("RELIANCE", "BSE")
    'RELIANCE.BO'
    >>> normalize_symbol("TCS.NS")
    'TCS.NS'
    """
    cleaned = symbol.strip().upper()
    if not cleaned:
        raise ValueError("symbol must not be empty")
    if cleaned.endswith((".NS", ".BO")):
        return cleaned
    suffix = _EXCHANGE_SUFFIX.get(exchange.strip().upper())
    if suffix is None:
        raise ValueError(f"unsupported exchange {exchange!r}; use NSE or BSE")
    return cleaned + suffix


def _exchange_of(yahoo_symbol: str) -> str:
    if yahoo_symbol.endswith(".NS"):
        return "NSE"
    if yahoo_symbol.endswith(".BO"):
        return "BSE"
    return "unknown"


def _default_opener(url: str, timeout: float) -> bytes:
    request = urllib.request.Request(url, headers={"User-Agent": _USER_AGENT})
    try:
        with urllib.request.urlopen(request, timeout=timeout) as response:
            return response.read()
    except (urllib.error.URLError, TimeoutError) as exc:
        raise MarketDataError(f"Yahoo request failed: {exc}") from exc


class YahooFinanceFetcher:
    """Delayed NSE/BSE quotes and history from Yahoo Finance.

    ``opener`` is injectable so tests run fully offline:
    ``opener(url, timeout) -> bytes``.
    """

    def __init__(
        self,
        opener: Optional[Callable[[str, float], bytes]] = None,
        timeout: float = 10.0,
    ) -> None:
        self._opener = opener or _default_opener
        self._timeout = timeout

    def _chart(self, yahoo_symbol: str, range_: str, interval: str) -> dict:
        query = urllib.parse.urlencode({"range": range_, "interval": interval})
        url = YAHOO_CHART_URL.format(
            symbol=urllib.parse.quote(yahoo_symbol, safe="")
        ) + "?" + query
        raw = self._opener(url, self._timeout)
        try:
            payload = json.loads(raw.decode("utf-8"))
        except (UnicodeDecodeError, json.JSONDecodeError) as exc:
            raise MarketDataError(f"Yahoo returned non-JSON for {yahoo_symbol}") from exc
        return _first_result(payload, yahoo_symbol)

    def fetch_quote(self, symbol: str, exchange: str = "NSE") -> Quote:
        yahoo_symbol = normalize_symbol(symbol, exchange)
        result = self._chart(yahoo_symbol, range_="1d", interval="1m")
        return parse_yahoo_quote(result, yahoo_symbol)

    def fetch_quotes(
        self, symbols: Iterable[str], exchange: str = "NSE"
    ) -> list[Quote]:
        return [self.fetch_quote(s, exchange) for s in symbols]

    def fetch_history(
        self,
        symbol: str,
        exchange: str = "NSE",
        range_: str = "1mo",
        interval: str = "1d",
    ) -> list[Bar]:
        yahoo_symbol = normalize_symbol(symbol, exchange)
        result = self._chart(yahoo_symbol, range_=range_, interval=interval)
        return parse_yahoo_bars(result)

    def fetch_closes(
        self, symbol: str, exchange: str = "NSE", range_: str = "6mo"
    ) -> list[float]:
        """Daily closes, ready to feed the backtester in ``quant.backtest``."""
        bars = self.fetch_history(symbol, exchange, range_=range_, interval="1d")
        return [b.close for b in bars if b.close is not None]


def _first_result(payload: Mapping, yahoo_symbol: str) -> dict:
    chart = payload.get("chart") or {}
    error = chart.get("error")
    if error:
        raise MarketDataError(
            f"Yahoo error for {yahoo_symbol}: {error.get('description', error)}"
        )
    results = chart.get("result") or []
    if not results:
        raise MarketDataError(f"Yahoo returned no data for {yahoo_symbol}")
    return results[0]


def parse_yahoo_quote(result: Mapping, yahoo_symbol: str) -> Quote:
    meta = result.get("meta") or {}
    price = meta.get("regularMarketPrice")
    if price is None:
        raise MarketDataError(f"Yahoo quote for {yahoo_symbol} has no price")
    return Quote(
        symbol=meta.get("symbol", yahoo_symbol),
        exchange=_exchange_of(yahoo_symbol),
        price=float(price),
        currency=meta.get("currency", "INR"),
        previous_close=_as_float(meta.get("chartPreviousClose")),
        day_high=_as_float(meta.get("regularMarketDayHigh")),
        day_low=_as_float(meta.get("regularMarketDayLow")),
        volume=_as_int(meta.get("regularMarketVolume")),
        timestamp=_as_int(meta.get("regularMarketTime")),
        source="yahoo",
        delayed=True,
    )


def parse_yahoo_bars(result: Mapping) -> list[Bar]:
    timestamps = result.get("timestamp") or []
    indicators = (result.get("indicators") or {}).get("quote") or [{}]
    quote = indicators[0] if indicators else {}

    def series(name: str) -> Sequence:
        return quote.get(name) or []

    opens, highs, lows = series("open"), series("high"), series("low")
    closes, volumes = series("close"), series("volume")
    bars: list[Bar] = []
    for i, ts in enumerate(timestamps):
        bars.append(
            Bar(
                timestamp=int(ts),
                open=_at(opens, i),
                high=_at(highs, i),
                low=_at(lows, i),
                close=_at(closes, i),
                volume=_as_int(volumes[i]) if i < len(volumes) else None,
            )
        )
    return bars


def _at(values: Sequence, index: int) -> Optional[float]:
    return _as_float(values[index]) if index < len(values) else None


def _as_float(value) -> Optional[float]:
    return None if value is None else float(value)


def _as_int(value) -> Optional[int]:
    return None if value is None else int(value)


# ---------------------------------------------------------------------------
# Angel One SmartAPI adapter (stub)
# ---------------------------------------------------------------------------

ANGEL_ENV_VARS = (
    "ANGEL_ONE_API_KEY",
    "ANGEL_ONE_CLIENT_CODE",
    "ANGEL_ONE_MPIN",
    "ANGEL_ONE_TOTP_SECRET",
)


class AngelOneAdapter:
    """Stub for Angel One SmartAPI real-time data.

    SmartAPI is free for Angel One demat holders and streams live
    ticks, but it needs your own account, an API key, MPIN and TOTP,
    and its session token expires daily. This stub deliberately does
    not perform that login: it only checks configuration from the
    environment and builds the quote-request payload shape, so the
    rest of the platform can be developed against it safely.

    Set (never commit) in your shell or a local ``.env``:
        ANGEL_ONE_API_KEY, ANGEL_ONE_CLIENT_CODE,
        ANGEL_ONE_MPIN, ANGEL_ONE_TOTP_SECRET
    """

    def __init__(self, env: Optional[Mapping[str, str]] = None) -> None:
        source = os.environ if env is None else env
        self._config = {name: source.get(name, "") for name in ANGEL_ENV_VARS}

    def missing(self) -> list[str]:
        return [name for name, value in self._config.items() if not value]

    def is_configured(self) -> bool:
        return not self.missing()

    @staticmethod
    def quote_payload(
        exchange: str, trading_symbol: str, symbol_token: str
    ) -> dict:
        """SmartAPI ``getMarketData`` payload shape (no secrets inside).

        ``symbol_token`` comes from Angel One's scrip master file;
        e.g. RELIANCE on NSE is token ``2885`` at time of writing --
        always resolve tokens from the current scrip master, never
        hard-code them.
        """
        exchange = exchange.strip().upper()
        if exchange not in _EXCHANGE_SUFFIX:
            raise ValueError(f"unsupported exchange {exchange!r}; use NSE or BSE")
        return {
            "mode": "FULL",
            "exchangeTokens": {exchange: [str(symbol_token)]},
            "tradingsymbol": trading_symbol.strip().upper(),
        }

    def fetch_quote(self, symbol: str, exchange: str = "NSE") -> Quote:
        missing = self.missing()
        if missing:
            raise MarketDataError(
                "Angel One SmartAPI is not configured; set "
                + ", ".join(missing)
                + " in the environment (your own demat account). "
                "Until then use YahooFinanceFetcher for delayed quotes."
            )
        raise NotImplementedError(
            "Angel One live login/feed is a stub: implement SmartAPI "
            "session login (MPIN + TOTP, daily expiry) and the market "
            "websocket with your own credentials, then map ticks to "
            "quant.market_data.Quote with delayed=False."
        )


def main(argv: Optional[Sequence[str]] = None) -> int:
    parser = argparse.ArgumentParser(
        description="Delayed NSE/BSE quotes via Yahoo Finance (no keys)."
    )
    parser.add_argument("symbols", nargs="+", help="e.g. RELIANCE TCS INFY")
    parser.add_argument("--exchange", default="NSE", choices=["NSE", "BSE"])
    parser.add_argument(
        "--history",
        metavar="RANGE",
        help="print daily closes for RANGE instead, e.g. 1mo, 6mo, 1y",
    )
    args = parser.parse_args(argv)

    fetcher = YahooFinanceFetcher()
    try:
        for symbol in args.symbols:
            if args.history:
                closes = fetcher.fetch_closes(
                    symbol, args.exchange, range_=args.history
                )
                print(f"{normalize_symbol(symbol, args.exchange)} closes: {closes}")
            else:
                q = fetcher.fetch_quote(symbol, args.exchange)
                change = (
                    f"{q.change:+.2f} ({q.change_pct:+.2f}%)"
                    if q.change is not None
                    else "n/a"
                )
                print(
                    f"{q.symbol}  {q.price:.2f} {q.currency}  {change}  "
                    f"(delayed, source={q.source})"
                )
    except (MarketDataError, ValueError) as exc:
        print(f"error: {exc}")
        return 1
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
