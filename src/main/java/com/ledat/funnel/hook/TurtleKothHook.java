package com.ledat.funnel.hook;

import com.ledat.funnel.core.FeatureRegistry;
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
 * Hooks {@code TurtleKOTH} ({@code dev.turtleskyblock.turtlekoth.event.*})
 * for KOTH session funnels and ban/restriction friction tracking.
 */
public final class TurtleKothHook implements PluginHook {

    public static final String FUNNEL_KEY = "turtle_koth_run";

    private final AtomicLong triggers = new AtomicLong();

    @Override
    public String id() {
        return "turtle-koth";
    }

    @Override
    public String pluginName() {
        return "TurtleKOTH";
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
                "Chiếm KOTH (TurtleKOTH)",
                FunnelMode.SESSION,
                Material.BEACON,
                List.of(
                        new StepDef(1, "Tham gia KOTH", TriggerType.EXTERNAL, "", List.of(), 0),
                        new StepDef(2, "Giữ điểm KOTH", TriggerType.EXTERNAL, "", List.of(), 0),
                        new StepDef(3, "Thắng KOTH", TriggerType.EXTERNAL, "", List.of(), 0)
                )
        );
        ctx.tracking().registerDynamicFunnel(def);

        int wired = 0;
        if (wirePlayerEvent(ctx, bridge, cl, "dev.turtleskyblock.turtlekoth.event.KothJoinEvent", p -> {
            ctx.tracking().setPlayerContext(p, "koth:join");
            ctx.tracking().recordStep(p, FUNNEL_KEY, 1, def);
            ctx.tracking().recordFeature(p, "koth", FeatureKind.ADOPTION, "Chiếm KOTH (TurtleKOTH)");
            ctx.tracking().markEngaged(p);
            triggers.incrementAndGet();
        })) {
            wired++;
        }
        if (wirePlayerEvent(ctx, bridge, cl, "dev.turtleskyblock.turtlekoth.event.KothHoldEvent", p -> {
            ctx.tracking().recordStep(p, FUNNEL_KEY, 2, def);
            ctx.tracking().markEngaged(p);
            triggers.incrementAndGet();
        })) {
            wired++;
        }
        if (wirePlayerEvent(ctx, bridge, cl, "dev.turtleskyblock.turtlekoth.event.KothWinEvent", p -> {
            ctx.tracking().recordStep(p, FUNNEL_KEY, 3, def);
            ctx.tracking().recordFeature(p, "koth_win", FeatureKind.ADOPTION,
                    FeatureRegistry.defaultDisplayName("koth_win"));
            ctx.tracking().markEngaged(p);
            triggers.incrementAndGet();
        })) {
            wired++;
        }

        Class<?> resClass = DynamicEventBridge.loadClass(cl, "dev.turtleskyblock.turtlekoth.event.KothRestrictionEvent");
        MethodHandle resPlayer = DynamicEventBridge.findVirtual(resClass, "getPlayer", UUID.class);
        MethodHandle resRestricted = DynamicEventBridge.findVirtual(resClass, "isRestricted", boolean.class);
        if (resPlayer != null && resRestricted != null && bridge.registerEvent(
                id(), cl, "dev.turtleskyblock.turtlekoth.event.KothRestrictionEvent", true, ev -> {
                    try {
                        if (!(boolean) resRestricted.invoke(ev)) {
                            return;
                        }
                        UUID uuid = (UUID) resPlayer.invoke(ev);
                        ctx.runOnPlayerMain(uuid, p -> {
                            ctx.tracking().setPlayerContext(p, "koth:restricted");
                            ctx.tracking().recordFeature(p, "friction:koth_restricted", FeatureKind.FRICTION,
                                    FeatureRegistry.defaultDisplayName("friction:koth_restricted"));
                            triggers.incrementAndGet();
                        });
                    } catch (Throwable t) {
                        bridge.warnThrottled(id(), t);
                    }
                })) {
            wired++;
        }

        return wired > 0
                ? new HookStatus(id(), pluginName(), HookStatus.State.ACTIVE, wired + " koth events", 0L)
                : new HookStatus(id(), pluginName(), HookStatus.State.FAILED, "events missing", 0L);
    }

    private boolean wirePlayerEvent(
            HookContext ctx,
            DynamicEventBridge bridge,
            ClassLoader cl,
            String eventFqn,
            java.util.function.Consumer<Player> action
    ) {
        Class<?> evClass = DynamicEventBridge.loadClass(cl, eventFqn);
        MethodHandle getPlayer = DynamicEventBridge.findVirtual(evClass, "getPlayer", Player.class);
        if (getPlayer == null) {
            return false;
        }
        return bridge.registerEvent(id(), cl, eventFqn, true, ev -> {
            try {
                Player player = (Player) getPlayer.invoke(ev);
                ctx.runOnPlayerMain(player, action);
            } catch (Throwable t) {
                bridge.warnThrottled(id(), t);
            }
        });
    }

    @Override
    public long triggerCount() {
        return triggers.get();
    }
}
