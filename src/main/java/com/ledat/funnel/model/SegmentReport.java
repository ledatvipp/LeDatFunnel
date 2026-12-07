package com.ledat.funnel.model;

import java.util.List;

/**
 * Aggregated Roblox-style segment comparison report for one {@link SegmentDimension}.
 */
public record SegmentReport(
        int rangeDays,
        SegmentDimension dimension,
        List<SegmentEntry> entries,
        Insight insight
) {
    public SegmentReport {
        entries = entries == null ? List.of() : List.copyOf(entries);
    }

    public static SegmentReport empty(int rangeDays, SegmentDimension dimension, Insight insight) {
        return new SegmentReport(rangeDays, dimension, List.of(), insight);
    }
}
