package com.iretail.experimentation.admin.api;

/** Admin failure carrying the HTTP status the web layer should return. */
public class ExperimentAdminException extends RuntimeException {

    private final int status;

    public ExperimentAdminException(int status, String message) {
        super(message);
        this.status = status;
    }

    public int status() {
        return status;
    }

    public static ExperimentAdminException badRequest(String message) {
        return new ExperimentAdminException(400, message);
    }

    public static ExperimentAdminException notFound(String message) {
        return new ExperimentAdminException(404, message);
    }

    public static ExperimentAdminException conflict(String message) {
        return new ExperimentAdminException(409, message);
    }
}
