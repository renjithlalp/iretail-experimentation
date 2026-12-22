package com.iretail.experimentation.core.api;

/** Outcome of evaluating one experiment for one context. */
public record Assignment(String experimentKey, String variantKey, Reason reason) {

    public enum Reason { ASSIGNED, UNKNOWN_EXPERIMENT, DISABLED, NOT_TARGETED, NO_VARIANTS }

    public static Assignment notAssigned(String experimentKey, Reason reason) {
        return new Assignment(experimentKey, null, reason);
    }

    public boolean assigned() {
        return reason == Reason.ASSIGNED;
    }

    /** Fallback behaviour: callers supply the default variant used when no assignment was made. */
    public String variantOrDefault(String defaultVariant) {
        return assigned() ? variantKey : defaultVariant;
    }
}
