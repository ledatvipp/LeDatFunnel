package com.ledat.funnel.hook;

import com.ledat.funnel.model.FeatureKind;
import com.ledat.funnel.model.HookStatus;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.lang.invoke.MethodHandle;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Hooks {@code ExcellentCrates} / {@code LeDatExcellentCrates} crate opening for feature adoption.
 */
public final class ExcellentCratesHook implements PluginHook {

    private final AtomicLong triggers = new AtomicLong();

    @Override
    public String id() {
        return "excellent-crates";
    }

    @Override
    public String pluginName() {
        return "ExcellentCrates";
    }

    @Override
    public HookStatus install(HookContext ctx) {
        Plugin target = Bukkit.getPluginManager().getPlugin("ExcellentCrates");
        if (target == null || !target.isEnabled()) {
            target = Bukkit.getPluginManager().getPlugin("LeDatExcellentCrates");
        }
        if (target == null || !target.isEnabled()) {
            return new HookStatus(id(), pluginName(), HookStatus.State.NOT_INSTALLED, "not enabled", 0L);
        }
        ClassLoader cl = target.getClass().getClassLoader();
        Class<?> evClass = DynamicEventBridge.loadClass(cl, "su.nightexpress.excellentcrates.api.event.CrateOpenEvent");
        MethodHandle getPlayer = DynamicEventBridge.findAnyVirtual(evClass, "getPlayer", Player.class);
        if (getPlayer == null) {
            return new HookStatus(id(), target.getName(), HookStatus.State.FAILED, "CrateOpenEvent mismatch", 0L);
        }

        boolean ok = ctx.bridge().registerEvent(
                id(), cl, "su.nightexpress.excellentcrates.api.event.CrateOpenEvent", true, ev -> {
                    try {
                        Player player = (Player) getPlayer.invoke(ev);
                        ctx.runOnPlayerMain(player, p -> {
                            ctx.tracking().recordFeature(p, "crates", FeatureKind.ADOPTION, "Mở hòm Crates");
                            ctx.tracking().markUsedMenuOrCmd(p);
                            triggers.incrementAndGet();
                        });
                    } catch (Throwable t) {
                        ctx.bridge().warnThrottled(id(), t);
                    }
                }
        );

        return ok
                ? new HookStatus(id(), target.getName(), HookStatus.State.ACTIVE, "CrateOpenEvent", 0L)
                : new HookStatus(id(), target.getName(), HookStatus.State.FAILED, "register failed", 0L);
    }

    @Override
    public long triggerCount() {
        return triggers.get();
    }
}
