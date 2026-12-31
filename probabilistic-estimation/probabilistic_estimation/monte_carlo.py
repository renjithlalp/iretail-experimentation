"""Monte Carlo simulation of one flight's seat inventory.

Demand per fare class is Poisson. Requests arrive in random order and are accepted
while seats remain and the class is under its booking limit. The simulation reports
the distribution of revenue, load factor, sell-out probability and empty seats
(spoilage). `two_class_protection_level` applies the EMSR-b rule to set how many
seats to protect for the high fare.
"""

from __future__ import annotations

import math
import random
from dataclasses import dataclass
from typing import Mapping, Sequence

from .stats import mean, percentile


@dataclass(frozen=True)
class FareClass:
    name: str
    fare: float
    mean_demand: float  # expected requests for this class over the booking horizon
    booking_limit: int | None = None  # max seats sold to this class; None = no limit


@dataclass(frozen=True)
class SimulationSummary:
    runs: int
    revenue_p10: float
    revenue_p50: float
    revenue_p90: float
    mean_revenue: float
    mean_load_factor: float
    sellout_probability: float
    mean_empty_seats: float
    empty_seat_risk: float  # P(at least one empty seat at departure)
    mean_sold_by_class: Mapping[str, float]


def poisson_sample(lam: float, rng: random.Random) -> int:
    """Poisson draw. Knuth's method for small lambda; normal approximation for large."""
    if lam < 0:
        raise ValueError("lambda must be non-negative")
    if lam == 0:
        return 0
    if lam > 30:
        return max(0, round(rng.gauss(lam, math.sqrt(lam))))
    limit = math.exp(-lam)
    k = 0
    p = 1.0
    while True:
        p *= rng.random()
        if p <= limit:
            return k
        k += 1


def simulate_flight(
    capacity: int,
    classes: Sequence[FareClass],
    runs: int = 2_000,
    seed: int | None = None,
) -> SimulationSummary:
    if capacity <= 0:
        raise ValueError("capacity must be positive")
    if not classes:
        raise ValueError("at least one fare class is required")
    if runs <= 0:
        raise ValueError("runs must be positive")

    rng = random.Random(seed)
    revenues: list[float] = []
    load_factors: list[float] = []
    sellouts = 0
    empty_total = 0
    empty_runs = 0
    sold_totals = {c.name: 0 for c in classes}

    for _ in range(runs):
        requests: list[FareClass] = []
        for c in classes:
            requests.extend([c] * poisson_sample(c.mean_demand, rng))
        rng.shuffle(requests)

        remaining = capacity
        sold = {c.name: 0 for c in classes}
        revenue = 0.0
        for req in requests:
            if remaining == 0:
                break
            if req.booking_limit is not None and sold[req.name] >= req.booking_limit:
                continue
            sold[req.name] += 1
            remaining -= 1
            revenue += req.fare

        sold_count = capacity - remaining
        revenues.append(revenue)
        load_factors.append(sold_count / capacity)
        if remaining == 0:
            sellouts += 1
        if remaining > 0:
            empty_runs += 1
            empty_total += remaining
        for name, n in sold.items():
            sold_totals[name] += n

    return SimulationSummary(
        runs=runs,
        revenue_p10=percentile(revenues, 10),
        revenue_p50=percentile(revenues, 50),
        revenue_p90=percentile(revenues, 90),
        mean_revenue=mean(revenues),
        mean_load_factor=mean(load_factors),
        sellout_probability=sellouts / runs,
        mean_empty_seats=empty_total / runs,
        empty_seat_risk=empty_runs / runs,
        mean_sold_by_class={name: total / runs for name, total in sold_totals.items()},
    )


def _poisson_cdf(k: int, lam: float) -> float:
    if k < 0:
        return 0.0
    total = 0.0
    term = math.exp(-lam)  # P(X = 0)
    for i in range(k + 1):
        if i > 0:
            term *= lam / i
        total += term
    return min(total, 1.0)


def two_class_protection_level(
    high_fare: float,
    low_fare: float,
    high_mean_demand: float,
) -> int:
    """EMSR-b protection level: seats to hold back for high-fare requests.

    Protect y seats where P(high-fare demand > y) = low_fare / high_fare, so a seat
    is held for a high-fare request whenever that request is worth more in
    expectation than selling the seat cheaply.
    """
    if high_fare <= 0 or low_fare <= 0:
        raise ValueError("fares must be positive")
    if low_fare >= high_fare:
        raise ValueError("low_fare must be below high_fare")
    if high_mean_demand < 0:
        raise ValueError("high_mean_demand must be non-negative")
    ratio = low_fare / high_fare
    y = 0
    # Smallest y with P(D > y) <= ratio, i.e. P(D <= y) >= 1 - ratio.
    while _poisson_cdf(y, high_mean_demand) < 1.0 - ratio:
        y += 1
    return y
