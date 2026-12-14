package com.ledat.funnel.core;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.inventory.PlayerInventory;

import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;

/**
 * Fixed-cardinality classifiers for low-disk behavioral analytics (6 peak-hour slots,
 * 5 client protocol buckets, stationary AFK checks, and full-inventory detection).
 */
public final class BehaviorAnalyticsClassifier {

    public static final double LOW_TPS_THRESHOLD = 17.5;

    private BehaviorAnalyticsClassifier() {
    }

    /**
     * Maps epoch seconds into one of 6 fixed 4-hour activity buckets in {@code zone}.
     */
    public static String peakHourSlotKey(long epochSec, ZoneId zone) {
        ZoneId z = zone != null ? zone : ZoneId.of("Asia/Ho_Chi_Minh");
        int hour = ZonedDateTime.ofInstant(Instant.ofEpochSecond(Math.max(0L, epochSec)), z).getHour();
        if (hour < 4) return "activity:slot_00_04";
        if (hour < 8) return "activity:slot_04_08";
        if (hour < 12) return "activity:slot_08_12";
        if (hour < 16) return "activity:slot_12_16";
        if (hour < 20) return "activity:slot_16_20";
        return "activity:slot_20_24";
    }

    /**
     * Buckets Minecraft protocol versions into 5 compact dictionary keys.
     */
    public static String mcVersionKey(int protocolVersion, boolean isBedrock) {
        if (isBedrock) {
            return "mcver:bedrock";
        }
        if (protocolVersion <= 0) {
            return null;
        }
        if (protocolVersion >= 767) {
            return "mcver:1_21_plus";
        }
        if (protocolVersion >= 763) {
            return "mcver:1_20";
        }
        if (protocolVersion >= 759) {
            return "mcver:1_19";
        }
        return "mcver:1_18_or_older";
    }

    public static int readProtocolVersionSafely(Player player) {
        if (player == null) {
            return -1;
        }
        try {
            return player.getProtocolVersion();
        } catch (Throwable ignored) {
            return -1;
        }
    }

    /**
     * O(36) check returning true when all main inventory storage slots are occupied.
     */
    public static boolean isInventoryFull(PlayerInventory inv) {
        return inv != null && inv.firstEmpty() == -1;
    }

    public static int yawBucket(float yaw) {
        int deg = Math.floorMod(Math.round(yaw), 360);
        return deg / 15;
    }

    public static double readCurrentTpsSafely() {
        try {
            if (Bukkit.getServer() == null) {
                return 20.0;
            }
            double[] tps = Bukkit.getTPS();
            return (tps != null && tps.length > 0 && Double.isFinite(tps[0])) ? tps[0] : 20.0;
        } catch (Throwable ignored) {
            return 20.0;
        }
    }
}
