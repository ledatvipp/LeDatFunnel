package com.ledat.funnel.model;

/**
 * Aggregated comparison metrics for one bucket within a {@link SegmentDimension}.
 */
public record SegmentEntry(
        SegmentDimension dimension,
        int bucket,
        long activeUsers,
        long newUsers,
        long d1Returned,
        long d7Returned,
        long sessions,
        long playtimeMinutes,
        long earlyQuits,
        long payers,
        double avgSessionMinutes,
        double earlyQuitPct,
        double d1Pct,
        double d7Pct,
        double payerConversionPct
) {
}
