package com.iretail.experimentation.core.ndc.experiment;

/**
 * A request the experiment service refuses. The {@link Reason} names match the host's error codes of the same meaning,
 * so the host can map one to the other by name (ndc-offer-design maps them to {@code ErrorCode} and an HTTP status).
 */
public class ExperimentException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    /** Why the request was refused. */
    public enum Reason {
        /** The input is malformed or out of range (HTTP 400). */
        INVALID_REQUEST,
        /** No experiment has that id (HTTP 404). */
        NOT_FOUND,
        /** The experiment is in the wrong state for the request, or the version sent is stale (HTTP 409). */
        INVALID_STATE
    }

    private final Reason reason;

    public ExperimentException(Reason reason, String message) {
        super(message);
        this.reason = reason;
    }

    public Reason reason() {
        return reason;
    }

    @Override
    public String toString() {
        return "ExperimentException[" + reason + "]: " + getMessage();
    }

    /** Throws INVALID_REQUEST unless the condition holds. */
    static void require(boolean condition, String message) {
        if (!condition) {
            throw new ExperimentException(Reason.INVALID_REQUEST, message);
        }
    }
}
