package com.iretail.experimentation.core.ndc;

import com.iretail.experimentation.core.api.Assignment.Reason;

/**
 * The ndc-offer experiment rules as the core sees them: decide one shopper's cohort in one experiment for one priced
 * line. Core owns this port; the implementation wraps the ndc-experiment library and lives outside core, so core has
 * no compile-time dependency on the library.
 */
public interface NdcExperimentRules {

    /** The cohort decision for one shopper. {@code variantKey} is set only when the reason is {@code ASSIGNED}. */
    Decision decide(String experimentKey, String bucketingId, Line line);

    /** A priced line, as the rules see it. {@code location} and {@code toLocation} may be null. */
    record Line(String kind, String location, String toLocation) {
    }

    /** Why the shopper was or was not assigned, and the variant when assigned. */
    record Decision(Reason reason, String variantKey) {

        public static Decision notAssigned(Reason reason) {
            return new Decision(reason, null);
        }

        public static Decision assigned(String variantKey) {
            return new Decision(Reason.ASSIGNED, variantKey);
        }
    }
}
