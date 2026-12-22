package com.iretail.experimentation.admin.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.iretail.experimentation.admin.api.CreateExperimentRequest;
import com.iretail.experimentation.admin.api.ExperimentAdminException;
import com.iretail.experimentation.admin.api.ExperimentDto;
import com.iretail.experimentation.admin.api.VariantDto;
import com.iretail.experimentation.core.config.InMemoryExperimentRepository;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ExperimentAdminServiceTest {

    private final InMemoryAuditTrail audit = new InMemoryAuditTrail();
    private final ExperimentAdminService service = new ExperimentAdminService(
            new InMemoryExperimentRepository(), () -> Instant.parse("2026-01-01T00:00:00Z"), audit);

    private static CreateExperimentRequest request(String key) {
        return new CreateExperimentRequest(key, true,
                List.of(new VariantDto("control", 50), new VariantDto("treatment", 50)), Map.of());
    }

    @Test
    void createStoresExperimentAndRecordsAudit() {
        ExperimentDto dto = service.create(request("checkout-banner"));

        assertThat(dto.key()).isEqualTo("checkout-banner");
        assertThat(service.get("checkout-banner").variants()).hasSize(2);
        assertThat(audit.entries()).singleElement().satisfies(e -> {
            assertThat(e.action()).isEqualTo("CREATE");
            assertThat(e.experimentKey()).isEqualTo("checkout-banner");
        });
    }

    @Test
    void duplicateKeyIsConflict() {
        service.create(request("exp-a"));

        assertThatThrownBy(() -> service.create(request("exp-a")))
                .isInstanceOfSatisfying(ExperimentAdminException.class, e -> assertThat(e.status()).isEqualTo(409));
    }

    @Test
    void invalidKeyIsBadRequest() {
        assertThatThrownBy(() -> service.create(request("Bad Key")))
                .isInstanceOfSatisfying(ExperimentAdminException.class, e -> assertThat(e.status()).isEqualTo(400));
    }

    @Test
    void rolloutWithZeroTotalWeightIsRejected() {
        service.create(request("exp-b"));

        assertThatThrownBy(() -> service.rollout("exp-b", List.of(new VariantDto("control", 0))))
                .isInstanceOfSatisfying(ExperimentAdminException.class, e -> assertThat(e.status()).isEqualTo(400));
    }

    @Test
    void unknownExperimentIsNotFound() {
        assertThatThrownBy(() -> service.setEnabled("nope", false))
                .isInstanceOfSatisfying(ExperimentAdminException.class, e -> assertThat(e.status()).isEqualTo(404));
    }

    @Test
    void disableAndRolloutUpdateStoredExperiment() {
        service.create(request("exp-c"));

        service.setEnabled("exp-c", false);
        ExperimentDto rolled = service.rollout("exp-c", List.of(new VariantDto("control", 90), new VariantDto("treatment", 10)));

        assertThat(rolled.enabled()).isFalse();
        assertThat(rolled.variants()).extracting(VariantDto::weight).containsExactly(90, 10);
        assertThat(audit.entries()).extracting(AuditTrail.Entry::action)
                .containsExactly("CREATE", "DISABLE", "ROLLOUT");
    }
}
