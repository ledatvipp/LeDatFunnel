package com.ledat.funnel.service;

import com.ledat.funnel.core.BehaviorAnalyticsClassifier;
import com.ledat.funnel.core.ClientBrandClassifier;
import com.ledat.funnel.core.Counters;
import com.ledat.funnel.core.EconAttribution;
import com.ledat.funnel.core.EquipmentPdcInspector;
import com.ledat.funnel.core.FeatureRegistry;
import com.ledat.funnel.core.FunnelConfig.CompiledConfig;
import com.ledat.funnel.core.FunnelConfig.WorldHeatRule;
import com.ledat.funnel.core.FunnelRules;
import com.ledat.funnel.core.HeatmapMath;
import com.ledat.funnel.core.HeatmapScopePolicy;
import com.ledat.funnel.core.MenuEconCatalog;
import com.ledat.funnel.core.MenuEconCatalog.CatalogEntry;
import com.ledat.funnel.core.MenuEconCatalog.ClusterSwitchEntry;
import com.ledat.funnel.core.PlayerPdcCodec;
import com.ledat.funnel.core.PlayerPdcCodec.FunnelProgress;
import com.ledat.funnel.core.PlayerPdcCodec.PdcState;
import com.ledat.funnel.core.PlayerSnapshotCodec;
import com.ledat.funnel.core.PlayerSnapshotCodec.RecentQuit;
import com.ledat.funnel.core.QuitClassifier;
import com.ledat.funnel.core.RankAnalyticsClassifier;
import com.ledat.funnel.core.RetentionMath;
import com.ledat.funnel.hook.AuthMeLobbyHook;
import com.ledat.funnel.hook.HookManager;
import com.ledat.funnel.hook.LeDatSignLobbyHook;
import com.ledat.funnel.model.DurationBucket;
import com.ledat.funnel.model.EconFlowKind;
import com.ledat.funnel.model.FeatureKind;
import com.ledat.funnel.model.FunnelDef;
import com.ledat.funnel.model.FunnelMode;
import com.ledat.funnel.model.HeatLayer;
import com.ledat.funnel.model.PlayerSegment;
import com.ledat.funnel.model.QuitReasonCode;
import com.ledat.funnel.model.SegmentDimension;
import com.ledat.funnel.model.StepDef;
import com.ledat.funnel.model.TriggerType;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;

import java.io.File;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * Main-thread analytics tracker managing online player state, PDC retention/funnel state,
 * 5-minute onboarding checklist, quit classification, and heatmap sampling.
 */
public final class TrackingService {

    public static final long FIVE_MINUTES_SECONDS = 300L;
    public static final long FIFTEEN_MINUTES_SECONDS = 900L;
    public static final long SPAWN_IDLE_THRESHOLD_SECONDS = 30L;
    public static final long ONBOARD_STEP_STALL_SECONDS = 45L;
    public static final long ONBOARD_STEP_STALL_MAX_SECONDS = 600L;
    public static final long TUTORIAL_FAST_STEP_SECONDS = 25L;
    public static final long TUTORIAL_MED_STEP_SECONDS = 90L;
    public static final long WORLD_BOUNCE_MIN_SECONDS = 4L;
    private static final long PDC_ROUTINE_FLUSH_SECONDS = 60L;
    private static final Set<String> NON_ACTION_WORLD_CMDS = Set.of(
            "spawn", "hub", "lobby", "back", "home", "is", "island", "warp", "tpa", "tp", "tpaccept", "sethome"
    );

    public record PdcInspectSnapshot(
            String playerName,
            int version,
            int byteSize,
            int firstDay,
            int totalSessions,
            int totalPlaytimeMins,
            int lastSeenDay,
            int playStreak,
            int retentionMask,
            int profileFlags,
            int funnelCount,
            List<String> funnelSummaries,
            boolean dirty,
            boolean corrupted
    ) {
    }

    public static final class SessionState {
        final UUID playerId;
        final String playerNameLower;
        final long joinEpochSec;
        final String joinWorldName;
        final double joinX;
        final double joinZ;
        final boolean newPlayer;
        final boolean legacyVeteran;
        int firstDay;
        int retentionMask;
        int lastCheckedDay;
        int featureDay;
        long featureMask;
        long econMask;
        int segmentDayMask;
        int profileFlags;
        int totalSessions;
        int totalPlaytimeMins;
        int lastSeenDay;
        int playStreak;
        int pdcVersionRead;
        long lastWrittenPdcCrc;
        long lastPdcFlushEpochSec;
        volatile long lastSampledEpochSec;
        boolean activeMinuteCountedToday;
        long lastActiveMinuteMarkEpochSec;
        volatile String lastContextTag;
        volatile long lastContextEpochSec;
        volatile String lastMenuType;
        volatile String lastMenuName;
        volatile String lastMenuItemDisplay;
        volatile int lastMenuSlot = -1;
        volatile long lastMenuClickMs;
        volatile String prevMenuType;
        volatile String prevMenuName;
        volatile String prevMenuItemDisplay;
        volatile int prevMenuSlot = -1;
        volatile long prevMenuClickMs;
        volatile String lastGenericMenuTitle;
        volatile String lastGenericItemDisplay;
        volatile int lastGenericMenuSlot = -1;
        volatile long lastGenericClickMs;
        volatile String pendingSwitchChannel;
        volatile String pendingSwitchSource;
        volatile String pendingSwitchTarget;
        volatile String pendingSwitchLabel;
        volatile boolean pendingSwitchExplicit;
        volatile long pendingSwitchMs;

        boolean movedFromSpawn;
        boolean engaged;
        boolean usedMenuOrCmd;
        boolean earlyDeath;
        volatile boolean m5Committed;
        boolean resourcePackFailed;
        boolean coreLoop5mRecorded;
        boolean spawnIdleRecorded;
        boolean currentStepStallRecorded;
        long lastStepProgressEpochSec;
        long lastDeathEpochSec;
        boolean lastDeathByPvp;
        int recentDeathCount;
        long deathWindowStartEpochSec;
        long tutorialCompletedEpochSec;
        String currentWorldName;
        long currentWorldEnterEpochSec;
        boolean actedInCurrentWorld;
        boolean diedInCurrentWorld;
        final Set<String> recordedBounceWorlds = new HashSet<>();
        final Map<String, Long> funnelStepEnteredEpoch = new HashMap<>();
        final Set<String> recordedStalledSteps = new HashSet<>();
        final Set<String> recordedStepBlocks = new HashSet<>();
        volatile boolean chattedThisSession;
        volatile boolean clientBrandRecorded;
        volatile String clientBrand = "";

        String activeFunnelFullName;
        int activeStep;
        int activeCohortDay;

        final Map<String, FunnelProgress> onboardingFunnels = new LinkedHashMap<>();
        final Map<String, FunnelProgress> sessionFunnels = new LinkedHashMap<>();
        final Map<String, String> sessionAttemptIds = new HashMap<>();
        final Set<String> firedPlaytimeSteps = new HashSet<>();
        final Set<String> recordedEquipmentThisSession = new HashSet<>();
        long lastEquipmentScanEpochSec;
        boolean playerPdcScanned;
        boolean openedRankMenuThisSession;
        boolean clickedRankItemThisSession;
        boolean boughtRankThisSession;
        boolean insufficientXuRankThisSession;
        String lastRecordedHourSlot = "";
        int lastSampleBlockX = Integer.MIN_VALUE;
        int lastSampleBlockZ = Integer.MIN_VALUE;
        int lastSampleYawBucket = -1;
        long lastBehaviorCheckEpochSec;
        long stationarySeconds;
        boolean afk5Recorded;
        boolean afk20Recorded;
        int consecutiveHighPingSamples;
        boolean highPingSessionRecorded;
        boolean lowTpsRecorded;
        boolean invFullRecorded;
        boolean mcVersionRecorded;
        boolean session30mRecorded;
        boolean session60mRecorded;
        boolean pvpCombatRecorded;
        boolean pveCombatRecorded;
        boolean pdcDirty;
        volatile String primaryRankGroup = "";
        volatile long chuyenXuApplied = -1L;
        volatile int gearScore = 0;
        volatile int gearHighCount = 0;
        volatile String gearSummaryJson = "";

        SessionState(UUID playerId, String playerNameLower, long joinEpochSec, String joinWorldName, double joinX, double joinZ,
                     boolean newPlayer, boolean legacyVeteran, int firstDay, int retentionMask, int today,
                     int featureDay, long featureMask, long econMask, int segmentDayMask, int profileFlags,
                     int totalSessions, int totalPlaytimeMins, int lastSeenDay, int playStreak,
                     int pdcVersionRead, long lastWrittenPdcCrc) {
            this.playerId = playerId;
            this.playerNameLower = playerNameLower;
            this.joinEpochSec = joinEpochSec;
            this.lastActiveMinuteMarkEpochSec = joinEpochSec;
            this.joinWorldName = joinWorldName;
            this.joinX = joinX;
            this.joinZ = joinZ;
            this.newPlayer = newPlayer;
            this.legacyVeteran = legacyVeteran;
            this.firstDay = firstDay;
            this.retentionMask = retentionMask;
            this.lastCheckedDay = today;
            this.featureDay = featureDay;
            this.featureMask = featureMask;
            this.econMask = econMask;
            this.segmentDayMask = segmentDayMask;
            this.profileFlags = profileFlags;
            this.totalSessions = totalSessions;
            this.totalPlaytimeMins = totalPlaytimeMins;
            this.lastSeenDay = lastSeenDay;
            this.playStreak = playStreak;
            this.pdcVersionRead = pdcVersionRead;
            this.lastWrittenPdcCrc = lastWrittenPdcCrc;
            this.lastSampledEpochSec = joinEpochSec;
        }
    }

    /**
     * Observes steps after they have been counted and persisted.
     */
    @FunctionalInterface
    public interface StepListener {
        void onStep(Player player, FunnelDef funnel, int fromStep, int toStep);
    }

    public record IndexedStep(String funnelKey, StepDef step) {
    }

    private final Plugin plugin;
    private final NamespacedKey pdcKey;
    private final Counters counters;
    private final ConcurrentHashMap<UUID, SessionState> sessions = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, UUID> nameToUuid = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, FunnelDef> dynamicFunnels = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, String> featureDisplayNames = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, String> econDisplayNames = new ConcurrentHashMap<>();
    private final MenuEconCatalog menuCatalog = new MenuEconCatalog();
    private final CopyOnWriteArrayList<BiConsumer<Player, String>> commandObservers = new CopyOnWriteArrayList<>();
    private final AtomicBoolean corruptionWarned = new AtomicBoolean(false);
    private volatile CompiledConfig config;
    private volatile EnumMap<TriggerType, List<IndexedStep>> triggerIndex = new EnumMap<>(TriggerType.class);
    private volatile StepListener stepListener;
    private volatile boolean hasBlockBreakTriggers;
    private volatile boolean hasMobKillTriggers;
    private volatile HookManager hookManager;
    private volatile FoliaBridge foliaBridge = FoliaBridge.noop();
    private volatile Predicate<UUID> fakePlayerPredicate;
    private final CopyOnWriteArrayList<Predicate<Player>> fakePlayerPredicates = new CopyOnWriteArrayList<>();
    private volatile Predicate<Player> bedrockPredicate;
    private volatile java.util.function.Function<UUID, Long> pointsBalanceSupplier;

    public TrackingService(Plugin plugin, CompiledConfig initialConfig, Counters counters) {
        this.plugin = plugin;
        this.pdcKey = new NamespacedKey(plugin, "state");
        this.config = initialConfig;
        this.counters = counters;
        rebuildTriggerIndex();
    }

    public void setHookManager(HookManager hookManager) {
        this.hookManager = hookManager;
    }

    public void setFoliaBridge(FoliaBridge foliaBridge) {
        this.foliaBridge = foliaBridge != null ? foliaBridge : FoliaBridge.noop();
    }

    public FoliaBridge foliaBridge() {
        return foliaBridge;
    }

    public int activeHookCount() {
        HookManager hm = this.hookManager;
        return hm != null ? hm.activeCount() : 0;
    }

    public HookManager hookManager() {
        return hookManager;
    }

    public MenuEconCatalog menuCatalog() {
        return menuCatalog;
    }

    public void reloadMenuCatalog(File pluginsDir) {
        menuCatalog.reloadFromPluginsDir(pluginsDir);
    }

    public void updateConfig(CompiledConfig next) {
        this.config = next;
        this.counters.setMaxCellsPerWorldPerDay(next.maxCellsPerWorldPerDay());
        this.counters.setFeatureLimits(next.maxFeaturesPerDay(), next.maxUnknownCommandsPerDay());
        this.counters.setEconLimit(next.maxEconSourcesPerDay());
        rebuildTriggerIndex();
    }

    public void setFakePlayerPredicate(Predicate<UUID> fakePlayerPredicate) {
        this.fakePlayerPredicate = fakePlayerPredicate;
    }

    public void addFakePlayerPredicate(Predicate<Player> predicate) {
        if (predicate != null) {
            this.fakePlayerPredicates.add(predicate);
        }
    }

    public void clearFakePlayerPredicates() {
        this.fakePlayerPredicates.clear();
        this.fakePlayerPredicate = null;
    }

    public void setBedrockPredicate(Predicate<Player> bedrockPredicate) {
        this.bedrockPredicate = bedrockPredicate;
    }

    public void registerPointsBalanceSupplier(java.util.function.Function<UUID, Long> supplier) {
        this.pointsBalanceSupplier = supplier;
    }

    public void registerCommandObserver(BiConsumer<Player, String> observer) {
        if (observer != null) {
            commandObservers.add(observer);
        }
    }

    public CompiledConfig config() {
        return config;
    }

    public Counters counters() {
        return counters;
    }

    public int activeSessionCount() {
        return sessions.size();
    }

    public Map<String, FunnelDef> allKnownFunnels() {
        Map<String, FunnelDef> merged = new LinkedHashMap<>(config.funnels());
        // config.yml wins, matching findFunnel()
        dynamicFunnels.forEach(merged::putIfAbsent);
        return merged;
    }

    public FunnelDef findFunnel(String key) {
        FunnelDef def = config.funnels().get(key);
        if (def != null) {
            return def;
        }
        return dynamicFunnels.get(key);
    }

    public boolean isTrackedFunnel(String key) {
        return findFunnel(key) != null;
    }

    public void registerDynamicFunnel(FunnelDef def) {
        if (def != null) {
            FunnelDef prev = dynamicFunnels.put(def.key(), def);
            if (!def.equals(prev)) {
                rebuildTriggerIndex();
            }
        }
    }

    public boolean hasDynamicFunnel(String key) {
        return dynamicFunnels.containsKey(key);
    }

    public void unregisterDynamicFunnel(String key) {
        if (dynamicFunnels.remove(key) != null) {
            rebuildTriggerIndex();
        }
    }

    public boolean hasSession(UUID playerId) {
        return playerId != null && sessions.containsKey(playerId);
    }

    /**
     * Highest step reached in a funnel, or 0. Must be called on the player's owning thread.
     */
    public int currentStep(Player player, String funnelKey) {
        SessionState session = sessions.get(player.getUniqueId());
        FunnelDef def = findFunnel(funnelKey);
        if (session == null || def == null) {
            return 0;
        }
        FunnelProgress progress = (def.mode() == FunnelMode.SESSION
                ? session.sessionFunnels
                : session.onboardingFunnels).get(def.key());
        return progress == null ? 0 : progress.maxStep();
    }

    public void setStepListener(StepListener stepListener) {
        this.stepListener = stepListener;
    }

    public int triggerStepCount(TriggerType type) {
        List<IndexedStep> list = triggerIndex.get(type);
        return list == null ? 0 : list.size();
    }

    private synchronized void rebuildTriggerIndex() {
        EnumMap<TriggerType, List<IndexedStep>> next = new EnumMap<>(TriggerType.class);
        for (FunnelDef def : allKnownFunnels().values()) {
            for (StepDef step : def.steps()) {
                next.computeIfAbsent(step.trigger(), k -> new ArrayList<>())
                        .add(new IndexedStep(def.key(), step));
            }
        }
        next.replaceAll((k, v) -> List.copyOf(v));
        this.triggerIndex = next;
        this.hasBlockBreakTriggers = next.containsKey(TriggerType.BLOCK_BREAK);
        this.hasMobKillTriggers = next.containsKey(TriggerType.MOB_KILL);
    }

    public boolean isExempt(Player player) {
        if (player == null) {
            return true;
        }
        Predicate<UUID> fakeCheck = this.fakePlayerPredicate;
        if (fakeCheck != null && fakeCheck.test(player.getUniqueId())) {
            return true;
        }
        for (Predicate<Player> check : fakePlayerPredicates) {
            try {
                if (check.test(player)) {
                    return true;
                }
            } catch (Throwable ignored) {
            }
        }
        CompiledConfig cfg = config;
        if (player.hasPermission(cfg.excludePermission())) {
            return true;
        }
        return cfg.excludeNpcMetadata() && player.hasMetadata("NPC");
    }

    private void evictLateDetectedBot(Player player) {
        if (player == null) {
            return;
        }
        SessionState removed = sessions.remove(player.getUniqueId());
        if (removed != null && removed.playerNameLower != null) {
            nameToUuid.remove(removed.playerNameLower, player.getUniqueId());
        }
    }

    public void handleJoin(Player player, boolean adoptedOnReload) {
        if (isExempt(player)) {
            return;
        }
        CompiledConfig cfg = config;
        long now = Instant.now().getEpochSecond();
        int today = RetentionMath.day(now, cfg.timezone());

        byte[] raw = player.getPersistentDataContainer().get(pdcKey, PersistentDataType.BYTE_ARRAY);
        PlayerPdcCodec.DecodeResult decoded = PlayerPdcCodec.decode(raw);
        if (decoded.corrupted() && corruptionWarned.compareAndSet(false, true)) {
            plugin.getLogger().warning("Corrupted LeDatFunnel PDC state encountered for " + player.getName() + "; resetting safely.");
        }
        PdcState pdc = decoded.state();

        boolean isNewPlayer = false;
        boolean isLegacyVeteran = false;
        boolean dirty = raw == null || raw.length == 0
                || decoded.corrupted()
                || (decoded.sourceVersion() > 0 && decoded.sourceVersion() < PlayerPdcCodec.VERSION);
        int firstDay = pdc.firstDay();
        int retentionMask = pdc.retentionMask();

        int profileFlags = pdc.profileFlags();
        Predicate<Player> bedrockCheck = this.bedrockPredicate;
        if (bedrockCheck != null) {
            int nextPlatformFlags = bedrockCheck.test(player)
                    ? (profileFlags | PlayerPdcCodec.BIT_BEDROCK)
                    : (profileFlags & ~PlayerPdcCodec.BIT_BEDROCK);
            if (nextPlatformFlags != profileFlags) {
                profileFlags = nextPlatformFlags;
                dirty = true;
            }
        }

        if (raw == null || raw.length == 0 || (firstDay == 0 && !decoded.corrupted())) {
            if (!player.hasPlayedBefore() && !adoptedOnReload) {
                isNewPlayer = true;
                firstDay = today;
                retentionMask = 1;
                dirty = true;
                counters.recordCohort(cfg.serverId(), today, 1, 0, 0, 0, 0, 0, 0, 0);
            } else {
                isLegacyVeteran = true;
                firstDay = PlayerPdcCodec.LEGACY_VETERAN_DAY;
                retentionMask = 0;
                dirty = true;
            }
        } else if (firstDay == PlayerPdcCodec.LEGACY_VETERAN_DAY) {
            isLegacyVeteran = true;
        } else if (firstDay > 0) {
            int updatedMask = applyRetentionMarks(cfg, firstDay, retentionMask, today, profileFlags);
            if (updatedMask != retentionMask) {
                retentionMask = updatedMask;
                dirty = true;
            }
        }

        // Cross-session streak & 7-day resurrection detection
        int prevSeenDay = pdc.lastSeenDay();
        int totalSessions = Math.min(65535, pdc.totalSessions() + 1);
        int totalPlaytimeMins = Math.max(0, pdc.totalPlaytimeMins());
        int playStreak = Math.max(1, pdc.playStreak());
        boolean resurrected7d = false;
        boolean hitStreak3 = false;
        boolean hitStreak7 = false;
        if (prevSeenDay <= 0) {
            playStreak = 1;
        } else if (today > prevSeenDay) {
            int gap = today - prevSeenDay;
            if (gap == 1) {
                playStreak = Math.min(255, Math.max(1, pdc.playStreak()) + 1);
                hitStreak3 = playStreak == 3;
                hitStreak7 = playStreak == 7;
            } else {
                playStreak = 1;
                if (gap >= 7 && (profileFlags & PlayerPdcCodec.BIT_RESURRECTED) == 0) {
                    profileFlags |= PlayerPdcCodec.BIT_RESURRECTED;
                    resurrected7d = true;
                }
            }
        }
        if (totalSessions != pdc.totalSessions() || prevSeenDay != today) {
            dirty = true;
        }

        Location loc = player.getLocation();
        int fDay = today;
        boolean sameFeatureDay = pdc.featureDay() == today;
        long fMask = sameFeatureDay ? pdc.featureMask() : 0L;
        long eMask = sameFeatureDay ? pdc.econMask() : 0L;
        int segDayMask = sameFeatureDay ? pdc.segmentDayMask() : 0;
        if (pdc.featureDay() != 0 && !sameFeatureDay) {
            dirty = true;
        }
        long loadedCrc = decoded.sourceVersion() == PlayerPdcCodec.VERSION ? PlayerPdcCodec.crc32(raw) : 0L;
        String lowerName = player.getName().toLowerCase(Locale.ROOT);
        SessionState session = new SessionState(
                player.getUniqueId(),
                lowerName,
                now,
                loc.getWorld().getName(),
                loc.getX(),
                loc.getZ(),
                isNewPlayer,
                isLegacyVeteran,
                firstDay,
                retentionMask,
                today,
                fDay,
                fMask,
                eMask,
                segDayMask,
                profileFlags,
                totalSessions,
                totalPlaytimeMins,
                today,
                playStreak,
                decoded.sourceVersion(),
                loadedCrc
        );
        session.onboardingFunnels.putAll(pdc.funnels());
        int staggerMod = Math.max(1, cfg.heatmapSampleSeconds());
        session.lastSampledEpochSec = now - Math.floorMod(player.getUniqueId().hashCode(), staggerMod);
        session.tutorialCompletedEpochSec = pdc.tutorialDoneEpoch();
        session.currentWorldName = loc.getWorld() != null ? loc.getWorld().getName() : "";
        session.currentWorldEnterEpochSec = now;
        session.lastSampleBlockX = loc.getBlockX();
        session.lastSampleBlockZ = loc.getBlockZ();
        session.lastSampleYawBucket = BehaviorAnalyticsClassifier.yawBucket(loc.getYaw());
        session.lastBehaviorCheckEpochSec = now;
        session.pdcDirty = dirty;
        if (!isNewPlayer || (profileFlags & PlayerPdcCodec.BIT_M5_COMMITTED) != 0) {
            session.m5Committed = true;
        }
        refreshActiveUnfinishedFunnel(session, cfg);
        sessions.put(player.getUniqueId(), session);
        nameToUuid.put(lowerName, player.getUniqueId());
        recordSegmentPresence(cfg, session, today, true, isNewPlayer);
        tagWorldBehavior(player, session, loc.getWorld().getName());

        if (resurrected7d) {
            recordFeature(player, "retention:resurrected_7d", FeatureKind.ADOPTION, "Quay lại sau 7+ ngày nghỉ");
        }
        if (hitStreak3) {
            recordFeature(player, "retention:play_streak_3d", FeatureKind.ADOPTION, "Chuỗi online 3 ngày liên tiếp");
        }
        if (hitStreak7) {
            recordFeature(player, "retention:play_streak_7d", FeatureKind.ADOPTION, "Chuỗi online 7 ngày liên tiếp");
        }
        String hourSlot = BehaviorAnalyticsClassifier.peakHourSlotKey(now, cfg.timezone());
        session.lastRecordedHourSlot = hourSlot;
        recordFeature(player, hourSlot, FeatureKind.ADOPTION, FeatureRegistry.defaultDisplayName(hourSlot));
        if (session.playStreak >= 3) {
            recordFeature(player, "milestone:streak_3d", FeatureKind.ADOPTION,
                    FeatureRegistry.defaultDisplayName("milestone:streak_3d"));
        }
        if (session.playStreak >= 7) {
            recordFeature(player, "milestone:streak_7d", FeatureKind.ADOPTION,
                    FeatureRegistry.defaultDisplayName("milestone:streak_7d"));
        }

        if (session.pdcDirty) {
            flushPdc(player, session, true, now);
        }

        if (isNewPlayer) {
            triggerByType(player, TriggerType.FIRST_JOIN, null, null, 0);
        }
        triggerByType(player, TriggerType.JOIN, null, null, 0);
        triggerByType(player, TriggerType.WORLD_ENTER, loc.getWorld().getName(), null, 0);
        HookManager hm = this.hookManager;
        if (hm != null) {
            hm.pollPlayer(player);
        }
        emitJoinSnapshot(player, session, cfg, loc.getWorld() != null ? loc.getWorld().getName() : "");
        // Delay 40 ticks so Paper/Geyser receives the client brand channel packet cleanly.
        foliaBridge.runAtEntityLater(player, () -> {
            if (player.isOnline()) {
                recordClientBrandIfNeeded(player);
            }
        }, 40L);
    }

    public void handleQuit(Player player, PlayerQuitEvent.QuitReason quitReason) {
        if (isExempt(player)) {
            evictLateDetectedBot(player);
            return;
        }
        SessionState session = sessions.get(player.getUniqueId());
        if (session == null) {
            return;
        }
        HookManager hm = this.hookManager;
        if (hm != null) {
            // Poll final tutorial stage while session is still active before removing/classifying quit
            hm.handleQuit(player);
        }
        CompiledConfig cfg = config;
        long now = Instant.now().getEpochSecond();
        int today = RetentionMath.day(now, cfg.timezone());
        long sessionSecs = Math.max(0L, now - session.joinEpochSec);

        recordActiveMinutesIfDue(cfg, session, today, now, true);
        checkWorldBounce(player, session, cfg, now, true, sessionSecs);

        boolean kickedOrTimeout = quitReason == PlayerQuitEvent.QuitReason.KICKED
                || quitReason == PlayerQuitEvent.QuitReason.TIMED_OUT
                || quitReason == PlayerQuitEvent.QuitReason.ERRONEOUS_STATE;
        if (player.isDead()) {
            recordFeature(player, "friction:quit_on_death_screen", FeatureKind.FRICTION,
                    FeatureRegistry.defaultDisplayName("friction:quit_on_death_screen"));
        }
        int pingMs = player.getPing();
        if (pingMs >= cfg.highPingThresholdMs() && (sessionSecs <= 900L || kickedOrTimeout)) {
            recordFeature(player, "friction:high_ping_quit", FeatureKind.FRICTION,
                    FeatureRegistry.defaultDisplayName("friction:high_ping_quit"));
        }
        boolean diedRecently = session.lastDeathEpochSec > 0
                && (now - session.lastDeathEpochSec) <= cfg.deathQuitWindowSeconds();
        boolean diedPvp = diedRecently && session.lastDeathByPvp;
        boolean diedPve = diedRecently && !session.lastDeathByPvp;

        boolean cleanDisconnect = !kickedOrTimeout
                && !session.resourcePackFailed
                && !player.isDead()
                && quitReason == PlayerQuitEvent.QuitReason.DISCONNECTED;
        long nowMs = System.currentTimeMillis();
        long maxSwitchWindowMs = session.pendingSwitchExplicit ? 30_000L : 20_000L;
        boolean isLobbyTransfer = cleanDisconnect
                && session.pendingSwitchTarget != null
                && !session.pendingSwitchTarget.isBlank()
                && session.pendingSwitchMs > 0L
                && (nowMs - session.pendingSwitchMs) <= maxSwitchWindowMs;
        if (isLobbyTransfer) {
            String targetKey = FeatureRegistry.sanitizeKey(session.pendingSwitchTarget);
            String targetLabel = (session.pendingSwitchLabel != null && !session.pendingSwitchLabel.isBlank())
                    ? session.pendingSwitchLabel
                    : targetKey;
            if (!session.pendingSwitchExplicit) {
                recordFeature(player, "lobby_pick:" + targetKey, FeatureKind.ADOPTION,
                        "Click chọn cụm: " + targetLabel, true);
            }
            recordFeature(player, "lobby_transfer", FeatureKind.ADOPTION,
                    "Rời Lobby sang cụm chơi", true);
            recordFeature(player, "lobby_transfer:" + targetKey, FeatureKind.ADOPTION,
                    "Chuyển sang cụm: " + targetLabel, true);
            if (isTrackedFunnel(AuthMeLobbyHook.FUNNEL_KEY)) {
                recordStep(player, AuthMeLobbyHook.FUNNEL_KEY, 4, null, true);
            }
            session.lastContextTag = "switch:" + targetKey;
            session.lastContextEpochSec = now;
            session.engaged = true;
            session.usedMenuOrCmd = true;
        }

        boolean completedTutorialRecently = session.tutorialCompletedEpochSec > 0
                && (now - session.tutorialCompletedEpochSec) <= 600L;

        QuitReasonCode reasonCode = QuitClassifier.classify(new QuitClassifier.QuitSnapshot(
                sessionSecs,
                session.resourcePackFailed,
                kickedOrTimeout,
                diedPvp,
                diedPve,
                session.movedFromSpawn,
                session.engaged,
                session.usedMenuOrCmd,
                session.activeFunnelFullName != null,
                completedTutorialRecently
        ));
        if (reasonCode == QuitReasonCode.QUIT_AFTER_TUTORIAL_COMPLETE) {
            recordFeature(player, "friction:quit_after_tutorial", FeatureKind.FRICTION,
                    FeatureRegistry.defaultDisplayName("friction:quit_after_tutorial"));
        }
        if (!isLobbyTransfer
                && cfg.trackQuitContext()
                && session.lastContextTag != null
                && !session.lastContextTag.isBlank()
                && (now - session.lastContextEpochSec) <= 300L
                && (sessionSecs <= 900L || reasonCode != QuitReasonCode.NORMAL)) {
            String key = "friction:quit_after:" + session.lastContextTag;
            recordFeature(player, key, FeatureKind.FRICTION, FeatureRegistry.defaultDisplayName(key));
        }
        if (session.openedRankMenuThisSession && !session.boughtRankThisSession) {
            recordFeature(player, "friction:rank_browse_no_buy", FeatureKind.FRICTION,
                    "Mở xem Menu Rank nhưng không mua", true);
            if (session.clickedRankItemThisSession && !session.insufficientXuRankThisSession) {
                recordFeature(player, "friction:rank_click_no_buy", FeatureKind.FRICTION,
                        "Bấm chọn gói Rank nhưng bỏ không mua", true);
            }
        }

        session = sessions.remove(player.getUniqueId());
        if (session == null) {
            return;
        }
        nameToUuid.remove(session.playerNameLower, player.getUniqueId());

        if (session.newPlayer && !session.m5Committed) {
            updateMovedFromSpawn(player, session, cfg);
            commitFirstFiveMinutes(session, cfg);
        }
        DurationBucket bucket = QuitClassifier.bucketOf(sessionSecs);
        PlayerSegment segment = session.newPlayer ? PlayerSegment.NEW : PlayerSegment.RETURNING;

        counters.recordQuit(cfg.serverId(), today, segment.id(), bucket.id(), reasonCode.id(), 1);
        recordSegmentSessionEnd(cfg, session, today, sessionSecs, true);

        if (session.activeFunnelFullName != null && session.activeStep > 0) {
            counters.recordFunnelStep(
                    session.activeFunnelFullName,
                    session.activeCohortDay,
                    session.activeStep,
                    0, 0, 0, 1
            );
        }

        Location loc = player.getLocation();
        recordHeatPoint(loc, today, HeatLayer.QUIT_ALL, false);
        if (session.newPlayer) {
            recordHeatPoint(loc, today, HeatLayer.QUIT_NEWBIE, false);
        }

        String quitWorld = loc.getWorld() != null ? loc.getWorld().getName() : session.currentWorldName;
        String quitCtx = (session.lastContextTag != null && (now - session.lastContextEpochSec) <= 300L)
                ? session.lastContextTag : "";
        if (quitCtx.isEmpty() || reasonCode == QuitReasonCode.RESOURCE_PACK_FAIL || reasonCode == QuitReasonCode.QUIT_AFTER_TUTORIAL_COMPLETE) {
            if (reasonCode == QuitReasonCode.RESOURCE_PACK_FAIL) {
                quitCtx = "rp_fail";
            } else if (reasonCode == QuitReasonCode.QUIT_AFTER_TUTORIAL_COMPLETE) {
                quitCtx = "quit_after_tutorial";
            } else if (reasonCode == QuitReasonCode.KICKED_OR_TIMEOUT && quitCtx.isEmpty()) {
                quitCtx = "kicked_or_timeout";
            } else if (reasonCode == QuitReasonCode.QUIT_AFTER_PVP_DEATH && quitCtx.isEmpty()) {
                quitCtx = "pvp_death";
            } else if (reasonCode == QuitReasonCode.QUIT_AFTER_PVE_DEATH && quitCtx.isEmpty()) {
                quitCtx = "pve_death";
            }
        }
        int clampedSecs = (int) Math.min(Integer.MAX_VALUE, sessionSecs);
        int clampedPing = Math.max(0, Math.min(65535, pingMs));
        boolean throwawaySession = session.totalSessions <= 1
                && sessionSecs < cfg.snapshotMinSessionSecs()
                && !session.engaged
                && !session.movedFromSpawn
                && reasonCode == QuitReasonCode.NORMAL;
        if (!throwawaySession) {
            String quitToken = PlayerSnapshotCodec.formatEntry(
                    new RecentQuit(now, clampedSecs, reasonCode.id(), quitWorld, quitCtx)
            );
            counters.recordPlayerSnapshot(cfg.serverId(), player.getUniqueId().toString(),
                    new Counters.PlayerSnapData(
                            player.getName(),
                            session.firstDay,
                            session.joinEpochSec,
                            now,
                            clampedSecs,
                            session.totalSessions,
                            session.totalPlaytimeMins,
                            session.playStreak,
                            reasonCode.id(),
                            quitCtx,
                            quitWorld != null ? quitWorld : "",
                            clampedPing,
                            session.clientBrand != null ? session.clientBrand : "",
                            session.profileFlags,
                            session.activeFunnelFullName != null ? session.activeFunnelFullName : "",
                            session.activeStep,
                            quitToken,
                            session.gearScore,
                            session.gearHighCount,
                            session.gearSummaryJson != null ? session.gearSummaryJson : ""
                    ));
        }

        if (session.pdcDirty) {
            flushPdc(player, session, true, now);
        }
    }

    /**
     * Captures exact server kick category into both player quit context and friction counters.
     */
    public void handleKick(Player player, String plainReason) {
        if (player == null || isExempt(player)) {
            return;
        }
        String kickTag = QuitClassifier.classifyKickReason(plainReason);
        setPlayerContext(player, kickTag);
        String frictionKey = "friction:" + kickTag;
        recordFeature(player, frictionKey, FeatureKind.FRICTION, FeatureRegistry.defaultDisplayName(frictionKey));
    }

    public void handleResourcePackStatus(Player player, boolean failed, boolean loaded) {
        handleResourcePackStatus(player, failed, loaded, null);
    }

    public void handleResourcePackStatus(Player player, boolean failed, boolean loaded, String statusName) {
        SessionState session = sessions.get(player.getUniqueId());
        if (session == null) {
            return;
        }
        if (failed) {
            session.resourcePackFailed = true;
            String cleanStatus = statusName == null ? "" : FeatureRegistry.sanitizeKey(statusName);
            if (!cleanStatus.isEmpty()) {
                String detailedKey = "friction:rp_fail:" + cleanStatus;
                setPlayerContext(player, "rp_fail_" + cleanStatus);
                recordFeature(player, detailedKey, FeatureKind.FRICTION, FeatureRegistry.defaultDisplayName(detailedKey));
            } else {
                setPlayerContext(player, "rp_fail");
                recordFeature(player, "friction:rp_fail", FeatureKind.FRICTION, "Lỗi tải Resource Pack");
            }
        } else if (loaded) {
            session.resourcePackFailed = false;
        }
    }

    public void handleWorldChange(Player player, String newWorldName) {
        SessionState session = sessions.get(player.getUniqueId());
        if (session == null) {
            return;
        }
        long now = Instant.now().getEpochSecond();
        checkWorldBounce(player, session, config, now, false, Math.max(0L, now - session.joinEpochSec));
        session.currentWorldName = newWorldName != null ? newWorldName : "";
        session.currentWorldEnterEpochSec = now;
        session.actedInCurrentWorld = false;
        session.diedInCurrentWorld = false;
        session.movedFromSpawn = true;
        tagWorldBehavior(player, session, newWorldName);
        triggerByType(player, TriggerType.WORLD_ENTER, newWorldName, null, 0);
    }

    public void handleCraftItem(Player player) {
        if (player == null) {
            return;
        }
        SessionState session = sessions.get(player.getUniqueId());
        if (session == null) {
            return;
        }
        session.engaged = true;
        session.actedInCurrentWorld = true;
        recordFeature(player, "milestone:first_craft", FeatureKind.ADOPTION,
                FeatureRegistry.defaultDisplayName("milestone:first_craft"));
        triggerByType(player, TriggerType.CRAFT_ITEM, null, null, 0);
    }

    public void handleLevelUp(Player player, int newLevel) {
        if (player == null) {
            return;
        }
        SessionState session = sessions.get(player.getUniqueId());
        if (session == null) {
            return;
        }
        session.engaged = true;
        if (newLevel >= 10) {
            recordFeature(player, "milestone:xp_level_10", FeatureKind.ADOPTION,
                    FeatureRegistry.defaultDisplayName("milestone:xp_level_10"));
        }
        triggerByType(player, TriggerType.LEVEL_UP, null, null, 0);
    }

    public boolean shouldProcessChat(UUID uuid) {
        if (uuid == null) {
            return false;
        }
        SessionState session = sessions.get(uuid);
        return session != null && !session.chattedThisSession;
    }

    public void handleFirstChat(Player player) {
        if (player == null || isExempt(player)) {
            return;
        }
        SessionState session = sessions.get(player.getUniqueId());
        if (session == null || session.chattedThisSession) {
            return;
        }
        session.chattedThisSession = true;
        session.engaged = true;
        session.stationarySeconds = 0L;
        updatePlayerProfile(player, PlayerPdcCodec.BIT_SOCIAL_PLAYER, 0);
        recordFeature(player, "social:chat", FeatureKind.ADOPTION,
                FeatureRegistry.defaultDisplayName("social:chat"));
        triggerByType(player, TriggerType.CHAT, null, null, 0);
    }

    public void handleBlockBreak(Player player) {
        SessionState session = sessions.get(player.getUniqueId());
        if (session == null) {
            return;
        }
        session.stationarySeconds = 0L;
        session.actedInCurrentWorld = true;
        if (!session.engaged) {
            session.engaged = true;
        }
        if (hasBlockBreakTriggers) {
            triggerByType(player, TriggerType.BLOCK_BREAK, null, null, 0);
        }
    }

    public void handleCombatEngage(Player player) {
        handleCombatEngage(player, false);
    }

    public void handleCombatEngage(Player player, boolean pvpTarget) {
        if (player == null) {
            return;
        }
        SessionState session = sessions.get(player.getUniqueId());
        if (session == null) {
            return;
        }
        session.stationarySeconds = 0L;
        session.actedInCurrentWorld = true;
        if (!session.engaged) {
            session.engaged = true;
        }
        if (pvpTarget) {
            if (!session.pvpCombatRecorded) {
                session.pvpCombatRecorded = true;
                recordFeature(player, "activity:pvp_combat", FeatureKind.ADOPTION,
                        FeatureRegistry.defaultDisplayName("activity:pvp_combat"));
            }
        } else if (!session.pveCombatRecorded) {
            session.pveCombatRecorded = true;
            recordFeature(player, "activity:pve_combat", FeatureKind.ADOPTION,
                    FeatureRegistry.defaultDisplayName("activity:pve_combat"));
        }
    }

    public void handleMobKill(Player player) {
        SessionState session = sessions.get(player.getUniqueId());
        if (session == null) {
            return;
        }
        session.stationarySeconds = 0L;
        session.actedInCurrentWorld = true;
        if (!session.engaged) {
            session.engaged = true;
        }
        if (!session.pveCombatRecorded) {
            session.pveCombatRecorded = true;
            recordFeature(player, "activity:pve_combat", FeatureKind.ADOPTION,
                    FeatureRegistry.defaultDisplayName("activity:pve_combat"));
        }
        if (hasMobKillTriggers) {
            triggerByType(player, TriggerType.MOB_KILL, null, null, 0);
        }
    }

    public void handlePlayerKill(Player killer, Location victimLocation) {
        if (isExempt(killer)) {
            evictLateDetectedBot(killer);
            return;
        }
        SessionState session = sessions.get(killer.getUniqueId());
        if (session != null) {
            session.stationarySeconds = 0L;
            session.actedInCurrentWorld = true;
            session.engaged = true;
            if (!session.pvpCombatRecorded) {
                session.pvpCombatRecorded = true;
                recordFeature(killer, "activity:pvp_combat", FeatureKind.ADOPTION,
                        FeatureRegistry.defaultDisplayName("activity:pvp_combat"));
            }
            updatePlayerProfile(killer, PlayerPdcCodec.BIT_PVP_PLAYER, 0);
            triggerByType(killer, TriggerType.PLAYER_KILL, null, null, 0);
        }
        if (config.trackKillHeatmap() && victimLocation != null) {
            int today = RetentionMath.day(Instant.now().getEpochSecond(), config.timezone());
            recordHeatPoint(victimLocation, today, HeatLayer.KILL, false);
        }
    }

    public void handlePlayerDeath(Player victim, boolean byPvp) {
        if (isExempt(victim)) {
            evictLateDetectedBot(victim);
            return;
        }
        long now = Instant.now().getEpochSecond();
        CompiledConfig cfg = config;
        SessionState session = sessions.get(victim.getUniqueId());
        if (session != null) {
            session.diedInCurrentWorld = true;
            session.lastDeathEpochSec = now;
            session.lastDeathByPvp = byPvp;
            recordActiveTutorialStepBlock(victim, session, "death");
            if (session.deathWindowStartEpochSec == 0L || (now - session.deathWindowStartEpochSec) > 300L) {
                session.deathWindowStartEpochSec = now;
                session.recentDeathCount = 1;
            } else {
                session.recentDeathCount++;
                if (session.recentDeathCount >= cfg.deathLoopCount()) {
                    String worldTag = victim.getWorld() != null ? FeatureRegistry.sanitizeKey(victim.getWorld().getName()) : "";
                    String modeTag = byPvp ? "pvp" : "pve";
                    String detailedKey = worldTag.isEmpty()
                            ? "friction:death_loop"
                            : "friction:death_loop:" + modeTag + ":" + worldTag;
                    recordFeature(victim, detailedKey, FeatureKind.FRICTION,
                            FeatureRegistry.defaultDisplayName(detailedKey));
                    setPlayerContext(victim, byPvp ? "death_loop_pvp" : "death_loop_pve");
                }
            }
            if (byPvp) {
                updatePlayerProfile(victim, PlayerPdcCodec.BIT_PVP_PLAYER, 0);
            }
            if (session.newPlayer && (now - session.joinEpochSec) <= FIVE_MINUTES_SECONDS) {
                session.earlyDeath = true;
            }
            triggerByType(victim, TriggerType.DEATH, null, null, 0);
        }
        int today = RetentionMath.day(now, cfg.timezone());
        recordHeatPoint(victim.getLocation(), today, HeatLayer.DEATH, false);
    }

    public void handleInventoryOpen(Player player) {
        SessionState session = sessions.get(player.getUniqueId());
        if (session != null) {
            session.stationarySeconds = 0L;
            if (!session.usedMenuOrCmd) {
                session.usedMenuOrCmd = true;
            }
        }
    }

    public void handleCommand(Player player, String commandLabel) {
        handleCommand(player, commandLabel, false, null);
    }

    public void handleCommand(Player player, String commandLabel, boolean unknownCommand) {
        handleCommand(player, commandLabel, unknownCommand, null);
    }

    public void handleCommand(Player player, String commandLabel, boolean unknownCommand, String rawCommandLine) {
        SessionState session = sessions.get(player.getUniqueId());
        if (session == null) {
            return;
        }
        session.stationarySeconds = 0L;
        String normalized = commandLabel == null ? "" : commandLabel.toLowerCase();
        if (rawCommandLine != null && !rawCommandLine.isBlank()) {
            String switchTarget = MenuEconCatalog.extractServerTargetFromLine(rawCommandLine);
            if (switchTarget != null) {
                session.usedMenuOrCmd = true;
                session.engaged = true;
                recordClusterSelection(player, session, "cmd", normalized, switchTarget, switchTarget, true, true);
            }
        }
        CompiledConfig cfg = config;
        if (unknownCommand) {
            recordActiveTutorialStepBlock(player, session, "cmd");
            if (cfg.trackUnknownCommands() && !normalized.isBlank() && !cfg.ignoredCommands().contains(normalized)) {
                String cleanCmd = FeatureRegistry.sanitizeKey(normalized);
                if (cleanCmd.length() > 20) {
                    cleanCmd = cleanCmd.substring(0, 20);
                }
                recordFeature(
                        player,
                        FeatureRegistry.UNKNOWN_CMD_PREFIX + cleanCmd,
                        FeatureKind.FRICTION,
                        "Lệnh lỗi: /" + cleanCmd
                );
            }
            return;
        }
        if (!cfg.ignoredCommands().contains(normalized)) {
            session.usedMenuOrCmd = true;
            if (!NON_ACTION_WORLD_CMDS.contains(normalized)) {
                session.actedInCurrentWorld = true;
            }
        }
        for (BiConsumer<Player, String> observer : commandObservers) {
            observer.accept(player, normalized);
        }
        triggerByType(player, TriggerType.COMMAND, null, normalized, 0);
    }

    public void markEngaged(Player player) {
        if (player == null) {
            return;
        }
        SessionState session = sessions.get(player.getUniqueId());
        if (session != null) {
            session.engaged = true;
        }
    }

    public void markUsedMenuOrCmd(Player player) {
        if (player == null) {
            return;
        }
        SessionState session = sessions.get(player.getUniqueId());
        if (session != null) {
            session.usedMenuOrCmd = true;
        }
    }

    public void handleNpcInteract(Player player, String npcName) {
        handleNpcInteract(player, npcName, "", null, false);
    }

    public void handleNpcInteract(
            Player player,
            String npcName,
            String npcDisplayName,
            String actionTargetServer,
            boolean opensMenu
    ) {
        if (player == null || isExempt(player)) {
            return;
        }
        SessionState session = sessions.get(player.getUniqueId());
        if (session == null) {
            return;
        }
        session.usedMenuOrCmd = true;
        session.engaged = true;
        session.actedInCurrentWorld = true;
        triggerByType(player, TriggerType.NPC_INTERACT, null, npcName == null ? "" : npcName, 0);
        recordFeature(player, "fancynpcs", FeatureKind.ADOPTION, "Tương tác NPC");
        String cleanNpc = (npcName != null && !npcName.isBlank()) ? FeatureRegistry.sanitizeKey(npcName) : "";
        if (config.trackPerNpcFeature() && !cleanNpc.isBlank()) {
            recordFeature(player, "npc:" + cleanNpc, FeatureKind.ADOPTION, "NPC: " + cleanNpc);
        }
        if (isTrackedFunnel(AuthMeLobbyHook.FUNNEL_KEY)) {
            recordStep(player, AuthMeLobbyHook.FUNNEL_KEY, 3, null);
        }
        if (!opensMenu) {
            ClusterSwitchEntry yamlSwitch = actionTargetServer != null
                    ? null
                    : menuCatalog.lookupNpcSwitch(!npcName.isBlank() ? npcName : npcDisplayName);
            String target = actionTargetServer != null && !actionTargetServer.isBlank()
                    ? FeatureRegistry.sanitizeKey(actionTargetServer)
                    : (yamlSwitch != null ? yamlSwitch.resolvedTargetKey() : null);
            boolean explicit = target != null && !target.isBlank();
            if (!explicit && isLobbyEnvironment(config) && (!npcName.isBlank() || !npcDisplayName.isBlank())) {
                target = MenuEconCatalog.inferClusterSlug(npcDisplayName, npcName);
            }
            if (target != null && !target.isBlank() && !"cluster".equals(target) && !"unknown".equals(target)) {
                String friendly = !npcDisplayName.isBlank()
                        ? MenuEconCatalog.cleanClusterLabel(npcDisplayName, target)
                        : (yamlSwitch != null ? yamlSwitch.resolvedLabel() : MenuEconCatalog.cleanClusterLabel(npcName, target));
                recordClusterSelection(player, session, "npc", cleanNpc.isBlank() ? "fancynpcs" : cleanNpc, target, friendly, explicit, explicit);
            }
        }
    }

    public boolean recordFeature(Player player, String featureKey, FeatureKind kind, String displayName) {
        return recordFeature(player, featureKey, kind, displayName, false);
    }

    public boolean recordFeature(
            Player player,
            String featureKey,
            FeatureKind kind,
            String displayName,
            boolean allowOfflineOnQuit
    ) {
        CompiledConfig cfg = config;
        if (!cfg.featuresEnabled() || player == null || (!allowOfflineOnQuit && !player.isOnline()) || isExempt(player)) {
            return false;
        }
        SessionState session = sessions.get(player.getUniqueId());
        if (session == null) {
            return false;
        }
        String cleanKey = FeatureRegistry.sanitizeKey(featureKey);
        String fullFeatureName = cfg.fullFeatureName(cleanKey);
        String label = (displayName != null && !displayName.isBlank())
                ? displayName.trim()
                : FeatureRegistry.defaultDisplayName(cleanKey);
        featureDisplayNames.compute(fullFeatureName, (k, existing) -> {
            if (existing == null || existing.isBlank()) {
                return featureDisplayNames.size() < 1024 ? label : existing;
            }
            if (!existing.startsWith("{") && label.startsWith("{")) {
                return label;
            }
            return existing;
        });

        long now = Instant.now().getEpochSecond();
        int today = RetentionMath.day(now, cfg.timezone());
        if (session.featureDay != today) {
            session.featureDay = today;
            session.featureMask = 0L;
            session.pdcDirty = true;
        }
        long bit = 1L << FeatureRegistry.bitSlot(cleanKey);
        long uniqueDelta = 0L;
        if ((session.featureMask & bit) == 0L) {
            session.featureMask |= bit;
            session.pdcDirty = true;
            uniqueDelta = 1L;
        }

        PlayerSegment segment = session.newPlayer ? PlayerSegment.NEW : PlayerSegment.RETURNING;
        FeatureKind resolvedKind = kind != null ? kind : FeatureKind.ADOPTION;
        counters.recordFeature(cfg.serverId(), today, fullFeatureName, resolvedKind.id(), segment.id(), 1L, uniqueDelta);
        return true;
    }

    public String featureDisplayName(String fullFeatureName) {
        String stored = featureDisplayNames.get(fullFeatureName);
        if (stored != null && !stored.isBlank()) {
            return stored;
        }
        int colon = fullFeatureName == null ? -1 : fullFeatureName.indexOf(':');
        String shortKey = colon >= 0 && colon + 1 < fullFeatureName.length()
                ? fullFeatureName.substring(colon + 1)
                : (fullFeatureName == null ? "" : fullFeatureName);
        return FeatureRegistry.defaultDisplayName(shortKey);
    }

    /**
     * Records a step for a configured or dynamically registered (e.g. TurtleTutorial) funnel.
     */
    public boolean recordStep(Player player, String funnelKey, int step, FunnelDef dynamicDefIfMissing) {
        return recordStep(player, funnelKey, step, dynamicDefIfMissing, false);
    }

    public boolean recordStep(
            Player player,
            String funnelKey,
            int step,
            FunnelDef dynamicDefIfMissing,
            boolean allowOfflineOnQuit
    ) {
        if (player == null || (!allowOfflineOnQuit && !player.isOnline()) || isExempt(player)) {
            return false;
        }
        SessionState session = sessions.get(player.getUniqueId());
        if (session == null) {
            return false;
        }
        FunnelDef def = findFunnel(funnelKey);
        if (def == null && dynamicDefIfMissing != null) {
            registerDynamicFunnel(dynamicDefIfMissing);
            def = dynamicDefIfMissing;
        }
        if (def == null) {
            return false;
        }
        CompiledConfig cfg = config;
        long now = Instant.now().getEpochSecond();
        int today = RetentionMath.day(now, cfg.timezone());

        Map<String, FunnelProgress> store = def.mode() == FunnelMode.SESSION
                ? session.sessionFunnels
                : session.onboardingFunnels;
        FunnelProgress current = store.get(def.key());

        FunnelRules.StepTransition tr = FunnelRules.evaluateStep(
                current,
                step,
                def.stepCount(),
                today,
                now,
                cfg.startStepRequired(),
                cfg.timeCapSeconds(),
                def.mode(),
                cfg.sessionAttemptTimeoutSeconds()
        );
        if (!tr.accepted()) {
            return false;
        }

        store.put(def.key(), tr.updated());
        if (def.mode() == FunnelMode.SESSION) {
            if (tr.fromStep() == 1 || !session.sessionAttemptIds.containsKey(def.key())) {
                session.sessionAttemptIds.put(def.key(), UUID.randomUUID().toString());
            }
            if (tr.updated().completed()) {
                session.sessionAttemptIds.remove(def.key());
            }
        }
        String fullFunnelName = cfg.fullFunnelName(def.key());
        boolean isTutFunnel = isTutorialFunnelKey(def.key());
        long fastCap = isTutFunnel ? TUTORIAL_FAST_STEP_SECONDS : 60L;
        long medCap = isTutFunnel ? TUTORIAL_MED_STEP_SECONDS : 300L;
        for (int k = tr.fromStep(); k <= tr.toStep(); k++) {
            boolean isTargetStep = (k == tr.toStep());
            boolean recordTimed = isTargetStep && tr.timed();
            int deltaSec = recordTimed ? tr.deltaSeconds() : 0;
            long fast = (recordTimed && deltaSec <= fastCap) ? 1L : 0L;
            long med = (recordTimed && deltaSec > fastCap && deltaSec <= medCap) ? 1L : 0L;
            long slow = (recordTimed && deltaSec > medCap) ? 1L : 0L;
            counters.recordFunnelStep(
                    fullFunnelName,
                    tr.cohortDay(),
                    k,
                    1,
                    recordTimed ? 1 : 0,
                    deltaSec,
                    0,
                    fast,
                    med,
                    slow
            );
        }

        if (def.mode() == FunnelMode.ONBOARDING) {
            if (tr.updated().completed()) {
                session.lastStepProgressEpochSec = 0L;
                session.currentStepStallRecorded = false;
                session.funnelStepEnteredEpoch.remove(def.key());
                if (isTutFunnel) {
                    session.tutorialCompletedEpochSec = now;
                    session.profileFlags |= PlayerPdcCodec.BIT_TUTORIAL_DONE;
                    recordFeature(player, "tutorial:complete_real", FeatureKind.ADOPTION,
                            FeatureRegistry.defaultDisplayName("tutorial:complete_real"));
                    String tutShort = FeatureRegistry.sanitizeKey("tut_real:" + def.key());
                    recordFeature(player, tutShort, FeatureKind.ADOPTION, "Hoàn thành thật: " + def.name());
                }
            } else {
                session.lastStepProgressEpochSec = now;
                session.currentStepStallRecorded = false;
                session.funnelStepEnteredEpoch.put(def.key(), now);
            }
            session.pdcDirty = true;
            flushPdc(player, session, true, now);
            refreshActiveUnfinishedFunnel(session, cfg);
        }
        StepListener listener = this.stepListener;
        if (listener != null) {
            listener.onStep(player, def, tr.fromStep(), tr.toStep());
        }
        return true;
    }

    /**
     * Records a tutorial/funnel skip ({@code /tutorial skip} or {@code /tutorial skipall})
     * without inflating intermediate step counts or marking true 100% completion.
     */
    public boolean recordFunnelSkip(
            Player player,
            String funnelKey,
            int skipStepHint,
            FunnelDef dynamicDefIfMissing,
            String skipMode,
            String tutorialLabel
    ) {
        if (player == null || !player.isOnline() || isExempt(player)) {
            return false;
        }
        SessionState session = sessions.get(player.getUniqueId());
        if (session == null) {
            return false;
        }
        FunnelDef def = findFunnel(funnelKey);
        if (def == null && dynamicDefIfMissing != null) {
            registerDynamicFunnel(dynamicDefIfMissing);
            def = dynamicDefIfMissing;
        }
        if (def == null) {
            return false;
        }
        CompiledConfig cfg = config;
        long now = Instant.now().getEpochSecond();
        int today = RetentionMath.day(now, cfg.timezone());

        Map<String, FunnelProgress> store = def.mode() == FunnelMode.SESSION
                ? session.sessionFunnels
                : session.onboardingFunnels;
        FunnelProgress current = store.get(def.key());

        FunnelRules.SkipTransition tr = FunnelRules.evaluateSkip(
                current, skipStepHint, def.stepCount(), today, now);
        if (!tr.accepted()) {
            return false;
        }

        store.put(def.key(), tr.updated());
        String fullFunnelName = cfg.fullFunnelName(def.key());
        if (tr.needStartReached()) {
            counters.recordFunnelStep(fullFunnelName, tr.updated().startDay(), 1, 1L, 0L, 0L, 0L, 0L, 0L, 0L, 0L);
        }
        counters.recordFunnelStep(
                fullFunnelName, tr.updated().startDay(), tr.targetSkipStep(),
                0L, 0L, 0L, 0L, 0L, 0L, 0L, 1L
        );

        boolean isSkipAll = "skipall".equalsIgnoreCase(skipMode);
        String globalKey = isSkipAll ? "tutorial:skipall" : "tutorial:skip";
        recordFeature(player, globalKey, FeatureKind.FRICTION, FeatureRegistry.defaultDisplayName(globalKey));
        String perTutKey = FeatureRegistry.sanitizeKey((isSkipAll ? "tut_skipall:" : "tut_skip:") + def.key());
        String cleanLabel = (tutorialLabel == null || tutorialLabel.isBlank()) ? def.name() : tutorialLabel;
        recordFeature(
                player,
                perTutKey,
                FeatureKind.FRICTION,
                (isSkipAll ? "SkipAll " : "Skip ") + cleanLabel + " (Bước " + tr.targetSkipStep() + ")"
        );
        setPlayerContext(player, perTutKey);

        if (def.mode() == FunnelMode.ONBOARDING) {
            if (isTutorialFunnelKey(def.key())) {
                session.tutorialCompletedEpochSec = now;
                session.profileFlags |= PlayerPdcCodec.BIT_TUTORIAL_DONE;
            }
            session.pdcDirty = true;
            flushPdc(player, session, true, now);
            refreshActiveUnfinishedFunnel(session, cfg);
        }
        return true;
    }

    /**
     * Staggered sampler tick running every 2 seconds (40 ticks) so 50-100+ player servers
     * never spike a single server tick when polling hooks or sampling heatmap cells.
     *
     * <p>On Folia, per-player Bukkit/PDC/Location access is always dispatched to the player's owning entity thread.</p>
     */
    public void tickSamplerSlice() {
        CompiledConfig cfg = config;
        long now = Instant.now().getEpochSecond();
        int today = RetentionMath.day(now, cfg.timezone());
        int sampleIntervalSec = Math.max(5, cfg.heatmapSampleSeconds());

        var online = Bukkit.getOnlinePlayers();
        int totalOnline = online.size();
        if (totalOnline == 0) {
            return;
        }
        int sliceBudget = Math.max(8, (totalOnline + 11) / 12);
        int processedSamples = 0;
        FoliaBridge bridge = this.foliaBridge;
        boolean folia = bridge.isFolia();
        Map<World, Location> spawnCache = (!folia && cfg.heatmapEnabled()) ? new HashMap<>(8) : Map.of();
        double currentTps = BehaviorAnalyticsClassifier.readCurrentTpsSafely();

        for (Player player : online) {
            SessionState session = sessions.get(player.getUniqueId());
            if (session == null) {
                continue;
            }
            boolean needsFullSample = (now - session.lastSampledEpochSec) >= sampleIntervalSec && processedSamples < sliceBudget;
            boolean needsQuickCheck = (session.newPlayer && !session.m5Committed) || session.lastCheckedDay != today;
            if (!needsFullSample && !needsQuickCheck) {
                continue;
            }
            if (needsFullSample) {
                session.lastSampledEpochSec = now;
                processedSamples++;
            }
            if (folia) {
                bridge.runAtEntity(player, () -> {
                    if (player.isOnline()) {
                        samplePlayerOnEntityThread(player, now, today, needsFullSample, null, currentTps);
                    }
                });
            } else {
                samplePlayerOnEntityThread(player, now, today, needsFullSample, spawnCache, currentTps);
            }
        }
    }

    /**
     * Full sampler pass across all online players (retained for explicit test/command calls).
     */
    public void tickSampler() {
        CompiledConfig cfg = config;
        long now = Instant.now().getEpochSecond();
        int today = RetentionMath.day(now, cfg.timezone());
        FoliaBridge bridge = this.foliaBridge;
        boolean folia = bridge.isFolia();
        Map<World, Location> spawnCache = (!folia && cfg.heatmapEnabled()) ? new HashMap<>(8) : Map.of();
        double currentTps = BehaviorAnalyticsClassifier.readCurrentTpsSafely();

        for (Player player : Bukkit.getOnlinePlayers()) {
            SessionState session = sessions.get(player.getUniqueId());
            if (session == null) {
                continue;
            }
            session.lastSampledEpochSec = now;
            if (folia) {
                bridge.runAtEntity(player, () -> {
                    if (player.isOnline()) {
                        samplePlayerOnEntityThread(player, now, today, true, null, currentTps);
                    }
                });
            } else {
                samplePlayerOnEntityThread(player, now, today, true, spawnCache, currentTps);
            }
        }
    }

    private void samplePlayerOnEntityThread(
            Player player,
            long now,
            int today,
            boolean fullSample,
            Map<World, Location> spawnCache,
            double currentTps
    ) {
        SessionState session = sessions.get(player.getUniqueId());
        if (session == null) {
            return;
        }
        if (isExempt(player)) {
            evictLateDetectedBot(player);
            return;
        }
        CompiledConfig cfg = config;
        if (session.newPlayer && !session.m5Committed) {
            updateMovedFromSpawn(player, session, cfg);
            if (now - session.joinEpochSec >= FIVE_MINUTES_SECONDS) {
                commitFirstFiveMinutes(session, cfg);
            }
        }
        if (session.lastCheckedDay != today) {
            rolloverSessionDay(cfg, session, today);
        }
        if (!fullSample) {
            return;
        }
        evaluateRobloxOnboardingSignals(player, session, now);
        HookManager hm = this.hookManager;
        if (hm != null) {
            hm.pollPlayer(player);
        }
        if (!session.clientBrandRecorded) {
            recordClientBrandIfNeeded(player);
        }
        evaluateBehaviorSignals(player, session, cfg, now, currentTps);
        if ((now - session.joinEpochSec) >= 45L
                && (session.lastEquipmentScanEpochSec == 0L || (now - session.lastEquipmentScanEpochSec) >= 600L)) {
            session.lastEquipmentScanEpochSec = now;
            inspectAndRecordEquipment(player, session);
        }
        recordActiveMinutesIfDue(cfg, session, today, now, false);
        if (session.pdcDirty) {
            flushPdc(player, session, false, now);
        }
        int elapsedMinutes = (int) ((now - session.joinEpochSec) / 60L);
        if (elapsedMinutes > 0) {
            triggerPlaytime(player, session, elapsedMinutes);
        }
        if (cfg.heatmapEnabled()) {
            recordHeatPoint(player.getLocation(), today, HeatLayer.PRESENCE, true, spawnCache);
        }
    }

    private void evaluateBehaviorSignals(
            Player player,
            SessionState session,
            CompiledConfig cfg,
            long now,
            double currentTps
    ) {
        if (!session.mcVersionRecorded) {
            session.mcVersionRecorded = true;
            boolean isBedrock = (session.profileFlags & PlayerPdcCodec.BIT_BEDROCK) != 0
                    || (bedrockPredicate != null && bedrockPredicate.test(player));
            int proto = BehaviorAnalyticsClassifier.readProtocolVersionSafely(player);
            String mcVerKey = BehaviorAnalyticsClassifier.mcVersionKey(proto, isBedrock);
            if (mcVerKey != null) {
                recordFeature(player, mcVerKey, FeatureKind.ADOPTION,
                        FeatureRegistry.defaultDisplayName(mcVerKey));
            }
        }

        String slotKey = BehaviorAnalyticsClassifier.peakHourSlotKey(now, cfg.timezone());
        if (!slotKey.equals(session.lastRecordedHourSlot)) {
            session.lastRecordedHourSlot = slotKey;
            recordFeature(player, slotKey, FeatureKind.ADOPTION,
                    FeatureRegistry.defaultDisplayName(slotKey));
        }

        Location loc = player.getLocation();
        int bx = loc.getBlockX();
        int bz = loc.getBlockZ();
        int yawB = BehaviorAnalyticsClassifier.yawBucket(loc.getYaw());
        long dt = session.lastBehaviorCheckEpochSec > 0L
                ? Math.max(0L, Math.min(180L, now - session.lastBehaviorCheckEpochSec))
                : 0L;
        session.lastBehaviorCheckEpochSec = now;
        if (bx == session.lastSampleBlockX && bz == session.lastSampleBlockZ && yawB == session.lastSampleYawBucket) {
            session.stationarySeconds += dt;
            if (!session.afk5Recorded && session.stationarySeconds >= 300L) {
                session.afk5Recorded = true;
                recordFeature(player, "activity:afk_5m", FeatureKind.ADOPTION,
                        FeatureRegistry.defaultDisplayName("activity:afk_5m"));
            }
            if (!session.afk20Recorded && session.stationarySeconds >= 1200L) {
                session.afk20Recorded = true;
                recordFeature(player, "activity:afk_20m", FeatureKind.ADOPTION,
                        FeatureRegistry.defaultDisplayName("activity:afk_20m"));
            }
        } else {
            session.lastSampleBlockX = bx;
            session.lastSampleBlockZ = bz;
            session.lastSampleYawBucket = yawB;
            session.stationarySeconds = 0L;
        }

        long sessionSecs = Math.max(0L, now - session.joinEpochSec);
        if (!session.session30mRecorded && sessionSecs >= 1800L) {
            session.session30mRecorded = true;
            recordFeature(player, "milestone:session_30m", FeatureKind.ADOPTION,
                    FeatureRegistry.defaultDisplayName("milestone:session_30m"));
        }
        if (!session.session60mRecorded && sessionSecs >= 3600L) {
            session.session60mRecorded = true;
            recordFeature(player, "milestone:session_60m", FeatureKind.ADOPTION,
                    FeatureRegistry.defaultDisplayName("milestone:session_60m"));
        }

        if (!session.lowTpsRecorded && currentTps > 0.0 && currentTps < BehaviorAnalyticsClassifier.LOW_TPS_THRESHOLD) {
            session.lowTpsRecorded = true;
            recordFeature(player, "friction:server_low_tps", FeatureKind.FRICTION,
                    FeatureRegistry.defaultDisplayName("friction:server_low_tps"));
        }

        if (!session.highPingSessionRecorded) {
            if (player.getPing() >= cfg.highPingThresholdMs()) {
                session.consecutiveHighPingSamples++;
                if (session.consecutiveHighPingSamples >= 2) {
                    session.highPingSessionRecorded = true;
                    recordFeature(player, "friction:high_ping_session", FeatureKind.FRICTION,
                            FeatureRegistry.defaultDisplayName("friction:high_ping_session"));
                }
            } else {
                session.consecutiveHighPingSamples = 0;
            }
        }

        if (session.engaged && !session.invFullRecorded
                && BehaviorAnalyticsClassifier.isInventoryFull(player.getInventory())) {
            session.invFullRecorded = true;
            recordFeature(player, "friction:inventory_full", FeatureKind.FRICTION,
                    FeatureRegistry.defaultDisplayName("friction:inventory_full"));
        }
    }

    private void inspectAndRecordEquipment(Player player, SessionState session) {
        EquipmentPdcInspector.PlayerGearProfile profile = EquipmentPdcInspector.inspectPlayerGearProfile(player);
        EquipmentPdcInspector.EquipmentSnapshot snap = profile.aggregateSnapshot();
        for (EquipmentPdcInspector.InspectedGear gear : snap.gears()) {
            if (session.recordedEquipmentThisSession.add(gear.key())) {
                recordFeature(player, gear.key(), FeatureKind.ADOPTION, gear.dictMeta());
            }
        }
        for (EquipmentPdcInspector.ScoredGearItem topItem : profile.topItems()) {
            EquipmentPdcInspector.InspectedGear g = topItem.gear();
            if (session.recordedEquipmentThisSession.add(g.key())) {
                recordFeature(player, g.key(), FeatureKind.ADOPTION, g.dictMeta());
            }
        }
        for (EquipmentPdcInspector.InspectedGear mod : snap.modifiers()) {
            if (session.recordedEquipmentThisSession.add(mod.key())) {
                recordFeature(player, mod.key(), FeatureKind.ADOPTION, mod.dictMeta());
            }
        }
        if (!session.playerPdcScanned) {
            session.playerPdcScanned = true;
            for (EquipmentPdcInspector.InspectedGear pdcSig : EquipmentPdcInspector.inspectPlayerPdcSignals(player)) {
                recordFeature(player, pdcSig.key(), FeatureKind.ADOPTION, pdcSig.dictMeta());
            }
        }

        long pointsBalance = readPointsBalanceSafely(player.getUniqueId());
        String summary = EquipmentPdcInspector.encodePlayerGearSummary(
                profile,
                session.primaryRankGroup,
                pointsBalance,
                session.chuyenXuApplied
        );
        int nextScore = profile.totalScore();
        int nextHigh = profile.highTierCount();
        boolean changed = nextScore != session.gearScore
                || nextHigh != session.gearHighCount
                || !summary.equals(session.gearSummaryJson);
        session.gearScore = nextScore;
        session.gearHighCount = nextHigh;
        session.gearSummaryJson = summary;

        if (changed && (nextScore > 0 || !summary.isEmpty())) {
            emitJoinSnapshot(player, session, config, session.currentWorldName);
        }
    }

    private long readPointsBalanceSafely(UUID playerId) {
        if (playerId == null) {
            return -1L;
        }
        java.util.function.Function<UUID, Long> supplier = this.pointsBalanceSupplier;
        if (supplier == null) {
            return -1L;
        }
        try {
            Long bal = supplier.apply(playerId);
            return (bal != null && bal >= 0L) ? bal : -1L;
        } catch (Throwable ignored) {
            return -1L;
        }
    }

    public void updatePlayerRankGroup(Player player, String groupName) {
        if (player == null || groupName == null || groupName.isBlank()) {
            return;
        }
        SessionState session = sessions.get(player.getUniqueId());
        if (session != null) {
            session.primaryRankGroup = groupName.trim().toLowerCase(Locale.ROOT);
        }
    }

    public void updatePlayerChuyenXuApplied(Player player, long appliedAmount) {
        if (player == null) {
            return;
        }
        SessionState session = sessions.get(player.getUniqueId());
        if (session != null) {
            session.chuyenXuApplied = Math.max(0L, appliedAmount);
        }
    }

    private void rolloverSessionDay(CompiledConfig cfg, SessionState session, int today) {
        session.lastCheckedDay = today;
        session.lastSeenDay = today;
        session.featureDay = today;
        session.featureMask = 0L;
        session.econMask = 0L;
        session.segmentDayMask = 0;
        session.activeMinuteCountedToday = false;
        session.pdcDirty = true;
        if (session.firstDay > 0) {
            int updatedMask = applyRetentionMarks(cfg, session.firstDay, session.retentionMask, today, session.profileFlags);
            if (updatedMask != session.retentionMask) {
                session.retentionMask = updatedMask;
                session.pdcDirty = true;
            }
        }
        recordSegmentPresence(cfg, session, today, false, false);
    }

    /**
     * Commits pending PDC/checklist state during plugin shutdown without generating fake churn quits.
     */
    public void shutdownOnlineSessions() {
        CompiledConfig cfg = config;
        long now = Instant.now().getEpochSecond();
        int today = RetentionMath.day(now, cfg.timezone());
        FoliaBridge bridge = this.foliaBridge;
        boolean folia = bridge.isFolia();
        for (Player player : Bukkit.getOnlinePlayers()) {
            SessionState session = sessions.remove(player.getUniqueId());
            if (session == null) {
                continue;
            }
            nameToUuid.remove(session.playerNameLower, player.getUniqueId());
            recordActiveMinutesIfDue(cfg, session, today, now, true);
            long sessionSecs = Math.max(0L, now - session.joinEpochSec);
            recordSegmentSessionEnd(cfg, session, today, sessionSecs, false);
            boolean canTouchEntity = !folia || bridge.isOwnedByCurrentRegion(player);
            if (session.newPlayer && !session.m5Committed) {
                if (canTouchEntity) {
                    updateMovedFromSpawn(player, session, cfg);
                }
                commitFirstFiveMinutes(session, cfg);
            }
            if (session.pdcDirty && canTouchEntity) {
                flushPdc(player, session, true, now);
            }
        }
        sessions.clear();
        nameToUuid.clear();
    }

    public void setPlayerContext(Player player, String contextTag) {
        if (player == null || contextTag == null || contextTag.isBlank()) {
            return;
        }
        SessionState session = sessions.get(player.getUniqueId());
        if (session == null) {
            return;
        }
        String clean = FeatureRegistry.sanitizeKey(contextTag);
        if (clean.length() > 48) {
            clean = clean.substring(0, 48);
        }
        if (!clean.isEmpty()) {
            session.lastContextTag = clean;
            session.lastContextEpochSec = Instant.now().getEpochSecond();
        }
    }

    public String recentContext(UUID uuid, int maxAgeSeconds) {
        if (uuid == null) {
            return null;
        }
        SessionState session = sessions.get(uuid);
        if (session == null || session.lastContextTag == null || session.lastContextTag.isBlank()) {
            return null;
        }
        long age = Instant.now().getEpochSecond() - session.lastContextEpochSec;
        return age <= maxAgeSeconds ? session.lastContextTag : null;
    }

    public String recentContextByName(String playerNameLower, int maxAgeSeconds) {
        if (playerNameLower == null || playerNameLower.isBlank()) {
            return null;
        }
        UUID uuid = nameToUuid.get(playerNameLower.toLowerCase(Locale.ROOT));
        return recentContext(uuid, maxAgeSeconds);
    }

    public void recordMenuClick(Player player, String provider, String menuName, String itemDisplayName) {
        recordMenuClick(player, provider, menuName, -1, itemDisplayName);
    }

    public void recordMenuClick(
            Player player,
            String provider,
            String menuName,
            int rawSlot,
            String itemDisplayName
    ) {
        if (player == null || isExempt(player)) {
            return;
        }
        SessionState session = sessions.get(player.getUniqueId());
        if (session == null) {
            return;
        }
        session.usedMenuOrCmd = true;
        session.engaged = true;
        session.actedInCurrentWorld = true;
        String cleanType = MenuEconCatalog.normalizeMenuType(provider);
        String cleanMenu = sanitizeMenuName(menuName);
        String cleanItem = MenuEconCatalog.stripColors(itemDisplayName);
        long nowMs = System.currentTimeMillis();

        // Preserve non-confirm source menu + clicked item before entering a confirm GUI
        if (isConfirmMenuName(cleanMenu)
                && session.lastMenuName != null
                && !session.lastMenuName.isBlank()
                && !isConfirmMenuName(session.lastMenuName)
                && (nowMs - session.lastMenuClickMs) <= 25_000L) {
            session.prevMenuType = session.lastMenuType;
            session.prevMenuName = session.lastMenuName;
            session.prevMenuItemDisplay = session.lastMenuItemDisplay;
            session.prevMenuSlot = session.lastMenuSlot;
            session.prevMenuClickMs = session.lastMenuClickMs;
        } else if (!isConfirmMenuName(cleanMenu)
                && (session.lastMenuClickMs == 0L || (nowMs - session.lastMenuClickMs) > 25_000L)) {
            session.prevMenuName = null;
            session.prevMenuItemDisplay = null;
            session.prevMenuSlot = -1;
            session.prevMenuClickMs = 0L;
        }

        session.lastMenuType = cleanType;
        session.lastMenuName = cleanMenu;
        session.lastMenuItemDisplay = cleanItem;
        session.lastMenuSlot = rawSlot;
        session.lastMenuClickMs = nowMs;

        CatalogEntry match = menuCatalog.lookupClick(cleanType, cleanMenu, rawSlot, cleanItem);
        if (match != null) {
            setPlayerContext(player, match.econKey());
            if (match.lpGroup() != null && !match.lpGroup().isBlank()) {
                recordRankItemClick(player, match);
            }
        } else if (!cleanMenu.isBlank() && !cleanItem.isBlank()) {
            setPlayerContext(player, cleanType + ":" + MenuEconCatalog.buildMenuItemKeySuffix(cleanMenu, cleanItem));
        } else if (!cleanMenu.isBlank()) {
            setPlayerContext(player, cleanType + ":" + cleanMenu);
        }

        ClusterSwitchEntry sw = menuCatalog.lookupClusterSwitch(cleanType, cleanMenu, rawSlot, cleanItem);
        boolean isSelector = menuCatalog.isSelectorMenu(cleanType, cleanMenu);
        if (sw != null) {
            recordClusterSelection(
                    player, session, cleanType, cleanMenu, sw.resolvedTargetKey(), sw.resolvedLabel(), true, true);
        } else if (isLobbyEnvironment(config)
                && (isSelector || !isNonSelectorMenuName(cleanMenu))
                && match == null
                && !cleanItem.isBlank()
                && !isUiChromeItem(cleanItem)) {
            String target = MenuEconCatalog.inferClusterSlug(cleanItem, cleanMenu);
            String friendly = MenuEconCatalog.cleanClusterLabel(cleanItem, target);
            recordClusterSelection(
                    player, session, cleanType, cleanMenu, target, friendly, isSelector, isSelector);
        }
    }

    public void recordGenericGuiClick(Player player, String guiTitle, String itemDisplayName) {
        recordGenericGuiClick(player, guiTitle, -1, itemDisplayName);
    }

    public void recordGenericGuiClick(Player player, String guiTitle, int rawSlot, String itemDisplayName) {
        if (player == null || isExempt(player)) {
            return;
        }
        SessionState session = sessions.get(player.getUniqueId());
        if (session == null) {
            return;
        }
        session.usedMenuOrCmd = true;
        session.engaged = true;
        session.actedInCurrentWorld = true;
        String cleanTitle = MenuEconCatalog.stripColors(guiTitle);
        String cleanItem = MenuEconCatalog.stripColors(itemDisplayName);
        if (cleanTitle.isBlank() && cleanItem.isBlank()) {
            return;
        }
        session.lastGenericMenuTitle = cleanTitle;
        session.lastGenericItemDisplay = cleanItem;
        session.lastGenericMenuSlot = rawSlot;
        session.lastGenericClickMs = System.currentTimeMillis();

        ClusterSwitchEntry sw = menuCatalog.lookupClusterSwitchByTitle(cleanTitle, rawSlot, cleanItem);
        boolean isSelector = MenuEconCatalog.isSelectorTitle(cleanTitle);
        String titleSlug = MenuEconCatalog.buildItemSlug(cleanTitle);
        if (sw != null) {
            recordClusterSelection(
                    player, session, "gui", titleSlug, sw.resolvedTargetKey(), sw.resolvedLabel(), true, true);
        } else if (isLobbyEnvironment(config)
                && (isSelector || !isNonSelectorMenuName(titleSlug))
                && !cleanItem.isBlank()
                && !isUiChromeItem(cleanItem)) {
            String target = MenuEconCatalog.inferClusterSlug(cleanItem, titleSlug);
            String friendly = MenuEconCatalog.cleanClusterLabel(cleanItem, target);
            recordClusterSelection(
                    player, session, "gui", titleSlug, target, friendly, isSelector, isSelector);
        }
    }

    private void recordClusterSelection(
            Player player,
            SessionState session,
            String channel,
            String sourceName,
            String targetKey,
            String friendlyLabel,
            boolean explicitTransfer,
            boolean recordPickImmediately
    ) {
        String cleanTarget = FeatureRegistry.sanitizeKey(targetKey);
        if (cleanTarget.isBlank() || "unknown".equals(cleanTarget) || "item".equals(cleanTarget) || "cluster".equals(cleanTarget)) {
            return;
        }
        String label = (friendlyLabel == null || friendlyLabel.isBlank()) ? cleanTarget : friendlyLabel;
        session.pendingSwitchChannel = channel;
        session.pendingSwitchSource = sourceName;
        session.pendingSwitchTarget = cleanTarget;
        session.pendingSwitchLabel = label;
        session.pendingSwitchExplicit = explicitTransfer;
        session.pendingSwitchMs = System.currentTimeMillis();
        if (explicitTransfer) {
            setPlayerContext(player, "switch:" + cleanTarget);
        }
        if (isTrackedFunnel(AuthMeLobbyHook.FUNNEL_KEY)) {
            recordStep(player, AuthMeLobbyHook.FUNNEL_KEY, 3, null);
        }
        if (recordPickImmediately) {
            recordFeature(player, "lobby_pick:" + cleanTarget, FeatureKind.ADOPTION, "Click chọn cụm: " + label);
        }
    }

    private boolean isLobbyEnvironment(CompiledConfig cfg) {
        if (isTrackedFunnel(AuthMeLobbyHook.FUNNEL_KEY) || isTrackedFunnel(LeDatSignLobbyHook.FUNNEL_KEY)) {
            return true;
        }
        String srv = cfg != null && cfg.serverId() != null ? cfg.serverId().toLowerCase(Locale.ROOT) : "";
        return srv.contains("lobby") || srv.contains("hub") || srv.contains("sanh");
    }

    private static boolean isUiChromeItem(String cleanItem) {
        String slug = MenuEconCatalog.buildItemSlug(cleanItem);
        return "dong".equals(slug)
                || "close".equals(slug)
                || "back".equals(slug)
                || "quay_lai".equals(slug)
                || "thoat".equals(slug)
                || "exit".equals(slug)
                || "cancel".equals(slug)
                || "huy".equals(slug)
                || "next".equals(slug)
                || "previous".equals(slug)
                || "prev".equals(slug)
                || "trang_sau".equals(slug)
                || "trang_truoc".equals(slug)
                || "next_page".equals(slug)
                || "previous_page".equals(slug)
                || "glass".equals(slug)
                || "border".equals(slug)
                || "item".equals(slug);
    }

    private static boolean isNonSelectorMenuName(String cleanMenu) {
        if (cleanMenu == null || cleanMenu.isBlank()) {
            return false;
        }
        String low = cleanMenu.toLowerCase(Locale.ROOT);
        return low.contains("checkin")
                || low.contains("diemdanh")
                || low.contains("luckywheel")
                || low.contains("vongquay")
                || low.contains("referral")
                || low.contains("discord")
                || low.contains("settings")
                || low.contains("caidat")
                || low.contains("cosmetic")
                || low.contains("profile")
                || low.contains("hoso")
                || low.contains("napthe")
                || low.contains("topup");
    }

    public CatalogEntry resolveRecentGenericCatalogEntry(UUID uuid, long absAmount, boolean isEarn) {
        if (uuid == null) {
            return null;
        }
        SessionState session = sessions.get(uuid);
        if (session == null || (System.currentTimeMillis() - session.lastGenericClickMs) > 6_000L) {
            return null;
        }
        String title = session.lastGenericMenuTitle == null ? "" : session.lastGenericMenuTitle;
        String item = session.lastGenericItemDisplay == null ? "" : session.lastGenericItemDisplay;
        if (title.isBlank() && item.isBlank()) {
            return null;
        }
        return menuCatalog.lookupByInventoryTitle(title, session.lastGenericMenuSlot, item, absAmount, isEarn);
    }

    public String[] resolveRecentGenericGui(UUID uuid) {
        if (uuid == null) {
            return null;
        }
        SessionState session = sessions.get(uuid);
        if (session == null || (System.currentTimeMillis() - session.lastGenericClickMs) > 6_000L) {
            return null;
        }
        String title = session.lastGenericMenuTitle == null ? "" : session.lastGenericMenuTitle;
        String item = session.lastGenericItemDisplay == null ? "" : session.lastGenericItemDisplay;
        if (title.isBlank() && item.isBlank()) {
            return null;
        }
        return new String[] { title, item };
    }

    private static boolean isConfirmMenuName(String menuName) {
        if (menuName == null || menuName.isBlank()) {
            return false;
        }
        String low = menuName.toLowerCase(Locale.ROOT);
        return low.contains("confirm") || low.contains("xac_nhan") || low.contains("xacnhan") || low.contains("verify");
    }

    public CatalogEntry resolveRecentMenuEcon(UUID uuid, long absAmount, boolean isEarn) {
        if (uuid == null) {
            return null;
        }
        SessionState session = sessions.get(uuid);
        if (session == null || session.lastMenuName == null || session.lastMenuName.isBlank()) {
            return null;
        }
        long nowMs = System.currentTimeMillis();
        if ((nowMs - session.lastMenuClickMs) > 6_000L) {
            return null;
        }
        CatalogEntry byClick = menuCatalog.lookupClick(
                session.lastMenuType, session.lastMenuName, session.lastMenuSlot, session.lastMenuItemDisplay);
        if (byClick != null && (byClick.amount() == 0L || byClick.amount() == absAmount) && byClick.isEarn() == isEarn) {
            return byClick;
        }
        CatalogEntry byAmt = menuCatalog.lookupByAmount(session.lastMenuType, session.lastMenuName, absAmount, isEarn);
        if (byAmt != null) {
            return byAmt;
        }

        boolean hasPrevSource = isConfirmMenuName(session.lastMenuName)
                && session.prevMenuName != null
                && !session.prevMenuName.isBlank()
                && (nowMs - session.prevMenuClickMs) <= 25_000L;
        if (hasPrevSource) {
            CatalogEntry prevByClick = menuCatalog.lookupClick(
                    session.prevMenuType, session.prevMenuName, session.prevMenuSlot, session.prevMenuItemDisplay);
            if (prevByClick != null && (prevByClick.amount() == 0L || prevByClick.amount() == absAmount)
                    && prevByClick.isEarn() == isEarn) {
                return prevByClick;
            }
            CatalogEntry prevByAmt = menuCatalog.lookupByAmount(session.prevMenuType, session.prevMenuName, absAmount, isEarn);
            if (prevByAmt != null) {
                return prevByAmt;
            }
        }

        if (byClick != null && byClick.isEarn() == isEarn) {
            return byClick;
        }
        String srcType = hasPrevSource ? session.prevMenuType : session.lastMenuType;
        String srcMenu = hasPrevSource ? session.prevMenuName : session.lastMenuName;
        String srcItem = hasPrevSource ? session.prevMenuItemDisplay : session.lastMenuItemDisplay;
        return MenuEconCatalog.synthesizeClickEntry(srcType, srcMenu, srcItem, absAmount, isEarn);
    }

    public String currentSessionAttemptId(Player player, String funnelKey) {
        if (player == null || funnelKey == null) {
            return null;
        }
        SessionState session = sessions.get(player.getUniqueId());
        return session != null ? session.sessionAttemptIds.get(funnelKey) : null;
    }

    private static boolean isTutorialFunnelKey(String key) {
        if (key == null) {
            return false;
        }
        String low = key.toLowerCase(Locale.ROOT);
        return low.startsWith("tt_")
                || low.contains("tutorial")
                || low.contains("onboard")
                || low.contains("gentut")
                || low.contains("tutien_intro");
    }

    private static String sanitizeMenuName(String menuName) {
        String raw = menuName == null ? "" : menuName.trim();
        if (raw.toLowerCase(Locale.ROOT).endsWith(".yml")) {
            raw = raw.substring(0, raw.length() - 4);
        } else if (raw.toLowerCase(Locale.ROOT).endsWith(".yaml")) {
            raw = raw.substring(0, raw.length() - 5);
        }
        return FeatureRegistry.sanitizeKey(raw);
    }

    public void handleMenuOpen(Player player, String provider, String menuName) {
        if (player == null || isExempt(player)) {
            return;
        }
        SessionState session = sessions.get(player.getUniqueId());
        if (session == null) {
            return;
        }
        session.usedMenuOrCmd = true;
        session.engaged = true;
        session.actedInCurrentWorld = true;

        String cleanProvider = FeatureRegistry.sanitizeKey(provider == null || provider.isBlank() ? "menu" : provider);
        String rawMenu = menuName == null ? "" : menuName.trim();
        if (rawMenu.toLowerCase(Locale.ROOT).endsWith(".yml")) {
            rawMenu = rawMenu.substring(0, rawMenu.length() - 4);
        } else if (rawMenu.toLowerCase(Locale.ROOT).endsWith(".yaml")) {
            rawMenu = rawMenu.substring(0, rawMenu.length() - 5);
        }
        String cleanMenu = FeatureRegistry.sanitizeKey(rawMenu);
        String combinedTag = cleanMenu.isBlank() ? cleanProvider : cleanProvider + ":" + cleanMenu;

        setPlayerContext(player, combinedTag);
        recordFeature(player, cleanProvider, FeatureKind.ADOPTION, FeatureRegistry.defaultDisplayName(cleanProvider));
        if (config.trackPerMenuFeature() && !cleanMenu.isBlank()) {
            recordFeature(player, combinedTag, FeatureKind.ADOPTION, cleanProvider + ": " + cleanMenu);
        }
        if (menuCatalog.isRankMenu(cleanProvider, cleanMenu) || RankAnalyticsClassifier.isRankMenuName(cleanMenu)) {
            recordRankMenuBrowse(player, combinedTag);
        }
        if (isTrackedFunnel(AuthMeLobbyHook.FUNNEL_KEY)
                && (menuCatalog.isSelectorMenu(MenuEconCatalog.normalizeMenuType(provider), cleanMenu)
                || MenuEconCatalog.isLikelySelectorName(cleanMenu))) {
            recordStep(player, AuthMeLobbyHook.FUNNEL_KEY, 3, null);
        }
        if (!cleanMenu.isBlank()) {
            triggerByType(player, TriggerType.MENU_OPEN, null, cleanMenu, 0);
            triggerByType(player, TriggerType.MENU_OPEN, null, combinedTag, 0);
        }
    }

    public void recordRankMenuBrowse(Player player, String sourceName) {
        if (player == null || isExempt(player)) {
            return;
        }
        SessionState session = sessions.get(player.getUniqueId());
        if (session == null) {
            return;
        }
        session.openedRankMenuThisSession = true;
        session.usedMenuOrCmd = true;
        session.engaged = true;
        recordFeature(player, "rank_menu:open", FeatureKind.ADOPTION, "Mở xem Menu Rank / VIP");
    }

    public void recordRankItemClick(Player player, CatalogEntry entry) {
        if (player == null || entry == null || isExempt(player)) {
            return;
        }
        SessionState session = sessions.get(player.getUniqueId());
        if (session == null) {
            return;
        }
        session.openedRankMenuThisSession = true;
        session.clickedRankItemThisSession = true;
        recordFeature(player, "rank_menu:click", FeatureKind.ADOPTION, "Bấm xem / chọn gói Rank");
        if (!entry.isEarn() && entry.amount() > 0L) {
            java.util.function.Function<UUID, Long> supplier = this.pointsBalanceSupplier;
            if (supplier != null) {
                Long bal = supplier.apply(player.getUniqueId());
                if (bal != null && bal >= 0L && bal < entry.amount()) {
                    session.insufficientXuRankThisSession = true;
                    recordFeature(player, "friction:rank_insufficient_xu", FeatureKind.FRICTION,
                            "Bấm mua Rank nhưng thiếu Xu");
                }
            }
        }
    }

    public void markRankPurchased(Player player, String group) {
        if (player == null) {
            return;
        }
        SessionState session = sessions.get(player.getUniqueId());
        if (session != null) {
            session.boughtRankThisSession = true;
        }
    }

    public boolean recordEcon(Player player, String sourceKey, EconFlowKind kind, String displayName, long amount) {
        CompiledConfig cfg = config;
        if (!cfg.economyEnabled() || player == null || !player.isOnline() || isExempt(player) || amount <= 0L) {
            return false;
        }
        SessionState session = sessions.get(player.getUniqueId());
        if (session == null) {
            return false;
        }
        String cleanKey = FeatureRegistry.sanitizeKey(sourceKey);
        String fullEconName = cfg.fullEconName(cleanKey);
        String label = (displayName != null && !displayName.isBlank())
                ? displayName.trim()
                : EconAttribution.defaultDisplayName(cleanKey);
        if (econDisplayNames.size() < 512) {
            econDisplayNames.putIfAbsent(fullEconName, label);
        }

        long now = Instant.now().getEpochSecond();
        int today = RetentionMath.day(now, cfg.timezone());
        if (session.featureDay != today) {
            session.featureDay = today;
            session.featureMask = 0L;
            session.econMask = 0L;
            session.activeMinuteCountedToday = false;
            session.pdcDirty = true;
        }
        long bit = 1L << EconAttribution.bitSlot(cleanKey);
        long uniqueDelta = 0L;
        if ((session.econMask & bit) == 0L) {
            session.econMask |= bit;
            session.pdcDirty = true;
            uniqueDelta = 1L;
        }

        PlayerSegment segment = session.newPlayer ? PlayerSegment.NEW : PlayerSegment.RETURNING;
        EconFlowKind resolvedKind = kind != null ? kind : EconFlowKind.EARN_FREE;
        counters.recordEcon(cfg.serverId(), today, fullEconName, resolvedKind.id(), segment.id(), 1L, uniqueDelta, amount, amount);
        return true;
    }

    public String econDisplayName(String fullEconName) {
        String stored = econDisplayNames.get(fullEconName);
        if (stored != null && !stored.isBlank()) {
            return stored;
        }
        int colon = fullEconName == null ? -1 : fullEconName.indexOf(':');
        String shortKey = colon >= 0 && colon + 1 < fullEconName.length()
                ? fullEconName.substring(colon + 1)
                : (fullEconName == null ? "" : fullEconName);
        return EconAttribution.defaultDisplayName(shortKey);
    }

    private void recordActiveMinutesIfDue(CompiledConfig cfg, SessionState session, int today, long now, boolean flushRemainder) {
        if (!cfg.economyEnabled()) {
            return;
        }
        long elapsedSec = now - session.lastActiveMinuteMarkEpochSec;
        long minutes = elapsedSec / 60L;
        if (flushRemainder && elapsedSec % 60L >= 30L) {
            minutes += 1L;
        }
        if (minutes <= 0L) {
            return;
        }
        session.lastActiveMinuteMarkEpochSec = flushRemainder ? now : (session.lastActiveMinuteMarkEpochSec + minutes * 60L);
        session.totalPlaytimeMins = Math.max(0, session.totalPlaytimeMins + (int) minutes);
        session.pdcDirty = true;
        long uniqueDelta = 0L;
        if (!session.activeMinuteCountedToday) {
            session.activeMinuteCountedToday = true;
            uniqueDelta = 1L;
        }
        PlayerSegment segment = session.newPlayer ? PlayerSegment.NEW : PlayerSegment.RETURNING;
        counters.recordEcon(
                cfg.serverId(),
                today,
                cfg.fullEconName(EconAttribution.ACTIVE_MINUTES_KEY),
                EconFlowKind.ACTIVE_MINUTES.id(),
                segment.id(),
                0L,
                uniqueDelta,
                minutes,
                0L
        );
    }

    private void triggerByType(Player player, TriggerType type, String worldName, String arg, int minutes) {
        List<IndexedStep> list = triggerIndex.get(type);
        if (list == null || list.isEmpty()) {
            return;
        }
        for (IndexedStep entry : list) {
            StepDef step = entry.step();
            boolean matches = switch (type) {
                case WORLD_ENTER -> worldName != null && step.world().equalsIgnoreCase(worldName);
                case COMMAND -> arg != null && step.commands().contains(arg);
                case PLAYTIME_REACHED -> minutes >= step.playtimeMinutes();
                case NPC_INTERACT -> step.npcName().isBlank() || (arg != null && step.npcName().equalsIgnoreCase(arg));
                case MENU_OPEN -> !step.menuName().isBlank() && arg != null && step.menuName().equalsIgnoreCase(arg);
                default -> true;
            };
            if (matches) {
                recordStep(player, entry.funnelKey(), step.step(), null);
            }
        }
    }

    private void triggerPlaytime(Player player, SessionState session, int elapsedMinutes) {
        List<IndexedStep> list = triggerIndex.get(TriggerType.PLAYTIME_REACHED);
        if (list == null || list.isEmpty()) {
            return;
        }
        for (IndexedStep entry : list) {
            StepDef step = entry.step();
            if (elapsedMinutes >= step.playtimeMinutes()) {
                String tag = entry.funnelKey() + "#" + step.step();
                if (session.firedPlaytimeSteps.add(tag)) {
                    recordStep(player, entry.funnelKey(), step.step(), null);
                }
            }
        }
    }

    private void recordHeatPoint(Location loc, int day, HeatLayer layer, boolean checkPresenceRadius) {
        recordHeatPoint(loc, day, layer, checkPresenceRadius, null);
    }

    private void recordHeatPoint(
            Location loc,
            int day,
            HeatLayer layer,
            boolean checkPresenceRadius,
            Map<World, Location> spawnCache
    ) {
        CompiledConfig cfg = config;
        if (!cfg.heatmapEnabled() || loc == null || loc.getWorld() == null) {
            return;
        }
        World world = loc.getWorld();
        String worldName = world.getName();
        if (cfg.blacklistWorlds().contains(worldName)) {
            return;
        }
        Location spawn = spawnCache != null
                ? spawnCache.computeIfAbsent(world, World::getSpawnLocation)
                : world.getSpawnLocation();
        List<int[]> warpCoords = WorldMapScanner.cachedWarpCoords(worldName);
        if (!HeatmapScopePolicy.isPointAllowed(
                cfg,
                worldName,
                loc.getX(),
                loc.getZ(),
                spawn.getX(),
                spawn.getZ(),
                warpCoords,
                checkPresenceRadius
        )) {
            return;
        }
        WorldHeatRule rule = cfg.heatRuleFor(worldName);
        int cx = HeatmapMath.cellCoord(loc.getBlockX(), rule.cellSize());
        int cz = HeatmapMath.cellCoord(loc.getBlockZ(), rule.cellSize());
        counters.recordHeat(cfg.fullWorldName(worldName), day, layer.id(), cx, cz, 1L);
    }

    private int applyRetentionMarks(CompiledConfig cfg, int firstDay, int mask, int today, int profileFlags) {
        int delta = today - firstDay;
        int next = mask;
        long d1 = 0, d3 = 0, d7 = 0, d14 = 0, d30 = 0;
        if (delta == 1 && !RetentionMath.isBitSet(next, 1)) {
            next = RetentionMath.setBit(next, 1);
            d1 = 1;
        }
        if (delta == 3 && !RetentionMath.isBitSet(next, 2)) {
            next = RetentionMath.setBit(next, 2);
            d3 = 1;
        }
        if (delta == 7 && !RetentionMath.isBitSet(next, 3)) {
            next = RetentionMath.setBit(next, 3);
            d7 = 1;
        }
        if (delta == 14 && !RetentionMath.isBitSet(next, 4)) {
            next = RetentionMath.setBit(next, 4);
            d14 = 1;
        }
        if (delta == 30 && !RetentionMath.isBitSet(next, 5)) {
            next = RetentionMath.setBit(next, 5);
            d30 = 1;
        }
        if (d1 != 0 || d3 != 0 || d7 != 0 || d14 != 0 || d30 != 0) {
            counters.recordCohort(cfg.serverId(), firstDay, 0, d1, d3, d7, d14, d30, 0, 0, 0, 0);
        }
        if (cfg.segmentsEnabled() && (d1 != 0 || d7 != 0)) {
            for (SegmentDimension dim : SegmentDimension.values()) {
                int bucket = segmentBucket(profileFlags, dim);
                counters.recordSegment(cfg.serverId(), firstDay, dim.id(), bucket, 0, 0, d1, d7, 0, 0, 0, 0);
            }
        }
        return next;
    }

    public void updatePlayerProfile(Player player, int addFlags, int clearFlags) {
        if (player == null || isExempt(player)) {
            return;
        }
        SessionState session = sessions.get(player.getUniqueId());
        if (session == null) {
            return;
        }
        int nextFlags = (session.profileFlags & ~clearFlags) | addFlags;
        if (nextFlags == session.profileFlags) {
            return;
        }
        boolean becamePayer = (session.profileFlags & PlayerPdcCodec.BIT_PAYER) == 0
                && (nextFlags & PlayerPdcCodec.BIT_PAYER) != 0;
        session.profileFlags = nextFlags;
        session.pdcDirty = true;

        CompiledConfig cfg = config;
        if (!cfg.segmentsEnabled()) {
            return;
        }
        long now = Instant.now().getEpochSecond();
        int today = RetentionMath.day(now, cfg.timezone());
        if (session.featureDay != today) {
            session.featureDay = today;
            session.featureMask = 0L;
            session.econMask = 0L;
            session.segmentDayMask = 0;
        }
        for (SegmentDimension dim : SegmentDimension.values()) {
            int bucket = segmentBucket(nextFlags, dim);
            int bit = 1 << (dim.id() * 3 + bucket);
            long activeDelta = 0L;
            if ((session.segmentDayMask & bit) == 0) {
                session.segmentDayMask |= bit;
                activeDelta = 1L;
            }
            long payerDelta = becamePayer ? 1L : 0L;
            if (activeDelta > 0 || payerDelta > 0) {
                counters.recordSegment(cfg.serverId(), today, dim.id(), bucket,
                        activeDelta, 0, 0, 0, 0, 0, 0, payerDelta);
            }
        }
    }

    private void recordSegmentPresence(
            CompiledConfig cfg,
            SessionState session,
            int today,
            boolean isSessionStart,
            boolean countNewPlayer
    ) {
        if (!cfg.segmentsEnabled()) {
            return;
        }
        for (SegmentDimension dim : SegmentDimension.values()) {
            int bucket = segmentBucket(session.profileFlags, dim);
            int bit = 1 << (dim.id() * 3 + bucket);
            long activeDelta = 0L;
            if ((session.segmentDayMask & bit) == 0) {
                session.segmentDayMask |= bit;
                session.pdcDirty = true;
                activeDelta = 1L;
            }
            long newDelta = countNewPlayer ? 1L : 0L;
            long sessionDelta = isSessionStart ? 1L : 0L;
            if (activeDelta > 0 || newDelta > 0 || sessionDelta > 0) {
                counters.recordSegment(cfg.serverId(), today, dim.id(), bucket,
                        activeDelta, newDelta, 0, 0, sessionDelta, 0, 0, 0);
            }
        }
    }

    private void recordSegmentSessionEnd(
            CompiledConfig cfg,
            SessionState session,
            int today,
            long sessionSecs,
            boolean countEarlyQuit
    ) {
        if (!cfg.segmentsEnabled()) {
            return;
        }
        long mins = sessionSecs / 60L;
        long earlyQuit = (countEarlyQuit && sessionSecs < FIFTEEN_MINUTES_SECONDS) ? 1L : 0L;
        if (mins <= 0L && earlyQuit <= 0L) {
            return;
        }
        for (SegmentDimension dim : SegmentDimension.values()) {
            int bucket = segmentBucket(session.profileFlags, dim);
            counters.recordSegment(cfg.serverId(), today, dim.id(), bucket,
                    0, 0, 0, 0, 0, mins, earlyQuit, 0);
        }
    }

    private static int segmentBucket(int flags, SegmentDimension dim) {
        return switch (dim) {
            case PLATFORM -> (flags & PlayerPdcCodec.BIT_BEDROCK) != 0 ? 1 : 0;
            case MONETIZATION -> (flags & PlayerPdcCodec.BIT_REPEAT_PAYER) != 0 ? 2
                    : ((flags & PlayerPdcCodec.BIT_PAYER) != 0 ? 1 : 0);
            case ACQUISITION -> (flags & PlayerPdcCodec.BIT_REFERRED) != 0 ? 1 : 0;
            case DISCORD -> (flags & PlayerPdcCodec.BIT_DISCORD_LINKED) != 0 ? 1 : 0;
            case CHECKIN -> (flags & PlayerPdcCodec.BIT_CHECKIN_7PLUS) != 0 ? 2
                    : ((flags & PlayerPdcCodec.BIT_CHECKIN_1_6) != 0 ? 1 : 0);
        };
    }

    private void updateMovedFromSpawn(Player player, SessionState session, CompiledConfig cfg) {
        if (session.movedFromSpawn) {
            return;
        }
        Location loc = player.getLocation();
        if (loc.getWorld() == null || !loc.getWorld().getName().equals(session.joinWorldName)) {
            session.movedFromSpawn = true;
            return;
        }
        if (!HeatmapMath.withinRadius(loc.getX(), loc.getZ(), session.joinX, session.joinZ, cfg.spawnRadiusBlocks())) {
            session.movedFromSpawn = true;
        }
    }

    private void commitFirstFiveMinutes(SessionState session, CompiledConfig cfg) {
        session.m5Committed = true;
        session.profileFlags |= PlayerPdcCodec.BIT_M5_COMMITTED;
        session.pdcDirty = true;
        counters.recordCohort(
                cfg.serverId(),
                session.firstDay,
                0, 0, 0, 0,
                session.movedFromSpawn ? 1 : 0,
                session.engaged ? 1 : 0,
                session.usedMenuOrCmd ? 1 : 0,
                session.earlyDeath ? 1 : 0
        );
    }

    private void tagWorldBehavior(Player player, SessionState session, String worldName) {
        if (worldName == null || worldName.isBlank()) {
            return;
        }
        String low = worldName.toLowerCase(Locale.ROOT);
        String cleanWorld = FeatureRegistry.sanitizeKey(worldName);
        if (!cleanWorld.isEmpty()) {
            setPlayerContext(player, "world:" + cleanWorld);
        }
        if (low.contains("phoban") || low.contains("pho_ban") || low.contains("dungeon")
                || low.contains("boss") || low.contains("bicanh") || low.contains("bi_canh")
                || low.contains("raid") || low.contains("thap") || low.contains("tower")) {
            updatePlayerProfile(player, PlayerPdcCodec.BIT_DUNGEON_PLAYER, 0);
        } else if (low.contains("pvp") || low.contains("arena") || low.contains("koth")
                || low.contains("ffa") || low.contains("duel") || low.contains("loidai") || low.contains("loi_dai")) {
            updatePlayerProfile(player, PlayerPdcCodec.BIT_PVP_PLAYER, 0);
        }
    }

    public PdcInspectSnapshot inspectPlayerPdc(Player player) {
        if (player == null) {
            return null;
        }
        byte[] raw = player.getPersistentDataContainer().get(pdcKey, PersistentDataType.BYTE_ARRAY);
        PlayerPdcCodec.DecodeResult decoded = PlayerPdcCodec.decode(raw);
        SessionState session = sessions.get(player.getUniqueId());
        List<String> funnelList = new ArrayList<>();
        if (session != null) {
            for (Map.Entry<String, FunnelProgress> e : session.onboardingFunnels.entrySet()) {
                FunnelProgress fp = e.getValue();
                funnelList.add(e.getKey() + ": bước " + fp.maxStep() + (fp.completed() ? " (xong)" : " (đang chạy)"));
            }
            return new PdcInspectSnapshot(
                    player.getName(),
                    decoded.sourceVersion(),
                    raw == null ? 0 : raw.length,
                    session.firstDay,
                    session.totalSessions,
                    session.totalPlaytimeMins,
                    session.lastSeenDay,
                    session.playStreak,
                    session.retentionMask,
                    session.profileFlags,
                    session.onboardingFunnels.size(),
                    funnelList,
                    session.pdcDirty,
                    decoded.corrupted()
            );
        }
        PdcState st = decoded.state();
        for (Map.Entry<String, FunnelProgress> e : st.funnels().entrySet()) {
            FunnelProgress fp = e.getValue();
            funnelList.add(e.getKey() + ": bước " + fp.maxStep() + (fp.completed() ? " (xong)" : " (đang chạy)"));
        }
        return new PdcInspectSnapshot(
                player.getName(),
                decoded.sourceVersion(),
                raw == null ? 0 : raw.length,
                st.firstDay(),
                st.totalSessions(),
                st.totalPlaytimeMins(),
                st.lastSeenDay(),
                st.playStreak(),
                st.retentionMask(),
                st.profileFlags(),
                st.funnels().size(),
                funnelList,
                false,
                decoded.corrupted()
        );
    }

    public boolean resetPlayerPdc(Player player) {
        if (player == null) {
            return false;
        }
        player.getPersistentDataContainer().remove(pdcKey);
        SessionState prev = sessions.remove(player.getUniqueId());
        if (prev != null) {
            nameToUuid.remove(prev.playerNameLower, player.getUniqueId());
        }
        handleJoin(player, true);
        return true;
    }

    public int migrateOnlinePdc() {
        long now = Instant.now().getEpochSecond();
        int migrated = 0;
        FoliaBridge bridge = this.foliaBridge;
        boolean folia = bridge.isFolia();
        for (Player player : Bukkit.getOnlinePlayers()) {
            SessionState session = sessions.get(player.getUniqueId());
            if (session == null) {
                continue;
            }
            if (session.pdcDirty || session.pdcVersionRead < PlayerPdcCodec.VERSION) {
                migrated++;
                if (folia) {
                    bridge.runAtEntity(player, () -> {
                        if (player.isOnline() && !isExempt(player)) {
                            SessionState current = sessions.get(player.getUniqueId());
                            if (current != null) {
                                current.pdcDirty = true;
                                flushPdc(player, current, true, Instant.now().getEpochSecond());
                            }
                        }
                    });
                } else if (!isExempt(player)) {
                    session.pdcDirty = true;
                    flushPdc(player, session, true, now);
                }
            }
        }
        return migrated;
    }

    public void migrateOnlinePdcAsync(Consumer<Integer> onComplete) {
        FoliaBridge bridge = this.foliaBridge;
        if (!bridge.isFolia()) {
            int count = migrateOnlinePdc();
            if (onComplete != null) {
                onComplete.accept(count);
            }
            return;
        }
        List<Player> targets = new ArrayList<>();
        for (Player player : Bukkit.getOnlinePlayers()) {
            SessionState session = sessions.get(player.getUniqueId());
            if (session != null && (session.pdcDirty || session.pdcVersionRead < PlayerPdcCodec.VERSION)) {
                targets.add(player);
            }
        }
        if (targets.isEmpty()) {
            if (onComplete != null) {
                onComplete.accept(0);
            }
            return;
        }
        AtomicInteger remaining = new AtomicInteger(targets.size());
        AtomicInteger migratedCount = new AtomicInteger(0);
        for (Player target : targets) {
            bridge.runAtEntity(target, () -> {
                if (target.isOnline() && !isExempt(target)) {
                    SessionState s = sessions.get(target.getUniqueId());
                    if (s != null && (s.pdcDirty || s.pdcVersionRead < PlayerPdcCodec.VERSION)) {
                        s.pdcDirty = true;
                        flushPdc(target, s, true, Instant.now().getEpochSecond());
                        migratedCount.incrementAndGet();
                    }
                }
                if (remaining.decrementAndGet() == 0 && onComplete != null) {
                    onComplete.accept(migratedCount.get());
                }
            });
        }
    }

    private void recordClientBrandIfNeeded(Player player) {
        SessionState session = sessions.get(player.getUniqueId());
        if (session == null || session.clientBrandRecorded || isExempt(player)) {
            return;
        }
        boolean isBedrock = (session.profileFlags & PlayerPdcCodec.BIT_BEDROCK) != 0
                || (bedrockPredicate != null && bedrockPredicate.test(player));
        String brand = player.getClientBrandName();
        if (!isBedrock && (brand == null || brand.isBlank())) {
            return;
        }
        session.clientBrandRecorded = true;
        String key = ClientBrandClassifier.classify(brand, isBedrock);
        session.clientBrand = key;
        recordFeature(player, key, FeatureKind.ADOPTION, FeatureRegistry.defaultDisplayName(key));
        emitJoinSnapshot(player, session, config, session.currentWorldName);
    }

    private void emitJoinSnapshot(Player player, SessionState session, CompiledConfig cfg, String worldName) {
        if (player == null || session == null || cfg == null) {
            return;
        }
        long elapsed = Math.max(0L, Instant.now().getEpochSecond() - session.joinEpochSec);
        if (cfg.snapshotMinSessionSecs() > 0
                && session.totalSessions <= 1
                && !session.engaged
                && !session.movedFromSpawn
                && elapsed < cfg.snapshotMinSessionSecs()) {
            return;
        }
        counters.recordPlayerSnapshot(cfg.serverId(), player.getUniqueId().toString(),
                new Counters.PlayerSnapData(
                        player.getName(),
                        session.firstDay,
                        session.joinEpochSec,
                        0L,
                        0,
                        session.totalSessions,
                        session.totalPlaytimeMins,
                        session.playStreak,
                        0,
                        "",
                        worldName != null ? worldName : "",
                        0,
                        session.clientBrand != null ? session.clientBrand : "",
                        session.profileFlags,
                        session.activeFunnelFullName != null ? session.activeFunnelFullName : "",
                        session.activeStep,
                        "",
                        session.gearScore,
                        session.gearHighCount,
                        session.gearSummaryJson != null ? session.gearSummaryJson : ""
                ));
    }

    private void checkWorldBounce(
            Player player,
            SessionState session,
            CompiledConfig cfg,
            long now,
            boolean quitting,
            long sessionSecs
    ) {
        String prevWorld = session.currentWorldName;
        if (prevWorld == null || prevWorld.isBlank() || session.currentWorldEnterEpochSec <= 0L) {
            return;
        }
        if (isTransitOrSafeWorld(prevWorld)) {
            return;
        }
        if (session.actedInCurrentWorld || session.diedInCurrentWorld) {
            return;
        }
        if (quitting && sessionSecs > FIFTEEN_MINUTES_SECONDS) {
            return;
        }
        long stayedSec = now - session.currentWorldEnterEpochSec;
        long maxSec = Math.max(WORLD_BOUNCE_MIN_SECONDS, cfg.worldBounceSeconds());
        if (stayedSec >= WORLD_BOUNCE_MIN_SECONDS && stayedSec <= maxSec) {
            String cleanWorld = FeatureRegistry.sanitizeKey(prevWorld);
            String dedupKey = cleanWorld.isEmpty() ? "unknown" : cleanWorld;
            if (!session.recordedBounceWorlds.add(dedupKey)) {
                return;
            }
            String detailedKey = cleanWorld.isEmpty() || "unknown".equals(cleanWorld)
                    ? "friction:world_bounce"
                    : "friction:world_bounce:" + cleanWorld;
            recordFeature(player, detailedKey, FeatureKind.FRICTION,
                    FeatureRegistry.defaultDisplayName(detailedKey));
            if (quitting) {
                setPlayerContext(player, "bounce_" + cleanWorld);
            }
        }
    }

    static boolean isTransitOrSafeWorld(String worldName) {
        if (worldName == null || worldName.isBlank()) {
            return true;
        }
        String low = worldName.trim().toLowerCase(Locale.ROOT);
        if (low.equals("world") || low.equals("spawn") || low.equals("lobby") || low.equals("hub")
                || low.equals("afk") || low.equals("superiorworld") || low.equals("bskyblock_world")
                || low.equals("asb_world") || low.equals("plotworld")) {
            return true;
        }
        return low.contains("spawn") || low.contains("lobby") || low.contains("hub")
                || low.contains("tutorial") || low.contains("island") || low.contains("skyblock")
                || low.contains("plot") || low.startsWith("afk_") || low.endsWith("_afk");
    }

    private void evaluateRobloxOnboardingSignals(Player player, SessionState session, long now) {
        long sinceJoinSec = Math.max(0L, now - session.joinEpochSec);
        if (session.newPlayer && sinceJoinSec <= FIVE_MINUTES_SECONDS) {
            if (!session.coreLoop5mRecorded && session.movedFromSpawn && session.engaged && session.usedMenuOrCmd) {
                session.coreLoop5mRecorded = true;
                recordFeature(player, "core_loop:completed_5m", FeatureKind.ADOPTION,
                        FeatureRegistry.defaultDisplayName("core_loop:completed_5m"));
            }
            if (!session.spawnIdleRecorded
                    && sinceJoinSec >= SPAWN_IDLE_THRESHOLD_SECONDS
                    && !session.movedFromSpawn
                    && !session.engaged
                    && !session.usedMenuOrCmd) {
                session.spawnIdleRecorded = true;
                recordFeature(player, "friction:onboard_spawn_idle", FeatureKind.FRICTION,
                        FeatureRegistry.defaultDisplayName("friction:onboard_spawn_idle"));
                setPlayerContext(player, "spawn_idle_30s");
            }
        }
        // Per-funnel pending step stall tracking (avoids overwriting timestamps across multiple active funnels)
        for (Map.Entry<String, FunnelProgress> entry : session.onboardingFunnels.entrySet()) {
            FunnelProgress fp = entry.getValue();
            if (fp.completed() || fp.maxStep() <= 0) {
                continue;
            }
            String funnelKey = entry.getKey();
            FunnelDef def = findFunnel(funnelKey);
            if (def == null || fp.maxStep() >= def.stepCount()) {
                continue;
            }
            long enteredAt = session.funnelStepEnteredEpoch.getOrDefault(funnelKey, fp.lastStepEpoch());
            if (enteredAt <= 0L) {
                continue;
            }
            long stuckSec = now - enteredAt;
            if (stuckSec < ONBOARD_STEP_STALL_SECONDS || stuckSec > ONBOARD_STEP_STALL_MAX_SECONDS) {
                continue;
            }
            int pendingStep = Math.min(def.stepCount(), fp.maxStep() + 1);
            String stallToken = funnelKey + "#" + pendingStep;
            if (!session.recordedStalledSteps.add(stallToken)) {
                continue;
            }
            String shortKey = FeatureRegistry.sanitizeKey(funnelKey);
            String stepLabel = resolveStepDisplayName(def, pendingStep);
            recordFeature(player, "friction:onboard_step_stalled", FeatureKind.FRICTION,
                    FeatureRegistry.defaultDisplayName("friction:onboard_step_stalled"));
            String detailKey = FeatureRegistry.sanitizeKey("friction:onboard_stall:" + shortKey + "_b" + pendingStep);
            String label = stepLabel.isBlank()
                    ? "Kẹt >45s ở Bước " + pendingStep + " (" + def.name() + ")"
                    : "Kẹt >45s ở Bước " + pendingStep + ": " + stepLabel + " (" + def.name() + ")";
            recordFeature(player, detailKey, FeatureKind.FRICTION, label);
            setPlayerContext(player, "stalled_" + shortKey + "_b" + pendingStep);
        }
    }

    /**
     * Attributes a specific friction/blocker cause (e.g. {@code away}, {@code death}, {@code cmd})
     * to a tutorial/onboarding funnel step without inflating storage (deduped once per step+cause+session).
     */
    public void recordTutorialStepFriction(Player player, String funnelKey, int step, String cause) {
        if (player == null || funnelKey == null || funnelKey.isBlank() || step <= 0 || isExempt(player)) {
            return;
        }
        SessionState session = sessions.get(player.getUniqueId());
        if (session == null) {
            return;
        }
        String cleanCause = FeatureRegistry.sanitizeKey(cause == null || cause.isBlank() ? "block" : cause);
        String shortKey = FeatureRegistry.sanitizeKey(funnelKey);
        if (shortKey.length() > 22) {
            shortKey = shortKey.substring(0, 22);
        }
        String token = shortKey + "#" + step + ":" + cleanCause;
        if (!session.recordedStepBlocks.add(token)) {
            return;
        }
        FunnelDef def = findFunnel(funnelKey);
        String stepLabel = resolveStepDisplayName(def, step);
        String causeVi = switch (cleanCause) {
            case "death" -> "Chết";
            case "cmd" -> "Gõ lệnh sai";
            case "away" -> "Đi lạc vùng hướng dẫn";
            default -> "Vướng mắc";
        };
        String key = FeatureRegistry.sanitizeKey("friction:step_block:" + shortKey + "_b" + step + ":" + cleanCause);
        String funnelLabel = def != null ? def.name() : funnelKey;
        String metaLabel = stepLabel.isBlank()
                ? causeVi + " tại Bước " + step + " (" + funnelLabel + ")"
                : causeVi + " tại Bước " + step + ": " + stepLabel + " (" + funnelLabel + ")";
        recordFeature(player, key, FeatureKind.FRICTION, metaLabel);
    }

    private void recordActiveTutorialStepBlock(Player player, SessionState session, String cause) {
        String bestKey = null;
        int bestPendingStep = 0;
        long bestEpoch = -1L;
        for (Map.Entry<String, FunnelProgress> entry : session.onboardingFunnels.entrySet()) {
            FunnelProgress fp = entry.getValue();
            if (fp.completed() || fp.maxStep() <= 0 || !isTutorialFunnelKey(entry.getKey())) {
                continue;
            }
            FunnelDef def = findFunnel(entry.getKey());
            if (def == null || fp.maxStep() >= def.stepCount()) {
                continue;
            }
            long ep = session.funnelStepEnteredEpoch.getOrDefault(entry.getKey(), fp.lastStepEpoch());
            if (ep >= bestEpoch) {
                bestEpoch = ep;
                bestKey = entry.getKey();
                bestPendingStep = Math.min(def.stepCount(), fp.maxStep() + 1);
            }
        }
        if (bestKey != null && bestPendingStep > 0) {
            recordTutorialStepFriction(player, bestKey, bestPendingStep, cause);
        }
    }

    private static String resolveStepDisplayName(FunnelDef def, int step) {
        if (def == null || step < 1 || step > def.steps().size()) {
            return "";
        }
        String name = def.steps().get(step - 1).name();
        return name == null ? "" : name.trim();
    }

    private void refreshActiveUnfinishedFunnel(SessionState session, CompiledConfig cfg) {
        String latestName = null;
        int latestStep = 0;
        int latestCohortDay = 0;
        long latestEpoch = -1L;
        boolean latestIsTut = false;
        for (Map.Entry<String, FunnelProgress> entry : session.onboardingFunnels.entrySet()) {
            FunnelProgress fp = entry.getValue();
            if (!fp.completed() && fp.maxStep() > 0) {
                boolean isTut = isTutorialFunnelKey(entry.getKey());
                boolean better = (isTut && !latestIsTut)
                        || (isTut == latestIsTut && fp.lastStepEpoch() >= latestEpoch);
                if (better) {
                    latestEpoch = fp.lastStepEpoch();
                    latestIsTut = isTut;
                    latestName = cfg.fullFunnelName(entry.getKey());
                    latestStep = fp.maxStep();
                    latestCohortDay = fp.startDay();
                }
            }
        }
        session.activeFunnelFullName = latestName;
        session.activeStep = latestStep;
        session.activeCohortDay = latestCohortDay;
    }

    private void flushPdc(Player player, SessionState session, boolean force, long nowEpochSec) {
        if (!force && (nowEpochSec - session.lastPdcFlushEpochSec) < PDC_ROUTINE_FLUSH_SECONDS) {
            return;
        }
        PdcState state = new PdcState(
                session.firstDay,
                session.retentionMask,
                new HashMap<>(session.onboardingFunnels),
                session.featureDay,
                session.featureMask,
                session.econMask,
                session.segmentDayMask,
                session.profileFlags,
                session.totalSessions,
                session.totalPlaytimeMins,
                session.lastSeenDay,
                session.playStreak,
                session.tutorialCompletedEpochSec
        );
        byte[] encoded = PlayerPdcCodec.encode(state);
        long crc = PlayerPdcCodec.crc32(encoded);
        session.lastPdcFlushEpochSec = nowEpochSec;
        session.pdcDirty = false;
        if (crc == session.lastWrittenPdcCrc && session.pdcVersionRead == PlayerPdcCodec.VERSION) {
            return;
        }
        player.getPersistentDataContainer().set(pdcKey, PersistentDataType.BYTE_ARRAY, encoded);
        session.lastWrittenPdcCrc = crc;
        session.pdcVersionRead = PlayerPdcCodec.VERSION;
    }
}
