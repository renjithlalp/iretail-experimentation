package com.iretail.experimentation.core.ndc.experiment;

import java.util.Random;

/**
 * Thompson sampling over candidate fares, with a traffic cap. Each fare keeps a Beta(1 + buyers, 1 + non-buyers)
 * posterior on its booking probability. For each search, one probability is sampled per eligible fare and the fare
 * with the highest sampled revenue (price x sampled probability) is shown. Uncertain fares get traffic, and promising
 * fares get more of it.
 *
 * <p>{@code maxTrafficShare} limits how much of the traffic one fare can take (1.0 = no limit). A fare at or above the
 * cap is skipped until others catch up. If the cap would leave no fare, all fares are eligible again.
 *
 * <p>Not thread-safe. The seed makes runs reproducible.
 */
public final class ThompsonSampler {

    private final double[] prices;
    private final double maxTrafficShare;
    private final double[] alpha;
    private final double[] beta;
    private final long[] served;
    private long total;
    private final Random random;

    public ThompsonSampler(double[] prices, double maxTrafficShare, long seed) {
        if (prices == null || prices.length < 2) {
            throw new IllegalArgumentException("need at least two candidate prices");
        }
        for (double p : prices) {
            if (!(p > 0)) {
                throw new IllegalArgumentException("prices must be positive");
            }
        }
        if (!(maxTrafficShare > 0 && maxTrafficShare <= 1)) {
            throw new IllegalArgumentException("maxTrafficShare must be in (0, 1]");
        }
        if (maxTrafficShare * prices.length < 1) {
            throw new IllegalArgumentException("maxTrafficShare is too small for the number of prices");
        }
        this.prices = prices.clone();
        this.maxTrafficShare = maxTrafficShare;
        this.alpha = new double[prices.length];
        this.beta = new double[prices.length];
        this.served = new long[prices.length];
        java.util.Arrays.fill(alpha, 1.0);
        java.util.Arrays.fill(beta, 1.0);
        this.random = new Random(seed);
    }

    /** Index of the fare to show the next search. */
    public int choose() {
        int best = -1;
        double bestScore = Double.NEGATIVE_INFINITY;
        for (int i : eligible()) {
            double score = prices[i] * sampleBeta(alpha[i], beta[i]);
            if (score > bestScore) {
                bestScore = score;
                best = i;
            }
        }
        served[best]++;
        total++;
        return best;
    }

    /** Feeds back whether the search shown {@code arm} ended in a booking. */
    public void record(int arm, boolean booked) {
        if (booked) {
            alpha[arm] += 1;
        } else {
            beta[arm] += 1;
        }
    }

    /** Share of all searches each fare has been shown. */
    public double[] trafficShares() {
        double[] shares = new double[prices.length];
        if (total > 0) {
            for (int i = 0; i < shares.length; i++) {
                shares[i] = (double) served[i] / total;
            }
        }
        return shares;
    }

    /** Posterior mean of booking probability times price, per fare. */
    public double[] expectedRevenue() {
        double[] out = new double[prices.length];
        for (int i = 0; i < out.length; i++) {
            out[i] = prices[i] * alpha[i] / (alpha[i] + beta[i]);
        }
        return out;
    }

    private int[] eligible() {
        int[] all = new int[prices.length];
        for (int i = 0; i < all.length; i++) {
            all[i] = i;
        }
        if (total == 0) {
            return all;
        }
        int count = 0;
        int[] ok = new int[prices.length];
        for (int i = 0; i < prices.length; i++) {
            if ((double) served[i] / total < maxTrafficShare) {
                ok[count++] = i;
            }
        }
        return count == 0 ? all : java.util.Arrays.copyOf(ok, count);
    }

    /** Beta(a, b) sample from two gamma draws. Valid here because both shapes are at least 1. */
    private double sampleBeta(double a, double b) {
        double x = sampleGamma(a);
        double y = sampleGamma(b);
        return x / (x + y);
    }

    /** Marsaglia and Tsang's gamma sampler for shape at least 1, scale 1. */
    private double sampleGamma(double shape) {
        double d = shape - 1.0 / 3.0;
        double c = 1.0 / Math.sqrt(9.0 * d);
        while (true) {
            double x = random.nextGaussian();
            double v = 1.0 + c * x;
            if (v <= 0) {
                continue;
            }
            v = v * v * v;
            double u = random.nextDouble();
            if (u < 1.0 - 0.0331 * x * x * x * x) {
                return d * v;
            }
            if (Math.log(u) < 0.5 * x * x + d * (1.0 - v + Math.log(v))) {
                return d * v;
            }
        }
    }
}
