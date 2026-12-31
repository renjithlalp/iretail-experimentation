package com.iretail.experimentation.core.ndc.experiment;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Locale;

/**
 * A pricing A/B experiment: shoppers who match the audience are split into TEST (who get {@code discountPercent} off)
 * and CONTROL (normal price), and revenue per shopper is compared between the two.
 *
 * <p>Every change bumps {@code version}; a change must name the version it was based on (optimistic locking), so two
 * admins, or a script and an admin, cannot silently overwrite each other.
 *
 * @param lifecycle   what the admin did: DRAFT, LAUNCHED or STOPPED. What it means today is {@link #status(LocalDate)}.
 * @param startDate   first day the experiment runs (inclusive)
 * @param endDate     last day the experiment runs (inclusive)
 * @param testPercent share of eligible shoppers put in TEST, 1 to 99
 * @param kind        the product it applies to: FLIGHT, HOTEL, TRANSFER, RENTAL, INSURANCE or ACTIVITY
 * @param origins     where the product starts (origin airport, city); empty for anywhere
 * @param destinations where it goes (destination airport); empty for anywhere
 * @param salt        a random value generated when the experiment is created and fixed for its life; part of every
 *                    bucket hash, so the same customer splits independently in different experiments. Empty for an
 *                    experiment created before salts existed (its buckets stay as they were).
 * @param fallbackHierarchy the priority order of bucketing identifiers for this experiment: if the first is missing
 *                    from a request, the next is used (for example USER_ID, then COOKIE_ID, then SESSION_ID)
 * @param mode        how shoppers are put in cohorts: DETERMINISTIC (hash of the identifier, the existing flow) or
 *                    PROBABILISTIC (a random draw, kept per shopper, analysed with Bayesian estimates). Null means
 *                    DETERMINISTIC, as for experiments created before modes existed.
 */
public record Experiment(
        String id,
        String name,
        String description,
        Lifecycle lifecycle,
        int version,
        LocalDate startDate,
        LocalDate endDate,
        int testPercent,
        String kind,
        List<String> origins,
        List<String> destinations,
        BigDecimal discountPercent,
        String metric,
        BigDecimal minimumEffectPercent,
        Instant createdAt,
        Instant updatedAt,
        Instant launchedAt,
        Instant stoppedAt,
        String salt,
        List<IdentifierType> fallbackHierarchy,
        Mode mode) {

    /** Experiment ids, and so their promotion codes, start with this: EXP-1, EXP-2... */
    public static final String ID_PREFIX = "EXP-";
    public static final String REVENUE_PER_SHOPPER = "REVENUE_PER_SHOPPER";
    public static final String CONVERSION_RATE = "CONVERSION_RATE";
    public static final List<String> METRICS = List.of(REVENUE_PER_SHOPPER, CONVERSION_RATE);
    /** Longest an experiment may run; longer tests drift with seasonality and are better split up. */
    public static final int MAX_DAYS = 90;

    public enum Lifecycle { DRAFT, LAUNCHED, STOPPED }

    /** What the experiment is doing on a given day. */
    public enum Status { DRAFT, SCHEDULED, RUNNING, COMPLETED, STOPPED }

    /**
     * DETERMINISTIC: a shopper's cohort is a hash of their identifier, so it is the same on any server with no storage.
     * PROBABILISTIC: a shopper's cohort is drawn at random when first seen and then kept, so repeat searches agree;
     * results are read with Bayesian estimates.
     */
    public enum Mode { DETERMINISTIC, PROBABILISTIC }

    public Experiment {
        origins = List.copyOf(origins);
        destinations = List.copyOf(destinations);
        salt = salt == null ? "" : salt;
        fallbackHierarchy = fallbackHierarchy == null || fallbackHierarchy.isEmpty()
                ? IdentifierType.DEFAULT_HIERARCHY : List.copyOf(fallbackHierarchy);
        mode = mode == null ? Mode.DETERMINISTIC : mode;
    }

    /** Whether shoppers are put in cohorts at random (kept per shopper) rather than by hash. */
    public boolean probabilistic() {
        return mode == Mode.PROBABILISTIC;
    }

    /** A new random salt: 16 bytes from a secure generator, as hex. */
    public static String newSalt() {
        byte[] b = new byte[16];
        new java.security.SecureRandom().nextBytes(b);
        return java.util.HexFormat.of().formatHex(b);
    }

    public Status status(LocalDate today) {
        return switch (lifecycle) {
            case DRAFT -> Status.DRAFT;
            case STOPPED -> Status.STOPPED;
            case LAUNCHED -> today.isBefore(startDate) ? Status.SCHEDULED
                    : today.isAfter(endDate) ? Status.COMPLETED : Status.RUNNING;
        };
    }

    /** The code on the price lines of TEST shoppers, so a discounted fare says why it is discounted. */
    public String promotionCode() {
        return id;
    }

    /** Whether a priced line is in this experiment's audience. */
    public boolean appliesTo(PricedLine context) {
        return kind.equals(context.kind())
                && (origins.isEmpty() || matches(origins, context.location()))
                && (destinations.isEmpty() || matches(destinations, context.toLocation()));
    }

    /** Whether the two experiments could price the same line on the same day, which would mix their effects. */
    public boolean overlaps(Experiment other) {
        return kind.equals(other.kind)
                && !startDate.isAfter(other.endDate) && !other.startDate.isAfter(endDate)
                && intersect(origins, other.origins) && intersect(destinations, other.destinations);
    }

    private static boolean matches(List<String> codes, String value) {
        return value != null && codes.contains(value.toUpperCase(Locale.ROOT));
    }

    private static boolean intersect(List<String> a, List<String> b) {
        return a.isEmpty() || b.isEmpty() || a.stream().anyMatch(b::contains);
    }

    /** What an admin sends to create or change an experiment. */
    public record Draft(String name, String description, LocalDate startDate, LocalDate endDate, Integer testPercent,
                        String kind, List<String> origins, List<String> destinations, BigDecimal discountPercent,
                        String metric, BigDecimal minimumEffectPercent, List<String> fallbackHierarchy, String mode) {

        /** A draft with the default mode (DETERMINISTIC). */
        public Draft(String name, String description, LocalDate startDate, LocalDate endDate, Integer testPercent,
                     String kind, List<String> origins, List<String> destinations, BigDecimal discountPercent,
                     String metric, BigDecimal minimumEffectPercent, List<String> fallbackHierarchy) {
            this(name, description, startDate, endDate, testPercent, kind, origins, destinations, discountPercent,
                    metric, minimumEffectPercent, fallbackHierarchy, null);
        }

        /** A draft with the default fallback hierarchy and mode. */
        public Draft(String name, String description, LocalDate startDate, LocalDate endDate, Integer testPercent,
                     String kind, List<String> origins, List<String> destinations, BigDecimal discountPercent,
                     String metric, BigDecimal minimumEffectPercent) {
            this(name, description, startDate, endDate, testPercent, kind, origins, destinations, discountPercent,
                    metric, minimumEffectPercent, null, null);
        }

        /** The hierarchy as identifier kinds; the default when none was given. */
        public List<IdentifierType> hierarchy() {
            return fallbackHierarchy == null || fallbackHierarchy.isEmpty() ? IdentifierType.DEFAULT_HIERARCHY
                    : fallbackHierarchy.stream().map(IdentifierType::parse).toList();
        }

        /** The mode of a validated draft; DETERMINISTIC when none was given. */
        public Mode assignmentMode() {
            return mode == null || mode.isBlank() ? Mode.DETERMINISTIC : Mode.valueOf(mode.trim().toUpperCase(Locale.ROOT));
        }

        /** The draft checked against {@link ExperimentSettings#DEFAULTS} and filled in with defaults. */
        public Draft validated() {
            return validated(ExperimentSettings.DEFAULTS);
        }

        /** The draft checked against the host's settings and filled in with defaults. */
        public Draft validated(ExperimentSettings settings) {
            ExperimentException.require(name != null && !name.isBlank() && name.trim().length() <= 80,
                    "name is required (at most 80 characters)");
            ExperimentException.require(description == null || description.length() <= 500,
                    "description is at most 500 characters");
            ExperimentException.require(startDate != null && endDate != null, "startDate and endDate are required");
            ExperimentException.require(!endDate.isBefore(startDate), "endDate cannot be before startDate");
            ExperimentException.require(ChronoUnit.DAYS.between(startDate, endDate) < MAX_DAYS,
                    "an experiment runs for at most " + MAX_DAYS + " days");
            int test = testPercent == null ? 50 : testPercent;
            ExperimentException.require(test >= 1 && test <= 99, "testPercent is 1 to 99");
            String k = kind == null || kind.isBlank() ? settings.defaultKind() : kind.trim().toUpperCase(Locale.ROOT);
            ExperimentException.require(settings.kinds().contains(k), "kind is one of " + String.join(", ", settings.kinds()));
            ExperimentException.require(discountPercent != null && discountPercent.signum() > 0
                            && discountPercent.compareTo(settings.maxDiscountPercent()) <= 0,
                    "discountPercent is more than 0 and at most " + settings.maxDiscountPercent());
            String m = metric == null || metric.isBlank() ? REVENUE_PER_SHOPPER : metric.trim().toUpperCase(Locale.ROOT);
            ExperimentException.require(METRICS.contains(m), "metric is one of " + String.join(", ", METRICS));
            BigDecimal mde = minimumEffectPercent == null ? BigDecimal.TEN : minimumEffectPercent;
            ExperimentException.require(mde.signum() >= 0 && mde.compareTo(new BigDecimal("100")) <= 0,
                    "minimumEffectPercent is 0 to 100");
            ExperimentException.require(fallbackHierarchy == null || fallbackHierarchy.size() <= IdentifierType.values().length,
                    "fallbackHierarchy lists each identifier at most once");
            List<IdentifierType> order = hierarchy();
            ExperimentException.require(order.stream().distinct().count() == order.size(),
                    "fallbackHierarchy lists each identifier at most once");
            Mode md = null;
            for (Mode candidate : Mode.values()) {
                if (mode == null || mode.isBlank() ? candidate == Mode.DETERMINISTIC
                        : candidate.name().equalsIgnoreCase(mode.trim())) {
                    md = candidate;
                }
            }
            ExperimentException.require(md != null, "mode is DETERMINISTIC or PROBABILISTIC");
            return new Draft(name.trim(), description == null ? "" : description.trim(), startDate, endDate, test, k,
                    codes(origins, "origins"), codes(destinations, "destinations"), discountPercent, m, mde,
                    order.stream().map(Enum::name).toList(), md.name());
        }

        private static List<String> codes(List<String> list, String label) {
            if (list == null) {
                return List.of();
            }
            ExperimentException.require(list.size() <= 50, label + " lists at most 50 codes");
            return list.stream().map(s -> s == null ? "" : s.trim().toUpperCase(Locale.ROOT)).peek(s ->
                    ExperimentException.require(s.matches("[A-Z0-9 -]{2,40}"), label + " are codes or names such as TRV or GOA")).distinct().toList();
        }
    }
}
