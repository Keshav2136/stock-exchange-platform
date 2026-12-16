"""Unit tests. Run from the python-quant/ directory:

    python3 -m unittest discover -s tests -v
"""

import math
import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))

from quant import (  # noqa: E402
    buy_and_hold,
    compute_metrics,
    max_drawdown,
    mean_reversion,
    moving_average,
    moving_average_crossover,
    run_backtest,
    sharpe_ratio,
    simulate_gbm,
)
from quant.metrics import total_return  # noqa: E402


class TestGBM(unittest.TestCase):
    def test_length_and_start(self):
        prices = simulate_gbm(initial_price=50.0, steps=100, seed=1)
        self.assertEqual(len(prices), 101)
        self.assertEqual(prices[0], 50.0)

    def test_prices_stay_positive(self):
        prices = simulate_gbm(steps=2000, mu=-0.5, sigma=1.5, seed=3)
        self.assertTrue(all(p > 0 for p in prices))

    def test_seed_is_reproducible(self):
        self.assertEqual(simulate_gbm(seed=42), simulate_gbm(seed=42))
        self.assertNotEqual(simulate_gbm(seed=42), simulate_gbm(seed=43))

    def test_zero_volatility_is_deterministic_growth(self):
        # sigma=0: S(t) = S0 * exp(mu * t); 252 steps at dt=1/252 = 1 year.
        prices = simulate_gbm(initial_price=100.0, steps=252,
                              mu=0.10, sigma=0.0, seed=99)
        self.assertAlmostEqual(prices[-1], 100.0 * math.exp(0.10), places=6)

    def test_validation(self):
        with self.assertRaises(ValueError):
            simulate_gbm(initial_price=0)
        with self.assertRaises(ValueError):
            simulate_gbm(sigma=-0.1)
        with self.assertRaises(ValueError):
            simulate_gbm(steps=-1)


class TestStrategies(unittest.TestCase):
    def test_moving_average(self):
        self.assertEqual(moving_average([1, 2, 3, 4], 2),
                         [None, 1.5, 2.5, 3.5])

    def test_crossover_long_in_uptrend_cash_in_downtrend(self):
        up = [float(i) for i in range(1, 61)]
        positions = moving_average_crossover(up, short_window=5, long_window=20)
        self.assertEqual(positions[-1], 1)
        self.assertEqual(positions[0], 0)  # warm-up: not enough data

        down = [float(i) for i in range(60, 0, -1)]
        positions = moving_average_crossover(down, short_window=5, long_window=20)
        self.assertEqual(positions[-1], 0)

    def test_crossover_validation(self):
        with self.assertRaises(ValueError):
            moving_average_crossover([1, 2, 3], short_window=30, long_window=10)

    def test_mean_reversion_buys_the_dip(self):
        # Flat around 100, then a sharp drop -> z-score very negative.
        prices = [100.0] * 19 + [100.0, 80.0]
        positions = mean_reversion(prices, window=20, threshold=1.0)
        self.assertEqual(positions[-1], 1)

    def test_mean_reversion_exits_on_spike(self):
        prices = [100.0] * 19 + [80.0] + [100.0] * 5 + [130.0]
        positions = mean_reversion(prices, window=20, threshold=1.0)
        self.assertEqual(positions[19], 1)   # bought the dip
        self.assertEqual(positions[-1], 0)   # sold into the spike

    def test_positions_are_binary_and_same_length(self):
        prices = simulate_gbm(steps=300, seed=5)
        for positions in (moving_average_crossover(prices),
                          mean_reversion(prices)):
            self.assertEqual(len(positions), len(prices))
            self.assertTrue(set(positions) <= {0, 1})


class TestBacktest(unittest.TestCase):
    def test_all_cash_never_trades_and_preserves_capital(self):
        result = run_backtest([100, 90, 120], [0, 0, 0], initial_cash=5000)
        self.assertEqual(result.trades, [])
        self.assertEqual(result.final_value, 5000)
        self.assertEqual(result.final_cash, 5000)

    def test_profitable_round_trip(self):
        # Signal long at step 0 -> executes step 1 @100; signal cash at
        # step 2 -> executes step 3 @120. 10000 -> 100 shares -> 12000.
        result = run_backtest([100, 100, 110, 120], [1, 1, 0, 0],
                              initial_cash=10_000)
        self.assertEqual([t.side for t in result.trades], ["BUY", "SELL"])
        self.assertAlmostEqual(result.final_value, 12_000.0)
        self.assertAlmostEqual(result.metrics.total_return, 0.20)

    def test_execution_lag_no_same_bar_trade(self):
        # Signal only turns long on the final bar: nothing executes.
        result = run_backtest([100, 100, 200], [0, 0, 1], initial_cash=1000)
        self.assertEqual(result.trades, [])
        self.assertEqual(result.final_value, 1000)

    def test_transaction_costs_reduce_value(self):
        prices, positions = [100, 100, 110, 120], [1, 1, 0, 0]
        free = run_backtest(prices, positions, initial_cash=10_000)
        costly = run_backtest(prices, positions, initial_cash=10_000,
                              transaction_cost_bps=100)  # 1% each side
        self.assertLess(costly.final_value, free.final_value)
        self.assertTrue(all(t.cost > 0 for t in costly.trades))

    def test_buy_and_hold_tracks_price(self):
        # Buys at step 1 (100), price doubles by the end, no costs.
        result = buy_and_hold([100, 100, 150, 200], initial_cash=10_000)
        self.assertAlmostEqual(result.final_value, 20_000.0)

    def test_validation(self):
        with self.assertRaises(ValueError):
            run_backtest([100, 101], [1])          # length mismatch
        with self.assertRaises(ValueError):
            run_backtest([100, 101], [1, 2])       # non-binary position
        with self.assertRaises(ValueError):
            run_backtest([100, -1], [0, 0])        # non-positive price


class TestMetrics(unittest.TestCase):
    def test_total_return(self):
        self.assertAlmostEqual(total_return([100, 110]), 0.10)
        self.assertEqual(total_return([100]), 0.0)

    def test_max_drawdown_known_value(self):
        self.assertAlmostEqual(max_drawdown([100, 120, 90, 110]), 0.25)
        self.assertEqual(max_drawdown([100, 101, 102]), 0.0)

    def test_sharpe_zero_for_flat_equity(self):
        self.assertEqual(sharpe_ratio([1000.0] * 50), 0.0)

    def test_sharpe_positive_for_steady_growth(self):
        values = [100.0 * (1.001 ** i) * (1 + 0.0005 * ((i % 3) - 1))
                  for i in range(252)]
        self.assertGreater(sharpe_ratio(values), 0)

    def test_compute_metrics_bundle(self):
        metrics = compute_metrics([100, 120, 90, 130])
        self.assertAlmostEqual(metrics.total_return, 0.30)
        self.assertAlmostEqual(metrics.max_drawdown, 0.25)
        self.assertIn("Sharpe", metrics.format())


if __name__ == "__main__":
    unittest.main()
