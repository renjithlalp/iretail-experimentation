package com.iretail.experimentation.core.spi;

import com.iretail.experimentation.core.api.Assignment;

/** Receives every evaluation decision (for exposure logging and dashboards). */
@FunctionalInterface
public interface MetricsSink {

    MetricsSink NOOP = assignment -> { };

    void onAssignment(Assignment assignment);
}
