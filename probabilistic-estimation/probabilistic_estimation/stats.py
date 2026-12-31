"""Small statistics helpers shared by the estimation modules (standard library only)."""

from __future__ import annotations

import math
from typing import Sequence


def normal_cdf(z: float) -> float:
    """Cumulative distribution function of the standard normal."""
    return 0.5 * (1.0 + math.erf(z / math.sqrt(2.0)))


def mean(values: Sequence[float]) -> float:
    if not values:
        raise ValueError("mean() requires at least one value")
    return sum(values) / len(values)


def sample_variance(values: Sequence[float]) -> float:
    """Unbiased sample variance (n - 1 denominator)."""
    if len(values) < 2:
        raise ValueError("sample_variance() requires at least two values")
    m = mean(values)
    return sum((v - m) ** 2 for v in values) / (len(values) - 1)


def percentile(values: Sequence[float], q: float) -> float:
    """Linear-interpolated percentile; q is in [0, 100]."""
    if not values:
        raise ValueError("percentile() requires at least one value")
    if not 0.0 <= q <= 100.0:
        raise ValueError("q must be between 0 and 100")
    ordered = sorted(values)
    if len(ordered) == 1:
        return ordered[0]
    rank = (q / 100.0) * (len(ordered) - 1)
    lo = math.floor(rank)
    hi = math.ceil(rank)
    frac = rank - lo
    return ordered[lo] + (ordered[hi] - ordered[lo]) * frac
