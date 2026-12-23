package com.iretail.experimentation.core.ndc.experiment;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;

/**
 * The few SQL calls the experiment service makes against the {@code experiment_shoppers} and
 * {@code experiment_decisions} tables (see {@code META-INF/ndc-experiment/schema.sql}). Parameters are bound in order;
 * {@link java.time.Instant} and {@link java.math.BigDecimal} values must be supported. ndc-offer-design adapts its
 * {@code Database} to this; another host can implement it over a {@code DataSource}.
 */
public interface SqlClient {

    /** One row of a result as a value. */
    @FunctionalInterface
    interface RowMapper<T> {
        T map(ResultSet row) throws SQLException;
    }

    /** Runs an insert, update or delete; returns the number of rows changed. */
    int update(String sql, Object... params);

    <T> List<T> query(String sql, RowMapper<T> mapper, Object... params);

    /** Runs a {@code select count(*)} and returns the count. */
    long count(String sql, Object... params);
}
