"""Probabilistic price elasticity of booking demand.

Model: P(book | fare p) = sigmoid(a + b * ln p), fitted by maximum likelihood
(Newton-Raphson). Price elasticity of booking probability is

    E(p) = d ln P / d ln p = b * (1 - P(p))

A bootstrap over searches gives an uncertainty interval for E(p), so the answer to
"how likely is demand to change?" comes with a range, not a single number.
"""

from __future__ import annotations

import math
import random
from dataclasses import dataclass
from typing import Sequence


def _sigmoid(x: float) -> float:
    if x >= 0:
        return 1.0 / (1.0 + math.exp(-x))
    e = math.exp(x)
    return e / (1.0 + e)


@dataclass(frozen=True)
class LogisticDemandModel:
    intercept: float  # logit at the centre price
    slope: float  # d(logit)/d(ln price); negative means demand falls as fare rises
    centre: float = 0.0  # mean of ln(price) in the fitting data (for numerical stability)

    def booking_probability(self, price: float) -> float:
        if price <= 0:
            raise ValueError("price must be positive")
        return _sigmoid(self.intercept + self.slope * (math.log(price) - self.centre))

    def elasticity(self, price: float) -> float:
        p = self.booking_probability(price)
        return self.slope * (1.0 - p)


def fit_logistic_demand(
    prices: Sequence[float],
    booked: Sequence[int],
    max_iter: int = 100,
    tol: float = 1e-10,
) -> LogisticDemandModel:
    """Fit intercept and slope on log-price by Newton-Raphson maximum likelihood."""
    if len(prices) != len(booked):
        raise ValueError("prices and booked must have the same length")
    if len(prices) < 3:
        raise ValueError("need at least three observations")
    if any(p <= 0 for p in prices):
        raise ValueError("prices must be positive")
    if any(y not in (0, 1) for y in booked):
        raise ValueError("booked must contain only 0 or 1")
    if len(set(round(p, 6) for p in prices)) < 2:
        raise ValueError("prices must vary to estimate elasticity")

    # Centre log-price so the intercept and slope are not strongly correlated; without
    # this, Newton steps from zero overshoot and the information matrix degenerates.
    centre = sum(math.log(p) for p in prices) / len(prices)
    xs = [(1.0, math.log(p) - centre) for p in prices]
    a = 0.0
    b = 0.0
    for _ in range(max_iter):
        g0 = g1 = 0.0
        h00 = h01 = h11 = 0.0
        for (x0, x1), y in zip(xs, booked):
            p = _sigmoid(a * x0 + b * x1)
            w = p * (1.0 - p)
            g0 += (y - p) * x0
            g1 += (y - p) * x1
            h00 += w * x0 * x0
            h01 += w * x0 * x1
            h11 += w * x1 * x1
        det = h00 * h11 - h01 * h01
        if abs(det) < 1e-12:
            raise ValueError("singular information matrix; check price variation")
        # Newton step: theta += H^{-1} g, where H is the (positive definite) information matrix.
        d0 = (h11 * g0 - h01 * g1) / det
        d1 = (-h01 * g0 + h00 * g1) / det
        a += d0
        b += d1
        if abs(d0) + abs(d1) < tol:
            break
    return LogisticDemandModel(intercept=a, slope=b, centre=centre)


@dataclass(frozen=True)
class ArcElasticity:
    elasticity: float
    ci_low: float
    ci_high: float
    z_score: float  # z of the conversion difference between arms (test vs control)


def experiment_arc_elasticity(
    control_bookings: int,
    control_shoppers: int,
    test_bookings: int,
    test_shoppers: int,
    price_ratio: float,
    ci: float = 0.90,
) -> ArcElasticity:
    """Arc elasticity of booking probability from a randomized two-price experiment.

    Control is priced at P and test at P * price_ratio (e.g. 0.95 for a 5% discount).
    Elasticity = ln(q_test / q_control) / ln(price_ratio), where q is the booking rate.
    The delta method gives the standard error of ln(q_test / q_control).
    """
    if not 0.0 < price_ratio < 1.0 or price_ratio == 1.0:
        raise ValueError("price_ratio must be below 1 and not 0 (test is the discounted arm)")
    if min(control_shoppers, test_shoppers) < 1:
        raise ValueError("both arms need shoppers")
    if not (0 <= control_bookings <= control_shoppers and 0 <= test_bookings <= test_shoppers):
        raise ValueError("bookings must be between 0 and shoppers in each arm")
    if control_bookings == 0 or test_bookings == 0:
        raise ValueError("elasticity needs at least one booking in each arm")
    if not 0.0 < ci < 1.0:
        raise ValueError("ci must be between 0 and 1")

    q_c = control_bookings / control_shoppers
    q_t = test_bookings / test_shoppers
    log_ratio = math.log(q_t / q_c)
    se = math.sqrt(
        (1 - q_t) / (test_shoppers * q_t) + (1 - q_c) / (control_shoppers * q_c)
    )
    d_ln_price = math.log(price_ratio)  # negative: the test arm is the cheaper one
    z_crit = _normal_quantile(1 - (1 - ci) / 2)
    bound_a = (log_ratio - z_crit * se) / d_ln_price
    bound_b = (log_ratio + z_crit * se) / d_ln_price
    return ArcElasticity(
        elasticity=log_ratio / d_ln_price,
        ci_low=min(bound_a, bound_b),  # dividing by a negative number flips the order
        ci_high=max(bound_a, bound_b),
        z_score=log_ratio / se if se > 0 else float("inf"),
    )


def _normal_quantile(p: float) -> float:
    """Inverse standard normal CDF by bisection (stdlib only)."""
    lo, hi = -10.0, 10.0
    for _ in range(200):
        mid = (lo + hi) / 2
        if 0.5 * (1 + math.erf(mid / math.sqrt(2))) < p:
            lo = mid
        else:
            hi = mid
    return (lo + hi) / 2


@dataclass(frozen=True)
class ElasticityEstimate:
    point: float
    ci_low: float
    ci_high: float
    prob_elastic: float  # P(|E| > 1) across bootstrap samples


def bootstrap_elasticity(
    prices: Sequence[float],
    booked: Sequence[int],
    at_price: float,
    n_boot: int = 500,
    seed: int | None = None,
    ci: float = 0.90,
) -> ElasticityEstimate:
    """Point estimate and bootstrap interval for elasticity at `at_price`."""
    if not 0.0 < ci < 1.0:
        raise ValueError("ci must be between 0 and 1")
    if n_boot < 1:
        raise ValueError("n_boot must be at least 1")
    model = fit_logistic_demand(prices, booked)
    point = model.elasticity(at_price)

    rng = random.Random(seed)
    n = len(prices)
    draws: list[float] = []
    attempts = 0
    while len(draws) < n_boot and attempts < n_boot * 5:
        attempts += 1
        idx = [rng.randrange(n) for _ in range(n)]
        try:
            m = fit_logistic_demand([prices[i] for i in idx], [booked[i] for i in idx])
        except ValueError:
            continue  # degenerate resample (no price variation or singular)
        draws.append(m.elasticity(at_price))
    if not draws:
        raise ValueError("bootstrap produced no valid samples")

    draws.sort()
    tail = (1.0 - ci) / 2.0
    lo = draws[int(tail * (len(draws) - 1))]
    hi = draws[int((1.0 - tail) * (len(draws) - 1))]
    prob_elastic = sum(1 for e in draws if abs(e) > 1.0) / len(draws)
    return ElasticityEstimate(point=point, ci_low=lo, ci_high=hi, prob_elastic=prob_elastic)
