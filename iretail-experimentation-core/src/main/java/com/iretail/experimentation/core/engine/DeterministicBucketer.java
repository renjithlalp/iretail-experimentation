package com.iretail.experimentation.core.engine;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/**
 * Maps {@code experimentKey:subjectId} to a stable bucket in [0, BUCKETS).
 * The same subject always lands in the same bucket for a given experiment, and different
 * experiments bucket independently because the experiment key is part of the hash input.
 */
public final class DeterministicBucketer {

    public static final int BUCKETS = 10_000;

    public int bucket(String experimentKey, String subjectId) {
        try {
            MessageDigest sha = MessageDigest.getInstance("SHA-256");
            byte[] digest = sha.digest((experimentKey + ":" + subjectId).getBytes(StandardCharsets.UTF_8));
            long value = ByteBuffer.wrap(digest, 0, Long.BYTES).getLong() & Long.MAX_VALUE;
            return (int) (value % BUCKETS);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available", e);
        }
    }
}
