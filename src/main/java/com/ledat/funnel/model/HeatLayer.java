package com.ledat.funnel.model;

import java.util.Locale;

/**
 * Spatial heatmap layers stored in {@code fn_heat}.
 */
public enum HeatLayer {
    PRESENCE(0, "presence", "layer.presence"),
    DEATH(1, "death", "layer.death"),
    QUIT_ALL(2, "quit", "layer.quit-all"),
    QUIT_NEWBIE(3, "quit_newbie", "layer.quit-newbie"),
    KILL(4, "kill", "layer.kill");

    private final int id;
    private final String cliName;
    private final String langKey;

    HeatLayer(int id, String cliName, String langKey) {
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

    public static HeatLayer fromId(int id) {
        for (HeatLayer layer : values()) {
            if (layer.id == id) {
                return layer;
            }
        }
        return PRESENCE;
    }

    public static HeatLayer fromCli(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        return switch (raw.trim().toLowerCase(Locale.ROOT)) {
            case "presence" -> PRESENCE;
            case "death" -> DEATH;
            case "quit", "quit_all" -> QUIT_ALL;
            case "quit_newbie", "newbie_quit" -> QUIT_NEWBIE;
            case "kill" -> KILL;
            default -> null;
        };
    }
}
