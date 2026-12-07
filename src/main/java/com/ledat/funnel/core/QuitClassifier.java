package com.ledat.funnel.core;

import com.ledat.funnel.model.DurationBucket;
import com.ledat.funnel.model.QuitReasonCode;

/**
 * Pure classifier for session duration buckets and player exit reasons.
 */
public final class QuitClassifier {

    public static final long RESOURCE_PACK_MAX_SESSION_SECONDS = 180L;

    private QuitClassifier() {
    }

    public record QuitSnapshot(
            long sessionSeconds,
            boolean resourcePackFailed,
            boolean kickedOrTimedOut,
            boolean diedByPvpRecently,
            boolean diedByPveRecently,
            boolean movedFromSpawn,
            boolean engaged,
            boolean usedMenuOrCmd,
            boolean hasUnfinishedFunnel,
            boolean completedTutorialRecently
    ) {
        public QuitSnapshot(
                long sessionSeconds,
                boolean resourcePackFailed,
                boolean kickedOrTimedOut,
                boolean diedByPvpRecently,
                boolean diedByPveRecently,
                boolean movedFromSpawn,
                boolean engaged,
                boolean usedMenuOrCmd,
                boolean hasUnfinishedFunnel
        ) {
            this(sessionSeconds, resourcePackFailed, kickedOrTimedOut, diedByPvpRecently, diedByPveRecently,
                    movedFromSpawn, engaged, usedMenuOrCmd, hasUnfinishedFunnel, false);
        }
    }

    public static DurationBucket bucketOf(long sessionSeconds) {
        long clamped = Math.max(0L, sessionSeconds);
        if (clamped < 60L) {
            return DurationBucket.UNDER_1M;
        }
        if (clamped < 300L) {
            return DurationBucket.M1_5;
        }
        if (clamped < 900L) {
            return DurationBucket.M5_15;
        }
        if (clamped < 3600L) {
            return DurationBucket.M15_60;
        }
        return DurationBucket.OVER_60M;
    }

    public static QuitReasonCode classify(QuitSnapshot snapshot) {
        if (snapshot.resourcePackFailed() && snapshot.sessionSeconds() <= RESOURCE_PACK_MAX_SESSION_SECONDS) {
            return QuitReasonCode.RESOURCE_PACK_FAIL;
        }
        if (snapshot.kickedOrTimedOut()) {
            return QuitReasonCode.KICKED_OR_TIMEOUT;
        }
        if (snapshot.diedByPvpRecently()) {
            return QuitReasonCode.QUIT_AFTER_PVP_DEATH;
        }
        if (snapshot.diedByPveRecently()) {
            return QuitReasonCode.QUIT_AFTER_PVE_DEATH;
        }
        if (!snapshot.movedFromSpawn() && !snapshot.engaged() && !snapshot.usedMenuOrCmd()) {
            return QuitReasonCode.ZERO_PROGRESS_IDLE;
        }
        if (snapshot.completedTutorialRecently()) {
            return QuitReasonCode.QUIT_AFTER_TUTORIAL_COMPLETE;
        }
        if (snapshot.hasUnfinishedFunnel()) {
            return QuitReasonCode.STUCK_IN_FUNNEL;
        }
        return QuitReasonCode.NORMAL;
    }
}
