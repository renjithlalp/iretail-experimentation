import math
import random
import sys
import os
import unittest

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))

from probabilistic_estimation import (  # noqa: E402
    FareClass,
    PriceArm,
    analyze_revenue,
    assign_variant,
    bootstrap_elasticity,
    experiment_arc_elasticity,
    fit_logistic_demand,
    guardrail_breached,
    prob_revenue_greater,
    simulate_flight,
    two_class_protection_level,
)


class BayesianTests(unittest.TestCase):
    def test_posterior_mean_and_update(self):
        arm = PriceArm(price=5500)
        arm.update(searches=1000, bookings=80)
        post = arm.posterior()
        self.assertAlmostEqual(post.alpha, 81)
        self.assertAlmostEqual(post.beta, 921)
        self.assertAlmostEqual(post.mean, 81 / 1002)

    def test_prob_5500_beats_6000_matches_normal_approximation(self):
        low = PriceArm(price=5500)
        low.update(1000, 80)
        high = PriceArm(price=6000)
        high.update(1000, 65)
        p = prob_revenue_greater(low, high, draws=40_000, seed=1)
        # Normal approximation from the worked example is about 0.77.
        self.assertAlmostEqual(p, 0.77, delta=0.03)

    def test_invalid_bookings_rejected(self):
        arm = PriceArm(price=100)
        with self.assertRaises(ValueError):
            arm.update(searches=10, bookings=11)


class ABTestTests(unittest.TestCase):
    def test_assignment_is_deterministic_and_balanced(self):
        first = [assign_variant(f"req{i}", "exp1") for i in range(4000)]
        again = [assign_variant(f"req{i}", "exp1") for i in range(4000)]
        self.assertEqual(first, again)
        share = first.count("treatment") / len(first)
        self.assertAlmostEqual(share, 0.5, delta=0.03)

    def test_detects_real_revenue_difference(self):
        # Control: 6000 fare, 7% conversion -> 420 per search.
        # Treatment: 5500 fare, 8.5% conversion -> 467.5 per search (true lift about +47.5).
        rng = random.Random(7)
        control = [6000.0 if rng.random() < 0.07 else 0.0 for _ in range(20_000)]
        treatment = [5500.0 if rng.random() < 0.085 else 0.0 for _ in range(20_000)]
        result = analyze_revenue(control, treatment)
        self.assertGreater(result.difference, 0)
        self.assertTrue(result.significant)
        self.assertLess(result.ci_low, result.difference)
        self.assertGreater(result.ci_high, result.difference)

    def test_identical_groups_not_significant(self):
        data = [0.0, 5000.0] * 500
        result = analyze_revenue(data, list(data))
        self.assertFalse(result.significant)
        self.assertEqual(result.difference, 0.0)

    def test_guardrail(self):
        self.assertTrue(guardrail_breached(0.10, 0.08, max_relative_drop=0.1))
        self.assertFalse(guardrail_breached(0.10, 0.095, max_relative_drop=0.1))


class ElasticityTests(unittest.TestCase):
    def _synthetic(self, n=5000, a=-1.0, b=-2.0, seed=3):
        # Logit = a + b * (ln p - ln 6000): about 27% booking at 6,000, elasticity about -1.46.
        rng = random.Random(seed)
        prices, booked = [], []
        for _ in range(n):
            p = rng.uniform(4000, 8000)
            prob = 1 / (1 + math.exp(-(a + b * (math.log(p) - math.log(6000)))))
            prices.append(p)
            booked.append(1 if rng.random() < prob else 0)
        return prices, booked

    def test_recovers_true_slope(self):
        prices, booked = self._synthetic()
        model = fit_logistic_demand(prices, booked)
        self.assertAlmostEqual(model.slope, -2.0, delta=0.5)

    def test_bootstrap_interval_contains_point(self):
        prices, booked = self._synthetic(n=2000)
        est = bootstrap_elasticity(prices, booked, at_price=6000, n_boot=200, seed=5)
        self.assertLessEqual(est.ci_low, est.point + 1e-9)
        self.assertGreaterEqual(est.ci_high, est.point - 1e-9)
        self.assertGreaterEqual(est.prob_elastic, 0.0)
        self.assertLessEqual(est.prob_elastic, 1.0)

    def test_constant_price_rejected(self):
        with self.assertRaises(ValueError):
            fit_logistic_demand([5000.0] * 10, [1, 0] * 5)


class ExperimentElasticityTests(unittest.TestCase):
    def test_arc_elasticity_sign_and_value(self):
        # Control 10% booking, test 12% booking at a 5% lower price.
        e = experiment_arc_elasticity(100, 1000, 120, 1000, price_ratio=0.95)
        expected = math.log(0.12 / 0.10) / math.log(0.95)
        self.assertAlmostEqual(e.elasticity, expected, places=9)
        self.assertLess(e.elasticity, 0)
        self.assertLess(e.ci_low, e.elasticity)
        self.assertGreater(e.ci_high, e.elasticity)

    def test_rejects_bad_inputs(self):
        with self.assertRaises(ValueError):
            experiment_arc_elasticity(0, 100, 5, 100, price_ratio=0.95)
        with self.assertRaises(ValueError):
            experiment_arc_elasticity(5, 100, 5, 100, price_ratio=1.0)


class NimbusSourceTests(unittest.TestCase):
    def test_count_seats_from_layout(self):
        from probabilistic_estimation.nimbus_source import count_seats

        a320 = {"cabins": [{"columns": "ABC DEF", "firstRow": 1, "lastRow": 30}]}
        self.assertEqual(count_seats(a320), 180)
        two_cabin = {"cabins": [
            {"columns": "AC DF", "firstRow": 1, "lastRow": 3},
            {"columns": "ABC DEF", "firstRow": 4, "lastRow": 36},
        ]}
        self.assertEqual(count_seats(two_cabin), 4 * 3 + 6 * 33)

    def test_offers_split_by_experiment_tag(self):
        from probabilistic_estimation.nimbus_source import OfferRecord, offers_by_cohort

        offers = [
            OfferRecord("a", "S1", 4000.0, ("EXP-1",)),
            OfferRecord("b", "S1", 4200.0, ()),
            OfferRecord("c", "S2", None, ("EXP-1",)),
            OfferRecord("d", "S2", 4100.0, ("EXP-2",)),
        ]
        test, control = offers_by_cohort(offers, "EXP-1")
        self.assertEqual(test, [4000.0])
        self.assertEqual(control, [4200.0, 4100.0])

    def test_connect_requires_url(self):
        import os
        from probabilistic_estimation.nimbus_source import connect

        saved = os.environ.pop("NDC_DB_URL", None)
        try:
            with self.assertRaises(RuntimeError):
                connect()
        finally:
            if saved is not None:
                os.environ["NDC_DB_URL"] = saved


class MonteCarloTests(unittest.TestCase):
    def test_protection_level_matches_quantile(self):
        # With high-fare demand ~ Poisson(50), P(D > y) = 5500/6000 gives y near 40.
        y = two_class_protection_level(6000, 5500, 50)
        self.assertTrue(35 <= y <= 45, y)

    def test_lower_low_fare_means_more_protection(self):
        y_close = two_class_protection_level(6000, 5500, 50)
        y_far = two_class_protection_level(6000, 2000, 50)
        self.assertGreater(y_far, y_close)

    def test_booking_limit_respected(self):
        classes = [
            FareClass("Y", 6000, mean_demand=60),
            FareClass("L", 3000, mean_demand=60, booking_limit=20),
        ]
        summary = simulate_flight(capacity=100, classes=classes, runs=300, seed=9)
        self.assertLessEqual(summary.mean_sold_by_class["L"], 20.0 + 1e-9)
        self.assertGreaterEqual(summary.revenue_p90, summary.revenue_p10)

    def test_sellout_and_spoilage_bounds(self):
        classes = [FareClass("Y", 5000, mean_demand=200)]
        summary = simulate_flight(capacity=100, classes=classes, runs=200, seed=1)
        self.assertGreater(summary.sellout_probability, 0.99)
        self.assertEqual(summary.empty_seat_risk, 0.0)
        self.assertAlmostEqual(summary.mean_load_factor, 1.0)


if __name__ == "__main__":
    unittest.main()
