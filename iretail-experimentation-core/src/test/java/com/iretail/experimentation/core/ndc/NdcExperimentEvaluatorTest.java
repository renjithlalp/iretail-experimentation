package com.iretail.experimentation.core.ndc;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.ndc.experiment.Bucketing;
import com.example.ndc.experiment.Experiment;
import com.example.ndc.experiment.ExperimentService;
import com.example.ndc.experiment.IdentifierType;
import com.iretail.experimentation.core.api.Assignment;
import com.iretail.experimentation.core.api.Assignment.Reason;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class NdcExperimentEvaluatorTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-06-10T12:00:00Z"), ZoneOffset.UTC);

    private final Map<String, Experiment> store = new HashMap<>();
    private NdcExperimentEvaluator evaluator;

    @BeforeEach
    void setUp() {
        ExperimentService service = ExperimentService.builder(CLOCK).experiments(store).build();
        evaluator = new NdcExperimentEvaluator(service);
        store.put("EXP-1", experiment("EXP-1", Experiment.Lifecycle.LAUNCHED,
                LocalDate.of(2026, 6, 1), LocalDate.of(2026, 6, 30), "FLIGHT", List.of("BLR")));
    }

    private static Experiment experiment(String id, Experiment.Lifecycle lifecycle, LocalDate start, LocalDate end,
                                         String kind, List<String> origins) {
        Instant now = Instant.parse("2026-05-01T00:00:00Z");
        return new Experiment(id, "name " + id, "desc", lifecycle, 1, start, end, 50, kind, origins, List.of(),
                new BigDecimal("5"), Experiment.CONVERSION_RATE, new BigDecimal("1"), now, now,
                lifecycle == Experiment.Lifecycle.LAUNCHED ? now : null, null, "salt-" + id,
                List.of(IdentifierType.COOKIE_ID));
    }

    @Test
    void unknownExperimentIsReported() {
        Assignment a = evaluator.evaluate("EXP-9", NdcExperimentEvaluator.context("s1", "FLIGHT", "BLR", "DEL"));

        assertThat(a.reason()).isEqualTo(Reason.UNKNOWN_EXPERIMENT);
    }

    @Test
    void draftExperimentIsDisabled() {
        store.put("EXP-2", experiment("EXP-2", Experiment.Lifecycle.DRAFT,
                LocalDate.of(2026, 6, 1), LocalDate.of(2026, 6, 30), "FLIGHT", List.of("BLR")));

        assertThat(evaluator.evaluate("EXP-2", NdcExperimentEvaluator.context("s1", "FLIGHT", "BLR", "DEL")).reason())
                .isEqualTo(Reason.DISABLED);
    }

    @Test
    void experimentOutsideItsDatesIsDisabled() {
        store.put("EXP-3", experiment("EXP-3", Experiment.Lifecycle.LAUNCHED,
                LocalDate.of(2026, 1, 1), LocalDate.of(2026, 2, 1), "FLIGHT", List.of("BLR")));

        assertThat(evaluator.evaluate("EXP-3", NdcExperimentEvaluator.context("s1", "FLIGHT", "BLR", "DEL")).reason())
                .isEqualTo(Reason.DISABLED);
    }

    @Test
    void lineOutsideAudienceIsNotTargeted() {
        assertThat(evaluator.evaluate("EXP-1", NdcExperimentEvaluator.context("s1", "HOTEL", "BLR", null)).reason())
                .isEqualTo(Reason.NOT_TARGETED);
        assertThat(evaluator.evaluate("EXP-1", NdcExperimentEvaluator.context("s1", "FLIGHT", "DEL", "BLR")).reason())
                .isEqualTo(Reason.NOT_TARGETED);
    }

    @Test
    void cohortMatchesTheLibraryForEveryShopper() {
        Experiment exp = store.get("EXP-1");
        boolean sawTest = false;
        boolean sawControl = false;

        for (int i = 0; i < 300; i++) {
            String shopper = "cookie-" + i;
            Assignment a = evaluator.evaluate("EXP-1", NdcExperimentEvaluator.context(shopper, "FLIGHT", "BLR", "DEL"));

            assertThat(a.reason()).isEqualTo(Reason.ASSIGNED);
            assertThat(a.variantKey()).isEqualTo(Bucketing.assign(exp, shopper).name());
            sawTest |= NdcExperimentEvaluator.TEST.equals(a.variantKey());
            sawControl |= NdcExperimentEvaluator.CONTROL.equals(a.variantKey());
        }

        assertThat(sawTest).isTrue();
        assertThat(sawControl).isTrue();
    }
}
