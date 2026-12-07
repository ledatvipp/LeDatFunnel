package com.ledat.funnel.core;

import com.ledat.funnel.model.DurationBucket;
import com.ledat.funnel.model.QuitReasonCode;

import java.util.Locale;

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

    /**
     * Normalizes a server kick message into a bounded context key ({@code kick:<tag>})
     * so player snapshots and friction telemetry pinpoint why a kick occurred.
     */
    public static String classifyKickReason(String rawReason) {
        if (rawReason == null || rawReason.isBlank()) {
            return "kick:other";
        }
        String low = rawReason.toLowerCase(Locale.ROOT);
        if (low.contains("afk") || low.contains("idle") || low.contains("khong hoat dong") || low.contains("không hoạt động")) {
            return "kick:afk";
        }
        if (low.contains("anticheat") || low.contains("cheat") || low.contains("hack")
                || low.contains("killaura") || low.contains("grim") || low.contains("matrix")
                || low.contains("vulcan") || low.contains("spartan") || low.contains("unfair")) {
            return "kick:anticheat";
        }
        if (low.contains("restart") || low.contains("reboot") || low.contains("shutting down")
                || low.contains("shutdown") || low.contains("maintenance") || low.contains("bảo trì")
                || low.contains("bao tri") || low.contains("reloading")) {
            return "kick:restart";
        }
        if (low.contains("server is full") || low.contains("server full") || low.contains("đã đầy") || low.contains("full slot")) {
            return "kick:full";
        }
        if (low.contains("timed out") || low.contains("timeout") || low.contains("keepalive") || low.contains("readtimeout")) {
            return "kick:timeout";
        }
        if (low.contains("spam") || low.contains("flood") || low.contains("packet")) {
            return "kick:spam";
        }
        if (low.contains("ban") || low.contains("blacklist") || low.contains("bị cấm") || low.contains("bi cam")) {
            return "kick:ban";
        }
        return "kick:other";
    }
}
