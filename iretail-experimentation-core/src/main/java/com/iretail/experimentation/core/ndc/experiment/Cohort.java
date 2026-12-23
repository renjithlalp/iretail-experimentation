package com.iretail.experimentation.core.ndc.experiment;

/** The two arms of an A/B experiment. TEST gets the treatment; CONTROL sees the normal price. */
public enum Cohort {
    TEST,
    CONTROL
}
