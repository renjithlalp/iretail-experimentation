package com.iretail.experimentation.core.ndc.experiment;

/** The few statistics the results need: normal CDF and chi-square (1 degree of freedom) p-values. */
final class Stats {

    static final double Z95 = 1.959963984540054;

    private Stats() {
    }

    /** P(Z &lt;= z) for a standard normal Z (Abramowitz and Stegun 7.1.26, error under 1.5e-7). */
    static double normalCdf(double z) {
        return 0.5 * (1 + erf(z / Math.sqrt(2)));
    }

    /** Two-sided p-value of a z statistic. */
    static double twoSidedP(double z) {
        return Math.min(1, 2 * (1 - normalCdf(Math.abs(z))));
    }

    /** p-value of a chi-square statistic with one degree of freedom. */
    static double chiSquare1P(double chi2) {
        return twoSidedP(Math.sqrt(Math.max(0, chi2)));
    }

    static double erf(double x) {
        double sign = Math.signum(x);
        x = Math.abs(x);
        double t = 1 / (1 + 0.3275911 * x);
        double y = 1 - (((((1.061405429 * t - 1.453152027) * t) + 1.421413741) * t - 0.284496736) * t + 0.254829592)
                * t * Math.exp(-x * x);
        return sign * y;
    }

    /** Running mean and variance of one sample (Welford). */
    static final class Sample {
        private long n;
        private double mean;
        private double m2;

        void add(double x) {
            n++;
            double d = x - mean;
            mean += d / n;
            m2 += d * (x - mean);
        }

        long n() {
            return n;
        }

        double mean() {
            return mean;
        }

        /** Sample variance (n - 1); 0 below two values. */
        double variance() {
            return n < 2 ? 0 : m2 / (n - 1);
        }
    }
}
