package com.ledat.funnel.model;

/**
 * Computed metrics for a single step in a funnel report.
 */
public record StepReport(
        int step,
        String name,
        long reached,
        double fromStartPct,
        double fromPrevPct,
        double dropPct,
        long lost,
        long quitHere,
        double avgSeconds,
        boolean bottleneck
) {
}
