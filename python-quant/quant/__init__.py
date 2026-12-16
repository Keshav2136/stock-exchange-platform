"""A small, dependency-free quant simulator.

Synthetic GBM price paths, two textbook strategies, and an honest
long-only backtester. Simulation only -- not investment advice and
not connected to any market or broker.
"""

from .backtest import BacktestResult, Trade, buy_and_hold, run_backtest
from .metrics import Metrics, compute_metrics, max_drawdown, sharpe_ratio
from .prices import simulate_gbm
from .strategies import mean_reversion, moving_average, moving_average_crossover

__all__ = [
    "BacktestResult",
    "Metrics",
    "Trade",
    "buy_and_hold",
    "compute_metrics",
    "max_drawdown",
    "mean_reversion",
    "moving_average",
    "moving_average_crossover",
    "run_backtest",
    "sharpe_ratio",
    "simulate_gbm",
]
