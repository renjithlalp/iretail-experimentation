package com.iretail.experimentation.core.ndc.experiment;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * The kinds of bucketing identifier: the pieces of information that recognise a customer, and the request headers each
 * is read from (the first valid header of a kind wins). An experiment's fallback hierarchy is a priority order of these
 * kinds; the first one the request carries is the one its customer is bucketed on.
 */
public enum IdentifierType {
    /** The signed-in customer. */
    USER_ID("x-user-id", "x-customer-id"),
    /** The browser's device or cookie id; {@code X-Shopper-Id} is the storefront's anonymous id, kept in a cookie. */
    COOKIE_ID("x-cookie-id", "x-device-id", "x-shopper-id"),
    /** The iPhone app's device identifier. */
    UDID("x-udid"),
    /** The Android app's device identifier (Settings.Secure.ANDROID_ID). */
    SSAID("x-ssaid"),
    /** The visit; it changes between visits, so it comes last. */
    SESSION_ID("x-session-id");

    /** UserID, then the device or cookie, then the session: used when an experiment names no hierarchy. */
    public static final List<IdentifierType> DEFAULT_HIERARCHY = List.of(USER_ID, COOKIE_ID, UDID, SSAID, SESSION_ID);

    private final List<String> headers;

    IdentifierType(String... headers) {
        this.headers = List.of(headers);
    }

    /** The request headers this identifier is read from (lower case), in order. */
    public List<String> headers() {
        return headers;
    }

    /** {@code USER_ID}, {@code userId}, {@code user-id}, {@code COOKIE}, {@code device}, {@code session}... */
    public static IdentifierType parse(String raw) {
        String s = raw == null ? "" : raw.trim().toUpperCase(Locale.ROOT).replace('-', '_').replace(' ', '_');
        switch (s) {
            case "USER", "USERID", "CUSTOMER", "CUSTOMER_ID" -> s = "USER_ID";
            case "COOKIE", "COOKIEID", "DEVICE", "DEVICE_ID", "SHOPPER", "SHOPPER_ID" -> s = "COOKIE_ID";
            case "SESSION", "SESSIONID" -> s = "SESSION_ID";
            default -> { }
        }
        for (IdentifierType t : values()) {
            if (t.name().equals(s)) {
                return t;
            }
        }
        throw new ExperimentException(ExperimentException.Reason.INVALID_REQUEST, "unknown bucketing identifier '" + raw
                + "'; use one of " + Arrays.toString(values()));
    }
}
