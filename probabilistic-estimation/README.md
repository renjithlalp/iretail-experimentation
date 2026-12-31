# Probabilistic Estimation for Airline Pricing

Four probabilistic estimation modules for airline pricing, implemented in Python with the
standard library only (Python 3.10+). The bandit module was removed: the Java core has
`ThompsonSampler` for that technique.

| Module | Technique | Main entry points |
|---|---|---|
| `bayesian.py` | Bayesian price comparison (Beta-Binomial) | `PriceArm`, `prob_revenue_greater` |
| `ab_test.py` | Randomized control/treatment tests | `assign_variant`, `analyze_revenue`, `guardrail_breached` |
| `elasticity.py` | Probabilistic price elasticity (logistic demand) | `fit_logistic_demand`, `bootstrap_elasticity` |
| `monte_carlo.py` | Seat-inventory Monte Carlo and EMSR-b protection | `simulate_flight`, `two_class_protection_level` |

## Run

```powershell
cd D:\WorkStation\iretail-experimentation\probabilistic-estimation
python -m unittest discover -s tests -p "test_*.py"
```

## Notes

- **Bayesian:** revenue per search = price × posterior conversion. The probability
  that one fare wins is estimated by sampling both posteriors.
- **A/B:** assignment is hash-based, so a request always sees the same fare. Analysis
  uses revenue per search with a two-sample z-test and a confidence interval.
- **Elasticity:** P(book) = sigmoid(a + b·(ln p − centre)). Elasticity at price p is
  b·(1 − P(p)). The bootstrap interval shows how uncertain that estimate is.
- **Monte Carlo:** Poisson demand per fare class, random arrival order, booking limits.
  EMSR-b sets the protection level for the high fare.

## Real data: Nimbus Air database

`run_real_analysis.py` runs the techniques on the Nimbus PostgreSQL database
(`ndc-offer-design`). The connection string is read from `NDC_DB_URL` and is never stored
in the project. Every session is read-only.

```powershell
$env:NDC_DB_URL = "postgresql://user:password@127.0.0.1:5432/postgres"
python run_real_analysis.py
```

| Section | Source table(s) | Status |
|---|---|---|
| A/B test, revenue per shopper | `experiment_shoppers`, `experiments` | Done |
| Bayesian P(TEST > CONTROL) | `experiment_shoppers` plus offer fares | Done |
| Price elasticity | randomized 5% cut from `experiments.discountPercent` | Done (arc elasticity, `experiment_arc_elasticity`) |
| Monte Carlo seat inventory | `offers`, `ordered_offers`, `orders`, `flight_segments`, `aircraft` | Done (calibrated to bookings per segment) |
| Thompson sampling bandit | none | Not run: no log of searches that did not book |

Limitations: the database has no record of searches that did not book, so logistic
demand curves cannot be fitted; elasticity comes from the experiment's two-price
comparison instead. Several experiments look like developer test runs (for example,
the names and short date ranges), so treat results as a pipeline check, not market evidence.
