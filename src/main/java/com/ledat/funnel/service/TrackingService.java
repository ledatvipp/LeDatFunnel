package com.ledat.funnel.service;

import com.ledat.funnel.core.Counters;
import com.ledat.funnel.core.FeatureRegistry;
import com.ledat.funnel.core.FunnelConfig.CompiledConfig;
import com.ledat.funnel.core.FunnelConfig.WorldHeatRule;
import com.ledat.funnel.core.FunnelRules;
import com.ledat.funnel.core.HeatmapMath;
import com.ledat.funnel.core.PlayerPdcCodec;
import com.ledat.funnel.core.PlayerPdcCodec.FunnelProgress;
import com.ledat.funnel.core.PlayerPdcCodec.PdcState;
import com.ledat.funnel.core.QuitClassifier;
import com.ledat.funnel.core.RetentionMath;
import com.ledat.funnel.hook.AuthMeLobbyHook;
import com.ledat.funnel.hook.HookManager;
import com.ledat.funnel.model.DurationBucket;
import com.ledat.funnel.model.FeatureKind;
import com.ledat.funnel.model.FunnelDef;
import com.ledat.funnel.model.FunnelMode;
import com.ledat.funnel.model.HeatLayer;
import com.ledat.funnel.model.PlayerSegment;
import com.ledat.funnel.model.QuitReasonCode;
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

import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Main-thread analytics tracker managing online player state, PDC retention/funnel state,
 * 5-minute onboarding checklist, quit classification, and heatmap sampling.
 */
public final class TrackingService {

    public static final long FIVE_MINUTES_SECONDS = 300L;

    public static final class SessionState {
        final UUID playerId;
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

        boolean movedFromSpawn;
        boolean engaged;
        boolean usedMenuOrCmd;
        boolean earlyDeath;
        boolean m5Committed;
        boolean resourcePackFailed;
        long lastDeathEpochSec;
        boolean lastDeathByPvp;

        String activeFunnelFullName;
        int activeStep;
        int activeCohortDay;

        final Map<String, FunnelProgress> onboardingFunnels = new LinkedHashMap<>();
        final Map<String, FunnelProgress> sessionFunnels = new LinkedHashMap<>();
        final Set<String> firedPlaytimeSteps = new HashSet<>();
        boolean pdcDirty;

        SessionState(UUID playerId, long joinEpochSec, String joinWorldName, double joinX, double joinZ,
                     boolean newPlayer, boolean legacyVeteran, int firstDay, int retentionMask, int today,
                     int featureDay, long featureMask) {
            this.playerId = playerId;
            this.joinEpochSec = joinEpochSec;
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
        }
    }

    private final Plugin plugin;
    private final NamespacedKey pdcKey;
    private final Counters counters;
    private final ConcurrentHashMap<UUID, SessionState> sessions = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, FunnelDef> dynamicFunnels = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, String> featureDisplayNames = new ConcurrentHashMap<>();
    private final AtomicBoolean corruptionWarned = new AtomicBoolean(false);
    private volatile CompiledConfig config;
    private volatile HookManager hookManager;

    public TrackingService(Plugin plugin, CompiledConfig initialConfig, Counters counters) {
        this.plugin = plugin;
        this.pdcKey = new NamespacedKey(plugin, "state");
        this.config = initialConfig;
        this.counters = counters;
    }

    public void setHookManager(HookManager hookManager) {
        this.hookManager = hookManager;
    }

    public int activeHookCount() {
        HookManager hm = this.hookManager;
        return hm != null ? hm.activeCount() : 0;
    }

    public void updateConfig(CompiledConfig next) {
        this.config = next;
        this.counters.setMaxCellsPerWorldPerDay(next.maxCellsPerWorldPerDay());
        this.counters.setFeatureLimits(next.maxFeaturesPerDay(), next.maxUnknownCommandsPerDay());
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
        merged.putAll(dynamicFunnels);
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
            dynamicFunnels.put(def.key(), def);
        }
    }

    public boolean isExempt(Player player) {
        if (player == null) {
            return true;
        }
        CompiledConfig cfg = config;
        if (player.hasPermission(cfg.excludePermission())) {
            return true;
        }
        return cfg.excludeNpcMetadata() && player.hasMetadata("NPC");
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
        boolean dirty = false;
        int firstDay = pdc.firstDay();
        int retentionMask = pdc.retentionMask();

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
            int updatedMask = applyRetentionMarks(cfg.serverId(), firstDay, retentionMask, today);
            if (updatedMask != retentionMask) {
                retentionMask = updatedMask;
                dirty = true;
            }
        }

        Location loc = player.getLocation();
        int fDay = pdc.featureDay() == today ? today : today;
        long fMask = pdc.featureDay() == today ? pdc.featureMask() : 0L;
        if (pdc.featureDay() != 0 && pdc.featureDay() != today) {
            dirty = true;
        }
        SessionState session = new SessionState(
                player.getUniqueId(),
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
                fMask
        );
        session.onboardingFunnels.putAll(pdc.funnels());
        session.pdcDirty = dirty;
        if (!isNewPlayer) {
            session.m5Committed = true;
        }
        refreshActiveUnfinishedFunnel(session, cfg);
        sessions.put(player.getUniqueId(), session);

        if (dirty) {
            flushPdc(player, session);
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
    }

    public void handleQuit(Player player, PlayerQuitEvent.QuitReason quitReason) {
        SessionState session = sessions.get(player.getUniqueId());
        if (session == null) {
            return;
        }
        HookManager hm = this.hookManager;
        if (hm != null) {
            // Poll final tutorial stage while session is still active before removing/classifying quit
            hm.handleQuit(player);
        }
        session = sessions.remove(player.getUniqueId());
        if (session == null) {
            return;
        }
        CompiledConfig cfg = config;
        long now = Instant.now().getEpochSecond();
        int today = RetentionMath.day(now, cfg.timezone());
        long sessionSecs = Math.max(0L, now - session.joinEpochSec);

        if (session.newPlayer && !session.m5Committed) {
            updateMovedFromSpawn(player, session, cfg);
            commitFirstFiveMinutes(session, cfg);
        }

        boolean kickedOrTimeout = quitReason == PlayerQuitEvent.QuitReason.KICKED
                || quitReason == PlayerQuitEvent.QuitReason.TIMED_OUT
                || quitReason == PlayerQuitEvent.QuitReason.ERRONEOUS_STATE;
        boolean diedRecently = session.lastDeathEpochSec > 0
                && (now - session.lastDeathEpochSec) <= cfg.deathQuitWindowSeconds();
        boolean diedPvp = diedRecently && session.lastDeathByPvp;
        boolean diedPve = diedRecently && !session.lastDeathByPvp;

        QuitReasonCode reasonCode = QuitClassifier.classify(new QuitClassifier.QuitSnapshot(
                sessionSecs,
                session.resourcePackFailed,
                kickedOrTimeout,
                diedPvp,
                diedPve,
                session.movedFromSpawn,
                session.engaged,
                session.usedMenuOrCmd,
                session.activeFunnelFullName != null
        ));
        DurationBucket bucket = QuitClassifier.bucketOf(sessionSecs);
        PlayerSegment segment = session.newPlayer ? PlayerSegment.NEW : PlayerSegment.RETURNING;

        counters.recordQuit(cfg.serverId(), today, segment.id(), bucket.id(), reasonCode.id(), 1);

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

        if (session.pdcDirty) {
            flushPdc(player, session);
        }
    }

    public void handleResourcePackStatus(Player player, boolean failed, boolean loaded) {
        SessionState session = sessions.get(player.getUniqueId());
        if (session == null) {
            return;
        }
        if (failed) {
            session.resourcePackFailed = true;
            recordFeature(player, "friction:rp_fail", FeatureKind.FRICTION, "Lỗi tải Resource Pack");
        } else if (loaded) {
            session.resourcePackFailed = false;
        }
    }

    public void handleWorldChange(Player player, String newWorldName) {
        SessionState session = sessions.get(player.getUniqueId());
        if (session == null) {
            return;
        }
        session.movedFromSpawn = true;
        triggerByType(player, TriggerType.WORLD_ENTER, newWorldName, null, 0);
    }

    public void handleBlockBreak(Player player) {
        SessionState session = sessions.get(player.getUniqueId());
        if (session == null) {
            return;
        }
        session.engaged = true;
        triggerByType(player, TriggerType.BLOCK_BREAK, null, null, 0);
    }

    public void handleCombatEngage(Player player) {
        SessionState session = sessions.get(player.getUniqueId());
        if (session == null) {
            return;
        }
        session.engaged = true;
    }

    public void handleMobKill(Player player) {
        SessionState session = sessions.get(player.getUniqueId());
        if (session == null) {
            return;
        }
        session.engaged = true;
        triggerByType(player, TriggerType.MOB_KILL, null, null, 0);
    }

    public void handlePlayerKill(Player killer, Location victimLocation) {
        SessionState session = sessions.get(killer.getUniqueId());
        if (session != null) {
            session.engaged = true;
            triggerByType(killer, TriggerType.PLAYER_KILL, null, null, 0);
        }
        if (config.trackKillHeatmap() && victimLocation != null) {
            int today = RetentionMath.day(Instant.now().getEpochSecond(), config.timezone());
            recordHeatPoint(victimLocation, today, HeatLayer.KILL, false);
        }
    }

    public void handlePlayerDeath(Player victim, boolean byPvp) {
        long now = Instant.now().getEpochSecond();
        SessionState session = sessions.get(victim.getUniqueId());
        if (session != null) {
            session.lastDeathEpochSec = now;
            session.lastDeathByPvp = byPvp;
            if (session.newPlayer && (now - session.joinEpochSec) <= FIVE_MINUTES_SECONDS) {
                session.earlyDeath = true;
            }
            triggerByType(victim, TriggerType.DEATH, null, null, 0);
        }
        int today = RetentionMath.day(now, config.timezone());
        recordHeatPoint(victim.getLocation(), today, HeatLayer.DEATH, false);
    }

    public void handleInventoryOpen(Player player) {
        SessionState session = sessions.get(player.getUniqueId());
        if (session != null) {
            session.usedMenuOrCmd = true;
        }
    }

    public void handleCommand(Player player, String commandLabel) {
        handleCommand(player, commandLabel, false);
    }

    public void handleCommand(Player player, String commandLabel, boolean unknownCommand) {
        SessionState session = sessions.get(player.getUniqueId());
        if (session == null) {
            return;
        }
        String normalized = commandLabel == null ? "" : commandLabel.toLowerCase();
        CompiledConfig cfg = config;
        if (unknownCommand) {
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
        if (player == null || isExempt(player)) {
            return;
        }
        SessionState session = sessions.get(player.getUniqueId());
        if (session == null) {
            return;
        }
        session.usedMenuOrCmd = true;
        session.engaged = true;
        triggerByType(player, TriggerType.NPC_INTERACT, null, npcName == null ? "" : npcName, 0);
        recordFeature(player, "fancynpcs", FeatureKind.ADOPTION, "Tương tác NPC");
        if (config.trackPerNpcFeature() && npcName != null && !npcName.isBlank()) {
            String cleanNpc = FeatureRegistry.sanitizeKey(npcName);
            recordFeature(player, "npc:" + cleanNpc, FeatureKind.ADOPTION, "NPC: " + cleanNpc);
        }
        if (isTrackedFunnel(AuthMeLobbyHook.FUNNEL_KEY)) {
            recordStep(player, AuthMeLobbyHook.FUNNEL_KEY, 3, null);
        }
    }

    public boolean recordFeature(Player player, String featureKey, FeatureKind kind, String displayName) {
        CompiledConfig cfg = config;
        if (!cfg.featuresEnabled() || player == null || !player.isOnline() || isExempt(player)) {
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
        if (featureDisplayNames.size() < 512) {
            featureDisplayNames.putIfAbsent(fullFeatureName, label);
        }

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
        String fullFunnelName = cfg.fullFunnelName(def.key());
        for (int k = tr.fromStep(); k <= tr.toStep(); k++) {
            boolean isTargetStep = (k == tr.toStep());
            counters.recordFunnelStep(
                    fullFunnelName,
                    tr.cohortDay(),
                    k,
                    1,
                    (isTargetStep && tr.timed()) ? 1 : 0,
                    (isTargetStep && tr.timed()) ? tr.deltaSeconds() : 0,
                    0
            );
        }

        if (def.mode() == FunnelMode.ONBOARDING) {
            session.pdcDirty = true;
            flushPdc(player, session);
            refreshActiveUnfinishedFunnel(session, cfg);
        }
        return true;
    }

    /**
     * Global repeating sampler tick (runs on main/global thread).
     * Samples heatmap PRESENCE, 5-minute checklist completion, midnight D1/D3/D7 crossing, and playtime triggers.
     */
    public void tickSampler() {
        CompiledConfig cfg = config;
        long now = Instant.now().getEpochSecond();
        int today = RetentionMath.day(now, cfg.timezone());

        HookManager hm = this.hookManager;
        for (Player player : Bukkit.getOnlinePlayers()) {
            SessionState session = sessions.get(player.getUniqueId());
            if (session == null || isExempt(player)) {
                continue;
            }
            if (hm != null) {
                hm.pollPlayer(player);
            }
            if (session.newPlayer && !session.m5Committed) {
                updateMovedFromSpawn(player, session, cfg);
                if (now - session.joinEpochSec >= FIVE_MINUTES_SECONDS) {
                    commitFirstFiveMinutes(session, cfg);
                }
            }
            if (session.lastCheckedDay != today) {
                session.lastCheckedDay = today;
                session.featureDay = today;
                session.featureMask = 0L;
                session.pdcDirty = true;
                if (session.firstDay > 0) {
                    int updatedMask = applyRetentionMarks(cfg.serverId(), session.firstDay, session.retentionMask, today);
                    if (updatedMask != session.retentionMask) {
                        session.retentionMask = updatedMask;
                        session.pdcDirty = true;
                    }
                }
            }
            if (session.pdcDirty) {
                flushPdc(player, session);
            }
            int elapsedMinutes = (int) ((now - session.joinEpochSec) / 60L);
            if (elapsedMinutes > 0) {
                triggerPlaytime(player, session, elapsedMinutes);
            }
            if (cfg.heatmapEnabled()) {
                recordHeatPoint(player.getLocation(), today, HeatLayer.PRESENCE, true);
            }
        }
    }

    /**
     * Commits pending PDC/checklist state during plugin shutdown without generating fake churn quits.
     */
    public void shutdownOnlineSessions() {
        CompiledConfig cfg = config;
        for (Player player : Bukkit.getOnlinePlayers()) {
            SessionState session = sessions.remove(player.getUniqueId());
            if (session == null) {
                continue;
            }
            if (session.newPlayer && !session.m5Committed) {
                updateMovedFromSpawn(player, session, cfg);
                commitFirstFiveMinutes(session, cfg);
            }
            if (session.pdcDirty) {
                flushPdc(player, session);
            }
        }
        sessions.clear();
    }

    private void triggerByType(Player player, TriggerType type, String worldName, String arg, int minutes) {
        for (FunnelDef def : allKnownFunnels().values()) {
            for (StepDef step : def.steps()) {
                if (step.trigger() != type) {
                    continue;
                }
                boolean matches = switch (type) {
                    case WORLD_ENTER -> worldName != null && step.world().equalsIgnoreCase(worldName);
                    case COMMAND -> arg != null && step.commands().contains(arg);
                    case PLAYTIME_REACHED -> minutes >= step.playtimeMinutes();
                    case NPC_INTERACT -> step.npcName().isBlank() || (arg != null && step.npcName().equalsIgnoreCase(arg));
                    default -> true;
                };
                if (matches) {
                    recordStep(player, def.key(), step.step(), null);
                }
            }
        }
    }

    private void triggerPlaytime(Player player, SessionState session, int elapsedMinutes) {
        for (FunnelDef def : allKnownFunnels().values()) {
            for (StepDef step : def.steps()) {
                if (step.trigger() == TriggerType.PLAYTIME_REACHED && elapsedMinutes >= step.playtimeMinutes()) {
                    String tag = def.key() + "#" + step.step();
                    if (session.firedPlaytimeSteps.add(tag)) {
                        recordStep(player, def.key(), step.step(), null);
                    }
                }
            }
        }
    }

    private void recordHeatPoint(Location loc, int day, HeatLayer layer, boolean checkPresenceRadius) {
        CompiledConfig cfg = config;
        if (!cfg.heatmapEnabled() || loc == null || loc.getWorld() == null) {
            return;
        }
        World world = loc.getWorld();
        String worldName = world.getName();
        if (cfg.blacklistWorlds().contains(worldName)) {
            return;
        }
        WorldHeatRule rule = cfg.heatRuleFor(worldName);
        if (checkPresenceRadius && rule.presenceRadius() >= 0) {
            Location spawn = world.getSpawnLocation();
            if (!HeatmapMath.withinRadius(loc.getX(), loc.getZ(), spawn.getX(), spawn.getZ(), rule.presenceRadius())) {
                return;
            }
        }
        int cx = HeatmapMath.cellCoord(loc.getBlockX(), rule.cellSize());
        int cz = HeatmapMath.cellCoord(loc.getBlockZ(), rule.cellSize());
        counters.recordHeat(cfg.fullWorldName(worldName), day, layer.id(), cx, cz, 1L);
    }

    private int applyRetentionMarks(String serverId, int firstDay, int mask, int today) {
        int delta = today - firstDay;
        int next = mask;
        long d1 = 0, d3 = 0, d7 = 0;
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
        if (d1 != 0 || d3 != 0 || d7 != 0) {
            counters.recordCohort(serverId, firstDay, 0, d1, d3, d7, 0, 0, 0, 0);
        }
        return next;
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

    private void refreshActiveUnfinishedFunnel(SessionState session, CompiledConfig cfg) {
        String latestName = null;
        int latestStep = 0;
        int latestCohortDay = 0;
        long latestEpoch = -1L;
        for (Map.Entry<String, FunnelProgress> entry : session.onboardingFunnels.entrySet()) {
            FunnelProgress fp = entry.getValue();
            if (!fp.completed() && fp.maxStep() > 0 && fp.lastStepEpoch() >= latestEpoch) {
                latestEpoch = fp.lastStepEpoch();
                latestName = cfg.fullFunnelName(entry.getKey());
                latestStep = fp.maxStep();
                latestCohortDay = fp.startDay();
            }
        }
        session.activeFunnelFullName = latestName;
        session.activeStep = latestStep;
        session.activeCohortDay = latestCohortDay;
    }

    private void flushPdc(Player player, SessionState session) {
        PdcState state = new PdcState(
                session.firstDay,
                session.retentionMask,
                new HashMap<>(session.onboardingFunnels),
                session.featureDay,
                session.featureMask
        );
        byte[] encoded = PlayerPdcCodec.encode(state);
        player.getPersistentDataContainer().set(pdcKey, PersistentDataType.BYTE_ARRAY, encoded);
        session.pdcDirty = false;
    }
}
