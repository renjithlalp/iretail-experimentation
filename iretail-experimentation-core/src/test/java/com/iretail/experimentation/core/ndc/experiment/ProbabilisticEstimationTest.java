package com.iretail.experimentation.core.ndc.experiment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.iretail.experimentation.core.ndc.experiment.SeatSimulation.FareClass;
import java.util.List;
import org.junit.jupiter.api.Test;

class ProbabilisticEstimationTest {

    // ---- PriceElasticity ---------------------------------------------------------------------------------------

    @Test
    void arcElasticityMatchesTheFormula() {
        // Control 10% buy, test 12% buy at a 5% lower price.
        PriceElasticity e = PriceElasticity.of(100, 1000, 120, 1000, 0.95);

        double expected = Math.log(0.12 / 0.10) / Math.log(0.95);
        assertThat(e.elasticity()).isCloseTo(expected, org.assertj.core.data.Offset.offset(1e-9));
        assertThat(e.elasticity()).isNegative();
        assertThat(e.ci95Low()).isLessThan(e.elasticity());
        assertThat(e.ci95High()).isGreaterThan(e.elasticity());
    }

    @Test
    void elasticityRejectsBadInput() {
        assertThatThrownBy(() -> PriceElasticity.of(0, 100, 5, 100, 0.95))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> PriceElasticity.of(5, 100, 5, 100, 1.0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> PriceElasticity.of(5, 100, 101, 100, 0.95))
                .isInstanceOf(IllegalArgumentException.class);
    }

    // ---- ThompsonSampler ---------------------------------------------------------------------------------------

    @Test
    void samplerConcentratesOnTheBestFare() {
        // Revenue per search: 5000 x 0.10 = 500, 5500 x 0.09 = 495, 6000 x 0.05 = 300.
        double[] prices = {5000, 5500, 6000};
        double[] rates = {0.10, 0.09, 0.05};
        ThompsonSampler sampler = new ThompsonSampler(prices, 1.0, 11);
        java.util.Random outcomes = new java.util.Random(12);
        for (int i = 0; i < 5000; i++) {
            int arm = sampler.choose();
            sampler.record(arm, outcomes.nextDouble() < rates[arm]);
        }
        double[] shares = sampler.trafficShares();
        assertThat(shares[0] + shares[1]).isGreaterThan(0.9);
        assertThat(shares[0]).isGreaterThan(shares[2]);
    }

    @Test
    void trafficCapIsRespected() {
        ThompsonSampler sampler = new ThompsonSampler(new double[] {5000, 6000}, 0.6, 2);
        java.util.Random outcomes = new java.util.Random(4);
        for (int i = 0; i < 1000; i++) {
            int arm = sampler.choose();
            sampler.record(arm, outcomes.nextDouble() < 0.1);
        }
        for (double share : sampler.trafficShares()) {
            assertThat(share).isLessThanOrEqualTo(0.6 + 1.0 / 1000);
        }
    }

    @Test
    void samplerRejectsBadConfiguration() {
        assertThatThrownBy(() -> new ThompsonSampler(new double[] {5000}, 1.0, 1))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ThompsonSampler(new double[] {5000, 6000}, 0.0, 1))
                .isInstanceOf(IllegalArgumentException.class);
    }

    // ---- SeatSimulation ----------------------------------------------------------------------------------------

    @Test
    void emsrProtectionMatchesPoissonQuantile() {
        // P(D > y) = 5500 / 6000 with D ~ Poisson(50): y is near 40.
        int y = SeatSimulation.protectionLevel(6000, 5500, 50);
        assertThat(y).isBetween(35, 45);
    }

    @Test
    void cheaperLowFareMeansMoreProtection() {
        assertThat(SeatSimulation.protectionLevel(6000, 2000, 50))
                .isGreaterThan(SeatSimulation.protectionLevel(6000, 5500, 50));
    }

    @Test
    void bookingLimitIsRespected() {
        List<FareClass> classes = List.of(
                new FareClass("Y", 6000, 60, null),
                new FareClass("L", 3000, 60, 20));
        SeatSimulation.Summary s = SeatSimulation.simulate(100, classes, 300, 9);
        assertThat(s.meanSoldByClass().get("L")).isLessThanOrEqualTo(20.0 + 1e-9);
        assertThat(s.revenueP90()).isGreaterThanOrEqualTo(s.revenueP10());
    }

    @Test
    void oversoldFlightSellsOut() {
        SeatSimulation.Summary s = SeatSimulation.simulate(100, List.of(new FareClass("Y", 5000, 200, null)), 200, 1);
        assertThat(s.sellOutProbability()).isGreaterThan(0.99);
        assertThat(s.emptySeatRisk()).isEqualTo(0.0);
        assertThat(s.meanLoadFactor()).isCloseTo(1.0, org.assertj.core.data.Offset.offset(1e-9));
    }
}
