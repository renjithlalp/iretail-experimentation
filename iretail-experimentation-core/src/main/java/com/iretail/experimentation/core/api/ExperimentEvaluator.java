package com.iretail.experimentation.core.api;

/** Entry point of the evaluation engine. Never throws for missing data; see {@link Assignment.Reason}. */
public interface ExperimentEvaluator {

    Assignment evaluate(String experimentKey, Context context);
}
