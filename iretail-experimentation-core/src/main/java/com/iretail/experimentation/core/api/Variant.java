package com.iretail.experimentation.core.api;

/** A named arm of an experiment; traffic share is proportional to {@code weight}. */
public record Variant(String key, int weight) {

    public Variant {
        if (key == null || key.isBlank()) {
            throw new IllegalArgumentException("variant key must not be blank");
        }
        if (weight < 0) {
            throw new IllegalArgumentException("weight must be >= 0 for variant " + key);
        }
    }
}
