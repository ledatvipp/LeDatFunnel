package com.ledat.funnel.core;

import java.time.Instant;
import java.time.ZoneId;

/**
 * Pure date/time and retention bitmask calculations.
 */
public final class RetentionMath {

    public static final int MAX_RETENTION_DAY = 63;

    private RetentionMath() {
    }

    /**
     * Converts an epoch timestamp (seconds) into a day index using the given time zone.
     */
    public static int day(long epochSeconds, ZoneId zone) {
        int offsetSeconds = zone.getRules().getOffset(Instant.ofEpochSecond(epochSeconds)).getTotalSeconds();
        return day(epochSeconds, offsetSeconds);
    }

    /**
     * Converts an epoch timestamp (seconds) into a day index using a fixed offset in seconds.
     */
    public static int day(long epochSeconds, int offsetSeconds) {
        return (int) Math.floorDiv(epochSeconds + offsetSeconds, 86_400L);
    }

    public static boolean isBitSet(int mask, int bitIndex) {
        if (bitIndex < 0 || bitIndex > 30) {
            return false;
        }
        return (mask & (1 << bitIndex)) != 0;
    }

    public static int setBit(int mask, int bitIndex) {
        if (bitIndex < 0 || bitIndex > 30) {
            return mask;
        }
        return mask | (1 << bitIndex);
    }

    /**
     * Returns {@code true} if a cohort from {@code cohortDay} is mature enough to measure Dn retention
     * on {@code today} (i.e. {@code cohortDay + n <= today - 1}).
     */
    public static boolean isCohortMature(int cohortDay, int nDays, int today) {
        return cohortDay > 0 && nDays >= 1 && (long) cohortDay + nDays <= (long) today - 1L;
    }

    public static double percentage(long part, long total) {
        if (total <= 0L || part <= 0L) {
            return 0.0;
        }
        return Math.min(100.0, (part * 100.0) / total);
    }
}
