package com.ledat.funnel.model;

import java.util.List;

/**
 * PlayerPoints balance, earn/spend velocity (PP per active player-hour), and top sources/sinks.
 */
public record EconReport(
        int rangeDays,
        PlayerSegment segment,
        long activePlayerMinutes,
        long totalFreeEarned,
        long totalPaidEarned,
        long totalSpent,
        long totalP2p,
        double freeEarnPerHour,
        double paidEarnPerHour,
        double spendPerHour,
        double sinkRatioPct,
        List<EconEntry> topFreeSources,
        List<EconEntry> topPaidSources,
        List<EconEntry> topSinks
) {
    public EconReport {
        topFreeSources = topFreeSources == null ? List.of() : List.copyOf(topFreeSources);
        topPaidSources = topPaidSources == null ? List.of() : List.copyOf(topPaidSources);
        topSinks = topSinks == null ? List.of() : List.copyOf(topSinks);
    }

    public static EconReport empty(int rangeDays, PlayerSegment segment) {
        return new EconReport(rangeDays, segment, 0L, 0L, 0L, 0L, 0L, 0.0, 0.0, 0.0, 0.0,
                List.of(), List.of(), List.of());
    }
}
