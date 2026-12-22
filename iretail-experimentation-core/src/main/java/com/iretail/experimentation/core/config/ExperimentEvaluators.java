package com.iretail.experimentation.core.config;

import com.iretail.experimentation.core.api.Context;
import com.iretail.experimentation.core.api.ExperimentEvaluator;
import com.iretail.experimentation.core.engine.DefaultExperimentEvaluator;
import com.iretail.experimentation.core.engine.DeterministicBucketer;
import com.iretail.experimentation.core.spi.ExperimentRepository;
import com.iretail.experimentation.core.spi.MetricsSink;
import com.iretail.experimentation.core.spi.OfferBridge;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/** Plain-Java wiring (no Spring). Spring applications can call this from their own @Bean methods. */
public final class ExperimentEvaluators {

    private ExperimentEvaluators() {
    }

    public static Builder builder() {
        return new Builder();
    }

    /**
     * Adds offer-derived attributes to the context. Attributes already on the context win,
     * so callers can override anything the bridge reports.
     */
    public static Context enrich(Context context, OfferBridge bridge) {
        Map<String, String> merged = new HashMap<>(bridge.attributesFor(context.subjectId()));
        merged.putAll(context.attributes());
        return new Context(context.subjectId(), merged);
    }

    public static final class Builder {

        private ExperimentRepository repository;
        private MetricsSink metrics = MetricsSink.NOOP;
        private DeterministicBucketer bucketer = new DeterministicBucketer();

        public Builder repository(ExperimentRepository repository) {
            this.repository = repository;
            return this;
        }

        public Builder metrics(MetricsSink metrics) {
            this.metrics = metrics;
            return this;
        }

        public Builder bucketer(DeterministicBucketer bucketer) {
            this.bucketer = bucketer;
            return this;
        }

        public ExperimentEvaluator build() {
            Objects.requireNonNull(repository, "repository is required");
            return new DefaultExperimentEvaluator(repository, bucketer, metrics);
        }
    }
}
