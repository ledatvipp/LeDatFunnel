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
 * Hooks {@code LeDatDuels} queue/match API and player match stats to track duel completion
 * and queue abandonment friction.
 */
public final class LeDatDuelsHook implements PluginHook {

    public static final String FUNNEL_KEY = "ledat_duels_session";
    private static final Set<String> DUEL_CMDS = Set.of("duel", "leave", "spectate");

    private record DuelSnapshot(boolean inQueue, boolean inDuel, int matches, int wins, int losses) {
    }

    private final AtomicLong triggers = new AtomicLong();
    private final ConcurrentHashMap<UUID, DuelSnapshot> snapshots = new ConcurrentHashMap<>();

    private MethodHandle isInQueue;
    private MethodHandle isInDuel;
    private Object statsManager;
    private MethodHandle getPlayerStats;
    private MethodHandle getWins;
    private MethodHandle getLosses;
    private MethodHandle getTotalMatches;
    private FunnelDef funnelDef;

    @Override
    public String id() {
        return "ledat-duels";
    }

    @Override
    public String pluginName() {
        return "LeDatDuels";
    }

    @Override
    public HookStatus install(HookContext ctx) {
        Plugin target = Bukkit.getPluginManager().getPlugin(pluginName());
        if (target == null || !target.isEnabled()) {
            return new HookStatus(id(), pluginName(), HookStatus.State.NOT_INSTALLED, "not enabled", 0L);
        }
        ClassLoader cl = target.getClass().getClassLoader();
        Class<?> pluginClass = DynamicEventBridge.loadClass(cl, "org.nexus.leDatDuels.LeDatDuels");
        Class<?> apiClass = DynamicEventBridge.loadClass(cl, "org.nexus.leDatDuels.api.DuelsAPI");
        Class<?> mgrClass = DynamicEventBridge.loadClass(cl, "org.nexus.leDatDuels.managers.StatsManager");
        Class<?> statsClass = DynamicEventBridge.loadClass(cl, "org.nexus.leDatDuels.data.PlayerStats");

        isInQueue = DynamicEventBridge.findStatic(apiClass, "isInDuelQueue", boolean.class, Player.class);
        isInDuel = DynamicEventBridge.findStatic(apiClass, "isInDuel", boolean.class, Player.class);
        MethodHandle getMgr = DynamicEventBridge.findVirtual(pluginClass, "getStatsManager", mgrClass);
        getPlayerStats = DynamicEventBridge.findVirtual(mgrClass, "getPlayerStats", statsClass, UUID.class);
        getWins = DynamicEventBridge.findVirtual(statsClass, "getWins", int.class);
        getLosses = DynamicEventBridge.findVirtual(statsClass, "getLosses", int.class);
        getTotalMatches = DynamicEventBridge.findVirtual(statsClass, "getTotalMatches", int.class);

        if (isInQueue == null || isInDuel == null || getMgr == null || getPlayerStats == null) {
            return new HookStatus(id(), pluginName(), HookStatus.State.FAILED, "DuelsAPI/StatsManager mismatch", 0L);
        }

        try {
            statsManager = getMgr.invoke(target);
        } catch (Throwable t) {
            return new HookStatus(id(), pluginName(), HookStatus.State.FAILED, "statsManager error", 0L);
        }
        if (statsManager == null) {
            return new HookStatus(id(), pluginName(), HookStatus.State.FAILED, "statsManager null", 0L);
        }

        funnelDef = new FunnelDef(
                FUNNEL_KEY,
                "Phễu Duel 1v1 (LeDatDuels)",
                FunnelMode.SESSION,
                Material.DIAMOND_SWORD,
                List.of(
                        new StepDef(1, "Vào hàng chờ / Gửi Duel", TriggerType.EXTERNAL, "", List.of(), 0),
                        new StepDef(2, "Vào trận Duel", TriggerType.EXTERNAL, "", List.of(), 0),
                        new StepDef(3, "Hoàn thành trận", TriggerType.EXTERNAL, "", List.of(), 0),
                        new StepDef(4, "Thắng trận", TriggerType.EXTERNAL, "", List.of(), 0)
                )
        );
        ctx.tracking().registerDynamicFunnel(funnelDef);
        ctx.tracking().registerCommandObserver((player, label) -> {
            if (DUEL_CMDS.contains(label)) {
                ctx.tracking().setPlayerContext(player, "duels:" + label);
                ctx.tracking().markUsedMenuOrCmd(player);
                if ("duel".equals(label)) {
                    ctx.tracking().recordFeature(player, "duels", FeatureKind.ADOPTION, "Đấu 1v1 (Duels)");
                    ctx.tracking().recordStep(player, FUNNEL_KEY, 1, funnelDef);
                }
                triggers.incrementAndGet();
            }
        });

        return new HookStatus(id(), pluginName(), HookStatus.State.ACTIVE, "DuelsAPI + StatsManager", 0L);
    }

    @Override
    public void pollOnline(Player player, HookContext ctx) {
        if (isInQueue == null || isInDuel == null || statsManager == null) {
            return;
        }
        UUID uuid = player.getUniqueId();
        try {
            boolean inQ = (boolean) isInQueue.invoke(player);
            boolean inD = (boolean) isInDuel.invoke(player);
            Object stats = getPlayerStats.invoke(statsManager, uuid);
            int wins = stats != null && getWins != null ? (int) getWins.invoke(stats) : 0;
            int losses = stats != null && getLosses != null ? (int) getLosses.invoke(stats) : 0;
            int matches = stats != null && getTotalMatches != null ? (int) getTotalMatches.invoke(stats) : 0;

            DuelSnapshot next = new DuelSnapshot(inQ, inD, matches, wins, losses);
            if (snapshots.size() > 2048) {
                snapshots.clear();
            }
            DuelSnapshot prev = snapshots.put(uuid, next);

            if (inQ) {
                ctx.tracking().setPlayerContext(player, "duels:queue");
                ctx.tracking().recordFeature(player, "duels", FeatureKind.ADOPTION, "Đấu 1v1 (Duels)");
                ctx.tracking().recordStep(player, FUNNEL_KEY, 1, funnelDef);
            }
            if (inD) {
                ctx.tracking().setPlayerContext(player, "duels:fight");
                ctx.tracking().recordFeature(player, "duels", FeatureKind.ADOPTION, "Đấu 1v1 (Duels)");
                ctx.tracking().recordStep(player, FUNNEL_KEY, 1, funnelDef);
                ctx.tracking().recordStep(player, FUNNEL_KEY, 2, funnelDef);
                ctx.tracking().markEngaged(player);
            }
            if (prev == null) {
                return;
            }
            if (prev.inQueue() && !inQ && !inD && matches == prev.matches()) {
                ctx.tracking().recordFeature(player, "friction:duel_queue_abandon", FeatureKind.FRICTION,
                        "Hủy hàng chờ Duel giữa chừng");
                triggers.incrementAndGet();
            }
            if (matches > prev.matches() || wins > prev.wins() || losses > prev.losses()) {
                ctx.tracking().recordFeature(player, "duels", FeatureKind.ADOPTION, "Đấu 1v1 (Duels)");
                ctx.tracking().recordStep(player, FUNNEL_KEY, 1, funnelDef);
                ctx.tracking().recordStep(player, FUNNEL_KEY, 2, funnelDef);
                ctx.tracking().recordStep(player, FUNNEL_KEY, 3, funnelDef);
                if (wins > prev.wins()) {
                    ctx.tracking().setPlayerContext(player, "duels:win");
                    ctx.tracking().recordStep(player, FUNNEL_KEY, 4, funnelDef);
                } else if (losses > prev.losses()) {
                    ctx.tracking().setPlayerContext(player, "duels:loss");
                }
                triggers.incrementAndGet();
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
