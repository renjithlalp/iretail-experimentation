package com.iretail.experimentation.core.ndc.experiment;

import java.util.Collections;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.regex.Pattern;

/**
 * Who is shopping in the request being served, so pricing (which only sees a {@link PricedLine}) can put the customer
 * in an experiment cohort. The HTTP layer reads the request's bucketing identifiers once, by kind
 * ({@link IdentifierType}: user id, device or cookie id, UDID, SSAID, session); pricing runs on the same thread, so it
 * can read them here.
 *
 * <p>Which identifier a customer is bucketed on is decided per experiment, by its fallback hierarchy: the first kind in
 * the experiment's priority order that the request carries ({@link #resolve}). If one is missing, the next is used.
 */
public final class ShopperContext {

    /** The storefront's anonymous shopper id header, a {@link IdentifierType#COOKIE_ID}. */
    public static final String HEADER = "X-Shopper-Id";
    /** The response header that tells the caller which cohort it was put in, e.g. {@code EXP-1=TEST}. */
    public static final String COHORTS_HEADER = "X-Experiment-Cohorts";

    private static final Pattern VALID = Pattern.compile("[A-Za-z0-9._:-]{1,100}");
    private static final ThreadLocal<State> CURRENT = new ThreadLocal<>();

    /** The identifier an experiment buckets the customer on, and which kind it is. */
    public record Resolved(IdentifierType type, String value) {
    }

    private static final class State {
        final Map<IdentifierType, String> ids;
        final Map<String, Cohort> assignments = new LinkedHashMap<>();
        final Set<String> decided = new HashSet<>();

        State(Map<IdentifierType, String> ids) {
            this.ids = ids;
        }
    }

    private ShopperContext() {
    }

    // ---- request lifecycle ------------------------------------------------------------------------------------

    /**
     * Starts serving a request: reads every bucketing identifier it carries from its headers (names in lower case),
     * the first valid header of each kind. Malformed values are ignored.
     */
    public static void begin(Map<String, String> lowerCaseHeaders) {
        Map<IdentifierType, String> ids = new EnumMap<>(IdentifierType.class);
        for (IdentifierType type : IdentifierType.values()) {
            for (String header : type.headers()) {
                String v = valid(lowerCaseHeaders.get(header));
                if (v != null) {
                    ids.put(type, v);
                    break;
                }
            }
        }
        CURRENT.set(new State(ids));
    }

    /** Starts serving a request for this shopper (a device/cookie id). Missing or malformed means no identifier. */
    public static void begin(String rawKey) {
        Map<IdentifierType, String> ids = new EnumMap<>(IdentifierType.class);
        String key = valid(rawKey);
        if (key != null) {
            ids.put(IdentifierType.COOKIE_ID, key);
        }
        CURRENT.set(new State(ids));
    }

    /** Ends the request and returns the cohorts the customer was put in while it was served. */
    public static Map<String, Cohort> end() {
        State s = CURRENT.get();
        CURRENT.remove();
        return s == null ? Map.of() : Collections.unmodifiableMap(s.assignments);
    }

    /** Whether a customer's request is being served on this thread (pricing in jobs has none). */
    public static boolean active() {
        return CURRENT.get() != null;
    }

    /** Every identifier of the request being served, by kind. */
    public static Map<IdentifierType, String> identifiers() {
        State s = CURRENT.get();
        return s == null ? Map.of() : Collections.unmodifiableMap(s.ids);
    }

    /**
     * Walks a fallback hierarchy: the first kind of identifier the request carries, or null when it carries none of
     * them (or no request is being served).
     */
    public static Resolved resolve(List<IdentifierType> hierarchy) {
        State s = CURRENT.get();
        if (s == null) {
            return null;
        }
        for (IdentifierType type : hierarchy) {
            String v = s.ids.get(type);
            if (v != null) {
                return new Resolved(type, v);
            }
        }
        return null;
    }

    /** The identifier the default hierarchy picks (user id, device/cookie, UDID, SSAID, session), or null. */
    public static String current() {
        Resolved r = resolve(IdentifierType.DEFAULT_HIERARCHY);
        return r == null ? null : r.value();
    }

    /** Runs {@code work} as this shopper (a device/cookie id), outside the HTTP layer (tests, jobs). */
    public static <T> T callAs(String shopperKey, Callable<T> work) throws Exception {
        State outer = CURRENT.get();
        begin(shopperKey);
        try {
            return work.call();
        } finally {
            if (outer == null) {
                CURRENT.remove();
            } else {
                CURRENT.set(outer);
            }
        }
    }

    private static String valid(String raw) {
        String key = raw == null ? null : raw.trim();
        return key != null && VALID.matcher(key).matches() ? key : null;
    }

    static void noteAssignment(String experimentId, Cohort cohort) {
        State s = CURRENT.get();
        if (s != null) {
            s.assignments.putIfAbsent(experimentId, cohort);
        }
    }

    /** The cohort the customer was already put in during this request, or null. */
    static Cohort assignment(String experimentId) {
        State s = CURRENT.get();
        return s == null ? null : s.assignments.get(experimentId);
    }

    /**
     * Marks the experiment as decided for this request and says whether it was the first time, so the decision is
     * taken (and logged) once per request, not once per priced line. True outside a request.
     */
    static boolean firstDecision(String experimentId) {
        State s = CURRENT.get();
        return s == null || s.decided.add(experimentId);
    }

    /** {@code EXP-1=TEST,EXP-2=CONTROL}, for the response header. */
    public static String headerValue(Map<String, Cohort> assignments) {
        StringBuilder sb = new StringBuilder();
        assignments.forEach((id, c) -> sb.append(sb.isEmpty() ? "" : ",").append(id).append('=').append(c));
        return sb.toString();
    }
}
