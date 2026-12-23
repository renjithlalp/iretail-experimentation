package com.iretail.experimentation.core.ndc;

import com.iretail.experimentation.core.api.Assignment;
import com.iretail.experimentation.core.api.Assignment.Reason;
import com.iretail.experimentation.core.api.Context;
import com.iretail.experimentation.core.api.ExperimentEvaluator;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Evaluates ndc-offer experiments through {@link NdcExperimentRules}, so the cohort returned here is the cohort pricing
 * uses for the same shopper, provided the rules are the library's own.
 *
 * <ul>
 *   <li>{@code experimentKey}: the ndc experiment id, e.g. {@code EXP-1}.</li>
 *   <li>{@code context.subjectId}: the identifier the experiment buckets on (the value its fallback hierarchy resolves
 *       to, e.g. the cookie id). The caller resolves it; this adapter does not read request headers.</li>
 *   <li>{@code context.attributes}: the priced line, as {@link #ATTR_KIND}, {@link #ATTR_LOCATION} and
 *       {@link #ATTR_TO_LOCATION}. Build with {@link #context}.</li>
 * </ul>
 *
 * <p>Read-only: it does not enrol the shopper, write the decision log, or apply the capacity cap. Enrolment stays with
 * ndc-offer pricing. Variants returned are {@code TEST} and {@code CONTROL}.
 */
public final class NdcExperimentEvaluator implements ExperimentEvaluator {

    public static final String ATTR_KIND = "kind";
    public static final String ATTR_LOCATION = "location";
    public static final String ATTR_TO_LOCATION = "toLocation";
    public static final String TEST = "TEST";
    public static final String CONTROL = "CONTROL";

    private final NdcExperimentRules rules;

    public NdcExperimentEvaluator(NdcExperimentRules rules) {
        this.rules = Objects.requireNonNull(rules, "rules");
    }

    /** A context for one shopper and one priced line. */
    public static Context context(String bucketingId, String kind, String location, String toLocation) {
        Map<String, String> attributes = new HashMap<>();
        attributes.put(ATTR_KIND, kind);
        if (location != null) {
            attributes.put(ATTR_LOCATION, location);
        }
        if (toLocation != null) {
            attributes.put(ATTR_TO_LOCATION, toLocation);
        }
        return new Context(bucketingId, attributes);
    }

    @Override
    public Assignment evaluate(String experimentKey, Context context) {
        NdcExperimentRules.Line line = new NdcExperimentRules.Line(
                context.attributes().get(ATTR_KIND),
                context.attributes().get(ATTR_LOCATION),
                context.attributes().get(ATTR_TO_LOCATION));
        NdcExperimentRules.Decision decision = rules.decide(experimentKey, context.subjectId(), line);
        if (decision.reason() != Reason.ASSIGNED) {
            return Assignment.notAssigned(experimentKey, decision.reason());
        }
        return new Assignment(experimentKey, decision.variantKey(), Reason.ASSIGNED);
    }
}
