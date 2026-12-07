package com.ledat.funnel.model;

/**
 * Aggregated PlayerPoints earn/spend/transfer entry over a filtered window.
 */
public record EconEntry(
        String sourceFullName,
        String sourceKey,
        String displayName,
        EconFlowKind kind,
        long txCount,
        long uniqueUsers,
        long totalAmount,
        long maxTx,
        double avgPerTx,
        double sharePct
) {
}
