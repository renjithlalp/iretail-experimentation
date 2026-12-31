package com.iretail.experimentation.core.ndc.experiment;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * How an experiment is doing: each cohort's numbers, the lift of the primary metric with a 95% confidence interval,
 * a sample-ratio check, and a verdict against the minimum effect the experiment was set up to detect.
 *
 * @param breakEvenConversionLiftPercent how much more often TEST must buy for revenue per shopper to stay level,
 *                                       given the discount: 1 / (1 - discount) - 1
 * @param targetConversionLiftPercent    how much more often TEST must buy for revenue per shopper to rise by the
 *                                       minimum effect: (1 + minimumEffect) / (1 - discount) - 1
 * @param elasticity                     how sensitive buying is to the discount, from the randomized price cut. Null
 *                                       for a deterministic experiment, and when either cohort has no buyers yet
 */
public record ExperimentResults(
        String experimentId,
        Experiment.Status status,
        LocalDate asOf,
        String metric,
        BigDecimal minimumEffectPercent,
        List<CohortStats> cohorts,
        Comparison primary,
        Comparison revenuePerShopper,
        Comparison conversionRate,
        SampleRatio sampleRatio,
        BigDecimal breakEvenConversionLiftPercent,
        BigDecimal targetConversionLiftPercent,
        PriceElasticity elasticity,
        Verdict verdict,
        String explanation,
        BayesianEstimate bayesian) {

    /**
     * NOT_ENOUGH_DATA: too few shoppers or no orders yet. SAMPLE_RATIO_MISMATCH: the split is off, so the numbers cannot
     * be trusted (a bucketing or logging bug). MEETS_TARGET: the lower end of the 95% interval clears the minimum effect.
     * POSITIVE_BELOW_TARGET: TEST is better, but maybe not by the minimum effect. NEGATIVE: TEST is worse.
     * INCONCLUSIVE: the interval spans zero.
     */
    public enum Verdict { NOT_ENOUGH_DATA, SAMPLE_RATIO_MISMATCH, MEETS_TARGET, POSITIVE_BELOW_TARGET, NEGATIVE, INCONCLUSIVE }

    /**
     * @param shoppers eligible shoppers put in this cohort (whether or not they bought): the denominator
     * @param buyers   shoppers who placed at least one order
     */
    public record CohortStats(Cohort cohort, int shoppers, int buyers, int orders, BigDecimal revenue,
                              BigDecimal revenuePerShopper, BigDecimal conversionRatePercent,
                              BigDecimal averageOrderValue) {
    }

    /**
     * TEST against CONTROL on one per-shopper metric (Welch's test, normal approximation). The percent interval divides
     * the interval of the difference by the CONTROL mean, so it is approximate when CONTROL is small or noisy.
     */
    public record Comparison(String metric, double test, double control, double absoluteLift, Double percentLift,
                             Double ci95LowPercent, Double ci95HighPercent, Double pValue) {
    }

    /** Chi-square test of the observed split against {@code testPercent}; a p-value under 0.001 is a mismatch. */
    public record SampleRatio(int expectedTestPercent, double observedTestPercent, double pValue, boolean mismatch) {
    }
}
