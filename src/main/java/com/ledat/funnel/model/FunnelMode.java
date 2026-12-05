package com.ledat.funnel.model;

import java.util.Locale;

/**
 * Tracking mode of a funnel definition.
 */
public enum FunnelMode {
    ONBOARDING(0),
    SESSION(1);

    private final int id;

    FunnelMode(int id) {
        this.id = id;
    }

    public int id() {
        return id;
    }

    public static FunnelMode fromId(int id) {
        return id == SESSION.id ? SESSION : ONBOARDING;
    }

    public static FunnelMode fromConfig(String raw) {
        if (raw == null || raw.isBlank()) {
            return ONBOARDING;
        }
        return switch (raw.trim().toLowerCase(Locale.ROOT)) {
            case "onboarding" -> ONBOARDING;
            case "session" -> SESSION;
            default -> throw new IllegalArgumentException("Unknown funnel mode: " + raw);
        };
    }
}
