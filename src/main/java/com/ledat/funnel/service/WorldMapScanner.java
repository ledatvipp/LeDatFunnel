package com.ledat.funnel.service;

import com.ledat.funnel.core.FeatureRegistry;
import com.ledat.funnel.core.FunnelConfig.CompiledConfig;
import com.ledat.funnel.core.FunnelConfig.WorldHeatRule;
import com.ledat.funnel.core.HeatmapMath;
import com.ledat.funnel.storage.FunnelRepository;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.io.File;
import java.lang.reflect.Method;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Periodically scans loaded worlds on enable to capture authentic map metadata
 * (Spawn, Essentials warps, WorldGuard regions, and compact 12-tile surface terrain palettes)
 * into {@code fn_dict} without creating any new database tables.
 */
public final class WorldMapScanner {

    public static final int TERRAIN_VOID = 0;
    public static final int TERRAIN_GRASS = 1;
    public static final int TERRAIN_STONE = 2;
    public static final int TERRAIN_SAND = 3;
    public static final int TERRAIN_WATER = 4;
    public static final int TERRAIN_WOOD = 5;
    public static final int TERRAIN_LEAVES = 6;
    public static final int TERRAIN_SNOW = 7;
    public static final int TERRAIN_NETHER = 8;
    public static final int TERRAIN_DEEPSLATE = 9;
    public static final int TERRAIN_PATH_BRICK = 10;
    public static final int TERRAIN_TERRACOTTA = 11;

    private static final int MAX_TERRAIN_META_LEN = 1850;
    private static final int MAX_WG_REGIONS_PER_WORLD = 20;
    private static final int MAX_WARPS_PER_WORLD = 16;
    private static final long ACTIVE_RESCAN_INTERVAL_SEC = 1500L;

    private static volatile Map<String, List<DictUpsert>> cachedWarpsByWorld = Map.of();
    private static final ConcurrentHashMap<String, Long> lastWorldScanEpochSec = new ConcurrentHashMap<>();

    public record DictUpsert(int kind, String name, int flags, String meta) {
    }

    private WorldMapScanner() {
    }

    /**
     * Reads Essentials warps on an async thread so main-thread world scans perform zero disk I/O.
     */
    public static void refreshWarpsAsync(File pluginsDir, CompiledConfig cfg) {
        if (pluginsDir == null || cfg == null) {
            return;
        }
        Map<String, List<DictUpsert>> parsed = loadEssentialsWarps(pluginsDir, cfg);
        Map<String, List<DictUpsert>> frozen = new LinkedHashMap<>(parsed.size());
        for (Map.Entry<String, List<DictUpsert>> entry : parsed.entrySet()) {
            frozen.put(entry.getKey(), List.copyOf(entry.getValue()));
        }
        cachedWarpsByWorld = Collections.unmodifiableMap(frozen);
    }

    /**
     * Collects landmarks and terrain snapshots for all currently loaded worlds on the main thread (0 disk I/O).
     */
    public static List<DictUpsert> scanLoadedWorlds(Plugin plugin, TrackingService tracking) {
        List<DictUpsert> out = new ArrayList<>();
        Map<String, List<DictUpsert>> warpsByWorld = cachedWarpsByWorld;
        long now = Instant.now().getEpochSecond();

        for (World world : Bukkit.getWorlds()) {
            List<DictUpsert> scanned = scanWorld(tracking, world, warpsByWorld);
            if (!scanned.isEmpty()) {
                lastWorldScanEpochSec.put(world.getName(), now);
                out.addAll(scanned);
            }
        }
        return out;
    }

    /**
     * Collects landmarks and terrain snapshot for a single newly loaded world (e.g. Multiverse / dungeon instance).
     */
    public static List<DictUpsert> scanSingleWorld(Plugin plugin, TrackingService tracking, World world) {
        if (world == null) {
            return List.of();
        }
        List<DictUpsert> scanned = scanWorld(tracking, world, cachedWarpsByWorld);
        if (!scanned.isEmpty()) {
            lastWorldScanEpochSec.put(world.getName(), Instant.now().getEpochSecond());
        }
        return scanned;
    }

    /**
     * Periodically refreshes loaded worlds that host players and have passed the 25-minute rescan cooldown.
     */
    public static List<DictUpsert> scanActiveWorlds(Plugin plugin, TrackingService tracking) {
        List<DictUpsert> out = new ArrayList<>();
        Map<String, List<DictUpsert>> warpsByWorld = cachedWarpsByWorld;
        long now = Instant.now().getEpochSecond();

        for (World world : Bukkit.getWorlds()) {
            if (world.getPlayers().isEmpty()) {
                continue;
            }
            Long last = lastWorldScanEpochSec.get(world.getName());
            if (last != null && (now - last) < ACTIVE_RESCAN_INTERVAL_SEC) {
                continue;
            }
            List<DictUpsert> scanned = scanWorld(tracking, world, warpsByWorld);
            if (!scanned.isEmpty()) {
                lastWorldScanEpochSec.put(world.getName(), now);
                out.addAll(scanned);
            }
        }
        return out;
    }

    private static List<DictUpsert> scanWorld(
            TrackingService tracking,
            World world,
            Map<String, List<DictUpsert>> warpsByWorld
    ) {
        CompiledConfig cfg = tracking.config();
        String wName = world.getName();
        if (cfg.blacklistWorlds().contains(wName)) {
            return List.of();
        }
        List<DictUpsert> out = new ArrayList<>();
        String fullWorld = cfg.fullWorldName(wName);
        WorldHeatRule rule = cfg.heatRuleFor(wName);
        out.add(new DictUpsert(FunnelRepository.KIND_WORLD, fullWorld, rule.cellSize(), ""));

        Location spawn = world.getSpawnLocation();
        out.add(new DictUpsert(
                FunnelRepository.KIND_LANDMARK,
                truncateName(fullWorld + "#spawn"),
                0,
                spawn.getBlockX() + "|" + spawn.getBlockZ() + "|" + spawn.getBlockY() + "|Spawn||||"
        ));

        List<DictUpsert> worldWarps = warpsByWorld.get(wName.toLowerCase(Locale.ROOT));
        if (worldWarps != null) {
            out.addAll(worldWarps);
        }
        out.addAll(scanWorldGuardRegions(world, fullWorld));

        List<int[]> extraBlockCoords = new ArrayList<>();
        if (worldWarps != null) {
            for (DictUpsert warp : worldWarps) {
                int[] xz = parseBlockCoords(warp.meta());
                if (xz != null) {
                    extraBlockCoords.add(xz);
                }
            }
        }
        for (Player online : world.getPlayers()) {
            Location loc = online.getLocation();
            extraBlockCoords.add(new int[]{loc.getBlockX(), loc.getBlockZ()});
        }

        String terrainMeta = encodeWorldTerrain(world, spawn, rule, extraBlockCoords);
        if (!terrainMeta.isBlank()) {
            out.add(new DictUpsert(
                    FunnelRepository.KIND_TERRAIN,
                    truncateName(fullWorld),
                    rule.cellSize(),
                    terrainMeta
            ));
        }
        return out;
    }

    /**
     * Converts world block coordinates (spawn + warps + active player positions) into deduplicated cell anchors.
     */
    public static List<int[]> buildAnchorCells(int cellSize, int spawnX, int spawnZ, List<int[]> extraBlockCoords) {
        int safeCell = Math.max(2, cellSize);
        Set<Long> seen = new LinkedHashSet<>();
        List<int[]> anchors = new ArrayList<>();

        int scx = HeatmapMath.cellCoord(spawnX, safeCell);
        int scz = HeatmapMath.cellCoord(spawnZ, safeCell);
        seen.add((((long) scx) << 32) ^ (scz & 0xffffffffL));
        anchors.add(new int[]{scx, scz});

        if (extraBlockCoords != null) {
            for (int[] xz : extraBlockCoords) {
                if (xz == null || xz.length < 2) {
                    continue;
                }
                int cx = HeatmapMath.cellCoord(xz[0], safeCell);
                int cz = HeatmapMath.cellCoord(xz[1], safeCell);
                long key = (((long) cx) << 32) ^ (cz & 0xffffffffL);
                if (seen.add(key)) {
                    anchors.add(new int[]{cx, cz});
                }
            }
        }
        return anchors;
    }

    static int[] parseBlockCoords(String landmarkMeta) {
        if (landmarkMeta == null || landmarkMeta.isBlank()) {
            return null;
        }
        String[] parts = landmarkMeta.split("\\|", -1);
        if (parts.length < 2) {
            return null;
        }
        try {
            int x = Integer.parseInt(parts[0].trim());
            int z = Integer.parseInt(parts[1].trim());
            return new int[]{x, z};
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    private static String encodeWorldTerrain(World world, Location spawn, WorldHeatRule rule, List<int[]> extraBlockCoords) {
        int cellSize = Math.max(2, rule.cellSize());
        int primaryRadius = rule.presenceRadius() > 0 ? Math.min(16, Math.max(6, rule.presenceRadius() / cellSize)) : 10;
        List<int[]> anchors = buildAnchorCells(cellSize, spawn.getBlockX(), spawn.getBlockZ(), extraBlockCoords);

        Map<Long, Integer> tiles = new LinkedHashMap<>();
        int maxCells = 240;
        for (int idx = 0; idx < anchors.size() && tiles.size() < maxCells; idx++) {
            int centerCx = anchors.get(idx)[0];
            int centerCz = anchors.get(idx)[1];
            int radiusCells = idx == 0 ? primaryRadius : Math.min(5, primaryRadius);
            for (int r = 0; r <= radiusCells && tiles.size() < maxCells; r++) {
                for (int dx = -r; dx <= r && tiles.size() < maxCells; dx++) {
                    for (int dz = -r; dz <= r && tiles.size() < maxCells; dz++) {
                        if (Math.max(Math.abs(dx), Math.abs(dz)) != r) {
                            continue;
                        }
                        int cx = centerCx + dx;
                        int cz = centerCz + dz;
                        long key = (((long) cx) << 32) ^ (cz & 0xffffffffL);
                        if (tiles.containsKey(key)) {
                            continue;
                        }
                        int blockX = cx * cellSize + (cellSize / 2);
                        int blockZ = cz * cellSize + (cellSize / 2);
                        int chunkX = Math.floorDiv(blockX, 16);
                        int chunkZ = Math.floorDiv(blockZ, 16);
                        if (!world.isChunkLoaded(chunkX, chunkZ)) {
                            continue;
                        }
                        int highestY = world.getHighestBlockYAt(blockX, blockZ);
                        if (highestY <= world.getMinHeight()) {
                            continue;
                        }
                        int clampedY = Math.max(world.getMinHeight(), Math.min(world.getMaxHeight() - 1, highestY));
                        Material mat = world.getBlockAt(blockX, clampedY, blockZ).getType();
                        int tile = classifyMaterial(mat);
                        if (tile != TERRAIN_VOID) {
                            tiles.put(key, tile);
                        }
                    }
                }
            }
        }
        return serializeTerrainTiles(tiles);
    }

    /**
     * Serializes terrain map cells into compact {@code "cx,cz,tile;..."} format bounded under 2048 chars.
     */
    public static String serializeTerrainTiles(Map<Long, Integer> tiles) {
        if (tiles == null || tiles.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder(Math.min(MAX_TERRAIN_META_LEN, tiles.size() * 10));
        for (Map.Entry<Long, Integer> e : tiles.entrySet()) {
            int cx = (int) (e.getKey() >> 32);
            int cz = (int) (long) e.getKey();
            int tile = e.getValue();
            String entry = cx + "," + cz + "," + tile;
            if (sb.length() + entry.length() + 1 > MAX_TERRAIN_META_LEN) {
                break;
            }
            if (sb.length() > 0) {
                sb.append(';');
            }
            sb.append(entry);
        }
        return sb.toString();
    }

    public static int classifyMaterial(Material mat) {
        if (mat == null || mat.isAir()) {
            return TERRAIN_VOID;
        }
        return classifyMaterialName(mat.name());
    }

    /**
     * Pure material-name classifier into the 12-tile terrain palette (testable without Paper Registry bootstrap).
     */
    public static int classifyMaterialName(String rawName) {
        if (rawName == null || rawName.isBlank()) {
            return TERRAIN_VOID;
        }
        String name = rawName.toUpperCase(Locale.ROOT);
        if ("AIR".equals(name) || "VOID_AIR".equals(name) || "CAVE_AIR".equals(name)) {
            return TERRAIN_VOID;
        }
        if (name.contains("WATER") || name.contains("KELP") || name.contains("SEAGRASS") || name.contains("ICE")) {
            return TERRAIN_WATER;
        }
        if (name.contains("SNOW") || name.contains("POWDER_SNOW")) {
            return TERRAIN_SNOW;
        }
        if (name.contains("NETHER") || name.contains("BASALT") || name.contains("CRIMSON") || name.contains("WARPED")
                || name.contains("BLACKSTONE") || name.contains("LAVA") || name.contains("MAGMA")) {
            return TERRAIN_NETHER;
        }
        if (name.contains("DEEPSLATE") || name.contains("OBSIDIAN") || name.contains("BEDROCK")) {
            return TERRAIN_DEEPSLATE;
        }
        if (name.contains("TERRACOTTA") || name.contains("CONCRETE") || name.contains("CLAY")) {
            return TERRAIN_TERRACOTTA;
        }
        if (name.contains("SAND") || name.contains("GRAVEL") || name.contains("DIRT_PATH")) {
            return name.contains("DIRT_PATH") ? TERRAIN_PATH_BRICK : TERRAIN_SAND;
        }
        if (name.contains("BRICK") || name.contains("QUARTZ") || name.contains("SMOOTH_STONE") || name.contains("POLISHED") || name.contains("COBBLESTONE")) {
            return TERRAIN_PATH_BRICK;
        }
        if (name.contains("LEAVES") || name.contains("VINE") || name.contains("MOSS")) {
            return TERRAIN_LEAVES;
        }
        if (name.contains("WOOD") || name.contains("LOG") || name.contains("PLANKS") || name.contains("FENCE") || (name.contains("SLAB") && name.contains("OAK"))) {
            return TERRAIN_WOOD;
        }
        if (name.contains("GRASS") || name.contains("DIRT") || name.contains("PODZOL") || name.contains("MYCELIUM")) {
            return TERRAIN_GRASS;
        }
        if (name.contains("STONE") || name.contains("ANDESITE") || name.contains("DIORITE") || name.contains("GRANITE") || name.contains("ORE")) {
            return TERRAIN_STONE;
        }
        return TERRAIN_GRASS;
    }

    private static Map<String, List<DictUpsert>> loadEssentialsWarps(File pluginsDir, CompiledConfig cfg) {
        Map<String, List<DictUpsert>> byWorld = new LinkedHashMap<>();
        if (pluginsDir == null) {
            return byWorld;
        }
        File warpsDir = new File(pluginsDir, "Essentials/warps");
        if (!warpsDir.isDirectory()) {
            return byWorld;
        }
        File[] files = warpsDir.listFiles((d, n) -> n.toLowerCase(Locale.ROOT).endsWith(".yml"));
        if (files == null) {
            return byWorld;
        }
        for (File f : files) {
            try {
                YamlConfiguration y = YamlConfiguration.loadConfiguration(f);
                String wName = y.getString("world-name", y.getString("world", ""));
                if (wName == null || wName.isBlank() || cfg.blacklistWorlds().contains(wName)) {
                    continue;
                }
                List<DictUpsert> list = byWorld.computeIfAbsent(wName.toLowerCase(Locale.ROOT), k -> new ArrayList<>());
                if (list.size() >= MAX_WARPS_PER_WORLD) {
                    continue;
                }
                int x = (int) Math.round(y.getDouble("x", 0));
                int yCoord = (int) Math.round(y.getDouble("y", 64));
                int z = (int) Math.round(y.getDouble("z", 0));
                String warpName = y.getString("name", f.getName().replaceFirst("(?i)\\.yml$", ""));
                String cleanKey = FeatureRegistry.sanitizeKey(warpName);
                String fullWorld = cfg.fullWorldName(wName);
                list.add(new DictUpsert(
                        FunnelRepository.KIND_LANDMARK,
                        truncateName(fullWorld + "#w:" + cleanKey),
                        1,
                        x + "|" + z + "|" + yCoord + "|" + sanitizeLabel(warpName) + "||||"
                ));
            } catch (Exception ignored) {
            }
        }
        return byWorld;
    }

    private static List<DictUpsert> scanWorldGuardRegions(World world, String fullWorld) {
        List<DictUpsert> out = new ArrayList<>();
        Plugin wg = Bukkit.getPluginManager().getPlugin("WorldGuard");
        if (wg == null || !wg.isEnabled()) {
            return out;
        }
        try {
            ClassLoader cl = wg.getClass().getClassLoader();
            Class<?> wgClass = Class.forName("com.sk89q.worldguard.WorldGuard", true, cl);
            Object wgInstance = wgClass.getMethod("getInstance").invoke(null);
            Object platform = wgClass.getMethod("getPlatform").invoke(wgInstance);
            Object container = platform.getClass().getMethod("getRegionContainer").invoke(platform);
            Class<?> adapterClass = Class.forName("com.sk89q.worldedit.bukkit.BukkitAdapter", true, cl);
            Object adaptedWorld = adapterClass.getMethod("adapt", World.class).invoke(null, world);
            Method getManager = null;
            for (Method m : container.getClass().getMethods()) {
                if ("get".equals(m.getName()) && m.getParameterCount() == 1) {
                    getManager = m;
                    break;
                }
            }
            if (getManager == null || adaptedWorld == null) {
                return out;
            }
            Object manager = getManager.invoke(container, adaptedWorld);
            if (manager == null) {
                return out;
            }
            @SuppressWarnings("unchecked")
            Map<String, Object> regions = (Map<String, Object>) manager.getClass().getMethod("getRegions").invoke(manager);
            if (regions == null || regions.isEmpty()) {
                return out;
            }
            for (Map.Entry<String, Object> e : regions.entrySet()) {
                if (out.size() >= MAX_WG_REGIONS_PER_WORLD) {
                    break;
                }
                String id = e.getKey();
                if ("__global__".equalsIgnoreCase(id)) {
                    continue;
                }
                Object region = e.getValue();
                Object minPt = region.getClass().getMethod("getMinimumPoint").invoke(region);
                Object maxPt = region.getClass().getMethod("getMaximumPoint").invoke(region);
                int minX = ((Number) minPt.getClass().getMethod("x").invoke(minPt)).intValue();
                int minZ = ((Number) minPt.getClass().getMethod("z").invoke(minPt)).intValue();
                int maxX = ((Number) maxPt.getClass().getMethod("x").invoke(maxPt)).intValue();
                int maxZ = ((Number) maxPt.getClass().getMethod("z").invoke(maxPt)).intValue();
                int cx = (minX + maxX) / 2;
                int cz = (minZ + maxZ) / 2;
                int y = ((Number) maxPt.getClass().getMethod("y").invoke(maxPt)).intValue();
                String cleanId = FeatureRegistry.sanitizeKey(id);
                out.add(new DictUpsert(
                        FunnelRepository.KIND_LANDMARK,
                        truncateName(fullWorld + "#r:" + cleanId),
                        2,
                        cx + "|" + cz + "|" + y + "|" + sanitizeLabel(id) + "|" + minX + "|" + minZ + "|" + maxX + "|" + maxZ
                ));
            }
        } catch (Throwable ignored) {
        }
        return out;
    }

    private static String sanitizeLabel(String raw) {
        if (raw == null) {
            return "";
        }
        return raw.replace("|", "/").replaceAll("[\\r\\n]+", " ").trim();
    }

    private static String truncateName(String s) {
        return s.length() <= 96 ? s : s.substring(0, 96);
    }
}
