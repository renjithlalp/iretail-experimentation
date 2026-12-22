package com.iretail.experimentation.core.spi;

import java.time.Instant;

/** Time source port so that admin audit timestamps are testable. */
@FunctionalInterface
public interface Clock {

    Instant now();
}
