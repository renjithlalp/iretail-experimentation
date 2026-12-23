package com.iretail.experimentation.core.ndc.experiment;

import java.math.BigDecimal;

/**
 * The discount a TEST shopper gets on a priced line. The host turns it into its own promotion type
 * (ndc-offer-design: {@code new Promotion(t.code(), t.percent())}).
 *
 * @param code    the experiment id, e.g. {@code EXP-3}, so a discounted line says why (see
 *                {@link ExperimentService#isTreatment})
 * @param percent the percentage taken off
 */
public record Treatment(String code, BigDecimal percent) {
}
