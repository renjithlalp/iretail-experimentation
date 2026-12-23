package com.iretail.experimentation.core.ndc.experiment;

import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * A record of every assignment decision, so that every decision can be traced: when, for which request and context,
 * which identifier the experiment's fallback hierarchy picked, the bucket it hashed to, the cohort, and the outcome.
 *
 * <p>The latest {@link #MEMORY_PER_EXPERIMENT} decisions of each experiment are kept in memory. With PostgreSQL every
 * decision is also written to {@code experiment_decisions}, in batches by a background writer, so a search never waits
 * for it. Each decision is also logged on {@code com.iretail.experimentation.core.ndc.experiment.decisions}.
 */
public final class DecisionLog implements AutoCloseable {

    /** What became of a decision. */
    public enum Outcome {
        /** A new enrolment: the customer was put in a cohort for the first time. */
        ENROLLED,
        /** Already enrolled; the same cohort again. */
        ALREADY_ENROLLED,
        /** Eligible, but the request carried none of the identifiers in the experiment's hierarchy: not bucketed. */
        NO_IDENTIFIER,
        /** The experiment holds as many customers as it may: priced normally, not counted. */
        EXPERIMENT_FULL,
        /** The enrolment could not be written: priced normally, not counted. */
        NOT_RECORDED
    }

    /** One decision. Identifier fields and bucket are null when no identifier was found. */
    public record Decision(Instant decidedAt, String experimentId, String requestId, String context,
                           IdentifierType identifierType, String identifier, Integer bucket, Cohort cohort,
                           Outcome outcome, String detail) {
    }

    static final int MEMORY_PER_EXPERIMENT = 10_000;
    private static final int BATCH = 500;
    private static final Log LOG = Log.of("com.iretail.experimentation.core.ndc.experiment.decisions");

    private final SqlClient db;
    private final Map<String, Deque<Decision>> recent = new ConcurrentHashMap<>();
    private final LinkedBlockingQueue<Decision> pending = new LinkedBlockingQueue<>(100_000);
    private final Thread writer;
    private volatile boolean closed;

    DecisionLog(SqlClient db) {
        this.db = db;
        if (db == null) {
            writer = null;
        } else {
            writer = new Thread(this::writeLoop, "experiment-decision-writer");
            writer.setDaemon(true);
            writer.start();
        }
    }

    /** Records a decision: in memory now, in the database shortly. */
    void record(Decision d) {
        Deque<Decision> q = recent.computeIfAbsent(d.experimentId(), k -> new ArrayDeque<>());
        synchronized (q) {
            q.addFirst(d);
            if (q.size() > MEMORY_PER_EXPERIMENT) {
                q.removeLast();
            }
        }
        if (LOG.isInfoEnabled()) {
            LOG.info("DECISION {} {} {} {}={} bucket={} {} {}{}", d.experimentId(), d.requestId(), d.context(),
                    d.identifierType(), d.identifier(), d.bucket(), d.cohort(), d.outcome(),
                    d.detail() == null ? "" : " (" + d.detail() + ")");
        }
        if (writer != null && !pending.offer(d)) {
            LOG.warn("DECISION log queue full; {} for {} kept in memory only", d.outcome(), d.experimentId());
        }
    }

    /**
     * The latest decisions of an experiment, newest first, optionally only those of one identifier value or cohort:
     * from the database when there is one (every decision ever made), else from memory.
     */
    public List<Decision> find(String experimentId, String identifier, Cohort cohort, int limit) {
        int n = Math.max(1, Math.min(limit, 1000));
        if (db != null) {
            flush();
            StringBuilder sql = new StringBuilder("select decided_at, experiment_id, request_id, context, identifier_type, "
                    + "identifier, bucket, cohort, outcome, detail from experiment_decisions where experiment_id = ?");
            List<Object> params = new ArrayList<>(List.of(experimentId));
            if (identifier != null) {
                sql.append(" and identifier = ?");
                params.add(identifier);
            }
            if (cohort != null) {
                sql.append(" and cohort = ?");
                params.add(cohort.name());
            }
            sql.append(" order by decided_at desc, id desc limit ").append(n);
            return db.query(sql.toString(), r -> new Decision(r.getTimestamp(1).toInstant(), r.getString(2),
                    r.getString(3), r.getString(4), r.getString(5) == null ? null : IdentifierType.valueOf(r.getString(5)),
                    r.getString(6), (Integer) r.getObject(7), r.getString(8) == null ? null : Cohort.valueOf(r.getString(8)),
                    Outcome.valueOf(r.getString(9)), r.getString(10)), params.toArray());
        }
        Deque<Decision> q = recent.get(experimentId);
        if (q == null) {
            return List.of();
        }
        synchronized (q) {
            return q.stream().filter(d -> identifier == null || identifier.equals(d.identifier()))
                    .filter(d -> cohort == null || cohort == d.cohort()).limit(n).toList();
        }
    }

    /** Forgets an experiment's decisions (it was deleted). */
    void forget(String experimentId) {
        recent.remove(experimentId);
        if (db != null) {
            flush();
            db.update("delete from experiment_decisions where experiment_id = ?", experimentId);
        }
    }

    /** Writes whatever is waiting, now. */
    public void flush() {
        List<Decision> batch = new ArrayList<>();
        while (pending.drainTo(batch, BATCH) > 0) {
            write(batch);
            batch.clear();
        }
    }

    @Override
    public void close() {
        closed = true;
        if (writer != null) {
            writer.interrupt();
            flush();
        }
    }

    private void writeLoop() {
        List<Decision> batch = new ArrayList<>();
        while (!closed) {
            try {
                Decision first = pending.poll(1, TimeUnit.SECONDS);
                if (first == null) {
                    continue;
                }
                batch.add(first);
                pending.drainTo(batch, BATCH - 1);
                write(batch);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            } catch (RuntimeException e) {
                LOG.warn("DECISION log could not write {} decisions: {}", batch.size(), e.getMessage());
            } finally {
                batch.clear();
            }
        }
    }

    private synchronized void write(List<Decision> batch) {
        if (batch.isEmpty()) {
            return;
        }
        StringBuilder sql = new StringBuilder("insert into experiment_decisions (decided_at, experiment_id, request_id, "
                + "context, identifier_type, identifier, bucket, cohort, outcome, detail) values ");
        Object[] params = new Object[batch.size() * 10];
        int i = 0;
        for (Decision d : batch) {
            sql.append(i == 0 ? "" : ", ").append("(?, ?, ?, ?, ?, ?, ?, ?, ?, ?)");
            params[i++] = d.decidedAt();
            params[i++] = d.experimentId();
            params[i++] = d.requestId();
            params[i++] = d.context();
            params[i++] = d.identifierType() == null ? null : d.identifierType().name();
            params[i++] = d.identifier();
            params[i++] = d.bucket();
            params[i++] = d.cohort() == null ? null : d.cohort().name();
            params[i++] = d.outcome().name();
            params[i++] = d.detail();
        }
        db.update(sql.toString(), params);
    }
}
