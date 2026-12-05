package com.ledat.funnel.model;

/**
 * Session duration buckets recorded on quit.
 */
public enum DurationBucket {
    UNDER_1M(0, "bucket.under-1m", true),
    M1_5(1, "bucket.m1-5", true),
    M5_15(2, "bucket.m5-15", false),
    M15_60(3, "bucket.m15-60", false),
    OVER_60M(4, "bucket.over-60m", false);

    private final int id;
    private final String langKey;
    private final boolean earlyQuit;

    DurationBucket(int id, String langKey, boolean earlyQuit) {
        this.id = id;
        this.langKey = langKey;
        this.earlyQuit = earlyQuit;
    }

    public int id() {
        return id;
    }

    public String langKey() {
        return langKey;
    }

    /**
     * Returns {@code true} for quits under 5 minutes.
     */
    public boolean isEarlyQuit() {
        return earlyQuit;
    }

    public static DurationBucket fromId(int id) {
        for (DurationBucket bucket : values()) {
            if (bucket.id == id) {
                return bucket;
            }
        }
        return UNDER_1M;
    }
}
