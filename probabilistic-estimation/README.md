# Probabilistic Estimation and Deterministic Experimentation

How probabilistic estimation and deterministic experimentation work across the **iretail-experimentation** module, the Python **probabilistic-estimation** package, and the **ndc-offer-design** pricing engine.

| Project | Path | Role |
|---|---|---|
| iretail-experimentation (Java) | `iretail-experimentation/` | Experimentation engine: cohort assignment, lifecycle, results, decision log |
| probabilistic-estimation (Python) | `iretail-experimentation/probabilistic-estimation/` | Standard-library analysis of the same questions: A/B, Bayesian, elasticity, Monte Carlo |
| ndc-offer-design | `ndc-offer-design/` | NDC airline offer server: pricing, catalogue, orders, experiment admin API |

## The two words

| Term | Meaning in this workspace |
|---|---|
| **Deterministic** | Same input always gives the same output. Nothing is random at run time. Anyone can reproduce the result from the inputs. |
| **Probabilistic** | The output is a draw from, or a summary of, a distribution. Uncertainty is kept and reported: a range, a probability, or a spread of predictions. |

The rule of thumb: **deterministic decides *what happens* to a shopper; probabilistic estimates *how sure we are* about the effect of what happens.**

## Quick start

Run the Python tests:

```powershell
cd D:\WorkStation\iretail-experimentation\probabilistic-estimation
python -m unittest discover -s tests -p "test_*.py"
```

Run the analysis against the Nimbus database (read-only; the connection string comes from an environment variable and is never stored in the project):

```powershell
$env:NDC_DB_URL = "postgresql://user:password@127.0.0.1:5432/postgres"
python run_real_analysis.py
```

Requires Python 3.10+. The package uses the standard library only.

## 1. Experimentation engine (Java)

### Deterministic experimentation (the default)

A shopper's cohort is a hash, not a random draw.

```
bucket = first 4 bytes of SHA-256(experimentId + ":" + salt + ":" + identifier) mod 10,000
cohort = TEST if bucket < testPercent × 100, else CONTROL
```

Source: `iretail-experimentation-core/.../ndc/experiment/Bucketing.java`.

- **Sticky without storage.** The same shopper lands in the same cohort on any server, on every search.
- **Independent experiments.** The experiment id is in the hash, so two experiments split the same shoppers independently.
- **Salted.** `Experiment.salt` is fixed for the life of the experiment, so the split cannot be guessed from the id alone.
- **Auditable.** Every decision is written to the decision log (`DecisionLog`): identifier used, bucket, cohort and outcome.
- **Analysed with frequentist statistics:** cohort means, lift, confidence interval, and a sample-ratio check.

The Python `assign_variant(unit_id, experiment, treatment_share)` in `ab_test.py` uses SHA-256 of `experiment:unit_id` (no salt).

### Probabilistic experimentation

Set `mode = PROBABILISTIC` on an experiment (`Experiment.Mode`). Nothing is hashed for the split.

```
cohort = TEST with probability testPercent%   (SecureRandom draw, Bucketing.randomCohort)
```

- **Kept per shopper.** The draw is stored with the enrolment, so a repeat search by the same shopper agrees. The first draw is the only random step.
- **Unguessable.** `SecureRandom` is used, so a cohort cannot be predicted from the shopper's id.
- **Analysed with Bayesian estimates** (`BayesianEstimate`), not a plain z-test:
  - Conversion: each cohort's rate has a Beta(1 + buyers, 1 + shoppers − buyers) posterior.
  - Revenue per shopper: an approximately normal posterior with standard error sd / √shoppers.
  - Lift distributions are simulated: 20,000 draws, fixed seed, so the same data always gives the same answer.
- **Decision from the posterior**, on the experiment's primary metric:

| Decision | Condition |
|---|---|
| `COLLECT_MORE_DATA` | A cohort has fewer than the minimum shoppers, or nobody has bought yet |
| `SCALE` | P(TEST better) ≥ 95% and the 95% credible interval's lower end ≥ minimum effect |
| `MODIFY` | P(TEST better) ≥ 95% but the interval may not reach the minimum effect |
| `STOP` | P(TEST worse) ≥ 95% |
| `CONTINUE` | No clear difference yet |

- **Elasticity** is computed in probabilistic mode (`PriceElasticity`): a two-price arc elasticity with a 95% interval.

### Deterministic vs probabilistic, side by side

| Question | Deterministic | Probabilistic |
|---|---|---|
| How is a shopper assigned? | Hash of identifier | Random draw, then stored |
| Same shopper, same cohort? | Always, with no storage | Yes, because the draw is stored |
| Reproducible from inputs? | Yes | Only with the stored draws |
| Analysis | Frequentist lift and confidence interval | Bayesian posterior, with a decision |
| Output | Lift with a confidence interval | P(better), credible interval, action |
| Use when | You need a repeatable, audit-friendly split | You want to act on a probability |

### Other probabilistic pieces in the engine

| Class | Technique | Deterministic counterpart |
|---|---|---|
| `ThompsonSampler` | Bandit: samples each fare's booking probability from a Beta posterior and shows the best sampled revenue | A fixed split (`Bucketing`) |
| `BayesianEstimate` | Beta and normal posteriors on lift | A z-test on the same data |
| `PriceElasticity` | Arc elasticity with interval | A point ratio of changes |
| `SeatSimulation` | Monte Carlo seat inventory | Fixed booking limits |

All of these use fixed seeds, so their outputs are reproducible for the same data.

## 2. Python package: probabilistic-estimation

Four modules, standard library only. The bandit module was removed: the Java core has `ThompsonSampler` for that technique.

| Module | Technique | Main entry points |
|---|---|---|
| `bayesian.py` | Bayesian price comparison (Beta-Binomial) | `PriceArm`, `prob_revenue_greater` |
| `ab_test.py` | Randomized control/treatment tests | `assign_variant`, `analyze_revenue`, `guardrail_breached` |
| `elasticity.py` | Probabilistic price elasticity (logistic demand) | `fit_logistic_demand`, `bootstrap_elasticity` |
| `monte_carlo.py` | Seat-inventory Monte Carlo and EMSR-b protection | `simulate_flight`, `two_class_protection_level` |

- **Bayesian:** revenue per search = price × posterior conversion. The probability that one fare wins is estimated by sampling both posteriors.
- **A/B:** assignment is hash-based, so a request always sees the same fare. Analysis uses revenue per search with a two-sample z-test and a confidence interval.
- **Elasticity:** P(book) = sigmoid(a + b·(ln p − centre)). Elasticity at price p is b·(1 − P(p)). The bootstrap interval shows how uncertain the estimate is.
- **Monte Carlo:** Poisson demand per fare class, random arrival order, booking limits. EMSR-b sets the protection level for the high fare.

### Real data: Nimbus Air database

`run_real_analysis.py` runs the techniques on the Nimbus PostgreSQL database (`ndc-offer-design`). Every session is read-only.

| Section | Source table(s) | Status |
|---|---|---|
| A/B test, revenue per shopper | `experiment_shoppers`, `experiments` | Done |
| Bayesian P(TEST > CONTROL) | `experiment_shoppers` plus offer fares | Done |
| Price elasticity | randomized 5% cut from `experiments.discountPercent` | Done (arc elasticity, `experiment_arc_elasticity`) |
| Monte Carlo seat inventory | `offers`, `ordered_offers`, `orders`, `flight_segments`, `aircraft` | Done (calibrated to bookings per segment) |
| Thompson sampling bandit | none | Not run: no log of searches that did not book |

## 3. ndc-offer-design: pricing

The admin **Dynamic pricing** page chooses a pricing method. The method changes only the **demand multiplier**; the master switch, floor, ceiling and adjustments apply to all methods.

| Method | How the multiplier is decided |
|---|---|
| Deterministic (default) | Built-in signals multiplied together: load factor, days ahead, peak hour, peak day |
| Probabilistic | A Python-trained random forest (`ml/`, read in Java as the spread of its trees) |
| Fare buckets | Price steps that close as stock sells; deterministic |

### Probabilistic pricing

- `ml/train_price_model.py` trains a random forest on `load_factor, days_to_departure, departure_hour, day_of_week → price_multiplier`.
- The model is exported as JSON (`nimbus-forest/1`) and walked tree by tree by the Java server, so Python is not needed at run time.
- Two statistics are available:
  - `MEAN` returns the average of the trees' predictions.
  - `SAMPLE` picks one random tree per offer, so the same search can be priced differently.
- **Uncertainty guard.** If the trees disagree too much (spread above the *max tree disagreement* setting, e.g. 0.72 against 0.6), the engine falls back to the deterministic rules and logs `ML_UNCERTAIN spread … -> RULES`.
- The method can also fall back: `PROBABILISTIC->DETERMINISTIC` appears in the log when the model cannot answer.
- The ready-made model `ml/models/nimbus_rf_v1.json` has 100 trees, max depth 10, trained on 40,000 rows labelled by the deterministic rules with 3% noise. On average it is within 0.013 of the deterministic multiplier.

### Deterministic pricing

The deterministic rules are the **training labels** for the probabilistic model. `ml/make_flight_grid.py` builds `ml/data/flight_pricing_grid.csv`: every combination of the four signals (67,032 rows), labelled with the deterministic multiplier. The model is therefore a smooth approximation of the rules, and the rules remain the safety net.

### Experiments inside the offer server

`NdcApp` builds the experiment service from `iretail-experimentation-core`, and `web/ExperimentsApi.java` exposes it under `/api/admin/experiments`:

- `mode` is `DETERMINISTIC` (default, also for experiments created before modes existed) or `PROBABILISTIC`. Any other value is refused.
- `GET .../results` returns the cohort results; `bayesian` is present only for probabilistic experiments.
- `GET .../decisions` returns the decision log, so one customer's cohort can be traced.

| Test | Checks |
|---|---|
| `ProbabilisticExperimentTest` | About half of 2,000 shoppers land in TEST; each keeps their cohort; no Bayesian block for deterministic experiments; an unknown mode is refused |
| `BucketingIdentifierTest` | Hash assignment is stable |
| `ExperimentTest`, `ExperimentDbTest` | Lifecycle and persistence |

## 4. How the two fit together

```
                 DETERMINISTIC                              PROBABILISTIC
                 ─────────────                              ─────────────
Pricing          built-in rules  ──labels──►  random forest   (ndc-offer-design)
                 (safety net)                  + uncertainty guard
                      │                              │
                      ▼                              ▼
Experiments      SHA-256 bucket  ──stored──►   random cohort    (iretail-experimentation)
                 frequentist lift              Bayesian posterior
                      │                              │
                      └────────── decision ──────────┘
                     (SCALE / MODIFY / STOP / CONTINUE / COLLECT_MORE_DATA)
```

- Deterministic parts give **repeatability and an audit trail**: the same input gives the same price, and the same shopper gives the same cohort.
- Probabilistic parts give **honest uncertainty**: a spread of predictions decides when to trust the model, and a posterior decides when to act on an experiment.
- The deterministic rules are always available: they label the model's training data and are the fallback when the model is uncertain or unavailable.

## 5. Choosing a mode

| Situation | Use |
|---|---|
| Need an exact, reproducible split for an audit or a regulator | Deterministic experiment |
| Want P(TEST better) and to act as soon as it is clear | Probabilistic experiment |
| Pricing a route with plenty of history | Probabilistic pricing, with the uncertainty guard on |
| Pricing a new route, or the model disagrees with itself | Deterministic pricing |
| Checking an idea on real data quickly | These Python scripts |

## 6. Limitations

- The Nimbus database has no record of searches that did not book, so logistic demand curves cannot be fitted. Elasticity comes from the experiment's two-price comparison instead.
- The Thompson sampling bandit was not run on real data for the same reason: there is no log of unbooked searches.
- Several experiments in the sample data look like developer test runs (names, short date ranges). Treat their results as a pipeline check, not market evidence.

## Source map

| Concept | File |
|---|---|
| Deterministic bucket | `iretail-experimentation/iretail-experimentation-core/src/main/java/com/iretail/experimentation/core/ndc/experiment/Bucketing.java` |
| Probabilistic cohort and decision branch | `.../ndc/experiment/ExperimentService.java` (`decide`, around line 321) |
| Experiment mode | `.../ndc/experiment/Experiment.java` |
| Bayesian decision | `.../ndc/experiment/BayesianEstimate.java` |
| Bandit | `.../ndc/experiment/ThompsonSampler.java` |
| Elasticity | `.../ndc/experiment/PriceElasticity.java` |
| Python estimation | `iretail-experimentation/probabilistic-estimation/probabilistic_estimation/` |
| Offer-server experiment API | `ndc-offer-design/src/main/java/com/example/ndc/web/ExperimentsApi.java` |
| Probabilistic pricing section | `ndc-offer-design/README.md` ("Probabilistic dynamic pricing") |
| Random forest training | `ndc-offer-design/ml/train_price_model.py` |
