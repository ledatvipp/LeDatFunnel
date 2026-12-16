package com.ledat.funnel.hook;

import com.ledat.funnel.core.FeatureRegistry;
import com.ledat.funnel.core.PlayerPdcCodec;
import com.ledat.funnel.model.FeatureKind;
import com.ledat.funnel.model.FunnelDef;
import com.ledat.funnel.model.FunnelMode;
import com.ledat.funnel.model.HookStatus;
import com.ledat.funnel.model.StepDef;
import com.ledat.funnel.model.TriggerType;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.plugin.Plugin;

import java.lang.invoke.MethodHandle;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Hooks {@code LeDatElo} ranked match lifecycle, rank-ups, and anti-abuse combat rejections.
 */
public final class LeDatEloHook implements PluginHook {

    private static final String FUNNEL_KEY = "elo_ranked";

    private final AtomicLong triggers = new AtomicLong();

    @Override
    public String id() {
        return "ledat-elo";
    }

    @Override
    public String pluginName() {
        return "LeDatElo";
    }

    @Override
    public HookStatus install(HookContext ctx) {
        Plugin target = Bukkit.getPluginManager().getPlugin(pluginName());
        if (target == null || !target.isEnabled()) {
            return new HookStatus(id(), pluginName(), HookStatus.State.NOT_INSTALLED, "not enabled", 0L);
        }
        ClassLoader cl = target.getClass().getClassLoader();
        DynamicEventBridge bridge = ctx.bridge();

        FunnelDef def = new FunnelDef(
                FUNNEL_KEY,
                "Đấu Hạng (LeDatElo)",
                FunnelMode.SESSION,
                Material.DIAMOND_SWORD,
                List.of(
                        new StepDef(1, "Vào trận Ranked", TriggerType.EXTERNAL, "", List.of(), 0),
                        new StepDef(2, "Hoàn tất trận", TriggerType.EXTERNAL, "", List.of(), 0),
                        new StepDef(3, "Thăng hạng Elo", TriggerType.EXTERNAL, "", List.of(), 0)
                )
        );
        ctx.tracking().registerDynamicFunnel(def);

        Class<?> matchSnapClass = DynamicEventBridge.loadClass(cl, "vn.ledat.elo.api.model.EloMatchSnapshot");
        Class<?> playerSnapClass = DynamicEventBridge.loadClass(cl, "vn.ledat.elo.api.model.EloPlayerSnapshot");
        MethodHandle matchPlayerId = DynamicEventBridge.findAnyVirtual(matchSnapClass, "playerId", UUID.class);
        MethodHandle profilePlayerId = DynamicEventBridge.findAnyVirtual(playerSnapClass, "playerId", UUID.class);

        int wired = 0;

        Class<?> startClass = DynamicEventBridge.loadClass(cl, "vn.ledat.elo.api.event.EloMatchStartEvent");
        MethodHandle startFirst = DynamicEventBridge.findAnyVirtual(startClass, "first", matchSnapClass);
        MethodHandle startSecond = DynamicEventBridge.findAnyVirtual(startClass, "second", matchSnapClass);
        if (startFirst != null && startSecond != null && matchPlayerId != null && bridge.registerEvent(
                id(), cl, "vn.ledat.elo.api.event.EloMatchStartEvent", true, ev -> {
                    try {
                        Object firstSnap = startFirst.invoke(ev);
                        Object secondSnap = startSecond.invoke(ev);
                        UUID u1 = firstSnap != null ? (UUID) matchPlayerId.invoke(firstSnap) : null;
                        UUID u2 = secondSnap != null ? (UUID) matchPlayerId.invoke(secondSnap) : null;
                        for (UUID uid : new UUID[]{u1, u2}) {
                            if (uid != null) {
                                ctx.runOnPlayerMain(uid, p -> {
                                    ctx.tracking().recordStep(p, FUNNEL_KEY, 1, def);
                                    ctx.tracking().recordFeature(p, "elo_ranked", FeatureKind.ADOPTION,
                                            FeatureRegistry.defaultDisplayName("elo_ranked"));
                                    ctx.tracking().updatePlayerProfile(p, PlayerPdcCodec.BIT_PVP_PLAYER, 0);
                                    ctx.tracking().markEngaged(p);
                                    triggers.incrementAndGet();
                                });
                            }
                        }
                    } catch (Throwable t) {
                        bridge.warnThrottled(id(), t);
                    }
                })) {
            wired++;
        }

        Class<?> endClass = DynamicEventBridge.loadClass(cl, "vn.ledat.elo.api.event.EloMatchEndEvent");
        MethodHandle endWinner = DynamicEventBridge.findAnyVirtual(endClass, "winnerId", UUID.class);
        MethodHandle endLoser = DynamicEventBridge.findAnyVirtual(endClass, "loserId", UUID.class);
        if (endWinner != null && endLoser != null && bridge.registerEvent(
                id(), cl, "vn.ledat.elo.api.event.EloMatchEndEvent", true, ev -> {
                    try {
                        UUID w = (UUID) endWinner.invoke(ev);
                        UUID l = (UUID) endLoser.invoke(ev);
                        for (UUID uid : new UUID[]{w, l}) {
                            if (uid != null) {
                                ctx.runOnPlayerMain(uid, p -> {
                                    ctx.tracking().recordStep(p, FUNNEL_KEY, 2, def);
                                    ctx.tracking().markEngaged(p);
                                    triggers.incrementAndGet();
                                });
                            }
                        }
                    } catch (Throwable t) {
                        bridge.warnThrottled(id(), t);
                    }
                })) {
            wired++;
        }

        Class<?> rankClass = DynamicEventBridge.loadClass(cl, "vn.ledat.elo.api.event.EloRankChangeEvent");
        MethodHandle rankProfile = DynamicEventBridge.findAnyVirtual(rankClass, "profile", playerSnapClass);
        MethodHandle rankPromoted = DynamicEventBridge.findAnyVirtual(rankClass, "promoted", boolean.class);
        if (rankProfile != null && profilePlayerId != null && bridge.registerEvent(
                id(), cl, "vn.ledat.elo.api.event.EloRankChangeEvent", true, ev -> {
                    try {
                        boolean promoted = rankPromoted == null || (boolean) rankPromoted.invoke(ev);
                        if (!promoted) {
                            return;
                        }
                        Object prof = rankProfile.invoke(ev);
                        UUID uid = prof != null ? (UUID) profilePlayerId.invoke(prof) : null;
                        ctx.runOnPlayerMain(uid, p -> {
                            ctx.tracking().recordStep(p, FUNNEL_KEY, 3, def);
                            ctx.tracking().markEngaged(p);
                            triggers.incrementAndGet();
                        });
                    } catch (Throwable t) {
                        bridge.warnThrottled(id(), t);
                    }
                })) {
            wired++;
        }

        Class<?> rejClass = DynamicEventBridge.loadClass(cl, "vn.ledat.elo.api.event.EloCombatRejectedEvent");
        MethodHandle rejKiller = DynamicEventBridge.findAnyVirtual(rejClass, "killerId", UUID.class);
        if (rejKiller != null && bridge.registerEvent(
                id(), cl, "vn.ledat.elo.api.event.EloCombatRejectedEvent", true, ev -> {
                    try {
                        UUID uid = (UUID) rejKiller.invoke(ev);
                        ctx.runOnPlayerMain(uid, p -> {
                            ctx.tracking().recordFeature(p, "friction:elo_combat_rejected", FeatureKind.FRICTION,
                                    FeatureRegistry.defaultDisplayName("friction:elo_combat_rejected"));
                            ctx.tracking().setPlayerContext(p, "elo:rejected");
                            triggers.incrementAndGet();
                        });
                    } catch (Throwable t) {
                        bridge.warnThrottled(id(), t);
                    }
                })) {
            wired++;
        }

        return wired > 0
                ? new HookStatus(id(), pluginName(), HookStatus.State.ACTIVE, wired + " elo events", 0L)
                : new HookStatus(id(), pluginName(), HookStatus.State.FAILED, "no LeDatElo events wired", 0L);
    }

    @Override
    public long triggerCount() {
        return triggers.get();
    }
}
