"""Synthetic price-series simulation (standard library only)."""

from __future__ import annotations

import math
import random


def simulate_gbm(
    initial_price: float = 100.0,
    steps: int = 252,
    mu: float = 0.08,
    sigma: float = 0.20,
    dt: float = 1.0 / 252.0,
    seed: int | None = 42,
) -> list[float]:
    """Simulate a price path with Geometric Brownian Motion.

    The discrete update is the exact GBM solution over one step:

        S(t+dt) = S(t) * exp((mu - sigma^2 / 2) * dt
                              + sigma * sqrt(dt) * Z),  Z ~ N(0, 1)

    Args:
        initial_price: Price at step 0. Must be positive.
        steps: Number of steps after the initial price. The returned
            list therefore has ``steps + 1`` entries.
        mu: Annualised drift (e.g. 0.08 = 8% per year).
        sigma: Annualised volatility (e.g. 0.20 = 20% per year).
            Must be non-negative; 0 gives a deterministic path.
        dt: Step length in years (default: one trading day).
        seed: Seed for reproducibility; ``None`` for nondeterministic.

    Returns:
        List of prices, starting with ``initial_price``. All prices
        are strictly positive by construction.
    """
    if initial_price <= 0:
        raise ValueError("initial_price must be positive")
    if steps < 0:
        raise ValueError("steps must be non-negative")
    if sigma < 0:
        raise ValueError("sigma must be non-negative")
    if dt <= 0:
        raise ValueError("dt must be positive")

    rng = random.Random(seed)
    drift = (mu - 0.5 * sigma * sigma) * dt
    diffusion = sigma * math.sqrt(dt)

    prices = [float(initial_price)]
    for _ in range(steps):
        shock = rng.gauss(0.0, 1.0)
        prices.append(prices[-1] * math.exp(drift + diffusion * shock))
    return prices
