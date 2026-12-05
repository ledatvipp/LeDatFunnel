package com.ledat.funnel.model;

import java.util.Locale;

/**
 * Distinguishes positive feature adoption metrics from player friction/error signals.
 */
public enum FeatureKind {
    ADOPTION(0, "feature.kind.adoption"),
    FRICTION(1, "feature.kind.friction");

    private final int id;
    private final String langKey;

    FeatureKind(int id, String langKey) {
        this.id = id;
        this.langKey = langKey;
    }

    public int id() {
        return id;
    }

    public String langKey() {
        return langKey;
    }

    public static FeatureKind fromId(int id) {
        return id == FRICTION.id ? FRICTION : ADOPTION;
    }

    public static FeatureKind fromCli(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        return switch (raw.trim().toLowerCase(Locale.ROOT)) {
            case "adoption", "feature", "features", "use", "uses" -> ADOPTION;
            case "friction", "error", "errors", "fail", "fails" -> FRICTION;
            default -> null;
        };
    }
}
