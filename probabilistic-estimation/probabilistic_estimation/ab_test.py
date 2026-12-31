"""Randomized control/treatment experiments on eligible shopping requests.

Assignment is deterministic (hash-based), so the same request always sees the same
fare. Analysis uses revenue per eligible search (0 when no booking) and a two-sample
z-test on the difference in means, which is the normal approximation to Welch's test
at these sample sizes.
"""

from __future__ import annotations

import hashlib
from dataclasses import dataclass
from typing import Sequence

from .stats import mean, normal_cdf, sample_variance


def assign_variant(unit_id: str, experiment: str, treatment_share: float = 0.5) -> str:
    """Deterministically assign a request to 'control' or 'treatment'."""
    if not 0.0 < treatment_share < 1.0:
        raise ValueError("treatment_share must be strictly between 0 and 1")
    digest = hashlib.sha256(f"{experiment}:{unit_id}".encode("utf-8")).digest()
    u = int.from_bytes(digest[:8], "big") / 2**64
    return "treatment" if u < treatment_share else "control"


@dataclass(frozen=True)
class ABResult:
    control_mean: float
    treatment_mean: float
    difference: float
    relative_lift: float
    standard_error: float
    z: float
    p_value: float
    ci_low: float
    ci_high: float
    significant: bool


def analyze_revenue(
    control: Sequence[float],
    treatment: Sequence[float],
    alpha: float = 0.05,
) -> ABResult:
    """Compare revenue per search between control and treatment.

    `control` and `treatment` each hold one value per eligible search.
    """
    if not 0.0 < alpha < 1.0:
        raise ValueError("alpha must be between 0 and 1")
    if len(control) < 2 or len(treatment) < 2:
        raise ValueError("each group needs at least two observations")

    c_mean = mean(control)
    t_mean = mean(treatment)
    se = (
        sample_variance(control) / len(control)
        + sample_variance(treatment) / len(treatment)
    ) ** 0.5
    diff = t_mean - c_mean
    if se == 0.0:
        z = 0.0 if diff == 0.0 else float("inf") * (1 if diff > 0 else -1)
        p_value = 1.0 if diff == 0.0 else 0.0
    else:
        z = diff / se
        p_value = 2.0 * (1.0 - normal_cdf(abs(z)))

    # Two-sided critical value via bisection on the normal CDF (stdlib only).
    target = 1.0 - alpha / 2.0
    lo, hi = 0.0, 10.0
    for _ in range(100):
        mid = (lo + hi) / 2.0
        if normal_cdf(mid) < target:
            lo = mid
        else:
            hi = mid
    crit = (lo + hi) / 2.0

    return ABResult(
        control_mean=c_mean,
        treatment_mean=t_mean,
        difference=diff,
        relative_lift=(diff / c_mean) if c_mean != 0 else float("nan"),
        standard_error=se,
        z=z,
        p_value=p_value,
        ci_low=diff - crit * se,
        ci_high=diff + crit * se,
        significant=p_value < alpha,
    )


def guardrail_breached(control_rate: float, treatment_rate: float, max_relative_drop: float) -> bool:
    """True if the treatment rate falls more than `max_relative_drop` below control.

    Use for guardrails such as booking completion or cancellation rate.
    """
    if control_rate <= 0:
        raise ValueError("control_rate must be positive")
    if max_relative_drop < 0:
        raise ValueError("max_relative_drop must be non-negative")
    return (control_rate - treatment_rate) / control_rate > max_relative_drop
