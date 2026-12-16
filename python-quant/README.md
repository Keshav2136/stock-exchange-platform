# Python Quant Simulator

A small, dependency-free (Python standard library only) simulator for
learning how quantitative backtesting works: synthetic price paths,
two textbook strategies, a cash/portfolio backtester, and standard
performance metrics.

> **Honest scope:** this is a simulation on synthetic data. It is not
> connected to any exchange, broker, or real market data, it cannot
> place trades, and nothing it outputs is investment advice or a
> prediction. A strategy "winning" here only means it won on one
> randomly generated price path with the assumptions below.

## What's inside

| File | Contents |
| --- | --- |
| `quant/prices.py` | Geometric Brownian Motion price simulation (`simulate_gbm`) |
| `quant/strategies.py` | Moving-average crossover and mean-reversion (z-score) strategies |
| `quant/backtest.py` | Long-only, all-in/all-out backtester with cash, fractional shares, and transaction costs; buy-and-hold benchmark |
| `quant/metrics.py` | Total/annualised return, annualised volatility, Sharpe ratio, max drawdown |
| `quant/cli.py` + `demo.py` | Command-line demo with sparklines |
| `tests/test_quant.py` | `unittest` suite (22 tests) |

No third-party packages are required — no NumPy, no pandas. Requires
Python 3.10+ (developed and tested on 3.12).

## Quick start

```bash
cd python-quant
python3 demo.py                    # both strategies vs buy-and-hold, seed 42
python3 demo.py --seed 7 --steps 252 --strategy ma
python3 demo.py --mu 0.0 --sigma 0.35 --cost-bps 25   # choppier, pricier market
python3 demo.py --help             # all options
```

Example output (seed 42, defaults; your numbers will match exactly
because the seed fixes the random path):

```
Python quant simulator -- synthetic GBM data, not a real market
seed=42 steps=504 mu=8.00% sigma=20.00% start=100.00 end=... 
...
Moving-average crossover (10/30)
  Final value:         ...
  Sharpe ratio:        ...
  Max drawdown:        ...
```

Try several seeds before drawing any conclusion — on GBM data with
positive drift, buy-and-hold is hard to beat, and both strategies
will sometimes win and sometimes lose purely by luck.

## How it works

**Price simulation (GBM).** Each step applies the exact Geometric
Brownian Motion update
`S(t+dt) = S(t) · exp((μ − σ²/2)·dt + σ·√dt·Z)`, `Z ~ N(0, 1)`,
with `dt = 1/252` (one trading day). Prices are always positive.

**Strategies** return a target position per step: `1` = fully
invested, `0` = cash. Long-only, no shorting or leverage.

- *Moving-average crossover:* long while the short simple moving
  average (default 10) is above the long one (default 30).
- *Mean reversion:* long when the price is more than `threshold`
  (default 1) rolling standard deviations below its rolling mean
  (default window 20); exit when it is that far above; hold in
  between.

**Backtester.** A position decided at step *i* executes at step
*i+1*'s price (one-step lag, so a strategy never trades on the same
bar that produced its signal). Fractional shares are allowed.
Transaction costs are charged in basis points on traded notional,
both sides (default 10 bps = 0.10%).

**Metrics.** Computed from the daily equity curve: total return,
annualised return (CAGR, 252 trading days/year), annualised
volatility, annualised Sharpe ratio (risk-free rate 0 by default),
and maximum peak-to-trough drawdown.

## Assumptions and limitations

These are deliberate simplifications, stated so results aren't
over-read:

- Synthetic GBM data only — no real prices, dividends, splits,
  earnings, or regime changes. GBM assumes constant drift/volatility
  and normally distributed log-returns; real markets violate all of
  these (fat tails, volatility clustering, jumps).
- One asset, all-in/all-out, fractional shares, no shorting,
  leverage, or position sizing.
- Costs are a flat bps charge only — no bid/ask spread, slippage,
  market impact, taxes, or fees. Cash earns no interest.
- Execution at the next step's simulated price; no intraday path.
- In-sample, single-path results. No walk-forward validation, so
  parameter choices (windows, thresholds) can easily overfit a
  given seed. Changing the seed is the cheapest sanity check.

## Using it as a library

```python
from quant import simulate_gbm, moving_average_crossover, run_backtest

prices = simulate_gbm(steps=504, mu=0.08, sigma=0.20, seed=42)
positions = moving_average_crossover(prices, short_window=10, long_window=30)
result = run_backtest(prices, positions, initial_cash=10_000,
                      transaction_cost_bps=10)
print(result.final_value, len(result.trades))
print(result.metrics.format())
```

## Tests

```bash
cd python-quant
python3 -m unittest discover -s tests -v
```

The suite covers GBM reproducibility/positivity/the zero-volatility
closed form, strategy behaviour on crafted up/down/dip series,
backtest accounting (round-trip profit, execution lag, cost drag,
all-cash capital preservation), and metrics against hand-computed
values.
