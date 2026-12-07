package com.ledat.funnel.service;

import com.ledat.funnel.core.FeatureRegistry;
import com.ledat.funnel.core.FunnelConfig.CompiledConfig;
import com.ledat.funnel.core.FunnelConfig.WorldHeatRule;
import com.ledat.funnel.core.HeatmapMath;
import com.ledat.funnel.core.HeatmapScopePolicy;
import com.ledat.funnel.storage.FunnelRepository;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.configuration.file.YamlConfiguration;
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
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Periodically scans focal worlds (Spawn and Warp zones only) to capture authentic map metadata
 * (Spawn, Essentials warps, WorldGuard regions, and compact 12-tile surface terrain palettes)
 * into {@code fn_dict} without creating any new database tables.
 *
 * <p>On Folia, block probes run strictly on each candidate chunk's owning RegionScheduler via {@link FoliaBridge}.</p>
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
    private static final int MAX_TERRAIN_CELLS = 160;
    private static final int MAX_WG_REGIONS_PER_WORLD = 20;
    private static final int MAX_WARPS_PER_WORLD = 16;
    private static final long ACTIVE_RESCAN_INTERVAL_SEC = 1500L;

    private static volatile Map<String, List<DictUpsert>> cachedWarpsByWorld = Map.of();
    private static volatile Map<String, List<int[]>> cachedWarpCoordsByWorld = Map.of();
    private static final ConcurrentHashMap<String, Long> lastWorldScanEpochSec = new ConcurrentHashMap<>();

    public record DictUpsert(int kind, String name, int flags, String meta) {
    }

    private record CellProbe(int cx, int cz, long key, int blockX, int blockZ, int chunkX, int chunkZ) {
    }

    private WorldMapScanner() {
    }

    /**
     * Reads Essentials warps on an async thread so world scans perform zero disk I/O.
     */
    public static void refreshWarpsAsync(File pluginsDir, CompiledConfig cfg) {
        if (pluginsDir == null || cfg == null) {
            return;
        }
        Map<String, List<DictUpsert>> parsed = loadEssentialsWarps(pluginsDir, cfg);
        Map<String, List<DictUpsert>> frozenWarps = new LinkedHashMap<>(parsed.size());
        Map<String, List<int[]>> frozenCoords = new LinkedHashMap<>(parsed.size());
        for (Map.Entry<String, List<DictUpsert>> entry : parsed.entrySet()) {
            frozenWarps.put(entry.getKey(), List.copyOf(entry.getValue()));
            List<int[]> coords = new ArrayList<>(entry.getValue().size());
            for (DictUpsert warp : entry.getValue()) {
                int[] xz = parseBlockCoords(warp.meta());
                if (xz != null) {
                    coords.add(xz);
                }
            }
            frozenCoords.put(entry.getKey(), Collections.unmodifiableList(coords));
        }
        cachedWarpsByWorld = Collections.unmodifiableMap(frozenWarps);
        cachedWarpCoordsByWorld = Collections.unmodifiableMap(frozenCoords);
    }

    /**
     * Returns immutable Essentials warp block coordinates {@code [x, z]} cached for {@code worldName}.
     */
    public static List<int[]> cachedWarpCoords(String worldName) {
        if (worldName == null || worldName.isBlank()) {
            return List.of();
        }
        return cachedWarpCoordsByWorld.getOrDefault(worldName.toLowerCase(Locale.ROOT), List.of());
    }

    /**
     * Folia-safe scan of all qualifying loaded worlds, flushing metadata once region probes complete.
     */
    public static void scanLoadedWorldsAsync(
            Plugin plugin,
            FoliaBridge foliaBridge,
            TrackingService tracking,
            FlushService flush
    ) {
        if (tracking == null || flush == null) {
            return;
        }
        FoliaBridge bridge = foliaBridge != null ? foliaBridge : FoliaBridge.noop();
        long now = Instant.now().getEpochSecond();
        for (World world : Bukkit.getWorlds()) {
            scanWorldInternalAsync(plugin, bridge, tracking, flush, world, now);
        }
    }

    /**
     * Folia-safe scan for a single newly loaded world (e.g. Multiverse / dungeon instance).
     */
    public static void scanSingleWorldAsync(
            Plugin plugin,
            FoliaBridge foliaBridge,
            TrackingService tracking,
            FlushService flush,
            World world
    ) {
        if (tracking == null || flush == null || world == null) {
            return;
        }
        FoliaBridge bridge = foliaBridge != null ? foliaBridge : FoliaBridge.noop();
        scanWorldInternalAsync(plugin, bridge, tracking, flush, world, Instant.now().getEpochSecond());
    }

    /**
     * Periodically refreshes loaded focal worlds that host players and have passed the 25-minute rescan cooldown.
     */
    public static void scanActiveWorldsAsync(
            Plugin plugin,
            FoliaBridge foliaBridge,
            TrackingService tracking,
            FlushService flush
    ) {
        if (tracking == null || flush == null) {
            return;
        }
        FoliaBridge bridge = foliaBridge != null ? foliaBridge : FoliaBridge.noop();
        long now = Instant.now().getEpochSecond();
        for (World world : Bukkit.getWorlds()) {
            if (world.getPlayers().isEmpty()) {
                continue;
            }
            Long last = lastWorldScanEpochSec.get(world.getName());
            if (last != null && (now - last) < ACTIVE_RESCAN_INTERVAL_SEC) {
                continue;
            }
            scanWorldInternalAsync(plugin, bridge, tracking, flush, world, now);
        }
    }

    /**
     * Synchronous scan helper retained for Paper/test callers.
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
     * Synchronous single-world scan helper retained for Paper/test callers.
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
     * Synchronous active-world scan helper retained for Paper/test callers.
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

    private static void scanWorldInternalAsync(
            Plugin plugin,
            FoliaBridge bridge,
            TrackingService tracking,
            FlushService flush,
            World world,
            long now
    ) {
        CompiledConfig cfg = tracking.config();
        String wName = world.getName();
        List<int[]> warpCoords = cachedWarpCoords(wName);
        if (!HeatmapScopePolicy.shouldScanWorld(cfg, wName, warpCoords)) {
            return;
        }
        if (!bridge.isFolia()) {
            List<DictUpsert> scanned = scanWorld(tracking, world, cachedWarpsByWorld);
            if (!scanned.isEmpty()) {
                lastWorldScanEpochSec.put(wName, now);
                flush.registerWorldMapMetadata(scanned);
            }
            return;
        }

        List<DictUpsert> baseEntries = new ArrayList<>();
        String fullWorld = cfg.fullWorldName(wName);
        WorldHeatRule rule = cfg.heatRuleFor(wName);
        baseEntries.add(new DictUpsert(FunnelRepository.KIND_WORLD, fullWorld, rule.cellSize(), ""));

        boolean wildernessWithWarpsOnly = HeatmapScopePolicy.isWildernessWorld(wName, cfg.wildernessWorlds())
                && !cfg.worldHeatRules().containsKey(wName);
        Location spawn = world.getSpawnLocation();
        if (!wildernessWithWarpsOnly) {
            baseEntries.add(new DictUpsert(
                    FunnelRepository.KIND_LANDMARK,
                    truncateName(fullWorld + "#spawn"),
                    0,
                    spawn.getBlockX() + "|" + spawn.getBlockZ() + "|" + spawn.getBlockY() + "|Spawn||||"
            ));
        }

        List<DictUpsert> worldWarps = cachedWarpsByWorld.get(wName.toLowerCase(Locale.ROOT));
        if (worldWarps != null) {
            baseEntries.addAll(worldWarps);
        }
        baseEntries.addAll(scanWorldGuardRegions(world, fullWorld));

        List<CellProbe> probes = collectCandidateCells(cfg, wName, spawn, rule, warpCoords);
        lastWorldScanEpochSec.put(wName, now);
        if (probes.isEmpty()) {
            flush.registerWorldMapMetadata(baseEntries);
            return;
        }

        // Group probes by chunk so each owning Folia region receives a single task per chunk.
        Map<Long, List<CellProbe>> byChunk = new LinkedHashMap<>();
        for (CellProbe p : probes) {
            long chunkKey = (((long) p.chunkX()) << 32) ^ (p.chunkZ() & 0xffffffffL);
            byChunk.computeIfAbsent(chunkKey, ignored -> new ArrayList<>()).add(p);
        }

        ConcurrentHashMap<Long, Integer> tiles = new ConcurrentHashMap<>(probes.size());
        AtomicInteger remaining = new AtomicInteger(byChunk.size());
        List<DictUpsert> sharedBase = Collections.unmodifiableList(baseEntries);

        for (List<CellProbe> chunkProbes : byChunk.values()) {
            CellProbe rep = chunkProbes.get(0);
            Location anchorLoc = new Location(world, rep.blockX() + 0.5, 64.0, rep.blockZ() + 0.5);
            bridge.runAtLocation(anchorLoc, () -> {
                if (world.isChunkLoaded(rep.chunkX(), rep.chunkZ())) {
                    for (CellProbe probe : chunkProbes) {
                        int highestY = world.getHighestBlockYAt(probe.blockX(), probe.blockZ());
                        if (highestY <= world.getMinHeight()) {
                            continue;
                        }
                        int clampedY = Math.max(world.getMinHeight(), Math.min(world.getMaxHeight() - 1, highestY));
                        Material mat = world.getBlockAt(probe.blockX(), clampedY, probe.blockZ()).getType();
                        int tile = classifyMaterial(mat);
                        if (tile != TERRAIN_VOID) {
                            tiles.put(probe.key(), tile);
                        }
                    }
                }
                if (remaining.decrementAndGet() == 0) {
                    finalizeAsyncTerrainScan(sharedBase, fullWorld, rule.cellSize(), tiles, flush);
                }
            });
        }
    }

    private static void finalizeAsyncTerrainScan(
            List<DictUpsert> baseEntries,
            String fullWorld,
            int cellSize,
            Map<Long, Integer> tiles,
            FlushService flush
    ) {
        List<DictUpsert> finalEntries = new ArrayList<>(baseEntries.size() + 1);
        finalEntries.addAll(baseEntries);
        String terrainMeta = serializeTerrainTiles(tiles);
        if (!terrainMeta.isBlank()) {
            finalEntries.add(new DictUpsert(
                    FunnelRepository.KIND_TERRAIN,
                    truncateName(fullWorld),
                    cellSize,
                    terrainMeta
            ));
        }
        flush.registerWorldMapMetadata(finalEntries);
    }

    private static List<DictUpsert> scanWorld(
            TrackingService tracking,
            World world,
            Map<String, List<DictUpsert>> warpsByWorld
    ) {
        CompiledConfig cfg = tracking.config();
        String wName = world.getName();
        List<int[]> warpCoords = cachedWarpCoords(wName);
        if (!HeatmapScopePolicy.shouldScanWorld(cfg, wName, warpCoords)) {
            return List.of();
        }
        List<DictUpsert> out = new ArrayList<>();
        String fullWorld = cfg.fullWorldName(wName);
        WorldHeatRule rule = cfg.heatRuleFor(wName);
        out.add(new DictUpsert(FunnelRepository.KIND_WORLD, fullWorld, rule.cellSize(), ""));

        boolean wildernessWithWarpsOnly = HeatmapScopePolicy.isWildernessWorld(wName, cfg.wildernessWorlds())
                && !cfg.worldHeatRules().containsKey(wName);
        Location spawn = world.getSpawnLocation();
        if (!wildernessWithWarpsOnly) {
            out.add(new DictUpsert(
                    FunnelRepository.KIND_LANDMARK,
                    truncateName(fullWorld + "#spawn"),
                    0,
                    spawn.getBlockX() + "|" + spawn.getBlockZ() + "|" + spawn.getBlockY() + "|Spawn||||"
            ));
        }

        List<DictUpsert> worldWarps = warpsByWorld.get(wName.toLowerCase(Locale.ROOT));
        if (worldWarps != null) {
            out.addAll(worldWarps);
        }
        out.addAll(scanWorldGuardRegions(world, fullWorld));

        String terrainMeta = encodeWorldTerrain(cfg, world, spawn, rule, warpCoords);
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
     * Converts focal world block coordinates (spawn + warps) into deduplicated cell anchors.
     * Supports omitting spawn when scanning warp-only zones inside large survival worlds.
     */
    public static List<int[]> buildAnchorCells(int cellSize, int spawnX, int spawnZ, List<int[]> extraBlockCoords) {
        return buildAnchorCells(cellSize, spawnX, spawnZ, true, extraBlockCoords);
    }

    public static List<int[]> buildAnchorCells(
            int cellSize,
            int spawnX,
            int spawnZ,
            boolean includeSpawn,
            List<int[]> extraBlockCoords
    ) {
        int safeCell = Math.max(2, cellSize);
        Set<Long> seen = new LinkedHashSet<>();
        List<int[]> anchors = new ArrayList<>();

        if (includeSpawn) {
            int scx = HeatmapMath.cellCoord(spawnX, safeCell);
            int scz = HeatmapMath.cellCoord(spawnZ, safeCell);
            seen.add((((long) scx) << 32) ^ (scz & 0xffffffffL));
            anchors.add(new int[]{scx, scz});
        }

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

    private static List<CellProbe> collectCandidateCells(
            CompiledConfig cfg,
            String worldName,
            Location spawn,
            WorldHeatRule rule,
            List<int[]> warpCoords
    ) {
        int cellSize = Math.max(2, rule.cellSize());
        boolean includeSpawn = !(HeatmapScopePolicy.isWildernessWorld(worldName, cfg.wildernessWorlds())
                && !cfg.worldHeatRules().containsKey(worldName));
        int effectiveSpawnBlocks = rule.presenceRadius() > 0
                ? rule.presenceRadius()
                : cfg.heatmapSpawnRadiusBlocks();
        int primaryRadius = Math.min(12, Math.max(4, effectiveSpawnBlocks / cellSize));
        int warpRadiusCells = Math.min(4, Math.max(2, cfg.heatmapWarpRadiusBlocks() / cellSize));

        List<int[]> anchors = buildAnchorCells(cellSize, spawn.getBlockX(), spawn.getBlockZ(), includeSpawn, warpCoords);
        if (anchors.isEmpty()) {
            return List.of();
        }

        Set<Long> seen = new LinkedHashSet<>();
        List<CellProbe> probes = new ArrayList<>(MAX_TERRAIN_CELLS);
        for (int idx = 0; idx < anchors.size() && probes.size() < MAX_TERRAIN_CELLS; idx++) {
            int centerCx = anchors.get(idx)[0];
            int centerCz = anchors.get(idx)[1];
            int radiusCells = (includeSpawn && idx == 0) ? primaryRadius : Math.min(warpRadiusCells, primaryRadius);
            for (int r = 0; r <= radiusCells && probes.size() < MAX_TERRAIN_CELLS; r++) {
                for (int dx = -r; dx <= r && probes.size() < MAX_TERRAIN_CELLS; dx++) {
                    for (int dz = -r; dz <= r && probes.size() < MAX_TERRAIN_CELLS; dz++) {
                        if (Math.max(Math.abs(dx), Math.abs(dz)) != r) {
                            continue;
                        }
                        int cx = centerCx + dx;
                        int cz = centerCz + dz;
                        long key = (((long) cx) << 32) ^ (cz & 0xffffffffL);
                        if (!seen.add(key)) {
                            continue;
                        }
                        int blockX = cx * cellSize + (cellSize / 2);
                        int blockZ = cz * cellSize + (cellSize / 2);
                        int chunkX = Math.floorDiv(blockX, 16);
                        int chunkZ = Math.floorDiv(blockZ, 16);
                        probes.add(new CellProbe(cx, cz, key, blockX, blockZ, chunkX, chunkZ));
                    }
                }
            }
        }
        return probes;
    }

    private static String encodeWorldTerrain(
            CompiledConfig cfg,
            World world,
            Location spawn,
            WorldHeatRule rule,
            List<int[]> warpCoords
    ) {
        List<CellProbe> probes = collectCandidateCells(cfg, world.getName(), spawn, rule, warpCoords);
        if (probes.isEmpty()) {
            return "";
        }
        Map<Long, Integer> tiles = new LinkedHashMap<>(probes.size());
        for (CellProbe probe : probes) {
            if (!world.isChunkLoaded(probe.chunkX(), probe.chunkZ())) {
                continue;
            }
            int highestY = world.getHighestBlockYAt(probe.blockX(), probe.blockZ());
            if (highestY <= world.getMinHeight()) {
                continue;
            }
            int clampedY = Math.max(world.getMinHeight(), Math.min(world.getMaxHeight() - 1, highestY));
            Material mat = world.getBlockAt(probe.blockX(), clampedY, probe.blockZ()).getType();
            int tile = classifyMaterial(mat);
            if (tile != TERRAIN_VOID) {
                tiles.put(probe.key(), tile);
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
