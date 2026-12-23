package com.iretail.experimentation.core.ndc.experiment;

/**
 * The timed steps of deciding a shopper's cohort, in the order they run. The names are the same as the host's search
 * stages for the same work (ndc-offer-design's {@code SearchStage}), so a host can map them by name.
 */
public enum ExperimentStage {
    /** Find the running experiments. */
    EXPERIMENT_LOOKUP,
    /** Evaluate whether the line is in the experiment's audience. */
    ELIGIBILITY,
    /** Walk the experiment's fallback hierarchy to the identifier to bucket on. */
    RESOLVE_BUCKETING_ID,
    /** SHA-256 of the experiment id, its salt and the identifier. */
    CALCULATE_BUCKET,
    /** TEST or CONTROL from the bucket. */
    ASSIGN_COHORT,
    /** Record the enrolment. */
    PERSIST_ENROLMENT,
    /** Write the decision to the decision log. */
    DECISION_LOG
}
