package com.ledat.funnel.hook;

import com.ledat.funnel.model.FeatureKind;
import com.ledat.funnel.model.FunnelDef;
import com.ledat.funnel.model.FunnelMode;
import com.ledat.funnel.model.HookStatus;
import com.ledat.funnel.model.StepDef;
import com.ledat.funnel.model.TriggerType;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.lang.invoke.MethodHandle;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Hooks {@code LeDatPractice} (queue, match, pit/FFA, stats) and {@code LeDatTrainingBot}
 * (bot spawn/despawn outcomes) to diagnose PvP queue drop-offs, combat bans, and bot fight quits.
 */
public final class LeDatPracticeHook implements PluginHook {

    public static final String FUNNEL_KEY = "practice_core_funnel";
    private static final Set<String> PRACTICE_CMDS = Set.of(
            "queue", "queue2v2", "ranked", "duel", "botpractice", "practice", "leave", "trainingbot"
    );

    private record PracticeSnapshot(boolean inQueue, boolean inMatch, int matches, int wins, int losses) {
    }

    private final AtomicLong triggers = new AtomicLong();
    private final ConcurrentHashMap<UUID, PracticeSnapshot> snapshots = new ConcurrentHashMap<>();

    private Object queueService;
    private Object matchService;
    private Object pitService;
    private Object statsService;

    private MethodHandle isInQueue;
    private MethodHandle getActiveMatch;
    private MethodHandle isInPit;
    private MethodHandle isFfaBanned;
    private MethodHandle getStats;
    private MethodHandle getMatches;
    private MethodHandle getWins;
    private MethodHandle getLosses;

    private FunnelDef funnelDef;

    @Override
    public String id() {
        return "ledat-practice";
    }

    @Override
    public String pluginName() {
        return "LeDatPractice";
    }

    @Override
    public HookStatus install(HookContext ctx) {
        Plugin practice = Bukkit.getPluginManager().getPlugin("LeDatPractice");
        Plugin bot = Bukkit.getPluginManager().getPlugin("LeDatTrainingBot");
        boolean hasPractice = practice != null && practice.isEnabled();
        boolean hasBot = bot != null && bot.isEnabled();
        if (!hasPractice && !hasBot) {
            return new HookStatus(id(), pluginName(), HookStatus.State.NOT_INSTALLED, "not enabled", 0L);
        }

        funnelDef = new FunnelDef(
                FUNNEL_KEY,
                "Phễu Practice / FFA / Bot",
                FunnelMode.SESSION,
                Material.NETHERITE_SWORD,
                List.of(
                        new StepDef(1, "Vào Hàng Chờ / FFA / Bot", TriggerType.EXTERNAL, "", List.of(), 0),
                        new StepDef(2, "Vào Trận Đấu", TriggerType.EXTERNAL, "", List.of(), 0),
                        new StepDef(3, "Hoàn Thành Trận", TriggerType.EXTERNAL, "", List.of(), 0),
                        new StepDef(4, "Chiến Thắng", TriggerType.EXTERNAL, "", List.of(), 0)
                )
        );
        ctx.tracking().registerDynamicFunnel(funnelDef);

        int wired = 0;

        if (hasPractice) {
            ClassLoader cl = practice.getClass().getClassLoader();
            Class<?> plClass = DynamicEventBridge.loadClass(cl, "org.ledat.plugin.practice.PracticePlugin");
            Class<?> qClass = DynamicEventBridge.loadClass(cl, "org.ledat.plugin.practice.features.queue.QueueService");
            Class<?> mSvcClass = DynamicEventBridge.loadClass(cl, "org.ledat.plugin.practice.features.match.MatchService");
            Class<?> matchClass = DynamicEventBridge.loadClass(cl, "org.ledat.plugin.practice.features.match.Match");
            Class<?> pitClass = DynamicEventBridge.loadClass(cl, "org.ledat.plugin.practice.features.pit.PitService");
            Class<?> stSvcClass = DynamicEventBridge.loadClass(cl, "org.ledat.plugin.practice.features.stats.PlayerStatsService");
            Class<?> stClass = DynamicEventBridge.loadClass(cl, "org.ledat.plugin.practice.features.stats.PlayerStats");

            MethodHandle getQ = DynamicEventBridge.findVirtual(plClass, "getQueueService", qClass);
            MethodHandle getM = DynamicEventBridge.findVirtual(plClass, "getMatchService", mSvcClass);
            MethodHandle getPit = DynamicEventBridge.findVirtual(plClass, "getPitService", pitClass);
            MethodHandle getSt = DynamicEventBridge.findVirtual(plClass, "getPlayerStatsService", stSvcClass);

            isInQueue = DynamicEventBridge.findVirtual(qClass, "isInQueue", boolean.class, Player.class);
            getActiveMatch = DynamicEventBridge.findVirtual(mSvcClass, "getActiveMatch", matchClass, UUID.class);
            isInPit = DynamicEventBridge.findVirtual(pitClass, "isPlayerInPit", boolean.class, UUID.class);
            isFfaBanned = DynamicEventBridge.findVirtual(pitClass, "isFfaBanned", boolean.class, UUID.class);
            getStats = DynamicEventBridge.findVirtual(stSvcClass, "getStats", stClass, UUID.class);
            getMatches = DynamicEventBridge.findVirtual(stClass, "getMatches", int.class);
            getWins = DynamicEventBridge.findVirtual(stClass, "getWins", int.class);
            getLosses = DynamicEventBridge.findVirtual(stClass, "getLosses", int.class);

            try {
                queueService = getQ != null ? getQ.invoke(practice) : null;
                matchService = getM != null ? getM.invoke(practice) : null;
                pitService = getPit != null ? getPit.invoke(practice) : null;
                statsService = getSt != null ? getSt.invoke(practice) : null;
                if (queueService != null || matchService != null || pitService != null) {
                    wired++;
                }
            } catch (Throwable ignored) {
            }
        }

        if (hasBot) {
            wired += wireBotEvents(ctx, bot.getClass().getClassLoader());
        }

        ctx.tracking().registerCommandObserver((player, label) -> {
            if (!PRACTICE_CMDS.contains(label)) {
                return;
            }
            ctx.tracking().setPlayerContext(player, "practice:" + label);
            ctx.tracking().markUsedMenuOrCmd(player);
            if ("botpractice".equals(label) || "trainingbot".equals(label)) {
                ctx.tracking().recordFeature(player, "practice_bot", FeatureKind.ADOPTION, "Đánh Bot (TrainingBot)");
                ctx.tracking().recordStep(player, FUNNEL_KEY, 1, funnelDef);
            } else if (!"leave".equals(label)) {
                ctx.tracking().recordFeature(player, "practice_pvp", FeatureKind.ADOPTION, "PvP / Queue (LeDatPractice)");
                ctx.tracking().recordStep(player, FUNNEL_KEY, 1, funnelDef);
            }
            triggers.incrementAndGet();
        });

        return wired > 0
                ? new HookStatus(id(), pluginName(), HookStatus.State.ACTIVE, "Practice/Pit/Bot (" + wired + " modules)", 0L)
                : new HookStatus(id(), pluginName(), HookStatus.State.FAILED, "no Practice services wired", 0L);
    }

    private int wireBotEvents(HookContext ctx, ClassLoader cl) {
        DynamicEventBridge bridge = ctx.bridge();
        int count = 0;

        Class<?> spawnEv = DynamicEventBridge.loadClass(cl, "vn.ledat.trainingbot.api.event.BotSpawnEvent");
        Class<?> sessClass = DynamicEventBridge.loadClass(cl, "vn.ledat.trainingbot.api.BotSession");
        MethodHandle getSession = DynamicEventBridge.findVirtual(spawnEv, "session", sessClass);
        MethodHandle sessOwner = DynamicEventBridge.findVirtual(sessClass, "ownerId", UUID.class);
        if (getSession != null && sessOwner != null && bridge.registerEvent(
                id(), cl, "vn.ledat.trainingbot.api.event.BotSpawnEvent", false, ev -> {
                    try {
                        Object s = getSession.invoke(ev);
                        UUID owner = s != null ? (UUID) sessOwner.invoke(s) : null;
                        if (owner != null) {
                            ctx.runOnPlayerMain(owner, p -> {
                                ctx.tracking().setPlayerContext(p, "practice:bot_fight");
                                ctx.tracking().recordFeature(p, "practice_bot", FeatureKind.ADOPTION,
                                        "Đánh Bot (TrainingBot)");
                                ctx.tracking().recordStep(p, FUNNEL_KEY, 1, funnelDef);
                                ctx.tracking().recordStep(p, FUNNEL_KEY, 2, funnelDef);
                                ctx.tracking().markEngaged(p);
                                triggers.incrementAndGet();
                            });
                        }
                    } catch (Throwable t) {
                        bridge.warnThrottled(id(), t);
                    }
                })) {
            count++;
        }

        Class<?> despawnEv = DynamicEventBridge.loadClass(cl, "vn.ledat.trainingbot.api.event.BotDespawnEvent");
        Class<?> resClass = DynamicEventBridge.loadClass(cl, "vn.ledat.trainingbot.api.BotResult");
        MethodHandle getResult = DynamicEventBridge.findVirtual(despawnEv, "result", resClass);
        MethodHandle resOwner = DynamicEventBridge.findVirtual(resClass, "ownerId", UUID.class);
        MethodHandle resReason = DynamicEventBridge.findAnyVirtual(resClass, "reason", Enum.class);
        if (getResult != null && resOwner != null && resReason != null && bridge.registerEvent(
                id(), cl, "vn.ledat.trainingbot.api.event.BotDespawnEvent", false, ev -> {
                    try {
                        Object res = getResult.invoke(ev);
                        UUID owner = res != null ? (UUID) resOwner.invoke(res) : null;
                        Enum<?> reason = res != null ? (Enum<?>) resReason.invoke(res) : null;
                        if (owner != null && reason != null) {
                            String reasonName = reason.name();
                            ctx.runOnPlayerMain(owner, p -> {
                                switch (reasonName) {
                                    case "BOT_DEATH" -> {
                                        ctx.tracking().setPlayerContext(p, "practice:bot_win");
                                        for (int s = 1; s <= 4; s++) {
                                            ctx.tracking().recordStep(p, FUNNEL_KEY, s, funnelDef);
                                        }
                                    }
                                    case "OWNER_DEATH" -> {
                                        ctx.tracking().setPlayerContext(p, "practice:bot_loss");
                                        for (int s = 1; s <= 3; s++) {
                                            ctx.tracking().recordStep(p, FUNNEL_KEY, s, funnelDef);
                                        }
                                    }
                                    case "OWNER_QUIT" -> ctx.tracking().recordFeature(p, "friction:bot_quit_mid",
                                            FeatureKind.FRICTION, "Thoát giữa trận đánh Bot");
                                    case "ARENA_INVALID", "TICK_ERROR" -> ctx.tracking().recordFeature(
                                            p, "friction:bot_arena_error", FeatureKind.FRICTION,
                                            "Lỗi Arena/Tick khi đánh Bot");
                                    default -> {
                                    }
                                }
                                triggers.incrementAndGet();
                            });
                        }
                    } catch (Throwable t) {
                        bridge.warnThrottled(id(), t);
                    }
                })) {
            count++;
        }

        return count;
    }

    @Override
    public void pollOnline(Player player, HookContext ctx) {
        UUID uuid = player.getUniqueId();
        try {
            boolean inQ = queueService != null && isInQueue != null && (boolean) isInQueue.invoke(queueService, player);
            boolean inM = matchService != null && getActiveMatch != null && getActiveMatch.invoke(matchService, uuid) != null;
            boolean inP = pitService != null && isInPit != null && (boolean) isInPit.invoke(pitService, uuid);
            boolean ffaBan = pitService != null && isFfaBanned != null && (boolean) isFfaBanned.invoke(pitService, uuid);

            if (ffaBan) {
                ctx.tracking().recordFeature(player, "friction:ffa_combat_ban", FeatureKind.FRICTION,
                        "Bị cấm FFA do thoát khi đang combat");
            }
            if (inP) {
                ctx.tracking().setPlayerContext(player, "practice:pit");
                ctx.tracking().recordFeature(player, "practice_pvp", FeatureKind.ADOPTION, "PvP / Queue (LeDatPractice)");
                ctx.tracking().recordStep(player, FUNNEL_KEY, 1, funnelDef);
                ctx.tracking().markEngaged(player);
            }
            if (inQ) {
                ctx.tracking().setPlayerContext(player, "practice:queue");
                ctx.tracking().recordFeature(player, "practice_pvp", FeatureKind.ADOPTION, "PvP / Queue (LeDatPractice)");
                ctx.tracking().recordStep(player, FUNNEL_KEY, 1, funnelDef);
            }
            if (inM) {
                ctx.tracking().setPlayerContext(player, "practice:match");
                ctx.tracking().recordFeature(player, "practice_pvp", FeatureKind.ADOPTION, "PvP / Queue (LeDatPractice)");
                ctx.tracking().recordStep(player, FUNNEL_KEY, 1, funnelDef);
                ctx.tracking().recordStep(player, FUNNEL_KEY, 2, funnelDef);
                ctx.tracking().markEngaged(player);
            }

            if (statsService != null && getStats != null) {
                Object st = getStats.invoke(statsService, uuid);
                if (st != null) {
                    int m = getMatches != null ? (int) getMatches.invoke(st) : 0;
                    int w = getWins != null ? (int) getWins.invoke(st) : 0;
                    int l = getLosses != null ? (int) getLosses.invoke(st) : 0;
                    PracticeSnapshot next = new PracticeSnapshot(inQ, inM, m, w, l);
                    if (snapshots.size() > 2048) {
                        snapshots.clear();
                    }
                    PracticeSnapshot prev = snapshots.put(uuid, next);
                    if (prev != null) {
                        if (prev.inQueue() && !inQ && !inM && m == prev.matches()) {
                            ctx.tracking().recordFeature(player, "friction:practice_queue_abandon", FeatureKind.FRICTION,
                                    "Rời hàng chờ Practice chưa có trận");
                            triggers.incrementAndGet();
                        }
                        if (m > prev.matches() || w > prev.wins() || l > prev.losses()) {
                            ctx.tracking().recordFeature(player, "practice_pvp", FeatureKind.ADOPTION,
                                    "PvP / Queue (LeDatPractice)");
                            ctx.tracking().recordStep(player, FUNNEL_KEY, 1, funnelDef);
                            ctx.tracking().recordStep(player, FUNNEL_KEY, 2, funnelDef);
                            ctx.tracking().recordStep(player, FUNNEL_KEY, 3, funnelDef);
                            if (w > prev.wins()) {
                                ctx.tracking().setPlayerContext(player, "practice:win");
                                ctx.tracking().recordStep(player, FUNNEL_KEY, 4, funnelDef);
                            } else if (l > prev.losses()) {
                                ctx.tracking().setPlayerContext(player, "practice:loss");
                            }
                            triggers.incrementAndGet();
                        }
                    }
                }
            }
        } catch (Throwable t) {
            ctx.bridge().warnThrottled(id(), t);
        }
    }

    @Override
    public void onPlayerQuit(UUID playerId) {
        snapshots.remove(playerId);
    }

    @Override
    public long triggerCount() {
        return triggers.get();
    }
}
