package com.ledat.funnel.core;

import java.util.Locale;

/**
 * Maps Minecraft client brand plugin-channel strings into normalized analytics keys.
 */
public final class ClientBrandClassifier {

    private ClientBrandClassifier() {
    }

    public static String classify(String rawBrand, boolean isBedrock) {
        if (isBedrock) {
            return "client:bedrock";
        }
        if (rawBrand == null || rawBrand.isBlank()) {
            return "client:unknown";
        }
        String low = rawBrand.trim().toLowerCase(Locale.ROOT);
        if (low.contains("geyser") || low.contains("floodgate")) {
            return "client:bedrock";
        }
        if (low.contains("lunar")) {
            return "client:lunar";
        }
        if (low.contains("badlion")) {
            return "client:badlion";
        }
        if (low.contains("feather")) {
            return "client:feather";
        }
        if (low.contains("labymod")) {
            return "client:labymod";
        }
        if (low.contains("fabric") || low.contains("quilt")) {
            return "client:fabric";
        }
        if (low.contains("neoforge") || low.contains("forge") || low.equals("fml")) {
            return "client:forge";
        }
        if (low.equals("vanilla") || low.contains("vanilla")) {
            return "client:vanilla";
        }
        return "client:other";
    }
}
