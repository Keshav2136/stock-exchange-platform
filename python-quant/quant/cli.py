"""Command-line demo: simulate a GBM path and backtest strategies."""

from __future__ import annotations

import argparse

from .backtest import buy_and_hold, run_backtest
from .prices import simulate_gbm
from .strategies import mean_reversion, moving_average_crossover

_SPARK = "▁▂▃▄▅▆▇█"


def sparkline(values: list[float], width: int = 60) -> str:
    """Down-sample a series to a one-line ASCII/Unicode sparkline."""
    if not values:
        return ""
    if len(values) > width:
        step = len(values) / width
        values = [values[int(i * step)] for i in range(width)]
    lo, hi = min(values), max(values)
    if hi == lo:
        return _SPARK[0] * len(values)
    return "".join(
        _SPARK[min(len(_SPARK) - 1, int((v - lo) / (hi - lo) * len(_SPARK)))]
        for v in values
    )


def build_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(
        prog="python-quant",
        description=(
            "Simulate a Geometric Brownian Motion price path and "
            "backtest textbook strategies on it. Synthetic data only; "
            "not investment advice."
        ),
    )
    parser.add_argument("--seed", type=int, default=42, help="RNG seed (default 42)")
    parser.add_argument("--steps", type=int, default=504,
                        help="trading days to simulate (default 504 = ~2 years)")
    parser.add_argument("--initial-price", type=float, default=100.0)
    parser.add_argument("--mu", type=float, default=0.08,
                        help="annualised drift, e.g. 0.08 = 8%% (default 0.08)")
    parser.add_argument("--sigma", type=float, default=0.20,
                        help="annualised volatility (default 0.20)")
    parser.add_argument("--cash", type=float, default=10_000.0,
                        help="starting cash (default 10000)")
    parser.add_argument("--cost-bps", type=float, default=10.0,
                        help="transaction cost in basis points (default 10)")
    parser.add_argument("--strategy", choices=["ma", "mean-reversion", "both"],
                        default="both")
    parser.add_argument("--short-window", type=int, default=10)
    parser.add_argument("--long-window", type=int, default=30)
    parser.add_argument("--mr-window", type=int, default=20)
    parser.add_argument("--mr-threshold", type=float, default=1.0)
    return parser


def main(argv: list[str] | None = None) -> int:
    args = build_parser().parse_args(argv)

    prices = simulate_gbm(
        initial_price=args.initial_price,
        steps=args.steps,
        mu=args.mu,
        sigma=args.sigma,
        seed=args.seed,
    )

    print("Python quant simulator -- synthetic GBM data, not a real market")
    print(
        f"seed={args.seed} steps={args.steps} "
        f"mu={args.mu:.2%} sigma={args.sigma:.2%} "
        f"start={prices[0]:.2f} end={prices[-1]:.2f} "
        f"min={min(prices):.2f} max={max(prices):.2f}"
    )
    print(f"price  {sparkline(prices)}")

    runs: list[tuple[str, list[int]]] = []
    if args.strategy in ("ma", "both"):
        runs.append((
            f"Moving-average crossover ({args.short_window}/{args.long_window})",
            moving_average_crossover(prices, args.short_window, args.long_window),
        ))
    if args.strategy in ("mean-reversion", "both"):
        runs.append((
            f"Mean reversion (window={args.mr_window}, "
            f"threshold={args.mr_threshold:g} sigma)",
            mean_reversion(prices, args.mr_window, args.mr_threshold),
        ))

    for name, positions in runs:
        result = run_backtest(
            prices, positions,
            initial_cash=args.cash,
            transaction_cost_bps=args.cost_bps,
        )
        print(f"\n{name}")
        print(f"  Start cash:          {args.cash:,.2f}")
        print(f"  Final value:         {result.final_value:,.2f} "
              f"(cash {result.final_cash:,.2f}, shares {result.final_shares:.4f})")
        print(f"  Trades:              {len(result.trades)}")
        print(result.metrics.format())
        print(f"  equity {sparkline(result.equity_curve)}")

    benchmark = buy_and_hold(
        prices, initial_cash=args.cash, transaction_cost_bps=args.cost_bps
    )
    print("\nBuy and hold (benchmark, same costs/execution lag)")
    print(f"  Final value:         {benchmark.final_value:,.2f}")
    print(benchmark.metrics.format())
    print(f"  equity {sparkline(benchmark.equity_curve)}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
