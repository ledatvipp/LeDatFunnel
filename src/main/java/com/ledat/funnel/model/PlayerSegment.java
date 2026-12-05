package com.ledat.funnel.model;

import java.util.Locale;

/**
 * Player segment for churn diagnostics.
 */
public enum PlayerSegment {
    ALL(-1, "all", "segment.all"),
    NEW(0, "new", "segment.new"),
    RETURNING(1, "returning", "segment.returning");

    private final int id;
    private final String cliName;
    private final String langKey;

    PlayerSegment(int id, String cliName, String langKey) {
        this.id = id;
        this.cliName = cliName;
        this.langKey = langKey;
    }

    public int id() {
        return id;
    }

    public String cliName() {
        return cliName;
    }

    public String langKey() {
        return langKey;
    }

    public static PlayerSegment fromCli(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        return switch (raw.trim().toLowerCase(Locale.ROOT)) {
            case "all" -> ALL;
            case "new" -> NEW;
            case "returning", "old" -> RETURNING;
            default -> null;
        };
    }
}
