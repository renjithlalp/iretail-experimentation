package com.iretail.experimentation.core.ndc.experiment;

/**
 * What an experiment needs to know about one priced line to decide whether the line is in its audience. The host maps
 * its own pricing context to this (ndc-offer-design maps {@code RuleContext}).
 *
 * @param kind       what is sold, e.g. {@code FLIGHT} or {@code HOTEL}; one of {@link ExperimentSettings#kinds()}
 * @param location   where it starts: the origin airport, or the city; may be null
 * @param toLocation where it goes: the destination airport, a transfer's drop-off; may be null
 */
public record PricedLine(String kind, String location, String toLocation) {

    /** {@code FLIGHT BLR-TRV}: how the decision log describes the line. */
    public String describe() {
        String where = kind + " " + (location == null ? "" : location) + (toLocation == null ? "" : "-" + toLocation);
        return where.trim();
    }
}
