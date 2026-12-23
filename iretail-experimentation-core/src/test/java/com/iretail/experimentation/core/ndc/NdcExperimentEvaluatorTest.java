package com.iretail.experimentation.core.ndc;

import static org.assertj.core.api.Assertions.assertThat;

import com.iretail.experimentation.core.api.Assignment;
import com.iretail.experimentation.core.api.Assignment.Reason;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

class NdcExperimentEvaluatorTest {

    /** Rules that answer from a table, so the adapter is tested without the ndc library. */
    private static final class FakeRules implements NdcExperimentRules {
        final Map<String, Reason> reasons = new HashMap<>();
        String lastBucketingId;
        Line lastLine;

        @Override
        public Decision decide(String experimentKey, String bucketingId, Line line) {
            lastBucketingId = bucketingId;
            lastLine = line;
            Reason reason = reasons.getOrDefault(experimentKey, Reason.UNKNOWN_EXPERIMENT);
            return reason == Reason.ASSIGNED ? Decision.assigned("TEST") : Decision.notAssigned(reason);
        }
    }

    private final FakeRules rules = new FakeRules();
    private final NdcExperimentEvaluator evaluator = new NdcExperimentEvaluator(rules);

    @Test
    void unknownExperimentIsReportedAsNotAssigned() {
        Assignment a = evaluator.evaluate("EXP-9", NdcExperimentEvaluator.context("s1", "FLIGHT", "BLR", "DEL"));

        assertThat(a.reason()).isEqualTo(Reason.UNKNOWN_EXPERIMENT);
        assertThat(a.variantKey()).isNull();
    }

    @Test
    void disabledAndNotTargetedReasonsPassThrough() {
        rules.reasons.put("EXP-2", Reason.DISABLED);
        rules.reasons.put("EXP-3", Reason.NOT_TARGETED);

        assertThat(evaluator.evaluate("EXP-2", NdcExperimentEvaluator.context("s1", "FLIGHT", "BLR", "DEL")).reason())
                .isEqualTo(Reason.DISABLED);
        assertThat(evaluator.evaluate("EXP-3", NdcExperimentEvaluator.context("s1", "HOTEL", "BLR", null)).reason())
                .isEqualTo(Reason.NOT_TARGETED);
    }

    @Test
    void assignedShopperGetsTheRulesVariant() {
        rules.reasons.put("EXP-1", Reason.ASSIGNED);

        Assignment a = evaluator.evaluate("EXP-1", NdcExperimentEvaluator.context("cookie-7", "FLIGHT", "BLR", "DEL"));

        assertThat(a.reason()).isEqualTo(Reason.ASSIGNED);
        assertThat(a.variantKey()).isEqualTo(NdcExperimentEvaluator.TEST);
        assertThat(rules.lastBucketingId).isEqualTo("cookie-7");
    }

    @Test
    void contextCarriesThePricedLineToTheRules() {
        rules.reasons.put("EXP-1", Reason.NOT_TARGETED);

        evaluator.evaluate("EXP-1", NdcExperimentEvaluator.context("s1", "FLIGHT", "BLR", null));

        assertThat(rules.lastLine).isEqualTo(new NdcExperimentRules.Line("FLIGHT", "BLR", null));
    }
}
