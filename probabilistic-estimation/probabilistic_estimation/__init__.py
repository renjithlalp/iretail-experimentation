"""Probabilistic estimation for airline pricing: five techniques, standard library only."""

from .ab_test import ABResult, analyze_revenue, assign_variant, guardrail_breached
from .bayesian import BetaPosterior, PriceArm, prob_revenue_greater
from .elasticity import (
    ArcElasticity,
    ElasticityEstimate,
    experiment_arc_elasticity,
    LogisticDemandModel,
    bootstrap_elasticity,
    fit_logistic_demand,
)
from .monte_carlo import (
    FareClass,
    SimulationSummary,
    simulate_flight,
    two_class_protection_level,
)

__all__ = [
    "ABResult",
    "analyze_revenue",
    "assign_variant",
    "guardrail_breached",
    "BetaPosterior",
    "PriceArm",
    "prob_revenue_greater",
    "ElasticityEstimate",
    "LogisticDemandModel",
    "bootstrap_elasticity",
    "fit_logistic_demand",
    "FareClass",
    "SimulationSummary",
    "simulate_flight",
    "two_class_protection_level",
]
