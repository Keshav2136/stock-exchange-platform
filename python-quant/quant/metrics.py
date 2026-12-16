"""Performance metrics for an equity curve (standard library only)."""

from __future__ import annotations

import math
from dataclasses import dataclass

TRADING_DAYS = 252


def daily_returns(values: list[float]) -> list[float]:
    """Simple period-over-period returns of a value series."""
    if len(values) < 2:
        return []
    if any(v <= 0 for v in values):
        raise ValueError("all values must be positive")
    return [values[i] / values[i - 1] - 1.0 for i in range(1, len(values))]


def total_return(values: list[float]) -> float:
    """Fractional change from first to last value (0.10 = +10%)."""
    if len(values) < 2:
        return 0.0
    if values[0] <= 0:
        raise ValueError("first value must be positive")
    return values[-1] / values[0] - 1.0


def annualized_return(values: list[float], periods_per_year: int = TRADING_DAYS) -> float:
    """Compound annual growth rate implied by the equity curve."""
    if len(values) < 2:
        return 0.0
    if values[0] <= 0 or values[-1] <= 0:
        raise ValueError("values must be positive")
    years = (len(values) - 1) / periods_per_year
    return (values[-1] / values[0]) ** (1.0 / years) - 1.0


def annualized_volatility(
    values: list[float], periods_per_year: int = TRADING_DAYS
) -> float:
    """Annualised standard deviation of period returns."""
    returns = daily_returns(values)
    if len(returns) < 2:
        return 0.0
    mean = sum(returns) / len(returns)
    variance = sum((r - mean) ** 2 for r in returns) / (len(returns) - 1)
    return math.sqrt(variance) * math.sqrt(periods_per_year)


def sharpe_ratio(
    values: list[float],
    risk_free_rate: float = 0.0,
    periods_per_year: int = TRADING_DAYS,
) -> float:
    """Annualised Sharpe ratio of an equity curve.

    ``risk_free_rate`` is annualised. Returns 0.0 when returns have
    zero volatility (e.g. an all-cash portfolio), where the ratio is
    undefined.
    """
    returns = daily_returns(values)
    if len(returns) < 2:
        return 0.0
    excess = [r - risk_free_rate / periods_per_year for r in returns]
    mean = sum(excess) / len(excess)
    variance = sum((r - mean) ** 2 for r in excess) / (len(excess) - 1)
    std = math.sqrt(variance)
    if std == 0:
        return 0.0
    return (mean / std) * math.sqrt(periods_per_year)


def max_drawdown(values: list[float]) -> float:
    """Largest peak-to-trough decline, as a positive fraction.

    E.g. an equity curve going 100 -> 120 -> 90 has a max drawdown
    of 0.25 (25% below the 120 peak).
    """
    peak = -math.inf
    worst = 0.0
    for value in values:
        peak = max(peak, value)
        if peak > 0:
            worst = max(worst, 1.0 - value / peak)
    return worst


@dataclass(frozen=True)
class Metrics:
    total_return: float
    annualized_return: float
    annualized_volatility: float
    sharpe_ratio: float
    max_drawdown: float

    def format(self) -> str:
        return (
            f"  Total return:        {self.total_return:+.2%}\n"
            f"  Annualised return:   {self.annualized_return:+.2%}\n"
            f"  Annualised vol:      {self.annualized_volatility:.2%}\n"
            f"  Sharpe ratio:        {self.sharpe_ratio:.2f}\n"
            f"  Max drawdown:        {self.max_drawdown:.2%}"
        )


def compute_metrics(
    values: list[float], risk_free_rate: float = 0.0
) -> Metrics:
    return Metrics(
        total_return=total_return(values),
        annualized_return=annualized_return(values),
        annualized_volatility=annualized_volatility(values),
        sharpe_ratio=sharpe_ratio(values, risk_free_rate=risk_free_rate),
        max_drawdown=max_drawdown(values),
    )
