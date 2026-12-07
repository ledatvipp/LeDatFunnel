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
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Hooks {@code LeDatAxKoth} capture start and win placement events for PvP event engagement.
 */
public final class LeDatAxKothHook implements PluginHook {

    public static final String FUNNEL_KEY = "axkoth_session";

    private final AtomicLong triggers = new AtomicLong();

    @Override
    public String id() {
        return "ledat-axkoth";
    }

    @Override
    public String pluginName() {
        return "LeDatAxKoth";
    }

    @Override
    public HookStatus install(HookContext ctx) {
        Plugin target = Bukkit.getPluginManager().getPlugin(pluginName());
        if (target == null || !target.isEnabled()) {
            return new HookStatus(id(), pluginName(), HookStatus.State.NOT_INSTALLED, "not enabled", 0L);
        }
        ClassLoader cl = target.getClass().getClassLoader();
        DynamicEventBridge bridge = ctx.bridge();

        Class<?> startClass = DynamicEventBridge.loadClass(cl, "vn.ledat.axkoth.api.event.KothCaptureStartEvent");
        Class<?> capturedClass = DynamicEventBridge.loadClass(cl, "vn.ledat.axkoth.api.event.KothCapturedEvent");
        Class<?> placementClass = DynamicEventBridge.loadClass(cl, "vn.ledat.axkoth.domain.session.Placement");
        Class<?> contestantClass = DynamicEventBridge.loadClass(cl, "vn.ledat.axkoth.domain.session.Contestant");

        MethodHandle getPlayer = DynamicEventBridge.findVirtual(startClass, "getPlayer", Player.class);
        MethodHandle getPlacements = DynamicEventBridge.findVirtual(capturedClass, "getPlacements", List.class);
        MethodHandle placementContestant = DynamicEventBridge.findVirtual(placementClass, "contestant", contestantClass);
        MethodHandle contestantId = DynamicEventBridge.findVirtual(contestantClass, "playerId", UUID.class);

        FunnelDef def = new FunnelDef(
                FUNNEL_KEY,
                "Chiếm Đóng KOTH",
                FunnelMode.SESSION,
                Material.DIAMOND_SWORD,
                List.of(
                        new StepDef(1, "Bắt đầu chiếm KOTH", TriggerType.EXTERNAL, "", List.of(), 0),
                        new StepDef(2, "Thắng KOTH", TriggerType.EXTERNAL, "", List.of(), 0)
                )
        );
        ctx.tracking().registerDynamicFunnel(def);

        int wired = 0;
        if (getPlayer != null && bridge.registerEvent(
                id(), cl, "vn.ledat.axkoth.api.event.KothCaptureStartEvent", true, ev -> {
                    try {
                        Player player = (Player) getPlayer.invoke(ev);
                        ctx.runOnPlayerMain(player, p -> {
                            ctx.tracking().setPlayerContext(p, "axkoth:capture");
                            ctx.tracking().recordFeature(p, "axkoth", FeatureKind.ADOPTION, "Chiếm KOTH (LeDatAxKoth)");
                            ctx.tracking().recordStep(p, FUNNEL_KEY, 1, def);
                            ctx.tracking().markEngaged(p);
                            triggers.incrementAndGet();
                        });
                    } catch (Throwable t) {
                        bridge.warnThrottled(id(), t);
                    }
                })) {
            wired++;
        }

        if (getPlacements != null && placementContestant != null && contestantId != null && bridge.registerEvent(
                id(), cl, "vn.ledat.axkoth.api.event.KothCapturedEvent", true, ev -> {
                    try {
                        List<?> placements = (List<?>) getPlacements.invoke(ev);
                        if (placements == null || placements.isEmpty()) {
                            return;
                        }
                        Object winnerPlacement = placements.get(0);
                        Object contestant = winnerPlacement != null ? placementContestant.invoke(winnerPlacement) : null;
                        UUID winnerId = contestant != null ? (UUID) contestantId.invoke(contestant) : null;
                        if (winnerId != null) {
                            ctx.runOnPlayerMain(winnerId, p -> {
                                ctx.tracking().setPlayerContext(p, "axkoth:win");
                                ctx.tracking().recordFeature(p, "axkoth", FeatureKind.ADOPTION, "Chiếm KOTH (LeDatAxKoth)");
                                ctx.tracking().recordStep(p, FUNNEL_KEY, 2, def);
                                triggers.incrementAndGet();
                            });
                        }
                    } catch (Throwable t) {
                        bridge.warnThrottled(id(), t);
                    }
                })) {
            wired++;
        }

        return wired > 0
                ? new HookStatus(id(), pluginName(), HookStatus.State.ACTIVE, wired + " KOTH events", 0L)
                : new HookStatus(id(), pluginName(), HookStatus.State.FAILED, "no KOTH events wired", 0L);
    }

    @Override
    public long triggerCount() {
        return triggers.get();
    }
}
