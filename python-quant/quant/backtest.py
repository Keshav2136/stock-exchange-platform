"""Long-only, all-in/all-out backtester with cash and costs."""

from __future__ import annotations

from dataclasses import dataclass, field

from .metrics import Metrics, compute_metrics


@dataclass(frozen=True)
class Trade:
    step: int
    side: str  # "BUY" or "SELL"
    price: float
    shares: float
    cost: float  # transaction cost paid, in cash terms


@dataclass
class BacktestResult:
    equity_curve: list[float]
    trades: list[Trade] = field(default_factory=list)
    final_cash: float = 0.0
    final_shares: float = 0.0
    metrics: Metrics | None = None

    @property
    def final_value(self) -> float:
        return self.equity_curve[-1] if self.equity_curve else 0.0


def run_backtest(
    prices: list[float],
    positions: list[int],
    initial_cash: float = 10_000.0,
    transaction_cost_bps: float = 0.0,
    risk_free_rate: float = 0.0,
) -> BacktestResult:
    """Backtest target positions (0 = cash, 1 = fully invested).

    Execution model (deliberately simple, and stated honestly):

    - A position decided at step ``i`` is executed at step ``i + 1``'s
      price (one-step lag, so the strategy never trades on the same
      bar that produced its signal).
    - Fractional shares are allowed; the portfolio is either fully
      invested or fully in cash.
    - ``transaction_cost_bps`` is charged on traded notional on both
      buys and sells (10 bps = 0.10%). No slippage, spread, taxes,
      dividends, or market impact are modelled.
    - Cash earns no interest.
    """
    if not prices:
        raise ValueError("prices must not be empty")
    if len(prices) != len(positions):
        raise ValueError("prices and positions must have equal length")
    if any(p <= 0 for p in prices):
        raise ValueError("all prices must be positive")
    if any(p not in (0, 1) for p in positions):
        raise ValueError("positions must be 0 (cash) or 1 (long)")
    if initial_cash <= 0:
        raise ValueError("initial_cash must be positive")
    if transaction_cost_bps < 0:
        raise ValueError("transaction_cost_bps must be non-negative")

    cost_rate = transaction_cost_bps / 10_000.0
    cash = float(initial_cash)
    shares = 0.0
    held = 0  # position actually held right now
    trades: list[Trade] = []
    equity_curve: list[float] = []

    for i, price in enumerate(prices):
        # Execute yesterday's signal at today's price.
        desired = positions[i - 1] if i > 0 else 0
        if desired == 1 and held == 0 and cash > 0:
            cost = cash * cost_rate
            shares = (cash - cost) / price
            trades.append(Trade(i, "BUY", price, shares, cost))
            cash = 0.0
            held = 1
        elif desired == 0 and held == 1:
            proceeds = shares * price
            cost = proceeds * cost_rate
            trades.append(Trade(i, "SELL", price, shares, cost))
            cash = proceeds - cost
            shares = 0.0
            held = 0
        equity_curve.append(cash + shares * price)

    return BacktestResult(
        equity_curve=equity_curve,
        trades=trades,
        final_cash=cash,
        final_shares=shares,
        metrics=compute_metrics(equity_curve, risk_free_rate=risk_free_rate),
    )


def buy_and_hold(
    prices: list[float],
    initial_cash: float = 10_000.0,
    transaction_cost_bps: float = 0.0,
) -> BacktestResult:
    """Benchmark: invest everything at the first price and hold.

    Uses the same execution model as :func:`run_backtest`, so the
    purchase happens at the second price (one-step lag) with the
    same transaction cost. That keeps the comparison like-for-like.
    """
    return run_backtest(
        prices,
        [1] * len(prices),
        initial_cash=initial_cash,
        transaction_cost_bps=transaction_cost_bps,
    )
