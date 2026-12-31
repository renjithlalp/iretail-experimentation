package com.iretail.experimentation.core.ndc.experiment;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.ToDoubleFunction;

/**
 * Pricing A/B experiments: define, launch, stop, and read results.
 *
 * <p>How a shopper takes part: while a request is served for a shopper ({@link ShopperContext}), pricing asks
 * {@link #evaluate} about every priced line. When a running experiment's audience matches the line, the shopper is
 * enrolled (once, sticky, see {@link Bucketing}) and, if in TEST, the line gets the experiment's discount. CONTROL
 * shoppers are enrolled too, so the comparison has a denominator. When a shopper's order is placed,
 * {@link #recordOrder} adds its value to every running experiment the shopper is enrolled in.
 *
 * <p>Where things are kept is the host's choice, given to the {@link Builder}: experiments in any {@code Map} (the host
 * may pass one backed by the {@code experiments} table), enrolments and decisions in the {@code experiment_shoppers} and
 * {@code experiment_decisions} tables through a {@link SqlClient}, or everything in memory. Servers sharing a database
 * see each other's experiments within a few seconds, and put a shopper in the same cohort because the cohort is
 * computed, not stored first.
 */
public final class ExperimentService {

    private static final Log LOG = Log.of(ExperimentService.class);
    /** Beyond this many shoppers an experiment enrols nobody else, so memory stays bounded under load. */
    static final int MAX_SHOPPERS = 500_000;
    static final int MIN_SHOPPERS_PER_COHORT = 30;
    static final double SRM_ALPHA = 0.001;
    /** Draws the cohort of a probabilistic experiment; SecureRandom so a shopper's cohort cannot be guessed. */
    private static final java.security.SecureRandom RANDOM = new java.security.SecureRandom();

    /** How often the launched experiments are re-read, so changes made on another server are picked up. */
    private static final long RELOAD_NANOS = 5_000_000_000L;

    private final Clock clock;
    private final ExperimentSettings settings;
    private final StageTimer timer;
    private final Consumer<String> onReset;
    private final AtomicInteger ids = new AtomicInteger();
    private final Map<String, Experiment> experiments;
    private final EnrolmentStore enrolments;
    private final DecisionLog decisions;
    /** The launched experiments, read on every priced line; replaced, never changed in place. */
    private volatile List<Experiment> launched = List.of();
    private volatile long launchedReadAt;

    /** Everything in memory, with the default settings. */
    public ExperimentService(Clock clock) {
        this(builder(clock));
    }

    private ExperimentService(Builder b) {
        this.clock = b.clock;
        this.settings = b.settings;
        this.timer = b.timer;
        this.onReset = b.onReset;
        this.experiments = b.experiments == null ? new ConcurrentHashMap<>() : b.experiments;
        this.enrolments = EnrolmentStore.create(b.sql);
        this.decisions = new DecisionLog(b.sql);
        ids.set(experiments.keySet().stream().mapToInt(ExperimentService::number).max().orElse(0));
        refreshLaunched();
    }

    public static Builder builder(Clock clock) {
        return new Builder(clock);
    }

    /** What the host plugs in. Everything but the clock is optional. */
    public static final class Builder {
        private final Clock clock;
        private Map<String, Experiment> experiments;
        private SqlClient sql;
        private ExperimentSettings settings = ExperimentSettings.DEFAULTS;
        private StageTimer timer = StageTimer.NONE;
        private Consumer<String> onReset = id -> { };

        private Builder(Clock clock) {
            this.clock = Objects.requireNonNull(clock, "clock");
        }

        /**
         * Where experiment definitions are kept, by id. It must be safe for concurrent reads; the service serialises its
         * writes. Default: an in-memory map.
         */
        public Builder experiments(Map<String, Experiment> store) {
            this.experiments = store;
            return this;
        }

        /** Keeps enrolments and decisions in the database. Default (or null): in memory. */
        public Builder sql(SqlClient sql) {
            this.sql = sql;
            return this;
        }

        public Builder settings(ExperimentSettings settings) {
            this.settings = Objects.requireNonNull(settings, "settings");
            return this;
        }

        /** Times each step of a decision for the host's latency report. Default: not timed. */
        public Builder timer(StageTimer timer) {
            this.timer = Objects.requireNonNull(timer, "timer");
            return this;
        }

        /**
         * Called with an experiment's id when its results start afresh (launched) or are removed (deleted), so the host
         * can drop what it keeps about it, such as latency figures.
         */
        public Builder onReset(Consumer<String> onReset) {
            this.onReset = Objects.requireNonNull(onReset, "onReset");
            return this;
        }

        public ExperimentService build() {
            return new ExperimentService(this);
        }
    }

    /** The rules drafts are checked against. */
    public ExperimentSettings settings() {
        return settings;
    }

    private static int number(String id) {
        try {
            return Integer.parseInt(id.substring(id.indexOf('-') + 1));
        } catch (RuntimeException e) {
            return 0;
        }
    }

    // ---- admin ------------------------------------------------------------------------------------------------

    public synchronized List<Experiment> list() {
        return List.copyOf(experiments.values()).stream()
                .sorted(java.util.Comparator.comparingInt(e -> number(e.id()))).toList();
    }

    public synchronized Experiment get(String id) {
        Experiment e = experiments.get(id);
        if (e == null) {
            throw new ExperimentException(ExperimentException.Reason.NOT_FOUND, "Unknown experiment " + id);
        }
        return e;
    }

    public Experiment.Status status(Experiment e) {
        return e.status(today());
    }

    public synchronized Experiment create(Experiment.Draft draft) {
        Experiment.Draft d = draft.validated(settings);
        Instant now = clock.instant();
        String id = Experiment.ID_PREFIX + ids.incrementAndGet();
        while (experiments.containsKey(id)) {                 // another server sharing the database took it
            id = Experiment.ID_PREFIX + ids.incrementAndGet();
        }
        Experiment e = new Experiment(id, d.name(), d.description(), Experiment.Lifecycle.DRAFT, 1, d.startDate(),
                d.endDate(), d.testPercent(), d.kind(), d.origins(), d.destinations(), d.discountPercent(), d.metric(),
                d.minimumEffectPercent(), now, now, null, null, Experiment.newSalt(), d.hierarchy(), d.assignmentMode());
        experiments.put(id, e);
        LOG.info("EXPERIMENT {} created '{}'", id, e.name());
        return e;
    }

    /** Changes a draft or stopped experiment. A launched one must be stopped first, so results stay meaningful. */
    public synchronized Experiment update(String id, Experiment.Draft draft, Integer expectedVersion) {
        Experiment e = checkVersion(get(id), expectedVersion);
        if (e.lifecycle() == Experiment.Lifecycle.LAUNCHED) {
            throw new ExperimentException(ExperimentException.Reason.INVALID_STATE, "Experiment " + id + " is launched; stop it before changing it");
        }
        Experiment.Draft d = draft.validated(settings);
        Experiment changed = new Experiment(id, d.name(), d.description(), e.lifecycle(), e.version() + 1,
                d.startDate(), d.endDate(), d.testPercent(), d.kind(), d.origins(), d.destinations(),
                d.discountPercent(), d.metric(), d.minimumEffectPercent(), e.createdAt(), clock.instant(),
                e.launchedAt(), e.stoppedAt(), e.salt(), d.hierarchy(), d.assignmentMode());   // the salt is fixed for life
        experiments.put(id, changed);
        return changed;
    }

    /**
     * Launches the experiment: it runs from its start date to its end date. Enrolments and results start afresh.
     * Refused when another launched experiment could price the same lines on the same days.
     */
    public synchronized Experiment schedule(String id, Integer expectedVersion) {
        Experiment e = checkVersion(get(id), expectedVersion);
        if (e.lifecycle() == Experiment.Lifecycle.LAUNCHED) {
            throw new ExperimentException(ExperimentException.Reason.INVALID_STATE, "Experiment " + id + " is already launched");
        }
        if (e.endDate().isBefore(today())) {
            throw new ExperimentException(ExperimentException.Reason.INVALID_REQUEST, "Experiment " + id + " ended on " + e.endDate()
                    + "; move its dates before launching it");
        }
        refreshLaunched();
        for (Experiment other : launched) {
            if (other.status(today()) != Experiment.Status.COMPLETED && other.overlaps(e)) {
                throw new ExperimentException(ExperimentException.Reason.INVALID_STATE, "Experiment " + other.id()
                        + " already tests the same audience on overlapping days; stop it first");
            }
        }
        Experiment next = withLifecycle(e, Experiment.Lifecycle.LAUNCHED, clock.instant(), null);
        enrolments.reset(id);
        onReset.accept(id);
        experiments.put(id, next);
        refreshLaunched();
        LOG.info("EXPERIMENT {} launched: {} to {}, {}% test, {}% off {} {}->{}", id, e.startDate(), e.endDate(),
                e.testPercent(), e.discountPercent().toPlainString(), e.kind(), e.origins(), e.destinations());
        return next;
    }

    public synchronized Experiment stop(String id, Integer expectedVersion) {
        Experiment e = checkVersion(get(id), expectedVersion);
        if (e.lifecycle() != Experiment.Lifecycle.LAUNCHED) {
            throw new ExperimentException(ExperimentException.Reason.INVALID_STATE, "Experiment " + id + " is not launched");
        }
        Experiment next = withLifecycle(e, Experiment.Lifecycle.STOPPED, e.launchedAt(), clock.instant());
        experiments.put(id, next);
        refreshLaunched();
        LOG.info("EXPERIMENT {} stopped", id);
        return next;
    }

    /** Deletes an experiment that is not launched, with its results. */
    public synchronized void delete(String id) {
        Experiment e = get(id);
        if (e.lifecycle() == Experiment.Lifecycle.LAUNCHED) {
            throw new ExperimentException(ExperimentException.Reason.INVALID_STATE, "Experiment " + id + " is launched; stop it before deleting it");
        }
        experiments.remove(id);
        enrolments.reset(id);
        decisions.forget(id);
        onReset.accept(id);
    }

    /** How many shoppers are enrolled in each cohort. */
    public Map<Cohort, Integer> shopperCounts(String id) {
        return get(id).lifecycle() == Experiment.Lifecycle.DRAFT ? EnrolmentStore.zeros() : enrolments.counts(id);
    }

    // ---- shopping ---------------------------------------------------------------------------------------------

    /**
     * What pricing asks about every priced line: the discount when the shopper of the request being served is in the
     * TEST cohort of a running experiment whose audience includes the line, else empty. Eligible shoppers are enrolled
     * (TEST and CONTROL alike) as a side effect. Outside a request ({@link ShopperContext#active()}) it is always empty.
     *
     * <p>Each step is timed by the {@link StageTimer}. A shopper already put in a cohort earlier in the same request is
     * not bucketed or written again.
     */
    public Optional<Treatment> evaluate(PricedLine context) {
        List<Experiment> candidates;
        try (var t = timer.start(ExperimentStage.EXPERIMENT_LOOKUP)) {
            candidates = launched();
        }
        if (candidates.isEmpty() || !ShopperContext.active()) {
            return Optional.empty();                          // no customer request (a job): no experiments
        }
        LocalDate today = today();
        Treatment promotion = null;
        for (Experiment e : candidates) {
            // Eligibility is decided before bucketing.
            boolean eligible;
            try (var t = timer.start(ExperimentStage.ELIGIBILITY)) {
                eligible = e.status(today) == Experiment.Status.RUNNING && e.appliesTo(context);
            }
            if (!eligible) {
                continue;
            }
            Cohort cohort = ShopperContext.assignment(e.id());
            if (cohort == null) {
                if (!ShopperContext.firstDecision(e.id())) {
                    continue;                                 // decided earlier in this request: not bucketed
                }
                cohort = decide(e, context);
                if (cohort == null) {
                    continue;                                 // no identifier, full, or not written: price normally
                }
                ShopperContext.noteAssignment(e.id(), cohort);
            }
            if (cohort == Cohort.TEST && promotion == null) {
                promotion = new Treatment(e.promotionCode(), e.discountPercent());
            }
        }
        return Optional.ofNullable(promotion);
    }

    /**
     * The assignment decision for one eligible customer and experiment, taken once per request and written to the
     * decision log: the experiment's fallback hierarchy picks the identifier, the bucket is the hash of the experiment
     * id, its salt and that identifier, the bucket gives the cohort, and the enrolment is recorded. Null when the
     * customer is not put in a cohort.
     */
    private Cohort decide(Experiment e, PricedLine context) {
        ShopperContext.Resolved id;
        try (var t = timer.start(ExperimentStage.RESOLVE_BUCKETING_ID)) {
            id = ShopperContext.resolve(e.fallbackHierarchy());
        }
        if (id == null) {
            log(e, context, null, null, null, DecisionLog.Outcome.NO_IDENTIFIER,
                    "none of " + e.fallbackHierarchy() + " in the request");
            return null;
        }
        Integer bucket = null;
        Cohort assigned;
        if (e.probabilistic()) {
            // A random cohort, kept with the shopper by the enrolment below: the same shopper keeps it on later searches.
            try (var t = timer.start(ExperimentStage.ASSIGN_COHORT)) {
                assigned = Bucketing.randomCohort(e.testPercent(), RANDOM);
            }
        } else {
            try (var t = timer.start(ExperimentStage.CALCULATE_BUCKET)) {
                bucket = Bucketing.bucket(e.id(), e.salt(), id.value());
            }
            try (var t = timer.start(ExperimentStage.ASSIGN_COHORT)) {
                assigned = Bucketing.cohortOf(bucket, e.testPercent());
            }
        }
        EnrolmentStore.Result enrolled;
        try (var t = timer.start(ExperimentStage.PERSIST_ENROLMENT)) {
            enrolled = enrolments.enrol(e, id.value(), assigned, clock.instant(), MAX_SHOPPERS);
        }
        DecisionLog.Outcome outcome = enrolled.cohort() == null ? enrolled.failure()
                : enrolled.created() ? DecisionLog.Outcome.ENROLLED : DecisionLog.Outcome.ALREADY_ENROLLED;
        String detail = enrolled.cohort() != null && enrolled.cohort() != assigned
                ? "enrolled earlier in " + enrolled.cohort() + "; kept" : null;
        log(e, context, id, bucket, enrolled.cohort() == null ? assigned : enrolled.cohort(), outcome, detail);
        return enrolled.cohort();
    }

    private void log(Experiment e, PricedLine context, ShopperContext.Resolved id, Integer bucket, Cohort cohort,
                     DecisionLog.Outcome outcome, String detail) {
        try (var t = timer.start(ExperimentStage.DECISION_LOG)) {
            decisions.record(new DecisionLog.Decision(clock.instant(), e.id(), Log.mdcGet("req"), context.describe(),
                    id == null ? null : id.type(), id == null ? null : id.value(), bucket,
                    outcome == DecisionLog.Outcome.NO_IDENTIFIER ? null : cohort, outcome, detail));
        }
    }

    /** Whether a promotion code is an experiment's treatment (the TEST cohort's discount). */
    public static boolean isTreatment(String promotionCode) {
        return promotionCode != null && promotionCode.startsWith(Experiment.ID_PREFIX);
    }

    /**
     * Credits a placed order of this value, in the request that placed it, to every running experiment: each experiment
     * finds the customer by its own fallback hierarchy, the same way it bucketed them.
     */
    public void recordOrder(BigDecimal orderTotal) {
        if (orderTotal == null) {
            return;
        }
        LocalDate today = today();
        for (Experiment e : launched()) {
            ShopperContext.Resolved id = ShopperContext.resolve(e.fallbackHierarchy());
            if (id != null && e.status(today) == Experiment.Status.RUNNING) {
                enrolments.addOrder(e.id(), id.value(), orderTotal);
            }
        }
    }

    /** The decision log: every assignment decision, for tracing. */
    public DecisionLog decisions() {
        return decisions;
    }

    /** Writes pending decisions and stops the background writer. */
    public void close() {
        decisions.close();
    }

    /** Credits one order of this value to every running experiment the shopper is enrolled in. */
    public void recordRevenue(String shopper, BigDecimal amount) {
        if (shopper == null || amount == null) {
            return;
        }
        LocalDate today = today();
        for (Experiment e : launched()) {
            if (e.status(today) == Experiment.Status.RUNNING) {
                enrolments.addOrder(e.id(), shopper, amount);
            }
        }
    }

    // ---- results ----------------------------------------------------------------------------------------------

    public ExperimentResults results(String id) {
        Experiment e = get(id);
        Collection<EnrolmentStore.Row> all = e.lifecycle() == Experiment.Lifecycle.DRAFT ? List.of() : enrolments.rows(id);

        List<ExperimentResults.CohortStats> cohorts = new ArrayList<>();
        for (Cohort c : Cohort.values()) {
            cohorts.add(cohortStats(c, all.stream().filter(s -> s.cohort() == c).toList()));
        }
        ExperimentResults.Comparison revenue = compare(Experiment.REVENUE_PER_SHOPPER, all, s -> s.revenue().doubleValue());
        ExperimentResults.Comparison conversion = compare(Experiment.CONVERSION_RATE, all, s -> s.orders() > 0 ? 100 : 0);
        ExperimentResults.Comparison primary = e.metric().equals(Experiment.CONVERSION_RATE) ? conversion : revenue;

        int test = cohorts.get(0).shoppers();
        int control = cohorts.get(1).shoppers();
        ExperimentResults.SampleRatio srm = sampleRatio(e.testPercent(), test, control);

        BigDecimal one = BigDecimal.ONE;
        BigDecimal keep = one.subtract(pct(e.discountPercent()));
        BigDecimal breakEven = one.divide(keep, MathContext.DECIMAL64).subtract(one).movePointRight(2)
                .setScale(2, RoundingMode.HALF_UP);
        BigDecimal target = one.add(pct(e.minimumEffectPercent())).divide(keep, MathContext.DECIMAL64).subtract(one)
                .movePointRight(2).setScale(2, RoundingMode.HALF_UP);

        BayesianEstimate bayesian = e.probabilistic()
                ? BayesianEstimate.of(e.metric(), arm(all, Cohort.TEST), arm(all, Cohort.CONTROL),
                        e.minimumEffectPercent().doubleValue(), MIN_SHOPPERS_PER_COHORT)
                : null;

        ExperimentResults.Verdict verdict;
        String why;
        int buyers = cohorts.get(0).buyers() + cohorts.get(1).buyers();
        double mde = e.minimumEffectPercent().doubleValue();
        if (Math.min(test, control) < MIN_SHOPPERS_PER_COHORT || buyers == 0) {
            verdict = ExperimentResults.Verdict.NOT_ENOUGH_DATA;
            why = "Each cohort needs at least " + MIN_SHOPPERS_PER_COHORT + " shoppers and some orders (TEST " + test
                    + ", CONTROL " + control + ", buyers " + buyers + "). Do not read the lift yet.";
        } else if (srm.mismatch()) {
            verdict = ExperimentResults.Verdict.SAMPLE_RATIO_MISMATCH;
            why = String.format(java.util.Locale.ROOT, "Expected %d%% in TEST but saw %.1f%% (p=%.2g): check bucketing "
                    + "and that every shopper sends a stable %s.", e.testPercent(), srm.observedTestPercent(),
                    srm.pValue(), ShopperContext.HEADER);
        } else if (primary.ci95LowPercent() == null) {
            verdict = ExperimentResults.Verdict.NOT_ENOUGH_DATA;
            why = "CONTROL has no value yet, so a percent lift cannot be computed.";
        } else if (primary.ci95LowPercent() >= mde) {
            verdict = ExperimentResults.Verdict.MEETS_TARGET;
            why = String.format(java.util.Locale.ROOT, "Even the low end of the 95%% interval (%+.1f%%) clears the %.1f%% "
                    + "minimum effect.", primary.ci95LowPercent(), mde);
        } else if (primary.ci95LowPercent() > 0) {
            verdict = ExperimentResults.Verdict.POSITIVE_BELOW_TARGET;
            why = String.format(java.util.Locale.ROOT, "TEST is better (95%% interval %+.1f%% to %+.1f%%) but may not reach "
                    + "the %.1f%% minimum effect.", primary.ci95LowPercent(), primary.ci95HighPercent(), mde);
        } else if (primary.ci95HighPercent() < 0) {
            verdict = ExperimentResults.Verdict.NEGATIVE;
            why = String.format(java.util.Locale.ROOT, "TEST is worse (95%% interval %+.1f%% to %+.1f%%).",
                    primary.ci95LowPercent(), primary.ci95HighPercent());
        } else {
            verdict = ExperimentResults.Verdict.INCONCLUSIVE;
            why = String.format(java.util.Locale.ROOT, "The 95%% interval (%+.1f%% to %+.1f%%) includes no change; "
                    + "keep it running to the planned end date or accept there is no clear effect.",
                    primary.ci95LowPercent(), primary.ci95HighPercent());
        }
        PriceElasticity elasticity = e.probabilistic()
                ? elasticity(cohorts.get(0), cohorts.get(1), keep.doubleValue())
                : null;
        return new ExperimentResults(id, status(e), today(), e.metric(), e.minimumEffectPercent(), cohorts, primary,
                revenue, conversion, srm, breakEven, target, elasticity, verdict, why, bayesian);
    }

    /** TEST and CONTROL buyers and shoppers as an elasticity; null when it cannot be estimated yet. */
    private static PriceElasticity elasticity(ExperimentResults.CohortStats test, ExperimentResults.CohortStats control,
                                              double priceRatio) {
        try {
            return PriceElasticity.of(control.buyers(), control.shoppers(), test.buyers(), test.shoppers(), priceRatio);
        } catch (IllegalArgumentException notEstimable) {
            return null;
        }
    }

    /** One cohort's inputs to the Bayesian estimate: shoppers, buyers, and revenue per shopper with its variance. */
    private static BayesianEstimate.Arm arm(Collection<EnrolmentStore.Row> all, Cohort cohort) {
        Stats.Sample s = new Stats.Sample();
        long buyers = 0;
        for (EnrolmentStore.Row r : all) {
            if (r.cohort() == cohort) {
                s.add(r.revenue().doubleValue());
                buyers += r.orders() > 0 ? 1 : 0;
            }
        }
        long n = s.n();
        return new BayesianEstimate.Arm(n, buyers, n == 0 ? 0 : s.mean(), n < 2 ? 0 : s.variance());
    }

    private static ExperimentResults.CohortStats cohortStats(Cohort c, List<EnrolmentStore.Row> shoppers) {
        int n = shoppers.size();
        int buyers = (int) shoppers.stream().filter(s -> s.orders() > 0).count();
        int orders = shoppers.stream().mapToInt(EnrolmentStore.Row::orders).sum();
        BigDecimal revenue = shoppers.stream().map(EnrolmentStore.Row::revenue).reduce(BigDecimal.ZERO, BigDecimal::add);
        return new ExperimentResults.CohortStats(c, n, buyers, orders, revenue.setScale(2, RoundingMode.HALF_UP),
                ratio(revenue, n), ratio(BigDecimal.valueOf(buyers * 100L), n), ratio(revenue, orders));
    }

    private static ExperimentResults.Comparison compare(String metric, Collection<EnrolmentStore.Row> all,
                                                        ToDoubleFunction<EnrolmentStore.Row> value) {
        Stats.Sample t = new Stats.Sample();
        Stats.Sample c = new Stats.Sample();
        for (EnrolmentStore.Row s : all) {
            (s.cohort() == Cohort.TEST ? t : c).add(value.applyAsDouble(s));
        }
        double diff = t.mean() - c.mean();
        if (t.n() < 2 || c.n() < 2) {
            return new ExperimentResults.Comparison(metric, t.mean(), c.mean(), diff, null, null, null, null);
        }
        double se = Math.sqrt(t.variance() / t.n() + c.variance() / c.n());
        Double p = se == 0 ? null : Stats.twoSidedP(diff / se);
        if (c.mean() == 0) {
            return new ExperimentResults.Comparison(metric, t.mean(), c.mean(), diff, null, null, null, p);
        }
        double scale = 100 / c.mean();
        return new ExperimentResults.Comparison(metric, round(t.mean()), round(c.mean()), round(diff),
                round(diff * scale), round((diff - Stats.Z95 * se) * scale), round((diff + Stats.Z95 * se) * scale),
                p == null ? null : Math.round(p * 1e6) / 1e6);
    }

    static ExperimentResults.SampleRatio sampleRatio(int testPercent, int test, int control) {
        int n = test + control;
        if (n == 0) {
            return new ExperimentResults.SampleRatio(testPercent, 0, 1, false);
        }
        double expTest = n * testPercent / 100.0;
        double expControl = n - expTest;
        double chi2 = Math.pow(test - expTest, 2) / expTest + Math.pow(control - expControl, 2) / expControl;
        double p = Stats.chiSquare1P(chi2);
        return new ExperimentResults.SampleRatio(testPercent, round(100.0 * test / n), Math.round(p * 1e6) / 1e6,
                p < SRM_ALPHA);
    }

    // ---- internals --------------------------------------------------------------------------------------------

    private LocalDate today() {
        return LocalDate.now(clock);
    }

    private Experiment checkVersion(Experiment e, Integer expected) {
        if (expected == null) {
            throw new ExperimentException(ExperimentException.Reason.INVALID_REQUEST, "version is required: send the version you last read");
        }
        if (expected != e.version()) {
            throw new ExperimentException(ExperimentException.Reason.INVALID_STATE, "Experiment " + e.id() + " is at version " + e.version()
                    + " but you sent " + expected + "; read it again and retry");
        }
        return e;
    }

    private Experiment withLifecycle(Experiment e, Experiment.Lifecycle lifecycle, Instant launchedAt, Instant stoppedAt) {
        return new Experiment(e.id(), e.name(), e.description(), lifecycle, e.version() + 1, e.startDate(), e.endDate(),
                e.testPercent(), e.kind(), e.origins(), e.destinations(), e.discountPercent(), e.metric(),
                e.minimumEffectPercent(), e.createdAt(), clock.instant(), launchedAt, stoppedAt, e.salt(),
                e.fallbackHierarchy(), e.mode());
    }

    private synchronized void refreshLaunched() {
        launched = List.copyOf(experiments.values()).stream()
                .filter(x -> x.lifecycle() == Experiment.Lifecycle.LAUNCHED).toList();
        launchedReadAt = System.nanoTime();
    }

    /** The launched experiments, re-read every few seconds so another server's launch or stop is seen here too. */
    private List<Experiment> launched() {
        if (System.nanoTime() - launchedReadAt > RELOAD_NANOS) {
            refreshLaunched();
        }
        return launched;
    }

    private static BigDecimal pct(BigDecimal percent) {
        return percent.movePointLeft(2);
    }

    private static BigDecimal ratio(BigDecimal top, long bottom) {
        return bottom == 0 ? BigDecimal.ZERO.setScale(2)
                : top.divide(BigDecimal.valueOf(bottom), 2, RoundingMode.HALF_UP);
    }

    private static double round(double v) {
        return Math.round(v * 10_000) / 10_000.0;
    }
}
