package com.ledat.funnel.model;

/**
 * Snapshot of RAM counters and flush health for {@code /funnel debug}.
 */
public record DebugSnapshot(
        String serverId,
        int activeSessions,
        int funnelKeys,
        int cohortKeys,
        int quitKeys,
        int heatKeys,
        int featureKeys,
        int activeHooks,
        long lastFlushEpochSec,
        long lastFlushDurationMs,
        int dictSize,
        int consecutiveFailures,
        long droppedOnOverflow,
        String lastError
) {
}
