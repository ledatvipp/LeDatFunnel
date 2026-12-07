package com.ledat.funnel.core;

import com.ledat.funnel.core.FunnelConfig.CompiledConfig;
import com.ledat.funnel.model.HeatmapScopeMode;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HeatmapScopePolicyTest {

    @Test
    void skipsGiantWildernessWorldsWithoutWarpsAndTracksWarpZonesOnly() {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.set("server-id", "survival");
        CompiledConfig cfg = FunnelConfig.compile(yaml).config();

        assertEquals(HeatmapScopeMode.SPAWN_AND_WARPS, cfg.heatmapScopeMode());
        assertTrue(HeatmapScopePolicy.isWildernessWorld("world", cfg.wildernessWorlds()));
        assertTrue(HeatmapScopePolicy.isWildernessWorld("world_nether", cfg.wildernessWorlds()));
        assertTrue(HeatmapScopePolicy.isWildernessWorld("SuperiorWorld", cfg.wildernessWorlds()));
        assertFalse(HeatmapScopePolicy.isWildernessWorld("spawn", cfg.wildernessWorlds()));
        assertFalse(HeatmapScopePolicy.isWildernessWorld("pvp_arena", cfg.wildernessWorlds()));

        // Wilderness overworld with NO warps is skipped completely from scanning & presence/quit tracking
        assertFalse(HeatmapScopePolicy.shouldScanWorld(cfg, "world", List.of()));
        assertFalse(HeatmapScopePolicy.isPointAllowed(cfg, "world", 5, 5, 0, 0, List.of(), false));

        // Wilderness overworld WITH a warp at (1200, -800) allows scanning & points within 96b of that warp only
        List<int[]> warps = List.of(new int[]{1200, -800});
        assertTrue(HeatmapScopePolicy.shouldScanWorld(cfg, "world", warps));
        assertTrue(HeatmapScopePolicy.isPointAllowed(cfg, "world", 1230, -780, 0, 0, warps, false));
        // Far away survival wilderness base is excluded on ALL layers (presence, quit, death)
        assertFalse(HeatmapScopePolicy.isPointAllowed(cfg, "world", 5000, -4000, 0, 0, warps, false));
        assertFalse(HeatmapScopePolicy.isPointAllowed(cfg, "world", 0, 0, 0, 0, warps, false));
    }

    @Test
    void allowsSpawnAndWarpsInCompactFocalWorldsAndRespectsWhitelistAndAllModes() {
        YamlConfiguration focalYaml = new YamlConfiguration();
        focalYaml.set("server-id", "skyrng");
        CompiledConfig focalCfg = FunnelConfig.compile(focalYaml).config();

        assertTrue(HeatmapScopePolicy.shouldScanWorld(focalCfg, "spawn", List.of()));
        assertTrue(HeatmapScopePolicy.isPointAllowed(focalCfg, "spawn", 120, -100, 0, 0, List.of(), true));
        assertFalse(HeatmapScopePolicy.isPointAllowed(focalCfg, "spawn", 400, 400, 0, 0, List.of(), false));

        // Whitelist mode only tracks configured heatmap.worlds or worlds with warps
        YamlConfiguration wlYaml = new YamlConfiguration();
        wlYaml.set("server-id", "smp");
        wlYaml.set("heatmap.scope-mode", "whitelist");
        wlYaml.set("heatmap.worlds.spawn.cell-size", 8);
        wlYaml.set("heatmap.worlds.spawn.presence-radius", 128);
        CompiledConfig wlCfg = FunnelConfig.compile(wlYaml).config();

        assertTrue(HeatmapScopePolicy.shouldScanWorld(wlCfg, "spawn", List.of()));
        assertFalse(HeatmapScopePolicy.shouldScanWorld(wlCfg, "dungeon_1", List.of()));
        assertTrue(HeatmapScopePolicy.isPointAllowed(wlCfg, "spawn", 80, 80, 0, 0, List.of(), true));
        assertFalse(HeatmapScopePolicy.isPointAllowed(wlCfg, "spawn", 180, 0, 0, 0, List.of(), true));

        // Legacy ALL mode still permits non-presence layers everywhere unless blacklisted
        YamlConfiguration allYaml = new YamlConfiguration();
        allYaml.set("server-id", "test");
        allYaml.set("heatmap.scope-mode", "all");
        CompiledConfig allCfg = FunnelConfig.compile(allYaml).config();
        assertTrue(HeatmapScopePolicy.shouldScanWorld(allCfg, "world", List.of()));
        assertTrue(HeatmapScopePolicy.isPointAllowed(allCfg, "world", 9000, -9000, 0, 0, List.of(), false));
    }
}
