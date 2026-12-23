package com.iretail.experimentation.core.ndc.experiment;

/**
 * Times the steps of an experiment decision for the host's latency report. ndc-offer-design maps each
 * {@link ExperimentStage} to the {@code SearchStage} of the same name and opens a {@code LatencyTrace} span.
 */
@FunctionalInterface
public interface StageTimer {

    /** A timer that measures nothing. */
    StageTimer NONE = stage -> Span.NONE;

    /** Starts timing a step; the span is closed when the step ends. */
    Span start(ExperimentStage stage);

    /** One timed step. */
    @FunctionalInterface
    interface Span extends AutoCloseable {
        Span NONE = () -> { };

        @Override
        void close();
    }
}
