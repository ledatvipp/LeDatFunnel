package com.ledat.funnel.hook;

import com.ledat.funnel.model.FeatureKind;
import com.ledat.funnel.model.HookStatus;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.lang.invoke.MethodHandle;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Hooks {@code CrazyEnvoys} ({@code EnvoyOpenEvent} & {@code FlareUseEvent}) to track event participation.
 */
public final class CrazyEnvoysHook implements PluginHook {

    private final AtomicLong triggers = new AtomicLong();

    @Override
    public String id() {
        return "crazy-envoys";
    }

    @Override
    public String pluginName() {
        return "CrazyEnvoys";
    }

    @Override
    public HookStatus install(HookContext ctx) {
        Plugin target = Bukkit.getPluginManager().getPlugin("CrazyEnvoys");
        if (target == null || !target.isEnabled()) {
            return new HookStatus(id(), pluginName(), HookStatus.State.NOT_INSTALLED, "not enabled", 0L);
        }
        ClassLoader cl = target.getClass().getClassLoader();
        DynamicEventBridge bridge = ctx.bridge();
        int hooked = 0;

        Class<?> openClass = DynamicEventBridge.loadClass(cl, "com.badbones69.crazyenvoys.api.events.EnvoyOpenEvent");
        MethodHandle openPlayer = DynamicEventBridge.findAnyVirtual(openClass, "getPlayer", Player.class);
        if (openPlayer != null && bridge.registerEvent(
                id(), cl, "com.badbones69.crazyenvoys.api.events.EnvoyOpenEvent", true, ev -> {
                    try {
                        Player player = (Player) openPlayer.invoke(ev);
                        ctx.runOnPlayerMain(player, p -> {
                            ctx.tracking().markEngaged(p);
                            ctx.tracking().setPlayerContext(p, "crazyenvoys");
                            ctx.tracking().recordFeature(
                                    p, "envoy_open", FeatureKind.ADOPTION, "Nhặt hòm Envoy");
                            triggers.incrementAndGet();
                        });
                    } catch (Throwable t) {
                        bridge.warnThrottled(id(), t);
                    }
                })) {
            hooked++;
        }

        Class<?> flareClass = DynamicEventBridge.loadClass(cl, "com.badbones69.crazyenvoys.api.events.FlareUseEvent");
        MethodHandle flarePlayer = DynamicEventBridge.findAnyVirtual(flareClass, "getPlayer", Player.class);
        if (flarePlayer != null && bridge.registerEvent(
                id(), cl, "com.badbones69.crazyenvoys.api.events.FlareUseEvent", true, ev -> {
                    try {
                        Player player = (Player) flarePlayer.invoke(ev);
                        ctx.runOnPlayerMain(player, p -> {
                            ctx.tracking().markEngaged(p);
                            ctx.tracking().setPlayerContext(p, "crazyenvoys");
                            ctx.tracking().recordFeature(
                                    p, "envoy_flare", FeatureKind.ADOPTION, "Gọi sự kiện Envoy");
                            triggers.incrementAndGet();
                        });
                    } catch (Throwable t) {
                        bridge.warnThrottled(id(), t);
                    }
                })) {
            hooked++;
        }

        return hooked > 0
                ? new HookStatus(id(), pluginName(), HookStatus.State.ACTIVE, "EnvoyOpen + FlareUse", 0L)
                : new HookStatus(id(), pluginName(), HookStatus.State.FAILED, "CrazyEnvoys events mismatch", 0L);
    }

    @Override
    public long triggerCount() {
        return triggers.get();
    }
}
