package com.ledat.funnel.model;

import java.util.List;

/**
 * Summary report of feature adoption or friction signals over a filtered window.
 */
public record FeatureReport(
        int rangeDays,
        PlayerSegment segment,
        FeatureKind kind,
        long totalUses,
        long totalUnique,
        List<FeatureEntry> entries
) {
    public FeatureReport {
        entries = entries == null ? List.of() : List.copyOf(entries);
    }
}
