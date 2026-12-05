package com.ledat.funnel.model;

/**
 * Aggregated feature adoption or friction signal entry for a time window.
 */
public record FeatureEntry(
        String featureFullName,
        String featureKey,
        String displayName,
        FeatureKind kind,
        long uses,
        long uniqueUsers,
        double sharePct
) {
}
