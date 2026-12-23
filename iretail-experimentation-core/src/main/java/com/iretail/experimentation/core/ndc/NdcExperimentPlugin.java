package com.iretail.experimentation.core.ndc;

import com.iretail.experimentation.core.ndc.experiment.Cohort;
import com.iretail.experimentation.core.ndc.experiment.Experiment;
import com.iretail.experimentation.core.ndc.experiment.ExperimentService;
import com.iretail.experimentation.core.ndc.experiment.ExperimentSettings;
import com.iretail.experimentation.core.ndc.experiment.PricedLine;
import com.iretail.experimentation.core.ndc.experiment.ShopperContext;
import com.iretail.experimentation.core.ndc.experiment.SqlClient;
import com.iretail.experimentation.core.ndc.experiment.StageTimer;
import com.iretail.experimentation.core.ndc.experiment.Treatment;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.function.Consumer;
import java.util.stream.Collectors;

/**
 * The ndc-offer A/B experiments component, as a host wires it in: the aspect around each request (the shopper's
 * identifiers are read from the headers, and the cohorts the shopper was put in are reported back), the pricing rule
 * (the TEST cohort's discount on a priced line), and the experiment service behind both.
 *
 * <p>Build one with {@link #builder(Clock)}. Everything but the clock is optional: without a {@link SqlClient} and a
 * map of experiments, the component keeps them in memory.
 */
public final class NdcExperimentPlugin {

    /** The response header that tells the caller which cohort it was put in, e.g. {@code EXP-1=TEST}. */
    public static final String COHORTS_HEADER = ShopperContext.COHORTS_HEADER;

    private static final String SCHEMA_RESOURCE = "/META-INF/ndc-experiment/schema.sql";
    private static final String SCHEMA_PROBE = "select count(*) from information_schema.tables where table_name = ?";

    private final ExperimentService service;

    private NdcExperimentPlugin(ExperimentService service) {
        this.service = Objects.requireNonNull(service, "service");
    }

    /** The result of one request served by {@link #around}, with the cohorts the shopper was put in while it ran. */
    public record Served<T>(T result, Map<String, Cohort> cohorts, String cohortsHeader) {
    }

    /** Starts a builder for the component. The clock is the only required setting. */
    public static Builder builder(Clock clock) {
        return new Builder(Objects.requireNonNull(clock, "clock"));
    }

    /**
     * Creates the experiment tables when they are missing. Runs the statements of {@code META-INF/ndc-experiment/schema.sql}
     * through the given client, unless {@code experiment_shoppers} already exists.
     */
    public static void installSchema(SqlClient sql) {
        Objects.requireNonNull(sql, "sql");
        if (sql.count(SCHEMA_PROBE, "experiment_shoppers") > 0) {
            return;
        }
        for (String statement : schemaStatements()) {
            sql.update(statement);
        }
    }

    /**
     * The request aspect: the request runs with the shopper's identifiers in scope (read from its lower-case headers),
     * and the cohorts it was put in are returned with its result, ready for the {@link #COHORTS_HEADER} response header.
     */
    public <T> Served<T> around(Map<String, String> lowerCaseHeaders, Callable<T> request) throws Exception {
        ShopperContext.begin(lowerCaseHeaders);
        T result;
        Map<String, Cohort> cohorts;
        try {
            result = request.call();
        } finally {
            cohorts = ShopperContext.end();
        }
        return new Served<>(result, cohorts, ShopperContext.headerValue(cohorts));
    }

    /**
     * The pricing rule: the discount when the shopper of the request being served is in the TEST cohort of a running
     * experiment whose audience includes the priced line, else empty.
     */
    public Optional<Treatment> evaluate(PricedLine line) {
        return service.evaluate(line);
    }

    /** The experiment service: definitions, launch and stop, results, and recording orders. */
    public ExperimentService service() {
        return service;
    }

    /** Writes pending decisions and stops the background writer. */
    public void close() {
        service.close();
    }

    /** Builds the component. Each setter mirrors the {@link ExperimentService.Builder} setter of the same name. */
    public static final class Builder {

        private final ExperimentService.Builder service;

        private Builder(Clock clock) {
            this.service = ExperimentService.builder(clock);
        }

        /** Experiments kept in the host's map (e.g. one backed by the {@code experiments} table); null keeps them in memory. */
        public Builder experiments(Map<String, Experiment> store) {
            service.experiments(store);
            return this;
        }

        /** Where enrolments and decisions are written; null keeps them in memory. */
        public Builder sql(SqlClient sql) {
            service.sql(sql);
            return this;
        }

        public Builder settings(ExperimentSettings settings) {
            service.settings(settings);
            return this;
        }

        /** Times the steps of each decision for the host's latency report. */
        public Builder timer(StageTimer timer) {
            service.timer(timer);
            return this;
        }

        /** Called with an experiment's id when its results are reset. */
        public Builder onReset(Consumer<String> onReset) {
            service.onReset(onReset);
            return this;
        }

        public NdcExperimentPlugin build() {
            return new NdcExperimentPlugin(service.build());
        }
    }

    private static java.util.List<String> schemaStatements() {
        String script;
        try (InputStream in = NdcExperimentPlugin.class.getResourceAsStream(SCHEMA_RESOURCE)) {
            if (in == null) {
                throw new IllegalStateException("missing classpath resource " + SCHEMA_RESOURCE);
            }
            try (BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
                script = r.lines().collect(Collectors.joining("\n"));
            }
        } catch (IOException e) {
            throw new IllegalStateException("cannot read " + SCHEMA_RESOURCE, e);
        }
        // Drop comment lines, then split on the semicolons that end a statement.
        String sqlOnly = script.lines().filter(l -> !l.stripLeading().startsWith("--")).collect(Collectors.joining("\n"));
        return java.util.Arrays.stream(sqlOnly.split(";\\s*(?=\\R|$)"))
                .map(String::strip)
                .filter(s -> !s.isEmpty())
                .toList();
    }
}
