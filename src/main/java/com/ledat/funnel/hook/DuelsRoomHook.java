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
import java.util.concurrent.atomic.AtomicLong;

/**
 * Hooks {@code DuelsRoom} start/stop events to distinguish normal finishes from fled duels or room intrusions.
 */
public final class DuelsRoomHook implements PluginHook {

    public static final String FUNNEL_KEY = "duelsroom_session";

    private final AtomicLong triggers = new AtomicLong();

    @Override
    public String id() {
        return "duels-room";
    }

    @Override
    public String pluginName() {
        return "DuelsRoom";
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
                "Phễu Phòng Duel (DuelsRoom)",
                FunnelMode.SESSION,
                Material.IRON_BARS,
                List.of(
                        new StepDef(1, "Vào Phòng Duel", TriggerType.EXTERNAL, "", List.of(), 0),
                        new StepDef(2, "Kết thúc trận Duel", TriggerType.EXTERNAL, "", List.of(), 0)
                )
        );
        ctx.tracking().registerDynamicFunnel(def);

        int wired = 0;

        Class<?> startClass = DynamicEventBridge.loadClass(cl, "it.isilviu.duelsroom.api.events.DuelStartEvent");
        MethodHandle startMembers = DynamicEventBridge.findVirtual(startClass, "getMembers", List.class);
        if (startMembers != null && bridge.registerEvent(
                id(), cl, "it.isilviu.duelsroom.api.events.DuelStartEvent", true, ev -> {
                    try {
                        List<?> members = (List<?>) startMembers.invoke(ev);
                        if (members == null) {
                            return;
                        }
                        for (Object obj : members) {
                            if (obj instanceof Player member) {
                                ctx.runOnPlayerMain(member, p -> {
                                    ctx.tracking().setPlayerContext(p, "duelroom:fight");
                                    ctx.tracking().recordFeature(p, "duels", FeatureKind.ADOPTION, "Đấu 1v1 (Duels)");
                                    ctx.tracking().recordStep(p, FUNNEL_KEY, 1, def);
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

        Class<?> stopClass = DynamicEventBridge.loadClass(cl, "it.isilviu.duelsroom.api.events.DuelStopEvent");
        MethodHandle stopMembers = DynamicEventBridge.findVirtual(stopClass, "getMembers", List.class);
        MethodHandle stopLoser = DynamicEventBridge.findVirtual(stopClass, "getLoser", Player.class);
        MethodHandle stopType = DynamicEventBridge.findAnyVirtual(stopClass, "getType", Enum.class);
        if (stopMembers != null && stopType != null && bridge.registerEvent(
                id(), cl, "it.isilviu.duelsroom.api.events.DuelStopEvent", true, ev -> {
                    try {
                        List<?> members = (List<?>) stopMembers.invoke(ev);
                        Player loser = stopLoser != null ? (Player) stopLoser.invoke(ev) : null;
                        Enum<?> type = (Enum<?>) stopType.invoke(ev);
                        String typeName = type != null ? type.name() : "";

                        if ("INTRUSION".equals(typeName) && members != null) {
                            for (Object obj : members) {
                                if (obj instanceof Player member) {
                                    ctx.runOnPlayerMain(member, p -> {
                                        ctx.tracking().recordFeature(p, "friction:duelroom_intrusion",
                                                FeatureKind.FRICTION, "Trận DuelsRoom bị phá (Intrusion)");
                                        triggers.incrementAndGet();
                                    });
                                }
                            }
                            return;
                        }

                        if ("END_LEFT".equals(typeName)) {
                            if (loser != null) {
                                ctx.runOnPlayerMain(loser, p -> {
                                    ctx.tracking().setPlayerContext(p, "duelroom:fled");
                                    ctx.tracking().recordFeature(p, "friction:duelroom_fled", FeatureKind.FRICTION,
                                            "Bỏ chạy / thoát khỏi DuelsRoom");
                                    triggers.incrementAndGet();
                                });
                            } else if (members != null) {
                                for (Object obj : members) {
                                    if (obj instanceof Player member) {
                                        ctx.runOnPlayerMain(member, p -> {
                                            ctx.tracking().recordFeature(p, "friction:duelroom_fled",
                                                    FeatureKind.FRICTION, "Bỏ chạy / thoát khỏi DuelsRoom");
                                            triggers.incrementAndGet();
                                        });
                                    }
                                }
                            }
                            return;
                        }

                        if (members != null) {
                            for (Object obj : members) {
                                if (obj instanceof Player member) {
                                    boolean isLoser = loser != null && loser.getUniqueId().equals(member.getUniqueId());
                                    ctx.runOnPlayerMain(member, p -> {
                                        if (isLoser) {
                                            ctx.tracking().setPlayerContext(p, "duelroom:loss");
                                        }
                                        ctx.tracking().recordStep(p, FUNNEL_KEY, 1, def);
                                        ctx.tracking().recordStep(p, FUNNEL_KEY, 2, def);
                                        triggers.incrementAndGet();
                                    });
                                }
                            }
                        }
                    } catch (Throwable t) {
                        bridge.warnThrottled(id(), t);
                    }
                })) {
            wired++;
        }

        return wired > 0
                ? new HookStatus(id(), pluginName(), HookStatus.State.ACTIVE, wired + " DuelsRoom events", 0L)
                : new HookStatus(id(), pluginName(), HookStatus.State.FAILED, "no DuelsRoom events wired", 0L);
    }

    @Override
    public long triggerCount() {
        return triggers.get();
    }
}
