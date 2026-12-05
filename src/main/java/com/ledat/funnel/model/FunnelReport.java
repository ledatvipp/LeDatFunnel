package com.ledat.funnel.model;

import java.util.List;

/**
 * Aggregated funnel report for a time window.
 */
public record FunnelReport(
        String funnelFullName,
        String displayName,
        FunnelMode mode,
        int rangeDays,
        long started,
        double completionPct,
        int bottleneckStep,
        List<StepReport> steps,
        Insight insight
) {
    public FunnelReport {
        steps = steps == null ? List.of() : List.copyOf(steps);
    }
}
