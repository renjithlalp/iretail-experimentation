"""Run the five techniques on the Nimbus database (read-only).

Usage (set the connection string for this session only; it is not saved anywhere):
    $env:NDC_DB_URL = "postgresql://user:password@127.0.0.1:5432/postgres"
    python run_real_analysis.py
"""

from __future__ import annotations

import statistics

from probabilistic_estimation import (
    FareClass,
    PriceArm,
    analyze_revenue,
    experiment_arc_elasticity,
    prob_revenue_greater,
    simulate_flight,
)
from probabilistic_estimation.nimbus_source import (
    connect,
    count_seats,
    fetch_confirmed_bookings_by_segment,
    fetch_experiments,
    fetch_offers,
    fetch_segment_aircraft,
    fetch_shopper_outcomes,
)


def _layout_seats(conn, code: str) -> int:
    row = conn.execute("SELECT body FROM aircraft WHERE id = %s", (code,)).fetchone()
    if row is None:
        raise KeyError(f"no aircraft layout for {code}")
    return count_seats(row[0])


def section(title: str) -> None:
    print(f"\n== {title} ==")


def main() -> None:
    conn = connect()
    experiments = fetch_experiments(conn)
    shoppers = fetch_shopper_outcomes(conn)
    offers = fetch_offers(conn)

    # Base fare: offers with no experiment tag are the un-discounted fare.
    base_fares = [o.fare for o in offers if o.fare is not None and not o.experiment_tags]
    base_fare = statistics.mean(base_fares)
    print(f"Base adult fare (untagged offers, n={len(base_fares)}): {base_fare:,.2f} INR")

    section("Data overview")
    print(f"Experiments: {len(experiments)}; enrolled shoppers: {len(shoppers)}; offers: {len(offers)}")
    print(f"Offers tagged with an experiment: {sum(1 for o in offers if o.experiment_tags)}")

    # ---- 1. A/B tests on revenue per shopper -------------------------------------
    section("1. A/B test: revenue per enrolled shopper (TEST vs CONTROL)")
    by_exp: dict[str, dict[str, list[float]]] = {}
    for s in shoppers:
        by_exp.setdefault(s.experiment_id, {"TEST": [], "CONTROL": []})[s.cohort].append(s.revenue)
    pooled = {"TEST": [], "CONTROL": []}
    for exp_id, groups in by_exp.items():
        pooled["TEST"] += groups["TEST"]
        pooled["CONTROL"] += groups["CONTROL"]
    for exp_id, groups in list(by_exp.items()) + [("POOLED", pooled)]:
        r = analyze_revenue(groups["CONTROL"], groups["TEST"])
        print(f"  {exp_id:7s} n={len(groups['CONTROL']):4d}/{len(groups['TEST']):4d}  "
              f"control {r.control_mean:8.1f}  test {r.treatment_mean:8.1f}  "
              f"diff {r.difference:+8.1f} (95% CI {r.ci_low:+8.1f} to {r.ci_high:+8.1f})  "
              f"p={r.p_value:.3f}")

    # ---- 2. Bayesian: P(TEST earns more revenue per shopper than CONTROL) --------
    section("2. Bayesian: conversion posteriors and P(TEST revenue > CONTROL revenue)")
    experiments_meta = {e.experiment_id: e for e in experiments}
    for exp_id, groups in list(by_exp.items()) + [("POOLED", pooled)]:
        discount = experiments_meta[exp_id].discount_percent if exp_id in experiments_meta else 5.0
        test_price = base_fare * (1 - discount / 100)
        ctrl = PriceArm(price=base_fare)
        test = PriceArm(price=test_price)
        ctrl_rev = groups["CONTROL"]
        test_rev = groups["TEST"]
        ctrl.update(len(ctrl_rev), sum(1 for x in ctrl_rev if x > 0))
        test.update(len(test_rev), sum(1 for x in test_rev if x > 0))
        p = prob_revenue_greater(test, ctrl, seed=1)
        print(f"  {exp_id:7s} conversion control {ctrl.posterior().mean:6.1%} "
              f"test {test.posterior().mean:6.1%}   P(TEST > CONTROL) = {p:.3f}")

    # ---- 3. Probabilistic elasticity from the randomized price cut ---------------
    section("3. Price elasticity of booking probability (randomized 5% fare cut)")
    for exp_id, groups in list(by_exp.items()) + [("POOLED", pooled)]:
        cb = sum(1 for x in groups["CONTROL"] if x > 0)
        tb = sum(1 for x in groups["TEST"] if x > 0)
        discount = experiments_meta[exp_id].discount_percent if exp_id in experiments_meta else 5.0
        try:
            e = experiment_arc_elasticity(
                cb, len(groups["CONTROL"]), tb, len(groups["TEST"]),
                price_ratio=1 - discount / 100,
            )
            print(f"  {exp_id:7s} elasticity {e.elasticity:6.2f} "
                  f"(90% CI {e.ci_low:6.2f} to {e.ci_high:6.2f}), z={e.z_score:.2f}")
        except ValueError as exc:
            print(f"  {exp_id:7s} not estimable: {exc}")

    # ---- 4. Monte Carlo on observed flight loads ---------------------------------
    section("4. Monte Carlo: seat inventory calibrated to confirmed bookings per flight")
    bookings = fetch_confirmed_bookings_by_segment(conn)
    segment_aircraft = fetch_segment_aircraft(conn)
    by_aircraft: dict[str, list[int]] = {}
    for seg, code in segment_aircraft.items():
        by_aircraft.setdefault(code, []).append(bookings.get(seg, 0))
    for code, counts in sorted(by_aircraft.items()):
        seats = _layout_seats(conn, code)
        mean_demand = statistics.mean(counts)
        var = statistics.pvariance(counts) if len(counts) > 1 else 0.0
        summary = simulate_flight(
            seats, [FareClass("K", base_fare, mean_demand=mean_demand)], runs=2000, seed=2,
        )
        print(f"  {code}: {len(counts)} segments, {seats} seats, bookings/segment mean "
              f"{mean_demand:.1f} (variance {var:.1f})")
        print(f"     load factor {summary.mean_load_factor:.1%}, sell-out {summary.sellout_probability:.1%}, "
              f"empty seats {summary.mean_empty_seats:.1f}, revenue P10/P50/P90 "
              f"{summary.revenue_p10:,.0f} / {summary.revenue_p50:,.0f} / {summary.revenue_p90:,.0f}")

    section("5. Thompson sampling bandit")
    print("  Not run: the database has no record of searches that did not book, so there is no")
    print("  exposure log to replay or to learn from. See README.")

    conn.close()


if __name__ == "__main__":
    main()
