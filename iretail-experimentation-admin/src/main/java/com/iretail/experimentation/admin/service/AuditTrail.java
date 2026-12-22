package com.iretail.experimentation.admin.service;

import java.time.Instant;
import java.util.List;

/** Records every admin change. Swap the in-memory default for a table-backed implementation. */
public interface AuditTrail {

    record Entry(String action, String experimentKey, Instant at) {
    }

    void record(Entry entry);

    List<Entry> entries();
}
