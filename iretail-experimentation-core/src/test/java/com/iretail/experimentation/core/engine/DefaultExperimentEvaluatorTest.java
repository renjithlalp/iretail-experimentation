package com.iretail.experimentation.core.engine;

import static org.assertj.core.api.Assertions.assertThat;

import com.iretail.experimentation.core.api.Assignment;
import com.iretail.experimentation.core.api.Assignment.Reason;
import com.iretail.experimentation.core.api.Context;
import com.iretail.experimentation.core.api.Experiment;
import com.iretail.experimentation.core.api.Variant;
import com.iretail.experimentation.core.config.InMemoryExperimentRepository;
import com.iretail.experimentation.core.spi.MetricsSink;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class DefaultExperimentEvaluatorTest {

    private final InMemoryExperimentRepository repository = new InMemoryExperimentRepository();
    private final DefaultExperimentEvaluator evaluator =
            new DefaultExperimentEvaluator(repository, new DeterministicBucketer(), MetricsSink.NOOP);

    @Test
    void unknownExperimentFallsBackToDefaultVariant() {
        Assignment result = evaluator.evaluate("missing", new Context("u1", Map.of()));

        assertThat(result.reason()).isEqualTo(Reason.UNKNOWN_EXPERIMENT);
        assertThat(result.variantOrDefault("control")).isEqualTo("control");
    }

    @Test
    void disabledExperimentIsNotAssigned() {
        repository.save(new Experiment("exp", false, List.of(new Variant("a", 1)), Map.of()));

        assertThat(evaluator.evaluate("exp", new Context("u1", Map.of())).reason()).isEqualTo(Reason.DISABLED);
    }

    @Test
    void targetingMismatchIsNotAssigned() {
        repository.save(new Experiment("exp", true, List.of(new Variant("a", 1)), Map.of("country", "IN")));

        Assignment result = evaluator.evaluate("exp", new Context("u1", Map.of("country", "US")));

        assertThat(result.reason()).isEqualTo(Reason.NOT_TARGETED);
    }

    @Test
    void assignmentIsDeterministicPerSubject() {
        repository.save(new Experiment("exp", true, List.of(new Variant("a", 1), new Variant("b", 1)), Map.of()));

        String first = evaluator.evaluate("exp", new Context("user-42", Map.of())).variantKey();
        for (int i = 0; i < 100; i++) {
            assertThat(evaluator.evaluate("exp", new Context("user-42", Map.of())).variantKey()).isEqualTo(first);
        }
    }

    @Test
    void trafficSplitsRoughlyByWeight() {
        repository.save(new Experiment("exp", true, List.of(new Variant("control", 1), new Variant("treatment", 1)), Map.of()));

        long treatment = 0;
        int subjects = 10_000;
        for (int i = 0; i < subjects; i++) {
            if ("treatment".equals(evaluator.evaluate("exp", new Context("subject-" + i, Map.of())).variantKey())) {
                treatment++;
            }
        }

        assertThat(treatment).isBetween(4_500L, 5_500L);
    }

    @Test
    void zeroWeightVariantIsNeverAssigned() {
        repository.save(new Experiment("exp", true, List.of(new Variant("off", 0), new Variant("on", 1)), Map.of()));

        for (int i = 0; i < 500; i++) {
            assertThat(evaluator.evaluate("exp", new Context("s" + i, Map.of())).variantKey()).isEqualTo("on");
        }
    }

    @Test
    void allZeroWeightsReportsNoVariants() {
        repository.save(new Experiment("exp", true, List.of(new Variant("a", 0)), Map.of()));

        assertThat(evaluator.evaluate("exp", new Context("u1", Map.of())).reason()).isEqualTo(Reason.NO_VARIANTS);
    }
}
