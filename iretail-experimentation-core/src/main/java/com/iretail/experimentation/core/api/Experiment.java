package com.iretail.experimentation.core.api;

import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Experiment definition. {@code targeting} is an exact-match attribute map:
 * a context is eligible only if every entry matches its attributes.
 */
public record Experiment(String key, boolean enabled, List<Variant> variants, Map<String, String> targeting) {

    public Experiment {
        if (key == null || key.isBlank()) {
            throw new IllegalArgumentException("experiment key must not be blank");
        }
        variants = List.copyOf(Objects.requireNonNull(variants, "variants"));
        if (variants.stream().map(Variant::key).distinct().count() != variants.size()) {
            throw new IllegalArgumentException("duplicate variant keys in experiment " + key);
        }
        targeting = targeting == null ? Map.of() : Map.copyOf(targeting);
    }

    public Experiment withEnabled(boolean value) {
        return new Experiment(key, value, variants, targeting);
    }

    public Experiment withVariants(List<Variant> newVariants) {
        return new Experiment(key, enabled, newVariants, targeting);
    }

    public int totalWeight() {
        return variants.stream().mapToInt(Variant::weight).sum();
    }
}
