package com.ledat.funnel.model;

import java.util.Locale;

/**
 * Spatial filtering mode for heatmap tracking and terrain/landmark scanning.
 */
public enum HeatmapScopeMode {
    SPAWN_AND_WARPS("spawn-and-warps"),
    WHITELIST("whitelist"),
    ALL("all");

    private final String id;

    HeatmapScopeMode(String id) {
        this.id = id;
    }

    public String id() {
        return id;
    }

    public static HeatmapScopeMode fromConfig(String raw) {
        if (raw == null || raw.isBlank()) {
            return SPAWN_AND_WARPS;
        }
        String normalized = raw.trim().toLowerCase(Locale.ROOT).replace('_', '-');
        return switch (normalized) {
            case "spawn-and-warps", "spawn-warps", "focal" -> SPAWN_AND_WARPS;
            case "whitelist" -> WHITELIST;
            case "all" -> ALL;
            default -> throw new IllegalArgumentException("Unknown heatmap.scope-mode: " + raw);
        };
    }
}
