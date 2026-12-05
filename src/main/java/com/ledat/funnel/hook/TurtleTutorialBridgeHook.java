package com.ledat.funnel.hook;

import com.ledat.funnel.listener.TutorialHook;
import com.ledat.funnel.model.HookStatus;
import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;

import java.util.concurrent.atomic.AtomicLong;

/**
 * Integrates {@link TutorialHook} into {@link HookManager} lifecycle and status reporting.
 */
public final class TurtleTutorialBridgeHook implements PluginHook {

    private final AtomicLong triggers = new AtomicLong();

    @Override
    public String id() {
        return "turtle-tutorial";
    }

    @Override
    public String pluginName() {
        return "TurtleTutorial";
    }

    @Override
    public HookStatus install(HookContext ctx) {
        Plugin target = Bukkit.getPluginManager().getPlugin(pluginName());
        if (target == null || !target.isEnabled()) {
            return new HookStatus(id(), pluginName(), HookStatus.State.NOT_INSTALLED, "not enabled", 0L);
        }
        Bukkit.getPluginManager().registerEvents(
                new TutorialHook(ctx.plugin(), ctx.tracking(), triggers),
                ctx.plugin()
        );
        return new HookStatus(id(), pluginName(), HookStatus.State.ACTIVE, "event listener", 0L);
    }

    @Override
    public long triggerCount() {
        return triggers.get();
    }
}
