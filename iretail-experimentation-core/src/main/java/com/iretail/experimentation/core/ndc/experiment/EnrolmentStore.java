package com.iretail.experimentation.core.ndc.experiment;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Who is enrolled in which cohort of an experiment, and what they bought: in memory, or in the
 * {@code experiment_shoppers} table. The cohort itself comes from {@link Bucketing}, so every server enrols a shopper
 * in the same cohort; the store only remembers that it happened and adds up the orders.
 */
abstract class EnrolmentStore {

    /** One enrolled shopper's totals. */
    record Row(Cohort cohort, int orders, BigDecimal revenue) {
    }

    /** What an enrolment came to: the cohort and whether it is new, or why there is none. */
    record Result(Cohort cohort, boolean created, DecisionLog.Outcome failure) {
        static Result of(Cohort cohort, boolean created) {
            return new Result(cohort, created, null);
        }

        static Result failed(DecisionLog.Outcome why) {
            return new Result(null, false, why);
        }
    }

    /**
     * Enrols the customer in {@code cohort} if new. The result names the cohort they are enrolled in and whether it is
     * a new enrolment; it has no cohort when the experiment is full or the enrolment cannot be written.
     */
    abstract Result enrol(Experiment e, String shopper, Cohort cohort, Instant now, int maxShoppers);

    /** Adds an order to an enrolled shopper; false when the shopper is not enrolled. */
    abstract boolean addOrder(String experimentId, String shopper, BigDecimal amount);

    abstract List<Row> rows(String experimentId);

    abstract Map<Cohort, Integer> counts(String experimentId);

    /** Forgets everyone enrolled in the experiment (a relaunch starts afresh, a delete removes it). */
    abstract void reset(String experimentId);

    static EnrolmentStore create(SqlClient db) {
        return db == null ? new Memory() : new Db(db);
    }

    static Map<Cohort, Integer> zeros() {
        Map<Cohort, Integer> m = new EnumMap<>(Cohort.class);
        for (Cohort c : Cohort.values()) {
            m.put(c, 0);
        }
        return m;
    }

    // ---- in memory ------------------------------------------------------------------------------------------------

    static final class Memory extends EnrolmentStore {
        private final Map<String, Map<String, Shopper>> byExperiment = new ConcurrentHashMap<>();

        private static final class Shopper {
            final Cohort cohort;
            private int orders;
            private BigDecimal revenue = BigDecimal.ZERO;

            Shopper(Cohort cohort) {
                this.cohort = cohort;
            }

            synchronized void add(BigDecimal amount) {
                orders++;
                revenue = revenue.add(amount);
            }

            synchronized Row row() {
                return new Row(cohort, orders, revenue);
            }
        }

        private Map<String, Shopper> of(String experimentId) {
            return byExperiment.computeIfAbsent(experimentId, k -> new ConcurrentHashMap<>());
        }

        @Override
        Result enrol(Experiment e, String shopper, Cohort cohort, Instant now, int maxShoppers) {
            Map<String, Shopper> all = of(e.id());
            Shopper known = all.get(shopper);
            if (known != null) {
                return Result.of(known.cohort, false);
            }
            if (all.size() >= maxShoppers) {
                return Result.failed(DecisionLog.Outcome.EXPERIMENT_FULL);
            }
            Shopper fresh = new Shopper(cohort);
            Shopper raced = all.putIfAbsent(shopper, fresh);
            return raced == null ? Result.of(cohort, true) : Result.of(raced.cohort, false);
        }

        @Override
        boolean addOrder(String experimentId, String shopper, BigDecimal amount) {
            Shopper s = of(experimentId).get(shopper);
            if (s == null) {
                return false;
            }
            s.add(amount);
            return true;
        }

        @Override
        List<Row> rows(String experimentId) {
            return of(experimentId).values().stream().map(Shopper::row).toList();
        }

        @Override
        Map<Cohort, Integer> counts(String experimentId) {
            Map<Cohort, Integer> m = zeros();
            of(experimentId).values().forEach(s -> m.merge(s.cohort, 1, Integer::sum));
            return m;
        }

        @Override
        void reset(String experimentId) {
            byExperiment.remove(experimentId);
        }
    }

    // ---- PostgreSQL ------------------------------------------------------------------------------------------------

    /**
     * Rows of {@code experiment_shoppers}. Shoppers this server has already written are remembered, so pricing writes
     * once per new shopper, not once per priced line. A failed write is logged and the shopper priced normally, so a
     * database problem never breaks a search.
     */
    static final class Db extends EnrolmentStore {
        private static final Log LOG = Log.of(EnrolmentStore.class);

        private final SqlClient db;
        private final Map<String, Map<String, Cohort>> seen = new ConcurrentHashMap<>();
        private final Map<String, AtomicInteger> sizes = new ConcurrentHashMap<>();

        Db(SqlClient db) {
            this.db = db;
        }

        @Override
        Result enrol(Experiment e, String shopper, Cohort cohort, Instant now, int maxShoppers) {
            Map<String, Cohort> known = seen.computeIfAbsent(e.id(), k -> new ConcurrentHashMap<>());
            Cohort already = known.get(shopper);
            if (already != null) {
                return Result.of(already, false);
            }
            AtomicInteger size = sizes.computeIfAbsent(e.id(), k ->
                    new AtomicInteger((int) db.count("select count(*) from experiment_shoppers where experiment_id = ?", k)));
            if (size.get() >= maxShoppers) {
                return Result.failed(DecisionLog.Outcome.EXPERIMENT_FULL);
            }
            boolean created;
            try {
                int added = db.update("insert into experiment_shoppers (experiment_id, shopper_key, cohort, enrolled_at) "
                        + "values (?, ?, ?, ?) on conflict (experiment_id, shopper_key) do nothing",
                        e.id(), shopper, cohort.name(), now);
                created = added > 0;
                if (created) {
                    size.incrementAndGet();
                }
            } catch (RuntimeException ex) {
                LOG.warn("EXPERIMENT {} could not enrol a shopper; pricing them normally: {}", e.id(), ex.getMessage());
                return Result.failed(DecisionLog.Outcome.NOT_RECORDED);
            }
            known.put(shopper, cohort);
            return Result.of(cohort, created);
        }

        @Override
        boolean addOrder(String experimentId, String shopper, BigDecimal amount) {
            return db.update("update experiment_shoppers set orders = orders + 1, revenue = revenue + ? "
                    + "where experiment_id = ? and shopper_key = ?", amount, experimentId, shopper) > 0;
        }

        @Override
        List<Row> rows(String experimentId) {
            return db.query("select cohort, orders, revenue from experiment_shoppers where experiment_id = ?",
                    r -> new Row(Cohort.valueOf(r.getString(1)), r.getInt(2), r.getBigDecimal(3)), experimentId);
        }

        @Override
        Map<Cohort, Integer> counts(String experimentId) {
            Map<Cohort, Integer> m = zeros();
            db.query("select cohort, count(*) from experiment_shoppers where experiment_id = ? group by cohort",
                    r -> Map.entry(Cohort.valueOf(r.getString(1)), r.getInt(2)), experimentId)
                    .forEach(x -> m.put(x.getKey(), x.getValue()));
            return m;
        }

        @Override
        void reset(String experimentId) {
            db.update("delete from experiment_shoppers where experiment_id = ?", experimentId);
            seen.remove(experimentId);
            sizes.remove(experimentId);
        }
    }
}
