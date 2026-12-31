"""Bayesian price comparison with Beta-Binomial conversion models.

Each fare is an arm. Booking is a Bernoulli outcome per eligible search, so the
conversion rate gets a Beta posterior that is updated as bookings arrive. Expected
revenue per search is price * conversion. The probability that one fare beats
another on revenue is estimated by sampling both posteriors.

Example: P(5,500 earns more revenue per search than 6,000)?
"""

from __future__ import annotations

import random
from dataclasses import dataclass


@dataclass(frozen=True)
class BetaPosterior:
    alpha: float
    beta: float

    @property
    def mean(self) -> float:
        return self.alpha / (self.alpha + self.beta)

    @property
    def sd(self) -> float:
        n = self.alpha + self.beta
        return (self.alpha * self.beta / (n * n * (n + 1.0))) ** 0.5

    def sample(self, rng: random.Random) -> float:
        return rng.betavariate(self.alpha, self.beta)


@dataclass
class PriceArm:
    """One fare offered to eligible searches, with a Beta(prior_alpha, prior_beta) prior."""

    price: float
    searches: int = 0
    bookings: int = 0
    prior_alpha: float = 1.0
    prior_beta: float = 1.0

    def __post_init__(self) -> None:
        if self.price <= 0:
            raise ValueError("price must be positive")
        if self.prior_alpha <= 0 or self.prior_beta <= 0:
            raise ValueError("prior parameters must be positive")
        if self.bookings > self.searches or self.bookings < 0:
            raise ValueError("bookings must be between 0 and searches")

    def update(self, searches: int, bookings: int) -> None:
        """Add a batch of observations (searches shown this fare, and how many booked)."""
        if searches < 0 or bookings < 0 or bookings > searches:
            raise ValueError("require 0 <= bookings <= searches")
        self.searches += searches
        self.bookings += bookings

    def posterior(self) -> BetaPosterior:
        return BetaPosterior(
            alpha=self.prior_alpha + self.bookings,
            beta=self.prior_beta + (self.searches - self.bookings),
        )

    def expected_revenue_per_search(self) -> float:
        return self.price * self.posterior().mean


def prob_revenue_greater(
    arm_a: PriceArm,
    arm_b: PriceArm,
    draws: int = 20_000,
    seed: int | None = None,
) -> float:
    """Monte Carlo estimate of P(revenue per search under arm_a > under arm_b)."""
    if draws <= 0:
        raise ValueError("draws must be positive")
    rng = random.Random(seed)
    post_a = arm_a.posterior()
    post_b = arm_b.posterior()
    wins = 0
    for _ in range(draws):
        revenue_a = arm_a.price * post_a.sample(rng)
        revenue_b = arm_b.price * post_b.sample(rng)
        if revenue_a > revenue_b:
            wins += 1
    return wins / draws
