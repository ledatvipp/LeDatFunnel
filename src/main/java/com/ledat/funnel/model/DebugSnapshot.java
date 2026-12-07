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
        int econKeys,
        int segmentKeys,
        int activeHooks,
        long lastFlushEpochSec,
        long lastFlushDurationMs,
        int dictSize,
        int consecutiveFailures,
        long droppedOnOverflow,
        String lastError,
        String schedulerMode,
        String heatmapScope
) {
    public DebugSnapshot(
            String serverId,
            int activeSessions,
            int funnelKeys,
            int cohortKeys,
            int quitKeys,
            int heatKeys,
            int featureKeys,
            int econKeys,
            int segmentKeys,
            int activeHooks,
            long lastFlushEpochSec,
            long lastFlushDurationMs,
            int dictSize,
            int consecutiveFailures,
            long droppedOnOverflow,
            String lastError
    ) {
        this(serverId, activeSessions, funnelKeys, cohortKeys, quitKeys, heatKeys, featureKeys, econKeys,
                segmentKeys, activeHooks, lastFlushEpochSec, lastFlushDurationMs, dictSize,
                consecutiveFailures, droppedOnOverflow, lastError, "Direct", "spawn-and-warps");
    }

    public DebugSnapshot(
            String serverId,
            int activeSessions,
            int funnelKeys,
            int cohortKeys,
            int quitKeys,
            int heatKeys,
            int featureKeys,
            int econKeys,
            int activeHooks,
            long lastFlushEpochSec,
            long lastFlushDurationMs,
            int dictSize,
            int consecutiveFailures,
            long droppedOnOverflow,
            String lastError
    ) {
        this(serverId, activeSessions, funnelKeys, cohortKeys, quitKeys, heatKeys, featureKeys, econKeys, 0,
                activeHooks, lastFlushEpochSec, lastFlushDurationMs, dictSize, consecutiveFailures, droppedOnOverflow, lastError,
                "Direct", "spawn-and-warps");
    }
}
