"""Trading strategies.

Each strategy maps a price series to a list of *target positions* of
the same length: ``1`` means "be fully invested (long)" and ``0``
means "hold cash". Positions are long-only; there is no shorting or
leverage. A position decided at index ``i`` uses only prices up to
and including ``i`` (no look-ahead in signal generation; the
backtester additionally executes with a one-step lag).
"""

from __future__ import annotations

import math


def _validate_prices(prices: list[float]) -> None:
    if not prices:
        raise ValueError("prices must not be empty")
    if any(p <= 0 for p in prices):
        raise ValueError("all prices must be positive")


def moving_average(prices: list[float], window: int) -> list[float | None]:
    """Simple moving average; ``None`` until ``window`` prices exist."""
    if window <= 0:
        raise ValueError("window must be positive")
    result: list[float | None] = []
    running = 0.0
    for i, price in enumerate(prices):
        running += price
        if i >= window:
            running -= prices[i - window]
        if i >= window - 1:
            result.append(running / window)
        else:
            result.append(None)
    return result


def moving_average_crossover(
    prices: list[float], short_window: int = 10, long_window: int = 30
) -> list[int]:
    """Long while the short MA is above the long MA, else in cash."""
    _validate_prices(prices)
    if short_window <= 0 or long_window <= 0:
        raise ValueError("windows must be positive")
    if short_window >= long_window:
        raise ValueError("short_window must be smaller than long_window")

    short_ma = moving_average(prices, short_window)
    long_ma = moving_average(prices, long_window)
    positions: list[int] = []
    for short, long in zip(short_ma, long_ma):
        if short is None or long is None:
            positions.append(0)
        else:
            positions.append(1 if short > long else 0)
    return positions


def mean_reversion(
    prices: list[float], window: int = 20, threshold: float = 1.0
) -> list[int]:
    """Buy when price is ``threshold`` std-devs below its rolling mean.

    The z-score is ``(price - rolling_mean) / rolling_std`` over the
    trailing ``window`` prices. Enter long when ``z < -threshold``,
    exit to cash when ``z > +threshold``, and hold the previous
    position in between (hysteresis avoids whipsawing around zero).
    """
    _validate_prices(prices)
    if window < 2:
        raise ValueError("window must be at least 2")
    if threshold <= 0:
        raise ValueError("threshold must be positive")

    positions: list[int] = []
    position = 0
    for i, price in enumerate(prices):
        if i >= window - 1:
            sample = prices[i - window + 1 : i + 1]
            mean = sum(sample) / window
            variance = sum((p - mean) ** 2 for p in sample) / window
            std = math.sqrt(variance)
            if std > 0:
                z = (price - mean) / std
                if z < -threshold:
                    position = 1
                elif z > threshold:
                    position = 0
        positions.append(position)
    return positions
