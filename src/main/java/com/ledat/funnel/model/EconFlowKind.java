package com.ledat.funnel.model;

import java.util.Locale;

/**
 * Classification of PlayerPoints / currency flows and active playtime denominator.
 */
public enum EconFlowKind {
    EARN_FREE(0, "econ.kind.earn-free"),
    EARN_PAID(1, "econ.kind.earn-paid"),
    SPEND(2, "econ.kind.spend"),
    P2P_TRANSFER(3, "econ.kind.p2p"),
    ACTIVE_MINUTES(4, "econ.kind.active-minutes");

    private final int id;
    private final String langKey;

    EconFlowKind(int id, String langKey) {
        this.id = id;
        this.langKey = langKey;
    }

    public int id() {
        return id;
    }

    public String langKey() {
        return langKey;
    }

    public static EconFlowKind fromId(int id) {
        return switch (id) {
            case 1 -> EARN_PAID;
            case 2 -> SPEND;
            case 3 -> P2P_TRANSFER;
            case 4 -> ACTIVE_MINUTES;
            default -> EARN_FREE;
        };
    }

    public static EconFlowKind fromCli(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        return switch (raw.trim().toLowerCase(Locale.ROOT)) {
            case "free", "earn", "earn-free", "earn_free" -> EARN_FREE;
            case "paid", "topup", "nap", "earn-paid", "earn_paid" -> EARN_PAID;
            case "spend", "sink", "tieu", "buy" -> SPEND;
            case "p2p", "pay", "transfer" -> P2P_TRANSFER;
            case "all" -> ACTIVE_MINUTES; // sentinel for showing overview in CLI
            default -> null;
        };
    }
}
