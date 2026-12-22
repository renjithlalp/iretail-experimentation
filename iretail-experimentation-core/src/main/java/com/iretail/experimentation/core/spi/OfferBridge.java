package com.iretail.experimentation.core.spi;

import java.util.Map;

/**
 * Anti-corruption port for the non-Spring ndc-offer library. An adapter implements this and
 * returns neutral attributes (e.g. {@code "segment" -> "gold"}) so that core never sees offer types.
 */
@FunctionalInterface
public interface OfferBridge {

    /** Attributes derived from offer data for a subject. Return an empty map when data is absent. */
    Map<String, String> attributesFor(String subjectId);

    OfferBridge NONE = subjectId -> Map.of();
}
