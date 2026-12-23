package com.iretail.experimentation.core.ndc;

import com.example.ndc.experiment.Cohort;
import com.example.ndc.experiment.Experiment;
import com.example.ndc.experiment.ExperimentService;
import com.example.ndc.experiment.ExperimentSettings;
import com.example.ndc.experiment.PricedLine;
import com.example.ndc.experiment.ShopperContext;
import com.example.ndc.experiment.SqlClient;
import com.example.ndc.experiment.StageTimer;
import com.example.ndc.experiment.Treatment;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.function.Consumer;

/**
 * The pluggable A/B experiment component for ndc-offer-design. A host builds one instance at start-up, calls
 * {@link #installSchema} once, and then:
 * <ul>
 *   <li>wraps each offer search and order request in {@link #around}, which is the aspect: it reads the shopper's
 *       identifiers from the request, and returns the cohorts header to send back;</li>
 *   <li>asks {@link #evaluate} about each priced line from its promotion rules;</li>
 *   <li>calls {@link #recordOrder} for each order, for the experiment results.</li>
 * </ul>
 * The host supplies the database access ({@link SqlClient}), the experiment definitions store, the settings, and the
 * latency timer; everything else is here.
 */
public final class NdcExperimentPlugin implements AutoCloseable {

    /** The response header that tells the caller which cohorts it was put in, e.g. {@code EXP-1=TEST}. */
    public static final String COHORTS_HEADER = ShopperContext.COHORTS_HEADER;

    private static final String SCHEMA_RESOURCE = "META-INF/iretail-experimentation/schema.sql";

    /** The result of a served request, and the cohorts the shopper was put in while it was served. */
    public record Intercepted<T>(T result, Map<String, Cohort> cohorts) {

        /** The response header value, e.g. {@code EXP-1=TEST}; empty when no cohort was assigned. */
        public String cohortsHeader() {
            return ShopperContext.headerValue(cohorts);
        }
    }

    private final ExperimentService service;

    private NdcExperimentPlugin(ExperimentService service) {
        this.service = service;
    }

    public static Builder builder(Clock clock) {
        return new Builder(clock);
    }

    /**
     * Creates the tables and views the component keeps in the database. Every statement is idempotent, so this is safe
     * at every start and leaves existing tables and data untouched.
     */
    public static void installSchema(SqlClient sql) {
        for (String statement : statements(readSchema())) {
            sql.update(statement);
        }
    }

    /**
     * The aspect: runs one offer search or order request with the shopper's identifiers in scope, so that every
     * experiment decision made while it runs is attributed to that shopper. The headers are the request's, with names
     * in lower case. Returns the result together with the cohorts header to send back.
     */
    public <T> Intercepted<T> around(Map<String, String> lowerCaseHeaders, Callable<T> request) throws Exception {
        ShopperContext.begin(lowerCaseHeaders);
        T result;
        Map<String, Cohort> cohorts;
        try {
            result = request.call();
        } finally {
            cohorts = ShopperContext.end();
        }
        return new Intercepted<>(result, cohorts);
    }

    /** The treatment for a priced line, if the shopper of the current request is in a TEST cohort of a running experiment. */
    public Optional<Treatment> evaluate(PricedLine line) {
        return service.evaluate(line);
    }

    /** Counts an order toward the results of the experiments the shopper is in. */
    public void recordOrder(BigDecimal orderTotal) {
        service.recordOrder(orderTotal);
    }

    /** Whether a promotion code is an experiment's treatment, so a discounted line can say why it is discounted. */
    public static boolean isTreatment(String promotionCode) {
        return ExperimentService.isTreatment(promotionCode);
    }

    /** The underlying experiment service, for the host's own reporting. */
    public ExperimentService service() {
        return service;
    }

    @Override
    public void close() {
        service.close();
    }

    static List<String> statements(String script) {
        List<String> out = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        for (String line : script.split("\n")) {
            String t = line.strip();
            if (t.isEmpty() || t.startsWith("--")) {
                continue;
            }
            current.append(line).append('\n');
            if (t.endsWith(";")) {
                out.add(current.toString());
                current.setLength(0);
            }
        }
        if (!current.toString().isBlank()) {
            out.add(current.toString());
        }
        return out;
    }

    private static String readSchema() {
        try (InputStream in = NdcExperimentPlugin.class.getClassLoader().getResourceAsStream(SCHEMA_RESOURCE)) {
            if (in == null) {
                throw new IllegalStateException("missing " + SCHEMA_RESOURCE);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("cannot read " + SCHEMA_RESOURCE, e);
        }
    }

    public static final class Builder {

        private final Clock clock;
        private Map<String, Experiment> experiments;
        private SqlClient sql;
        private ExperimentSettings settings = ExperimentSettings.DEFAULTS;
        private StageTimer timer = StageTimer.NONE;
        private Consumer<String> onReset = id -> { };

        private Builder(Clock clock) {
            this.clock = clock;
        }

        /** Where experiment definitions are kept, by id. Default: in memory. */
        public Builder experiments(Map<String, Experiment> store) {
            this.experiments = store;
            return this;
        }

        /** Keeps enrolments and decisions in the database. Default: in memory. */
        public Builder sql(SqlClient sql) {
            this.sql = sql;
            return this;
        }

        /** The pricing scope: which product kinds and locations experiments may apply to, and the discount cap. */
        public Builder settings(ExperimentSettings settings) {
            this.settings = settings;
            return this;
        }

        /** Times each decision step for the host's latency report. Default: not timed. */
        public Builder timer(StageTimer timer) {
            this.timer = timer;
            return this;
        }

        /** Called with an experiment's id when its results are reset, so the host can drop what it keeps about it. */
        public Builder onReset(Consumer<String> onReset) {
            this.onReset = onReset;
            return this;
        }

        public NdcExperimentPlugin build() {
            return new NdcExperimentPlugin(ExperimentService.builder(clock)
                    .experiments(experiments)
                    .sql(sql)
                    .settings(settings)
                    .timer(timer)
                    .onReset(onReset)
                    .build());
        }
    }
}
