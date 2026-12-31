package com.iretail.experimentation.core.ndc.experiment;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/**
 * Sticky, stateless cohort assignment: the same shopper always lands in the same cohort of the same experiment, on any
 * server, without storing anything. The experiment id is part of the hash, so two experiments split the same shoppers
 * independently of each other.
 *
 * <pre>
 * bucket = first 4 bytes of SHA-256(experimentId + ":" + salt + ":" + identifier), as an unsigned number, mod 10 000
 * cohort = TEST when bucket &lt; testPercent x 100, else CONTROL
 * </pre>
 */
public final class Bucketing {

    static final int BUCKETS = 10_000;

    private static final ThreadLocal<MessageDigest> SHA256 = ThreadLocal.withInitial(() -> {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is always available on the JVM", e);
        }
    });

    private Bucketing() {
    }

    /** The bucket, 0 to 9 999, of a shopper in an experiment with no salt. */
    public static int bucket(String experimentId, String shopperKey) {
        return bucket(experimentId, "", shopperKey);
    }

    /**
     * The bucket, 0 to 9 999, of a customer's identifier in an experiment: hash of the experiment id, the experiment's
     * salt and the identifier. An empty salt (experiments created before salts) hashes {@code experimentId:identifier}.
     */
    public static int bucket(String experimentId, String salt, String identifier) {
        String input = salt == null || salt.isEmpty() ? experimentId + ":" + identifier
                : experimentId + ":" + salt + ":" + identifier;
        byte[] h = SHA256.get().digest(input.getBytes(StandardCharsets.UTF_8));
        long n = ((h[0] & 0xffL) << 24) | ((h[1] & 0xffL) << 16) | ((h[2] & 0xffL) << 8) | (h[3] & 0xffL);
        return (int) (n % BUCKETS);
    }

    /** The cohort of an identifier in an experiment, with its salt and test percent. */
    public static Cohort assign(Experiment e, String identifier) {
        return cohortOf(bucket(e.id(), e.salt(), identifier), e.testPercent());
    }

    public static Cohort assign(String experimentId, String shopperKey, int testPercent) {
        return cohortOf(bucket(experimentId, shopperKey), testPercent);
    }

    /**
     * A random cohort for a probabilistic experiment: TEST with probability {@code testPercent}%. The caller stores the
     * result with the shopper, so the same shopper keeps it on later searches.
     */
    public static Cohort randomCohort(int testPercent, java.security.SecureRandom random) {
        return random.nextInt(100) < testPercent ? Cohort.TEST : Cohort.CONTROL;
    }

    /** TEST when the bucket falls in the first {@code testPercent} of the buckets, else CONTROL. */
    public static Cohort cohortOf(int bucket, int testPercent) {
        return bucket < testPercent * (BUCKETS / 100) ? Cohort.TEST : Cohort.CONTROL;
    }
}
