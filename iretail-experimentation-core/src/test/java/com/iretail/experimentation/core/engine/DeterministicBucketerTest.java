package com.iretail.experimentation.core.engine;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class DeterministicBucketerTest {

    private final DeterministicBucketer bucketer = new DeterministicBucketer();

    @Test
    void bucketIsStableAndInRange() {
        int first = bucketer.bucket("exp", "user-1");

        assertThat(first).isBetween(0, DeterministicBucketer.BUCKETS - 1);
        assertThat(bucketer.bucket("exp", "user-1")).isEqualTo(first);
    }

    @Test
    void experimentKeyChangesTheBucketForTheSameSubject() {
        int differing = 0;
        for (int i = 0; i < 200; i++) {
            if (bucketer.bucket("exp-a", "u" + i) != bucketer.bucket("exp-b", "u" + i)) {
                differing++;
            }
        }
        assertThat(differing).isGreaterThan(150);
    }
}
