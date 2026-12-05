package com.ledat.funnel.model;

import java.util.Map;

/**
 * Aggregated quit reason and session duration diagnostics.
 */
public record ChurnReport(
        int rangeDays,
        PlayerSegment segment,
        long totalQuits,
        double earlyQuitPct,
        Map<DurationBucket, Long> byBucket,
        Map<QuitReasonCode, Long> byReason,
        CohortReport cohort,
        Insight insight
) {
    public ChurnReport {
        byBucket = byBucket == null ? Map.of() : Map.copyOf(byBucket);
        byReason = byReason == null ? Map.of() : Map.copyOf(byReason);
        cohort = cohort == null ? CohortReport.EMPTY : cohort;
    }
}
