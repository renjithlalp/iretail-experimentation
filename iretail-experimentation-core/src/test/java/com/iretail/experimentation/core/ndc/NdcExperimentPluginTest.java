package com.iretail.experimentation.core.ndc;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.ndc.experiment.Experiment;
import com.example.ndc.experiment.IdentifierType;
import com.example.ndc.experiment.PricedLine;
import com.example.ndc.experiment.ShopperContext;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class NdcExperimentPluginTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-06-10T12:00:00Z"), ZoneOffset.UTC);

    private static Experiment launched(String id, int testPercent) {
        Instant now = Instant.parse("2026-05-01T00:00:00Z");
        return new Experiment(id, "name", "desc", Experiment.Lifecycle.LAUNCHED, 1,
                LocalDate.of(2026, 6, 1), LocalDate.of(2026, 6, 30), testPercent, "FLIGHT", List.of("BLR"), List.of(),
                new BigDecimal("5"), Experiment.CONVERSION_RATE, new BigDecimal("1"), now, now, now, null,
                "salt-" + id, List.of(IdentifierType.COOKIE_ID));
    }

    @Test
    void aroundReturnsTheResultAndTheCohortsOfTheRequest() throws Exception {
        Map<String, Experiment> store = new HashMap<>();
        store.put("EXP-1", launched("EXP-1", 100));
        NdcExperimentPlugin plugin = NdcExperimentPlugin.builder(CLOCK).experiments(store).build();

        NdcExperimentPlugin.Intercepted<String> served = plugin.around(
                Map.of("x-cookie-id", "ck-1"),
                () -> plugin.evaluate(new PricedLine("FLIGHT", "BLR", "DEL")).isPresent() ? "discounted" : "full");

        assertThat(served.result()).isEqualTo("discounted");
        assertThat(served.cohortsHeader()).isEqualTo("EXP-1=TEST");
    }

    @Test
    void aroundClearsTheShopperAfterTheRequest() throws Exception {
        NdcExperimentPlugin plugin = NdcExperimentPlugin.builder(CLOCK).build();

        plugin.around(Map.of("x-cookie-id", "ck-2"), () -> null);

        assertThat(ShopperContext.active()).isFalse();
    }

    @Test
    void aroundClearsTheShopperWhenTheRequestFails() {
        NdcExperimentPlugin plugin = NdcExperimentPlugin.builder(CLOCK).build();

        try {
            plugin.around(Map.of("x-cookie-id", "ck-3"), () -> {
                throw new IllegalStateException("boom");
            });
        } catch (Exception expected) {
            // the request's own failure is passed on
        }

        assertThat(ShopperContext.active()).isFalse();
    }

    @Test
    void schemaIsSplitIntoItsStatements() {
        String script = "-- comment\ncreate table if not exists a (x int);\n\ncreate index if not exists i on a (x);\n";

        assertThat(NdcExperimentPlugin.statements(script)).hasSize(2);
    }

    @Test
    void bundledSchemaHasTheTablesIndexesAndView() throws Exception {
        String schema;
        try (var in = getClass().getClassLoader().getResourceAsStream("META-INF/iretail-experimentation/schema.sql")) {
            schema = new String(in.readAllBytes());
        }

        // three tables, one column catch-up for an older decision table, two indexes and one view
        assertThat(NdcExperimentPlugin.statements(schema)).hasSize(7);
    }
}
