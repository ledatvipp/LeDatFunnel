package com.ledat.funnel.core;

import com.ledat.funnel.model.FunnelDef;
import com.ledat.funnel.model.FunnelMode;
import com.ledat.funnel.model.HeatmapScopeMode;
import com.ledat.funnel.model.StepDef;
import com.ledat.funnel.model.TriggerType;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;

import java.time.Duration;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Immutable compiled configuration with strict validation and clear path errors
 * for compile-then-swap reloads.
 */
public final class FunnelConfig {

    private static final Pattern SERVER_ID_PATTERN = Pattern.compile("^[a-z0-9_-]{1,32}$");
    private static final Pattern FUNNEL_KEY_PATTERN = Pattern.compile("^[a-z0-9_]{1,48}$");

    public record WorldHeatRule(int cellSize, int presenceRadius) {
    }

    public record DatabaseConfig(
            boolean enabled,
            String host,
            int port,
            String database,
            String username,
            String password,
            String tablePrefix,
            int poolSize
    ) {
        public static final DatabaseConfig DISABLED =
                new DatabaseConfig(false, "127.0.0.1", 3306, "ledat_funnel", "funnel_writer", "", "", 2);
    }

    public record CompiledConfig(
            String serverId,
            ZoneId timezone,
            int flushSeconds,
            int bufferMaxMinutes,
            int reportCacheSeconds,
            int minSample,
            long timeCapSeconds,
            long sessionAttemptTimeoutSeconds,
            boolean startStepRequired,
            String excludePermission,
            boolean excludeNpcMetadata,
            int spawnRadiusBlocks,
            long deathQuitWindowSeconds,
            Set<String> ignoredCommands,
            boolean heatmapEnabled,
            int heatmapSampleSeconds,
            int defaultCellSize,
            int defaultPresenceRadius,
            int maxCellsPerWorldPerDay,
            boolean trackKillHeatmap,
            Set<String> blacklistWorlds,
            Map<String, WorldHeatRule> worldHeatRules,
            boolean maintenanceEnabled,
            int keepHeatDays,
            int keepFunnelDays,
            int keepQuitDays,
            int keepFeatureDays,
            int keepEconDays,
            int keepSegmentDays,
            boolean segmentsEnabled,
            boolean economyEnabled,
            int maxEconSourcesPerDay,
            Set<String> paidEconSources,
            boolean featuresEnabled,
            int maxFeaturesPerDay,
            boolean trackUnknownCommands,
            int maxUnknownCommandsPerDay,
            boolean trackPerNpcFeature,
            boolean trackPerMenuFeature,
            boolean trackQuitContext,
            boolean hooksAutoDetect,
            Map<String, Boolean> hookToggles,
            boolean tutorialEnabled,
            List<String> tutorialInclude,
            List<String> tutorialExclude,
            boolean tutorialIncludeQuests,
            Map<String, FunnelDef> funnels,
            boolean grafanaExportOnEnable,
            String grafanaMysqlHost,
            String grafanaHost,
            DatabaseConfig database,
            HeatmapScopeMode heatmapScopeMode,
            int heatmapSpawnRadiusBlocks,
            int heatmapWarpRadiusBlocks,
            Set<String> wildernessWorlds,
            int highPingThresholdMs,
            int deathLoopCount,
            int worldBounceSeconds,
            int keepCohortDays,
            int keepSnapshotDays,
            int snapshotMinSessionSecs,
            boolean pruneOrphanDict
    ) {
        public CompiledConfig(
                String serverId,
                ZoneId timezone,
                int flushSeconds,
                int bufferMaxMinutes,
                int reportCacheSeconds,
                int minSample,
                long timeCapSeconds,
                long sessionAttemptTimeoutSeconds,
                boolean startStepRequired,
                String excludePermission,
                boolean excludeNpcMetadata,
                int spawnRadiusBlocks,
                long deathQuitWindowSeconds,
                Set<String> ignoredCommands,
                boolean heatmapEnabled,
                int heatmapSampleSeconds,
                int defaultCellSize,
                int defaultPresenceRadius,
                int maxCellsPerWorldPerDay,
                boolean trackKillHeatmap,
                Set<String> blacklistWorlds,
                Map<String, WorldHeatRule> worldHeatRules,
                boolean maintenanceEnabled,
                int keepHeatDays,
                int keepFunnelDays,
                int keepQuitDays,
                int keepFeatureDays,
                int keepEconDays,
                int keepSegmentDays,
                boolean segmentsEnabled,
                boolean economyEnabled,
                int maxEconSourcesPerDay,
                Set<String> paidEconSources,
                boolean featuresEnabled,
                int maxFeaturesPerDay,
                boolean trackUnknownCommands,
                int maxUnknownCommandsPerDay,
                boolean trackPerNpcFeature,
                boolean trackPerMenuFeature,
                boolean trackQuitContext,
                boolean hooksAutoDetect,
                Map<String, Boolean> hookToggles,
                boolean tutorialEnabled,
                List<String> tutorialInclude,
                List<String> tutorialExclude,
                boolean tutorialIncludeQuests,
                Map<String, FunnelDef> funnels,
                boolean grafanaExportOnEnable,
                String grafanaMysqlHost,
                String grafanaHost,
                DatabaseConfig database,
                HeatmapScopeMode heatmapScopeMode,
                int heatmapSpawnRadiusBlocks,
                int heatmapWarpRadiusBlocks,
                Set<String> wildernessWorlds,
                int highPingThresholdMs,
                int deathLoopCount,
                int worldBounceSeconds
        ) {
            this(serverId, timezone, flushSeconds, bufferMaxMinutes, reportCacheSeconds, minSample,
                    timeCapSeconds, sessionAttemptTimeoutSeconds, startStepRequired, excludePermission,
                    excludeNpcMetadata, spawnRadiusBlocks, deathQuitWindowSeconds, ignoredCommands,
                    heatmapEnabled, heatmapSampleSeconds, defaultCellSize, defaultPresenceRadius,
                    maxCellsPerWorldPerDay, trackKillHeatmap, blacklistWorlds, worldHeatRules,
                    maintenanceEnabled, keepHeatDays, keepFunnelDays, keepQuitDays, keepFeatureDays,
                    keepEconDays, keepSegmentDays, segmentsEnabled, economyEnabled, maxEconSourcesPerDay, paidEconSources,
                    featuresEnabled, maxFeaturesPerDay, trackUnknownCommands, maxUnknownCommandsPerDay,
                    trackPerNpcFeature, trackPerMenuFeature, trackQuitContext, hooksAutoDetect,
                    hookToggles, tutorialEnabled, tutorialInclude, tutorialExclude,
                    tutorialIncludeQuests, funnels, grafanaExportOnEnable, grafanaMysqlHost, grafanaHost,
                    database, heatmapScopeMode, heatmapSpawnRadiusBlocks, heatmapWarpRadiusBlocks,
                    wildernessWorlds, highPingThresholdMs, deathLoopCount, worldBounceSeconds,
                    180, 45, 10, true);
        }
        public CompiledConfig(
                String serverId,
                ZoneId timezone,
                int flushSeconds,
                int bufferMaxMinutes,
                int reportCacheSeconds,
                int minSample,
                long timeCapSeconds,
                long sessionAttemptTimeoutSeconds,
                boolean startStepRequired,
                String excludePermission,
                boolean excludeNpcMetadata,
                int spawnRadiusBlocks,
                long deathQuitWindowSeconds,
                Set<String> ignoredCommands,
                boolean heatmapEnabled,
                int heatmapSampleSeconds,
                int defaultCellSize,
                int defaultPresenceRadius,
                int maxCellsPerWorldPerDay,
                boolean trackKillHeatmap,
                Set<String> blacklistWorlds,
                Map<String, WorldHeatRule> worldHeatRules,
                boolean maintenanceEnabled,
                int keepHeatDays,
                int keepFunnelDays,
                int keepQuitDays,
                int keepFeatureDays,
                int keepEconDays,
                int keepSegmentDays,
                boolean segmentsEnabled,
                boolean economyEnabled,
                int maxEconSourcesPerDay,
                Set<String> paidEconSources,
                boolean featuresEnabled,
                int maxFeaturesPerDay,
                boolean trackUnknownCommands,
                int maxUnknownCommandsPerDay,
                boolean trackPerNpcFeature,
                boolean trackPerMenuFeature,
                boolean trackQuitContext,
                boolean hooksAutoDetect,
                Map<String, Boolean> hookToggles,
                boolean tutorialEnabled,
                List<String> tutorialInclude,
                List<String> tutorialExclude,
                boolean tutorialIncludeQuests,
                Map<String, FunnelDef> funnels,
                boolean grafanaExportOnEnable,
                String grafanaMysqlHost,
                String grafanaHost,
                DatabaseConfig database
        ) {
            this(serverId, timezone, flushSeconds, bufferMaxMinutes, reportCacheSeconds, minSample,
                    timeCapSeconds, sessionAttemptTimeoutSeconds, startStepRequired, excludePermission,
                    excludeNpcMetadata, spawnRadiusBlocks, deathQuitWindowSeconds, ignoredCommands,
                    heatmapEnabled, heatmapSampleSeconds, defaultCellSize, defaultPresenceRadius,
                    maxCellsPerWorldPerDay, trackKillHeatmap, blacklistWorlds, worldHeatRules,
                    maintenanceEnabled, keepHeatDays, keepFunnelDays, keepQuitDays, keepFeatureDays,
                    keepEconDays, keepSegmentDays, segmentsEnabled, economyEnabled, maxEconSourcesPerDay, paidEconSources,
                    featuresEnabled, maxFeaturesPerDay, trackUnknownCommands, maxUnknownCommandsPerDay,
                    trackPerNpcFeature, trackPerMenuFeature, trackQuitContext, hooksAutoDetect,
                    hookToggles, tutorialEnabled, tutorialInclude, tutorialExclude,
                    tutorialIncludeQuests, funnels, grafanaExportOnEnable, grafanaMysqlHost, grafanaHost,
                    database, HeatmapScopeMode.SPAWN_AND_WARPS, 192, 96,
                    HeatmapScopePolicy.DEFAULT_WILDERNESS_WORLDS, 250, 3, 30);
        }
        public CompiledConfig(
                String serverId,
                ZoneId timezone,
                int flushSeconds,
                int bufferMaxMinutes,
                int reportCacheSeconds,
                int minSample,
                long timeCapSeconds,
                long sessionAttemptTimeoutSeconds,
                boolean startStepRequired,
                String excludePermission,
                boolean excludeNpcMetadata,
                int spawnRadiusBlocks,
                long deathQuitWindowSeconds,
                Set<String> ignoredCommands,
                boolean heatmapEnabled,
                int heatmapSampleSeconds,
                int defaultCellSize,
                int defaultPresenceRadius,
                int maxCellsPerWorldPerDay,
                boolean trackKillHeatmap,
                Set<String> blacklistWorlds,
                Map<String, WorldHeatRule> worldHeatRules,
                boolean maintenanceEnabled,
                int keepHeatDays,
                int keepFunnelDays,
                int keepQuitDays,
                int keepFeatureDays,
                int keepEconDays,
                int keepSegmentDays,
                boolean segmentsEnabled,
                boolean economyEnabled,
                int maxEconSourcesPerDay,
                Set<String> paidEconSources,
                boolean featuresEnabled,
                int maxFeaturesPerDay,
                boolean trackUnknownCommands,
                int maxUnknownCommandsPerDay,
                boolean trackPerNpcFeature,
                boolean trackPerMenuFeature,
                boolean trackQuitContext,
                boolean hooksAutoDetect,
                Map<String, Boolean> hookToggles,
                boolean tutorialEnabled,
                List<String> tutorialInclude,
                List<String> tutorialExclude,
                boolean tutorialIncludeQuests,
                Map<String, FunnelDef> funnels,
                boolean grafanaExportOnEnable,
                String grafanaMysqlHost,
                String grafanaHost
        ) {
            this(serverId, timezone, flushSeconds, bufferMaxMinutes, reportCacheSeconds, minSample,
                    timeCapSeconds, sessionAttemptTimeoutSeconds, startStepRequired, excludePermission,
                    excludeNpcMetadata, spawnRadiusBlocks, deathQuitWindowSeconds, ignoredCommands,
                    heatmapEnabled, heatmapSampleSeconds, defaultCellSize, defaultPresenceRadius,
                    maxCellsPerWorldPerDay, trackKillHeatmap, blacklistWorlds, worldHeatRules,
                    maintenanceEnabled, keepHeatDays, keepFunnelDays, keepQuitDays, keepFeatureDays,
                    keepEconDays, keepSegmentDays, segmentsEnabled, economyEnabled, maxEconSourcesPerDay, paidEconSources,
                    featuresEnabled, maxFeaturesPerDay, trackUnknownCommands, maxUnknownCommandsPerDay,
                    trackPerNpcFeature, trackPerMenuFeature, trackQuitContext, hooksAutoDetect,
                    hookToggles, tutorialEnabled, tutorialInclude, tutorialExclude,
                    tutorialIncludeQuests, funnels, grafanaExportOnEnable, grafanaMysqlHost, grafanaHost,
                    DatabaseConfig.DISABLED);
        }
        public CompiledConfig(
                String serverId,
                ZoneId timezone,
                int flushSeconds,
                int bufferMaxMinutes,
                int reportCacheSeconds,
                int minSample,
                long timeCapSeconds,
                long sessionAttemptTimeoutSeconds,
                boolean startStepRequired,
                String excludePermission,
                boolean excludeNpcMetadata,
                int spawnRadiusBlocks,
                long deathQuitWindowSeconds,
                Set<String> ignoredCommands,
                boolean heatmapEnabled,
                int heatmapSampleSeconds,
                int defaultCellSize,
                int defaultPresenceRadius,
                int maxCellsPerWorldPerDay,
                boolean trackKillHeatmap,
                Set<String> blacklistWorlds,
                Map<String, WorldHeatRule> worldHeatRules,
                boolean maintenanceEnabled,
                int keepHeatDays,
                int keepFunnelDays,
                int keepQuitDays,
                int keepFeatureDays,
                int keepEconDays,
                boolean economyEnabled,
                int maxEconSourcesPerDay,
                Set<String> paidEconSources,
                boolean featuresEnabled,
                int maxFeaturesPerDay,
                boolean trackUnknownCommands,
                int maxUnknownCommandsPerDay,
                boolean trackPerNpcFeature,
                boolean trackPerMenuFeature,
                boolean trackQuitContext,
                boolean hooksAutoDetect,
                Map<String, Boolean> hookToggles,
                boolean tutorialEnabled,
                List<String> tutorialInclude,
                List<String> tutorialExclude,
                boolean tutorialIncludeQuests,
                Map<String, FunnelDef> funnels,
                boolean grafanaExportOnEnable,
                String grafanaMysqlHost,
                String grafanaHost
        ) {
            this(serverId, timezone, flushSeconds, bufferMaxMinutes, reportCacheSeconds, minSample,
                    timeCapSeconds, sessionAttemptTimeoutSeconds, startStepRequired, excludePermission,
                    excludeNpcMetadata, spawnRadiusBlocks, deathQuitWindowSeconds, ignoredCommands,
                    heatmapEnabled, heatmapSampleSeconds, defaultCellSize, defaultPresenceRadius,
                    maxCellsPerWorldPerDay, trackKillHeatmap, blacklistWorlds, worldHeatRules,
                    maintenanceEnabled, keepHeatDays, keepFunnelDays, keepQuitDays, keepFeatureDays,
                    keepEconDays, 180, true, economyEnabled, maxEconSourcesPerDay, paidEconSources,
                    featuresEnabled, maxFeaturesPerDay, trackUnknownCommands, maxUnknownCommandsPerDay,
                    trackPerNpcFeature, trackPerMenuFeature, trackQuitContext, hooksAutoDetect,
                    hookToggles, tutorialEnabled, tutorialInclude, tutorialExclude,
                    tutorialIncludeQuests, funnels, grafanaExportOnEnable, grafanaMysqlHost, grafanaHost);
        }
        public WorldHeatRule heatRuleFor(String worldName) {
            WorldHeatRule custom = worldHeatRules.get(worldName);
            return custom != null ? custom : new WorldHeatRule(defaultCellSize, defaultPresenceRadius);
        }

        public String fullFunnelName(String key) {
            return serverId + ":" + key;
        }

        public String fullWorldName(String worldName) {
            return serverId + ":" + worldName;
        }

        public String fullFeatureName(String featureKey) {
            return serverId + ":" + featureKey;
        }

        public String fullEconName(String sourceKey) {
            return serverId + ":" + sourceKey;
        }

        public boolean isHookEnabled(String hookId) {
            if (!hooksAutoDetect) {
                return false;
            }
            if (hookId == null || hookToggles == null) {
                return true;
            }
            return hookToggles.getOrDefault(hookId.toLowerCase(Locale.ROOT), true);
        }
    }

    public record CompileResult(
            CompiledConfig config,
            List<String> errors,
            List<String> warnings
    ) {
        public boolean isValid() {
            return errors.isEmpty() && config != null;
        }
    }

    private FunnelConfig() {
    }

    public static CompileResult compile(FileConfiguration yaml) {
        List<String> errors = new ArrayList<>();
        List<String> warnings = new ArrayList<>();

        String serverId = yaml.getString("server-id", "").trim();
        if (!SERVER_ID_PATTERN.matcher(serverId).matches()) {
            errors.add("config.yml > server-id: must match [a-z0-9_-]{1,32}, got '" + serverId + "'");
        }

        String tzRaw = yaml.getString("timezone", "Asia/Ho_Chi_Minh");
        ZoneId timezone = ZoneId.of("Asia/Ho_Chi_Minh");
        try {
            timezone = ZoneId.of(tzRaw == null ? "" : tzRaw.trim());
        } catch (Exception ex) {
            errors.add("config.yml > timezone: invalid zone '" + tzRaw + "'");
        }

        int flushSeconds = clampInt(yaml.getInt("flush-seconds", 120), 15, 600, "config.yml > flush-seconds", warnings);
        int bufferMaxMinutes = clampInt(yaml.getInt("buffer-max-minutes", 15), 1, 120, "config.yml > buffer-max-minutes", warnings);
        int reportCacheSeconds = clampInt(yaml.getInt("report-cache-seconds", 60), 5, 600, "config.yml > report-cache-seconds", warnings);
        int minSample = clampInt(yaml.getInt("min-sample", 30), 1, 10_000, "config.yml > min-sample", warnings);

        long timeCapSeconds = parseDurationSeconds(yaml.getString("time-cap", "24h"), 86_400L, "config.yml > time-cap", errors);
        long sessionTimeoutSeconds = parseDurationSeconds(yaml.getString("session-attempt-timeout", "30m"), 1_800L, "config.yml > session-attempt-timeout", errors);
        boolean startStepRequired = yaml.getBoolean("start-step-required", true);

        String excludePermission = yaml.getString("exclude.permission", "ledatfunnel.exempt");
        if (excludePermission == null || excludePermission.isBlank()) {
            excludePermission = "ledatfunnel.exempt";
        }
        boolean excludeNpcMetadata = yaml.getBoolean("exclude.npc-metadata", true);

        int spawnRadiusBlocks = clampInt(yaml.getInt("churn.spawn-radius-blocks", 25), 5, 256, "config.yml > churn.spawn-radius-blocks", warnings);
        long deathQuitWindowSeconds = parseDurationSeconds(yaml.getString("churn.death-quit-window", "60s"), 60L, "config.yml > churn.death-quit-window", errors);
        int highPingThresholdMs = clampInt(yaml.getInt("churn.high-ping-ms", 250), 50, 2000, "config.yml > churn.high-ping-ms", warnings);
        int deathLoopCount = clampInt(yaml.getInt("churn.death-loop-count", 3), 2, 10, "config.yml > churn.death-loop-count", warnings);
        int worldBounceSeconds = clampInt(yaml.getInt("churn.world-bounce-seconds", 30), 5, 120, "config.yml > churn.world-bounce-seconds", warnings);
        Set<String> ignoredCommands = new HashSet<>();
        for (String cmd : yaml.getStringList("churn.ignored-commands")) {
            if (cmd != null && !cmd.isBlank()) {
                String clean = cmd.trim().toLowerCase(Locale.ROOT);
                ignoredCommands.add(clean.startsWith("/") ? clean.substring(1) : clean);
            }
        }

        boolean heatmapEnabled = yaml.getBoolean("heatmap.enabled", true);
        HeatmapScopeMode heatmapScopeMode = HeatmapScopeMode.SPAWN_AND_WARPS;
        String scopeRaw = yaml.getString("heatmap.scope-mode", "spawn-and-warps");
        try {
            heatmapScopeMode = HeatmapScopeMode.fromConfig(scopeRaw);
        } catch (IllegalArgumentException ex) {
            errors.add("config.yml > heatmap.scope-mode: " + ex.getMessage());
        }
        int heatmapSampleSeconds = clampInt(yaml.getInt("heatmap.sample-seconds", 45), 5, 300, "config.yml > heatmap.sample-seconds", warnings);
        int defaultCellSize = clampInt(yaml.getInt("heatmap.default-cell-size", 16), 2, 128, "config.yml > heatmap.default-cell-size", warnings);
        int defaultPresenceRadius = yaml.getInt("heatmap.default-presence-radius", 192);
        if (defaultPresenceRadius < -1) {
            warnings.add("config.yml > heatmap.default-presence-radius: clamped to -1 (unlimited)");
            defaultPresenceRadius = -1;
        }
        int heatmapSpawnRadiusBlocks = clampInt(yaml.getInt("heatmap.spawn-radius-blocks", 192), 32, 1024, "config.yml > heatmap.spawn-radius-blocks", warnings);
        int heatmapWarpRadiusBlocks = clampInt(yaml.getInt("heatmap.warp-radius-blocks", 96), 16, 512, "config.yml > heatmap.warp-radius-blocks", warnings);
        int maxCellsPerWorldPerDay = clampInt(yaml.getInt("heatmap.max-cells-per-world-per-day", 250), 100, 45_000, "config.yml > heatmap.max-cells-per-world-per-day", warnings);
        boolean trackKillHeatmap = yaml.getBoolean("heatmap.track-kill", false);
        Set<String> blacklistWorlds = Set.copyOf(yaml.getStringList("heatmap.blacklist-worlds"));
        Set<String> wildernessWorlds;
        if (!yaml.contains("heatmap.wilderness-worlds")) {
            wildernessWorlds = HeatmapScopePolicy.DEFAULT_WILDERNESS_WORLDS;
        } else {
            Set<String> parsedWilderness = new HashSet<>();
            for (String w : yaml.getStringList("heatmap.wilderness-worlds")) {
                if (w != null && !w.isBlank()) {
                    parsedWilderness.add(w.trim().toLowerCase(Locale.ROOT));
                }
            }
            wildernessWorlds = Collections.unmodifiableSet(parsedWilderness);
        }

        Map<String, WorldHeatRule> worldHeatRules = new HashMap<>();
        ConfigurationSection worldsSec = yaml.getConfigurationSection("heatmap.worlds");
        if (worldsSec != null) {
            for (String worldName : worldsSec.getKeys(false)) {
                ConfigurationSection ws = worldsSec.getConfigurationSection(worldName);
                if (ws == null) {
                    continue;
                }
                int cs = clampInt(ws.getInt("cell-size", defaultCellSize), 2, 128, "config.yml > heatmap.worlds." + worldName + ".cell-size", warnings);
                int pr = ws.getInt("presence-radius", defaultPresenceRadius);
                if (pr < -1) {
                    pr = -1;
                }
                worldHeatRules.put(worldName, new WorldHeatRule(cs, pr));
            }
        }

        boolean maintenanceEnabled = yaml.getBoolean("maintenance.enabled", true);
        int keepHeatDays = clampInt(yaml.getInt("maintenance.keep-heat-days", 7), 1, 365, "config.yml > maintenance.keep-heat-days", warnings);
        int keepFunnelDays = clampInt(yaml.getInt("maintenance.keep-funnel-days", 180), 7, 3650, "config.yml > maintenance.keep-funnel-days", warnings);
        int keepQuitDays = clampInt(yaml.getInt("maintenance.keep-quit-days", 180), 7, 3650, "config.yml > maintenance.keep-quit-days", warnings);
        int keepCohortDays = clampInt(yaml.getInt("maintenance.keep-cohort-days", 180), 14, 3650, "config.yml > maintenance.keep-cohort-days", warnings);
        int keepFeatureDays = clampInt(yaml.getInt("maintenance.keep-feature-days", 90), 7, 3650, "config.yml > maintenance.keep-feature-days", warnings);
        int keepEconDays = clampInt(yaml.getInt("maintenance.keep-econ-days", 90), 7, 3650, "config.yml > maintenance.keep-econ-days", warnings);
        int keepSegmentDays = clampInt(yaml.getInt("maintenance.keep-segment-days", 90), 7, 3650, "config.yml > maintenance.keep-segment-days", warnings);
        int keepSnapshotDays = clampInt(yaml.getInt("maintenance.keep-snapshot-days", 45), 7, 365, "config.yml > maintenance.keep-snapshot-days", warnings);
        int snapshotMinSessionSecs = clampInt(yaml.getInt("maintenance.snapshot-min-session-secs", 10), 0, 300, "config.yml > maintenance.snapshot-min-session-secs", warnings);
        boolean pruneOrphanDict = yaml.getBoolean("maintenance.prune-orphan-dict", true);
        boolean segmentsEnabled = yaml.getBoolean("segments.enabled", true);

        boolean economyEnabled = yaml.getBoolean("economy.enabled", true);
        int maxEconSourcesPerDay = clampInt(yaml.getInt("economy.max-sources-per-day", 96), 16, 256, "config.yml > economy.max-sources-per-day", warnings);
        Set<String> paidEconSources = new HashSet<>();
        List<String> rawPaid = yaml.getStringList("economy.paid-sources");
        if (rawPaid.isEmpty() && !yaml.contains("economy.paid-sources")) {
            paidEconSources.addAll(List.of("topup:chuyenxu", "topup:banking", "topup:card", "topup:napthe", "topup:mocnap"));
        } else {
            for (String s : rawPaid) {
                if (s != null && !s.isBlank()) {
                    paidEconSources.add(FeatureRegistry.sanitizeKey(s));
                }
            }
        }

        boolean featuresEnabled = yaml.getBoolean("features.enabled", true);
        int maxFeaturesPerDay = clampInt(yaml.getInt("features.max-per-day", 64), 8, 256, "config.yml > features.max-per-day", warnings);
        boolean trackUnknownCommands = yaml.getBoolean("features.track-unknown-commands", true);
        int maxUnknownCommandsPerDay = clampInt(yaml.getInt("features.max-unknown-commands-per-day", 16), 0, 64, "config.yml > features.max-unknown-commands-per-day", warnings);
        boolean trackPerNpcFeature = yaml.getBoolean("features.track-per-npc", false);
        boolean trackPerMenuFeature = yaml.getBoolean("features.track-per-menu", false);
        boolean trackQuitContext = yaml.getBoolean("features.track-quit-context", true);

        boolean hooksAutoDetect = yaml.getBoolean("hooks.auto-detect", true);
        Map<String, Boolean> hookToggles = new HashMap<>();
        ConfigurationSection hooksSec = yaml.getConfigurationSection("hooks");
        if (hooksSec != null) {
            for (String hookKey : hooksSec.getKeys(false)) {
                if (!"auto-detect".equals(hookKey)) {
                    hookToggles.put(hookKey.toLowerCase(Locale.ROOT), hooksSec.getBoolean(hookKey, true));
                }
            }
        }

        boolean tutorialEnabled = yaml.getBoolean("turtle-tutorial.enabled", true);
        List<String> tutorialInclude = List.copyOf(yaml.getStringList("turtle-tutorial.include"));
        List<String> tutorialExclude = List.copyOf(yaml.getStringList("turtle-tutorial.exclude"));
        boolean tutorialIncludeQuests = yaml.getBoolean("turtle-tutorial.include-quests", false);

        Map<String, FunnelDef> funnels = parseFunnels(yaml.getConfigurationSection("funnels"), errors, warnings);

        boolean grafanaExportOnEnable = yaml.getBoolean("grafana.export-on-enable", false);
        String grafanaMysqlHost = yaml.getString("grafana.mysql-host", "127.0.0.1");
        String grafanaHost = yaml.getString("grafana.grafana-host", "127.0.0.1");

        boolean dbEnabled = yaml.getBoolean("database.enabled", false);
        String dbHost = yaml.getString("database.host", "127.0.0.1");
        int dbPort = clampInt(yaml.getInt("database.port", 3306), 1, 65535, "config.yml > database.port", warnings);
        String dbName = yaml.getString("database.database", "ledat_funnel");
        String dbUser = yaml.getString("database.username", "funnel_writer");
        String dbPass = yaml.getString("database.password", "");
        String dbPrefix = yaml.getString("database.table-prefix", "");
        int dbPoolSize = clampInt(yaml.getInt("database.pool-size", 2), 1, 8, "config.yml > database.pool-size", warnings);
        if (dbEnabled) {
            if (dbHost == null || dbHost.isBlank()) {
                errors.add("config.yml > database.host: required when database.enabled is true");
            }
            if (dbName == null || dbName.isBlank()) {
                errors.add("config.yml > database.database: required when database.enabled is true");
            }
            if (dbUser == null || dbUser.isBlank()) {
                errors.add("config.yml > database.username: required when database.enabled is true");
            }
        }
        String cleanDbPrefix = dbPrefix == null ? "" : dbPrefix.trim().replaceAll("[^a-zA-Z0-9_]", "");
        DatabaseConfig databaseCfg = new DatabaseConfig(
                dbEnabled,
                dbHost == null ? "127.0.0.1" : dbHost.trim(),
                dbPort,
                dbName == null ? "ledat_funnel" : dbName.trim(),
                dbUser == null ? "funnel_writer" : dbUser.trim(),
                dbPass == null ? "" : dbPass,
                cleanDbPrefix,
                dbPoolSize
        );

        if (!errors.isEmpty()) {
            return new CompileResult(null, Collections.unmodifiableList(errors), Collections.unmodifiableList(warnings));
        }

        CompiledConfig cfg = new CompiledConfig(
                serverId,
                timezone,
                flushSeconds,
                bufferMaxMinutes,
                reportCacheSeconds,
                minSample,
                timeCapSeconds,
                sessionTimeoutSeconds,
                startStepRequired,
                excludePermission,
                excludeNpcMetadata,
                spawnRadiusBlocks,
                deathQuitWindowSeconds,
                Collections.unmodifiableSet(ignoredCommands),
                heatmapEnabled,
                heatmapSampleSeconds,
                defaultCellSize,
                defaultPresenceRadius,
                maxCellsPerWorldPerDay,
                trackKillHeatmap,
                blacklistWorlds,
                Collections.unmodifiableMap(worldHeatRules),
                maintenanceEnabled,
                keepHeatDays,
                keepFunnelDays,
                keepQuitDays,
                keepFeatureDays,
                keepEconDays,
                keepSegmentDays,
                segmentsEnabled,
                economyEnabled,
                maxEconSourcesPerDay,
                Collections.unmodifiableSet(paidEconSources),
                featuresEnabled,
                maxFeaturesPerDay,
                trackUnknownCommands,
                maxUnknownCommandsPerDay,
                trackPerNpcFeature,
                trackPerMenuFeature,
                trackQuitContext,
                hooksAutoDetect,
                Collections.unmodifiableMap(hookToggles),
                tutorialEnabled,
                tutorialInclude,
                tutorialExclude,
                tutorialIncludeQuests,
                Collections.unmodifiableMap(funnels),
                grafanaExportOnEnable,
                grafanaMysqlHost,
                grafanaHost,
                databaseCfg,
                heatmapScopeMode,
                heatmapSpawnRadiusBlocks,
                heatmapWarpRadiusBlocks,
                wildernessWorlds,
                highPingThresholdMs,
                deathLoopCount,
                worldBounceSeconds,
                keepCohortDays,
                keepSnapshotDays,
                snapshotMinSessionSecs,
                pruneOrphanDict
        );
        return new CompileResult(cfg, List.of(), Collections.unmodifiableList(warnings));
    }

    private static Map<String, FunnelDef> parseFunnels(ConfigurationSection root, List<String> errors, List<String> warnings) {
        Map<String, FunnelDef> out = new LinkedHashMap<>();
        if (root == null) {
            return out;
        }
        for (String key : root.getKeys(false)) {
            if (!FUNNEL_KEY_PATTERN.matcher(key).matches()) {
                errors.add("config.yml > funnels." + key + ": key must match [a-z0-9_]{1,48}");
                continue;
            }
            ConfigurationSection sec = root.getConfigurationSection(key);
            if (sec == null) {
                continue;
            }
            String displayName = sec.getString("name", key);
            FunnelMode mode;
            try {
                mode = FunnelMode.fromConfig(sec.getString("mode", "onboarding"));
            } catch (IllegalArgumentException ex) {
                errors.add("config.yml > funnels." + key + ".mode: " + ex.getMessage());
                continue;
            }
            String iconRaw = sec.getString("icon", "LADDER");
            Material icon = Material.matchMaterial(iconRaw == null ? "LADDER" : iconRaw.trim().toUpperCase(Locale.ROOT));
            if (icon == null) {
                warnings.add("config.yml > funnels." + key + ".icon: unknown material '" + iconRaw + "', using LADDER");
                icon = Material.LADDER;
            }
            ConfigurationSection stepsSec = sec.getConfigurationSection("steps");
            if (stepsSec == null || stepsSec.getKeys(false).isEmpty()) {
                errors.add("config.yml > funnels." + key + ".steps: must define at least 1 step");
                continue;
            }
            Map<Integer, StepDef> stepByIndex = new HashMap<>();
            int maxStep = 0;
            int firstJoinCount = 0;
            boolean stepFailed = false;
            for (String rawNum : stepsSec.getKeys(false)) {
                int stepNum;
                try {
                    stepNum = Integer.parseInt(rawNum);
                } catch (NumberFormatException ex) {
                    errors.add("config.yml > funnels." + key + ".steps." + rawNum + ": step key must be an integer");
                    stepFailed = true;
                    continue;
                }
                if (stepNum < 1 || stepNum > 250) {
                    errors.add("config.yml > funnels." + key + ".steps." + rawNum + ": step must be between 1 and 250");
                    stepFailed = true;
                    continue;
                }
                maxStep = Math.max(maxStep, stepNum);
                ConfigurationSection stepSec = stepsSec.getConfigurationSection(rawNum);
                if (stepSec == null) {
                    errors.add("config.yml > funnels." + key + ".steps." + rawNum + ": expected section");
                    stepFailed = true;
                    continue;
                }
                String stepName = stepSec.getString("name", "Step " + stepNum);
                TriggerType trigger;
                try {
                    trigger = TriggerType.fromConfig(stepSec.getString("trigger", "external"));
                } catch (IllegalArgumentException ex) {
                    errors.add("config.yml > funnels." + key + ".steps." + rawNum + ".trigger: " + ex.getMessage());
                    stepFailed = true;
                    continue;
                }
                if (trigger == TriggerType.FIRST_JOIN) {
                    firstJoinCount++;
                }
                String world = stepSec.getString("world", "");
                if (trigger == TriggerType.WORLD_ENTER && (world == null || world.isBlank())) {
                    errors.add("config.yml > funnels." + key + ".steps." + rawNum + ".world: required for world-enter");
                    stepFailed = true;
                    continue;
                }
                List<String> commands = new ArrayList<>();
                if (trigger == TriggerType.COMMAND) {
                    for (String cmd : stepSec.getStringList("commands")) {
                        if (cmd == null || !cmd.startsWith("/") || cmd.length() < 2) {
                            errors.add("config.yml > funnels." + key + ".steps." + rawNum + ".commands: command must start with '/'");
                            stepFailed = true;
                        } else {
                            commands.add(cmd.substring(1).toLowerCase(Locale.ROOT));
                        }
                    }
                    if (commands.isEmpty()) {
                        errors.add("config.yml > funnels." + key + ".steps." + rawNum + ".commands: required for command trigger");
                        stepFailed = true;
                        continue;
                    }
                }
                int minutes = stepSec.getInt("minutes", 0);
                if (trigger == TriggerType.PLAYTIME_REACHED && minutes <= 0) {
                    errors.add("config.yml > funnels." + key + ".steps." + rawNum + ".minutes: must be > 0 for playtime-reached");
                    stepFailed = true;
                    continue;
                }
                String npcName = stepSec.getString("npc", "");
                String menuName = stepSec.getString("menu", "");
                stepByIndex.put(stepNum, new StepDef(stepNum, stepName, trigger, world, commands, minutes, npcName, menuName));
            }
            if (firstJoinCount > 1) {
                errors.add("config.yml > funnels." + key + ": at most one step may use trigger first-join");
                stepFailed = true;
            }
            List<StepDef> ordered = new ArrayList<>(maxStep);
            for (int i = 1; i <= maxStep; i++) {
                StepDef sd = stepByIndex.get(i);
                if (sd == null) {
                    errors.add("config.yml > funnels." + key + ".steps: missing continuous step " + i);
                    stepFailed = true;
                } else {
                    ordered.add(sd);
                }
            }
            if (!stepFailed) {
                out.put(key, new FunnelDef(key, displayName, mode, icon, ordered));
            }
        }
        return out;
    }

    private static int clampInt(int value, int min, int max, String path, List<String> warnings) {
        if (value < min) {
            warnings.add(path + ": value " + value + " < " + min + ", clamped to " + min);
            return min;
        }
        if (value > max) {
            warnings.add(path + ": value " + value + " > " + max + ", clamped to " + max);
            return max;
        }
        return value;
    }

    public static long parseDurationSeconds(String raw, long fallback, String path, List<String> errors) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        String clean = raw.trim().toLowerCase(Locale.ROOT);
        try {
            if (clean.endsWith("d")) {
                long days = Long.parseLong(clean.substring(0, clean.length() - 1));
                return Math.max(1L, Duration.ofDays(days).toSeconds());
            }
            if (clean.endsWith("h")) {
                long hours = Long.parseLong(clean.substring(0, clean.length() - 1));
                return Math.max(1L, Duration.ofHours(hours).toSeconds());
            }
            if (clean.endsWith("m")) {
                long mins = Long.parseLong(clean.substring(0, clean.length() - 1));
                return Math.max(1L, Duration.ofMinutes(mins).toSeconds());
            }
            if (clean.endsWith("s")) {
                long secs = Long.parseLong(clean.substring(0, clean.length() - 1));
                return Math.max(1L, secs);
            }
            long secs = Long.parseLong(clean);
            return Math.max(1L, secs);
        } catch (NumberFormatException ex) {
            errors.add(path + ": invalid duration '" + raw + "' (expected e.g. 60s, 30m, 24h)");
            return fallback;
        }
    }
}
