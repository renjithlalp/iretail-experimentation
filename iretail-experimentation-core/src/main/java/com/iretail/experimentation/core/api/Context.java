package com.iretail.experimentation.core.api;

import java.util.Map;

/**
 * Neutral evaluation input: who is being bucketed and the attributes used for targeting.
 * Retail/offer specifics must be translated into attributes at the adapter boundary.
 */
public record Context(String subjectId, Map<String, String> attributes) {

    public Context {
        if (subjectId == null || subjectId.isBlank()) {
            throw new IllegalArgumentException("subjectId is required");
        }
        attributes = attributes == null ? Map.of() : Map.copyOf(attributes);
    }
}
