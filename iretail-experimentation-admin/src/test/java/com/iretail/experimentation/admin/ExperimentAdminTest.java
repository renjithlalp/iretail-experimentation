package com.iretail.experimentation.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.assertj.core.api.InstanceOfAssertFactories;

import com.iretail.experimentation.core.ndc.experiment.Experiment;
import com.iretail.experimentation.core.ndc.experiment.ExperimentException;
import com.iretail.experimentation.core.ndc.experiment.ExperimentService;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.Test;

class ExperimentAdminTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 6, 10);
    private final ExperimentAdmin admin = new ExperimentAdmin(
            new ExperimentService(Clock.fixed(Instant.parse("2026-06-10T12:00:00Z"), ZoneOffset.UTC)));

    private static Experiment.Draft trvDraft() {
        return new Experiment.Draft("TRV fare -5%", "reduce the fare by 5%", TODAY, TODAY.plusDays(7), 50, "FLIGHT",
                List.of(), List.of("TRV"), new BigDecimal("5"), Experiment.REVENUE_PER_SHOPPER, BigDecimal.TEN);
    }

    @Test
    void anExperimentIsCreatedLaunchedStoppedAndDeleted() {
        var created = admin.create(trvDraft());
        assertThat(created).containsEntry("id", "EXP-1").containsEntry("status", "DRAFT").containsEntry("version", 1);
        assertThat(created).containsEntry("promotionCode", "EXP-1");

        var launched = admin.schedule("EXP-1", 1);
        assertThat(launched).containsEntry("status", "RUNNING");

        var stopped = admin.stop("EXP-1", 2);
        assertThat(stopped).containsEntry("status", "STOPPED");

        admin.delete("EXP-1");
        assertThat(admin.list()).isEmpty();
    }

    @Test
    void theViewCarriesTheDefinitionAndTheShopperCounts() {
        var view = admin.create(trvDraft());

        assertThat(view).containsEntry("name", "TRV fare -5%").containsEntry("startDate", "2026-06-10")
                .containsEntry("endDate", "2026-06-17").containsEntry("testPercent", 50)
                .containsEntry("destinations", List.of("TRV"));
        assertThat(view.get("shoppers")).asInstanceOf(InstanceOfAssertFactories.MAP)
                .containsEntry("TEST", 0).containsEntry("CONTROL", 0);
    }

    @Test
    void aStaleVersionIsRefusedWithInvalidState() {
        admin.create(trvDraft());

        assertThatThrownBy(() -> admin.update("EXP-1", trvDraft(), 7))
                .isInstanceOfSatisfying(ExperimentException.class,
                        e -> assertThat(e.reason()).isEqualTo(ExperimentException.Reason.INVALID_STATE));
    }

    @Test
    void anUnknownExperimentIsNotFound() {
        assertThatThrownBy(() -> admin.get("EXP-9"))
                .isInstanceOfSatisfying(ExperimentException.class,
                        e -> assertThat(e.reason()).isEqualTo(ExperimentException.Reason.NOT_FOUND));
    }
}
