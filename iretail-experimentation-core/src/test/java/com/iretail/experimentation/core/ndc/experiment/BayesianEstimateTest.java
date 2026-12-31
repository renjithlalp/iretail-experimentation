package com.iretail.experimentation.core.ndc.experiment;

import static org.assertj.core.api.Assertions.assertThat;

import java.security.SecureRandom;
import org.junit.jupiter.api.Test;

class BayesianEstimateTest {

    private static final int MIN = 30;

    @Test
    void clearlyBetterTestIsScaled() {
        // 15% vs 10% conversion on 2,000 shoppers each: TEST is better with near certainty, and the low end clears 1%.
        var test = new BayesianEstimate.Arm(2000, 300, 12.0, 100.0);
        var control = new BayesianEstimate.Arm(2000, 200, 10.0, 100.0);

        BayesianEstimate e = BayesianEstimate.of(Experiment.CONVERSION_RATE, test, control, 1.0, MIN);

        assertThat(e.decision()).isEqualTo(BayesianEstimate.Decision.SCALE);
        assertThat(e.conversion().probabilityPositive()).isGreaterThan(0.99);
        assertThat(e.conversion().medianLiftPercent()).isBetween(40.0, 62.0);
        assertThat(e.conversion().credibleLow95Percent()).isLessThan(e.conversion().medianLiftPercent());
    }

    @Test
    void clearlyWorseTestIsStopped() {
        var test = new BayesianEstimate.Arm(2000, 150, 8.0, 100.0);
        var control = new BayesianEstimate.Arm(2000, 300, 10.0, 100.0);

        BayesianEstimate e = BayesianEstimate.of(Experiment.REVENUE_PER_SHOPPER, test, control, 0.0, MIN);

        assertThat(e.decision()).isEqualTo(BayesianEstimate.Decision.STOP);
        assertThat(e.revenue().probabilityPositive()).isLessThan(0.05);
    }

    @Test
    void positiveButBelowMinimumEffectIsModified() {
        // A real lift of about 8%: TEST is better with high probability, but the 95% interval does not reach 20%.
        var test = new BayesianEstimate.Arm(5000, 1000, 10.8, 100.0);
        var control = new BayesianEstimate.Arm(5000, 1000, 10.0, 100.0);

        BayesianEstimate e = BayesianEstimate.of(Experiment.REVENUE_PER_SHOPPER, test, control, 20.0, MIN);

        assertThat(e.decision()).isEqualTo(BayesianEstimate.Decision.MODIFY);
    }

    @Test
    void tooFewShoppersCollectsMoreData() {
        var test = new BayesianEstimate.Arm(10, 3, 12.0, 100.0);
        var control = new BayesianEstimate.Arm(500, 50, 10.0, 100.0);

        assertThat(BayesianEstimate.of(Experiment.CONVERSION_RATE, test, control, 5.0, MIN).decision())
                .isEqualTo(BayesianEstimate.Decision.COLLECT_MORE_DATA);
    }

    @Test
    void noBuyersCollectsMoreData() {
        var test = new BayesianEstimate.Arm(100, 0, 0.0, 0.0);
        var control = new BayesianEstimate.Arm(100, 0, 0.0, 0.0);

        assertThat(BayesianEstimate.of(Experiment.CONVERSION_RATE, test, control, 5.0, MIN).decision())
                .isEqualTo(BayesianEstimate.Decision.COLLECT_MORE_DATA);
    }

    @Test
    void sameDataGivesSameAnswer() {
        var test = new BayesianEstimate.Arm(800, 120, 11.0, 90.0);
        var control = new BayesianEstimate.Arm(800, 100, 10.0, 90.0);

        BayesianEstimate a = BayesianEstimate.of(Experiment.CONVERSION_RATE, test, control, 5.0, MIN);
        BayesianEstimate b = BayesianEstimate.of(Experiment.CONVERSION_RATE, test, control, 5.0, MIN);

        assertThat(a).isEqualTo(b);
    }

    @Test
    void gammaSamplesHaveTheRightMean() {
        java.util.Random rng = new java.util.Random(7);
        double sum = 0;
        for (int i = 0; i < 50_000; i++) {
            sum += BayesianEstimate.gamma(rng, 3.5);
        }
        assertThat(sum / 50_000).isBetween(3.4, 3.6);
    }

    @Test
    void randomCohortSplitsByTestPercent() {
        var random = new SecureRandom();
        int test = 0;
        for (int i = 0; i < 20_000; i++) {
            test += Bucketing.randomCohort(30, random) == Cohort.TEST ? 1 : 0;
        }
        assertThat(test / 20_000.0).isBetween(0.28, 0.32);
    }
}
