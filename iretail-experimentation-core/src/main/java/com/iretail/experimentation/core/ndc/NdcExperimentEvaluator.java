package com.iretail.experimentation.core.ndc;

import com.example.ndc.experiment.Bucketing;
import com.example.ndc.experiment.Experiment;
import com.example.ndc.experiment.ExperimentException;
import com.example.ndc.experiment.ExperimentService;
import com.example.ndc.experiment.PricedLine;
import com.iretail.experimentation.core.api.Assignment;
import com.iretail.experimentation.core.api.Assignment.Reason;
import com.iretail.experimentation.core.api.Context;
import com.iretail.experimentation.core.api.ExperimentEvaluator;
import java.util.Map;
import java.util.Objects;

/**
 * Evaluates ndc-offer experiments with the ndc-experiment library's own rules, so the cohort returned here is the
 * cohort pricing uses for the same shopper.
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

    private final ExperimentService experiments;

    public NdcExperimentEvaluator(ExperimentService experiments) {
        this.experiments = Objects.requireNonNull(experiments, "experiments");
    }

    /** A context for one shopper and one priced line. */
    public static Context context(String bucketingId, String kind, String location, String toLocation) {
        Map<String, String> attributes = new java.util.HashMap<>();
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
        Experiment experiment;
        try {
            experiment = experiments.get(experimentKey);
        } catch (ExperimentException notFound) {
            return Assignment.notAssigned(experimentKey, Reason.UNKNOWN_EXPERIMENT);
        }
        if (experiments.status(experiment) != Experiment.Status.RUNNING) {
            return Assignment.notAssigned(experimentKey, Reason.DISABLED);
        }
        PricedLine line = new PricedLine(
                context.attributes().get(ATTR_KIND),
                context.attributes().get(ATTR_LOCATION),
                context.attributes().get(ATTR_TO_LOCATION));
        if (!experiment.appliesTo(line)) {
            return Assignment.notAssigned(experimentKey, Reason.NOT_TARGETED);
        }
        String variant = Bucketing.assign(experiment, context.subjectId()).name();
        return new Assignment(experimentKey, variant, Reason.ASSIGNED);
    }
}
