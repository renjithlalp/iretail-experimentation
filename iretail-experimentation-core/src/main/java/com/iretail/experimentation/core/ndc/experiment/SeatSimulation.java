package com.iretail.experimentation.core.ndc.experiment;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * Monte Carlo simulation of one flight's seats. Demand per fare class is Poisson. Requests arrive in random order and
 * are accepted while seats remain and the class is under its booking limit. The result is a distribution of revenue,
 * load factor, sell-out probability and empty seats, not only an average.
 *
 * <p>{@link #protectionLevel} gives the EMSR-b rule for two classes: how many seats to hold back for the high fare.
 */
public final class SeatSimulation {

    private SeatSimulation() {
    }

    /**
     * @param bookingLimit most seats this class may sell, or {@code null} for no limit
     */
    public record FareClass(String name, double fare, double meanDemand, Integer bookingLimit) {
        public FareClass {
            if (name == null || name.isBlank()) {
                throw new IllegalArgumentException("name is required");
            }
            if (!(fare > 0)) {
                throw new IllegalArgumentException("fare must be positive");
            }
            if (meanDemand < 0) {
                throw new IllegalArgumentException("meanDemand must be non-negative");
            }
            if (bookingLimit != null && bookingLimit < 0) {
                throw new IllegalArgumentException("bookingLimit must be non-negative");
            }
        }
    }

    public record Summary(int runs, double revenueP10, double revenueP50, double revenueP90, double meanRevenue,
                          double meanLoadFactor, double sellOutProbability, double meanEmptySeats,
                          double emptySeatRisk, Map<String, Double> meanSoldByClass) {
    }

    public static Summary simulate(int capacity, List<FareClass> classes, int runs, long seed) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("capacity must be positive");
        }
        if (classes == null || classes.isEmpty()) {
            throw new IllegalArgumentException("at least one fare class is required");
        }
        if (runs <= 0) {
            throw new IllegalArgumentException("runs must be positive");
        }
        Random rng = new Random(seed);
        double[] revenues = new double[runs];
        double loadSum = 0;
        int sellOuts = 0;
        long emptySeatTotal = 0;
        int emptyRuns = 0;
        Map<String, Long> soldTotals = new LinkedHashMap<>();
        classes.forEach(c -> soldTotals.put(c.name(), 0L));

        for (int r = 0; r < runs; r++) {
            List<FareClass> requests = new ArrayList<>();
            for (FareClass c : classes) {
                int n = poisson(c.meanDemand(), rng);
                for (int i = 0; i < n; i++) {
                    requests.add(c);
                }
            }
            java.util.Collections.shuffle(requests, rng);

            int remaining = capacity;
            Map<String, Integer> sold = new LinkedHashMap<>();
            classes.forEach(c -> sold.put(c.name(), 0));
            double revenue = 0;
            for (FareClass req : requests) {
                if (remaining == 0) {
                    break;
                }
                if (req.bookingLimit() != null && sold.get(req.name()) >= req.bookingLimit()) {
                    continue;
                }
                sold.merge(req.name(), 1, Integer::sum);
                remaining--;
                revenue += req.fare();
            }

            revenues[r] = revenue;
            loadSum += (double) (capacity - remaining) / capacity;
            if (remaining == 0) {
                sellOuts++;
            } else {
                emptyRuns++;
                emptySeatTotal += remaining;
            }
            sold.forEach((name, n) -> soldTotals.merge(name, (long) n, Long::sum));
        }

        double[] sorted = revenues.clone();
        Arrays.sort(sorted);
        Map<String, Double> meanSold = new LinkedHashMap<>();
        soldTotals.forEach((name, total) -> meanSold.put(name, (double) total / runs));
        return new Summary(runs, percentile(sorted, 10), percentile(sorted, 50), percentile(sorted, 90),
                Arrays.stream(revenues).average().orElse(0), loadSum / runs, (double) sellOuts / runs,
                (double) emptySeatTotal / runs, (double) emptyRuns / runs, meanSold);
    }

    /**
     * EMSR-b protection level for two classes: the seats to hold for the high fare. Protect y seats where
     * P(high-fare demand &gt; y) = lowFare / highFare.
     */
    public static int protectionLevel(double highFare, double lowFare, double highMeanDemand) {
        if (!(highFare > 0) || !(lowFare > 0)) {
            throw new IllegalArgumentException("fares must be positive");
        }
        if (lowFare >= highFare) {
            throw new IllegalArgumentException("lowFare must be below highFare");
        }
        if (highMeanDemand < 0) {
            throw new IllegalArgumentException("highMeanDemand must be non-negative");
        }
        double target = 1.0 - lowFare / highFare;
        int y = 0;
        while (poissonCdf(y, highMeanDemand) < target) {
            y++;
        }
        return y;
    }

    static int poisson(double lambda, Random rng) {
        if (lambda < 0) {
            throw new IllegalArgumentException("lambda must be non-negative");
        }
        if (lambda == 0) {
            return 0;
        }
        if (lambda > 30) {
            return Math.max(0, (int) Math.round(lambda + Math.sqrt(lambda) * rng.nextGaussian()));
        }
        double limit = Math.exp(-lambda);
        int k = 0;
        double p = 1.0;
        while (true) {
            p *= rng.nextDouble();
            if (p <= limit) {
                return k;
            }
            k++;
        }
    }

    static double poissonCdf(int k, double lambda) {
        if (k < 0) {
            return 0;
        }
        double term = Math.exp(-lambda);
        double total = term;
        for (int i = 1; i <= k; i++) {
            term *= lambda / i;
            total += term;
        }
        return Math.min(total, 1.0);
    }

    /** Linear-interpolated percentile of an already sorted array; q in [0, 100]. */
    static double percentile(double[] sorted, double q) {
        if (sorted.length == 1) {
            return sorted[0];
        }
        double rank = q / 100.0 * (sorted.length - 1);
        int lo = (int) Math.floor(rank);
        int hi = (int) Math.ceil(rank);
        return sorted[lo] + (sorted[hi] - sorted[lo]) * (rank - lo);
    }
}
