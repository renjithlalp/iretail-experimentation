package com.iretail.experimentation.core.ndc.experiment;

import java.util.Arrays;
import java.util.Random;

/**
 * The Bayesian read of a probabilistic experiment: how likely TEST is better than CONTROL, by how much, and what to do.
 *
 * <ul>
 *   <li>Conversion: each cohort's conversion rate has a Beta(1 + buyers, 1 + shoppers - buyers) posterior (uniform prior).</li>
 *   <li>Revenue per shopper: each cohort's mean has an approximately normal posterior, with standard error
 *       sd / sqrt(shoppers) (central limit approximation, flat prior).</li>
 * </ul>
 *
 * <p>Both lifts are simulated from the posteriors with a fixed seed, so the same data always gives the same answer. The
 * decision uses the primary metric of the experiment:
 * <ul>
 *   <li>COLLECT_MORE_DATA: a cohort is below the minimum shoppers, or nobody has bought yet.</li>
 *   <li>SCALE: TEST is better with at least 95% probability, and the lower end of the 95% credible interval clears the
 *       minimum effect.</li>
 *   <li>MODIFY: TEST is better with at least 95% probability, but may not reach the minimum effect.</li>
 *   <li>STOP: TEST is worse with at least 95% probability.</li>
 *   <li>CONTINUE: no clear difference yet.</li>
 * </ul>
 *
 * @param primaryMetric the experiment's metric the decision is made on
 * @param conversion    the lift in conversion rate
 * @param revenue       the lift in revenue per shopper
 * @param decision      what to do next
 * @param explanation   the decision in words
 */
public record BayesianEstimate(String primaryMetric, Lift conversion, Lift revenue, Decision decision, String explanation) {

    /** What to do with the experiment, from the posterior probability of a positive lift. */
    public enum Decision { COLLECT_MORE_DATA, SCALE, MODIFY, CONTINUE, STOP }

    /** The inputs of one cohort: shoppers, buyers, and revenue per shopper with its sample variance. */
    public record Arm(long shoppers, long buyers, double revenuePerShopper, double revenueVariance) {
    }

    /**
     * The lift of TEST over CONTROL, in percent. {@code probabilityPositive} is the posterior probability that TEST is
     * better. Values are null when the lift cannot be computed (for example CONTROL has no revenue yet).
     */
    public record Lift(Double probabilityPositive, Double medianLiftPercent, Double credibleLow95Percent,
                       Double credibleHigh95Percent) {
    }

    /** Posterior probability needed before acting on a result. */
    static final double CERTAINTY = 0.95;
    static final int DRAWS = 20_000;
    private static final long SEED = 20_260_101L;

    /**
     * The estimate for an experiment.
     *
     * @param minShoppers        smallest cohort the decision is made on
     * @param minimumEffectPercent the lift the experiment was set up to detect, in percent
     */
    public static BayesianEstimate of(String primaryMetric, Arm test, Arm control, double minimumEffectPercent,
                                      int minShoppers) {
        boolean enough = Math.min(test.shoppers(), control.shoppers()) >= minShoppers
                && test.buyers() + control.buyers() > 0;
        Random rng = new Random(SEED);
        Lift conv = conversionLift(test, control, rng);
        Lift rev = revenueLift(test, control, rng);
        Lift primary = Experiment.CONVERSION_RATE.equals(primaryMetric) ? conv : rev;

        Decision decision;
        String why;
        if (!enough || primary.probabilityPositive() == null) {
            decision = Decision.COLLECT_MORE_DATA;
            why = "Each cohort needs at least " + minShoppers + " shoppers and some orders before the probabilities mean "
                    + "anything. Keep the experiment running.";
        } else if (primary.probabilityPositive() >= CERTAINTY && primary.credibleLow95Percent() >= minimumEffectPercent) {
            decision = Decision.SCALE;
            why = String.format(java.util.Locale.ROOT, "TEST is better with %.1f%% probability, and even the low end of the "
                    + "95%% credible interval (%+.1f%%) clears the %.1f%% minimum effect. Scale it.",
                    100 * primary.probabilityPositive(), primary.credibleLow95Percent(), minimumEffectPercent);
        } else if (primary.probabilityPositive() >= CERTAINTY) {
            decision = Decision.MODIFY;
            why = String.format(java.util.Locale.ROOT, "TEST is better with %.1f%% probability, but the 95%% credible interval "
                    + "(%+.1f%% to %+.1f%%) may not reach the %.1f%% minimum effect. Modify the offer or the discount.",
                    100 * primary.probabilityPositive(), primary.credibleLow95Percent(), primary.credibleHigh95Percent(),
                    minimumEffectPercent);
        } else if (primary.probabilityPositive() <= 1 - CERTAINTY) {
            decision = Decision.STOP;
            why = String.format(java.util.Locale.ROOT, "TEST is worse with %.1f%% probability (95%% credible interval %+.1f%% "
                    + "to %+.1f%%). Stop it.", 100 * (1 - primary.probabilityPositive()), primary.credibleLow95Percent(),
                    primary.credibleHigh95Percent());
        } else {
            decision = Decision.CONTINUE;
            why = String.format(java.util.Locale.ROOT, "TEST is better with %.1f%% probability: no clear difference yet "
                    + "(95%% credible interval %+.1f%% to %+.1f%%). Keep it running or accept there is no clear effect.",
                    100 * primary.probabilityPositive(), primary.credibleLow95Percent(), primary.credibleHigh95Percent());
        }
        return new BayesianEstimate(primaryMetric, conv, rev, decision, why);
    }

    private static Lift conversionLift(Arm test, Arm control, Random rng) {
        double[] lift = new double[DRAWS];
        for (int i = 0; i < DRAWS; i++) {
            double pT = beta(rng, 1 + test.buyers(), 1 + test.shoppers() - test.buyers());
            double pC = beta(rng, 1 + control.buyers(), 1 + control.shoppers() - control.buyers());
            lift[i] = pC == 0 ? Double.NaN : 100 * (pT / pC - 1);
        }
        return summarise(lift);
    }

    private static Lift revenueLift(Arm test, Arm control, Random rng) {
        if (test.shoppers() == 0 || control.shoppers() == 0) {
            return new Lift(null, null, null, null);
        }
        double seT = Math.sqrt(test.revenueVariance() / test.shoppers());
        double seC = Math.sqrt(control.revenueVariance() / control.shoppers());
        double[] lift = new double[DRAWS];
        for (int i = 0; i < DRAWS; i++) {
            double mT = test.revenuePerShopper() + seT * rng.nextGaussian();
            double mC = control.revenuePerShopper() + seC * rng.nextGaussian();
            lift[i] = mC <= 0 ? Double.NaN : 100 * (mT / mC - 1);
        }
        return summarise(lift);
    }

    /** Probability above zero, median and 95% credible interval of the simulated lifts; NaN draws are dropped. */
    private static Lift summarise(double[] draws) {
        double[] ok = Arrays.stream(draws).filter(x -> !Double.isNaN(x)).sorted().toArray();
        if (ok.length < DRAWS / 2) {
            return new Lift(null, null, null, null);
        }
        long positive = Arrays.stream(ok).filter(x -> x > 0).count();
        return new Lift(round(positive / (double) ok.length, 4), round(at(ok, 0.5), 2),
                round(at(ok, 0.025), 2), round(at(ok, 0.975), 2));
    }

    private static double at(double[] sorted, double quantile) {
        return sorted[(int) Math.min(sorted.length - 1, Math.floor(quantile * sorted.length))];
    }

    /** A Beta(a, b) draw from two gamma draws. */
    static double beta(Random rng, double a, double b) {
        double x = gamma(rng, a);
        double y = gamma(rng, b);
        return x / (x + y);
    }

    /** A Gamma(shape, 1) draw (Marsaglia and Tsang, 2000). */
    static double gamma(Random rng, double shape) {
        if (shape < 1) {
            return gamma(rng, shape + 1) * Math.pow(rng.nextDouble(), 1 / shape);
        }
        double d = shape - 1.0 / 3;
        double c = 1 / Math.sqrt(9 * d);
        while (true) {
            double x = rng.nextGaussian();
            double v = 1 + c * x;
            if (v <= 0) {
                continue;
            }
            v = v * v * v;
            double u = rng.nextDouble();
            if (u < 1 - 0.0331 * x * x * x * x || Math.log(u) < 0.5 * x * x + d * (1 - v + Math.log(v))) {
                return d * v;
            }
        }
    }

    private static double round(double v, int digits) {
        double f = Math.pow(10, digits);
        return Math.round(v * f) / f;
    }
}
