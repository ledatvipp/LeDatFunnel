package com.ledat.funnel.core;

import com.ledat.funnel.core.FunnelConfig.CompiledConfig;
import com.ledat.funnel.core.FunnelConfig.WorldHeatRule;
import com.ledat.funnel.model.HeatmapScopeMode;

import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Pure policy determining whether worlds and coordinates qualify for heatmap tracking and terrain scanning.
 * Prevents multi-thousand-chunk open survival worlds from bloating RAM, CPU, and SQL storage.
 */
public final class HeatmapScopePolicy {

    public static final Set<String> DEFAULT_WILDERNESS_WORLDS = Set.of(
            "world",
            "world_nether",
            "world_the_end",
            "survival",
            "smp",
            "wild",
            "wilderness",
            "resource",
            "farm",
            "superiorworld",
            "bskyblock_world",
            "asb_world",
            "plotworld"
    );

    private static final List<String> WILDERNESS_PREFIXES = List.of(
            "world_nether",
            "world_the_end",
            "resource_",
            "wild_",
            "survival_",
            "smp_",
            "island_",
            "superiorworld_",
            "plot_"
    );

    private HeatmapScopePolicy() {
    }

    public static boolean isWildernessWorld(String worldName, Set<String> configuredWilderness) {
        if (worldName == null || worldName.isBlank()) {
            return false;
        }
        String low = worldName.toLowerCase(Locale.ROOT);
        Set<String> set = (configuredWilderness == null || configuredWilderness.isEmpty())
                ? DEFAULT_WILDERNESS_WORLDS
                : configuredWilderness;
        for (String entry : set) {
            if (entry == null || entry.isBlank()) {
                continue;
            }
            String clean = entry.toLowerCase(Locale.ROOT);
            if (low.equals(clean) || low.startsWith(clean + "_")) {
                return true;
            }
        }
        for (String prefix : WILDERNESS_PREFIXES) {
            if (low.startsWith(prefix)) {
                return true;
            }
        }
        return false;
    }

    public static boolean shouldScanWorld(CompiledConfig cfg, String worldName, List<int[]> warpCoords) {
        if (cfg == null || !cfg.heatmapEnabled() || worldName == null || worldName.isBlank()) {
            return false;
        }
        if (cfg.blacklistWorlds().contains(worldName)) {
            return false;
        }
        if (cfg.heatmapScopeMode() == HeatmapScopeMode.ALL) {
            return true;
        }
        if (cfg.worldHeatRules().containsKey(worldName)) {
            return true;
        }
        boolean hasWarps = warpCoords != null && !warpCoords.isEmpty();
        if (cfg.heatmapScopeMode() == HeatmapScopeMode.WHITELIST) {
            return hasWarps;
        }
        if (isWildernessWorld(worldName, cfg.wildernessWorlds())) {
            return hasWarps;
        }
        return true;
    }

    public static boolean isPointAllowed(
            CompiledConfig cfg,
            String worldName,
            double x,
            double z,
            double spawnX,
            double spawnZ,
            List<int[]> warpCoords,
            boolean checkPresenceOnly
    ) {
        if (cfg == null || !cfg.heatmapEnabled() || worldName == null || worldName.isBlank()) {
            return false;
        }
        if (cfg.blacklistWorlds().contains(worldName)) {
            return false;
        }
        WorldHeatRule rule = cfg.heatRuleFor(worldName);
        if (cfg.heatmapScopeMode() == HeatmapScopeMode.ALL) {
            if (!checkPresenceOnly || rule.presenceRadius() < 0) {
                return true;
            }
            return HeatmapMath.withinRadius(x, z, spawnX, spawnZ, rule.presenceRadius());
        }

        int warpRadius = cfg.heatmapWarpRadiusBlocks();
        if (warpCoords != null && warpRadius > 0) {
            for (int[] xz : warpCoords) {
                if (xz != null && xz.length >= 2 && HeatmapMath.withinRadius(x, z, xz[0], xz[1], warpRadius)) {
                    return true;
                }
            }
        }

        if (cfg.worldHeatRules().containsKey(worldName)) {
            int spawnRadius = rule.presenceRadius() >= 0 ? rule.presenceRadius() : cfg.heatmapSpawnRadiusBlocks();
            return HeatmapMath.withinRadius(x, z, spawnX, spawnZ, spawnRadius);
        }
        if (cfg.heatmapScopeMode() == HeatmapScopeMode.WHITELIST) {
            return false;
        }
        if (isWildernessWorld(worldName, cfg.wildernessWorlds())) {
            return false;
        }
        int focalRadius = cfg.heatmapSpawnRadiusBlocks();
        return HeatmapMath.withinRadius(x, z, spawnX, spawnZ, focalRadius);
    }
}
