package com.iretail.experimentation.core.engine;

import com.iretail.experimentation.core.api.Assignment;
import com.iretail.experimentation.core.api.Assignment.Reason;
import com.iretail.experimentation.core.api.Context;
import com.iretail.experimentation.core.api.Experiment;
import com.iretail.experimentation.core.api.ExperimentEvaluator;
import com.iretail.experimentation.core.api.Variant;
import com.iretail.experimentation.core.spi.ExperimentRepository;
import com.iretail.experimentation.core.spi.MetricsSink;
import java.util.Objects;
import java.util.Optional;

public final class DefaultExperimentEvaluator implements ExperimentEvaluator {

    private final ExperimentRepository repository;
    private final DeterministicBucketer bucketer;
    private final MetricsSink metrics;

    public DefaultExperimentEvaluator(ExperimentRepository repository, DeterministicBucketer bucketer, MetricsSink metrics) {
        this.repository = Objects.requireNonNull(repository, "repository");
        this.bucketer = Objects.requireNonNull(bucketer, "bucketer");
        this.metrics = Objects.requireNonNull(metrics, "metrics");
    }

    @Override
    public Assignment evaluate(String experimentKey, Context context) {
        Assignment result = decide(experimentKey, context);
        metrics.onAssignment(result);
        return result;
    }

    private Assignment decide(String experimentKey, Context context) {
        Optional<Experiment> found = repository.findByKey(experimentKey);
        if (found.isEmpty()) {
            return Assignment.notAssigned(experimentKey, Reason.UNKNOWN_EXPERIMENT);
        }
        Experiment experiment = found.get();
        if (!experiment.enabled()) {
            return Assignment.notAssigned(experimentKey, Reason.DISABLED);
        }
        if (!TargetingRules.matches(experiment.targeting(), context.attributes())) {
            return Assignment.notAssigned(experimentKey, Reason.NOT_TARGETED);
        }
        int totalWeight = experiment.totalWeight();
        if (totalWeight <= 0) {
            return Assignment.notAssigned(experimentKey, Reason.NO_VARIANTS);
        }

        // Scale the bucket onto [0, totalWeight) and walk the cumulative weights.
        long point = (long) bucketer.bucket(experimentKey, context.subjectId()) * totalWeight / DeterministicBucketer.BUCKETS;
        long cumulative = 0;
        for (Variant variant : experiment.variants()) {
            cumulative += variant.weight();
            if (point < cumulative) {
                return new Assignment(experimentKey, variant.key(), Reason.ASSIGNED);
            }
        }
        return Assignment.notAssigned(experimentKey, Reason.NO_VARIANTS);
    }
}
