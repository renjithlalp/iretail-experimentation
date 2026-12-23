package com.iretail.experimentation.core.ndc.experiment;

import java.math.BigDecimal;
import java.util.List;

/**
 * The host's rules an experiment draft is checked against.
 *
 * @param kinds              the kinds of product an experiment may target (first match of {@link PricedLine#kind()})
 * @param defaultKind        the kind used when a draft names none; must be one of {@code kinds}
 * @param maxDiscountPercent the largest discount an experiment may give (a draft's {@code discountPercent} cap)
 */
public record ExperimentSettings(List<String> kinds, String defaultKind, BigDecimal maxDiscountPercent) {

    /** The product kinds and the 25% cap of ndc-offer-design. */
    public static final ExperimentSettings DEFAULTS = new ExperimentSettings(
            List.of("FLIGHT", "HOTEL", "TRANSFER", "RENTAL", "INSURANCE", "ACTIVITY"), "FLIGHT", new BigDecimal("25"));

    public ExperimentSettings {
        kinds = List.copyOf(kinds);
        if (kinds.isEmpty() || !kinds.contains(defaultKind)) {
            throw new IllegalArgumentException("defaultKind " + defaultKind + " must be one of " + kinds);
        }
        if (maxDiscountPercent == null || maxDiscountPercent.signum() <= 0) {
            throw new IllegalArgumentException("maxDiscountPercent must be more than 0");
        }
    }
}
