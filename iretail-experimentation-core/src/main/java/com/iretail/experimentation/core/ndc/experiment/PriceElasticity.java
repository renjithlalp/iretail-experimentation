package com.iretail.experimentation.core.ndc.experiment;

/**
 * How sensitive buying is to price, measured by a randomized price cut: CONTROL pays the normal fare and TEST pays
 * the discounted fare. The arc elasticity of the booking rate is
 *
 * <pre>
 *   E = ln(conversion_TEST / conversion_CONTROL) / ln(priceRatio)
 * </pre>
 *
 * where {@code priceRatio = 1 - discount} is below 1. A value below -1 means buying is elastic: a cut brings in more
 * buyers than it costs in price. The delta method gives the 95% interval of ln(ratio), which is then converted to the
 * elasticity scale. The interval is wide when the cohorts are small or few shoppers bought.
 *
 * @param elasticity the point estimate
 * @param ci95Low    lower end of the 95% interval
 * @param ci95High   upper end of the 95% interval
 * @param zScore     z statistic of the difference in conversion between TEST and CONTROL; near 0 means no clear effect
 */
public record PriceElasticity(double elasticity, double ci95Low, double ci95High, double zScore) {

    /**
     * @throws IllegalArgumentException if either arm has no shoppers, a buyer count is out of range, either arm has no
     *                                  buyers (the log is undefined), or the price ratio is not in (0, 1)
     */
    public static PriceElasticity of(long controlBuyers, long controlShoppers, long testBuyers, long testShoppers,
                                     double priceRatio) {
        if (!(priceRatio > 0 && priceRatio < 1)) {
            throw new IllegalArgumentException("priceRatio must be between 0 and 1 (TEST is the discounted arm)");
        }
        if (controlShoppers < 1 || testShoppers < 1) {
            throw new IllegalArgumentException("both arms need shoppers");
        }
        if (controlBuyers < 0 || controlBuyers > controlShoppers || testBuyers < 0 || testBuyers > testShoppers) {
            throw new IllegalArgumentException("buyers must be between 0 and the shoppers in each arm");
        }
        if (controlBuyers == 0 || testBuyers == 0) {
            throw new IllegalArgumentException("elasticity needs at least one buyer in each arm");
        }

        double qc = (double) controlBuyers / controlShoppers;
        double qt = (double) testBuyers / testShoppers;
        double logRatio = Math.log(qt / qc);
        double se = Math.sqrt((1 - qt) / (testShoppers * qt) + (1 - qc) / (controlShoppers * qc));
        double dLnPrice = Math.log(priceRatio); // negative
        double a = (logRatio - Stats.Z95 * se) / dLnPrice;
        double b = (logRatio + Stats.Z95 * se) / dLnPrice;
        return new PriceElasticity(logRatio / dLnPrice, Math.min(a, b), Math.max(a, b),
                se > 0 ? logRatio / se : Double.POSITIVE_INFINITY);
    }
}
