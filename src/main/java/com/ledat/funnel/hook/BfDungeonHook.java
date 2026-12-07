package com.ledat.funnel.hook;

import com.ledat.funnel.model.FeatureKind;
import com.ledat.funnel.model.HookStatus;
import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;

import java.lang.invoke.MethodHandle;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Hooks {@code BF-Dungeon} outpost capture events for BlockFruit dungeon engagement.
 */
public final class BfDungeonHook implements PluginHook {

    private final AtomicLong triggers = new AtomicLong();

    @Override
    public String id() {
        return "bf-dungeon";
    }

    @Override
    public String pluginName() {
        return "BF-Dungeon";
    }

    @Override
    public HookStatus install(HookContext ctx) {
        Plugin target = Bukkit.getPluginManager().getPlugin(pluginName());
        if (target == null || !target.isEnabled()) {
            return new HookStatus(id(), pluginName(), HookStatus.State.NOT_INSTALLED, "not enabled", 0L);
        }
        ClassLoader cl = target.getClass().getClassLoader();
        Class<?> evClass = DynamicEventBridge.loadClass(cl, "com.turtle.bfdungeon.api.event.OutpostCaptureEvent");
        MethodHandle getCapturerUuid = DynamicEventBridge.findVirtual(evClass, "getCapturerUuid", UUID.class);
        if (getCapturerUuid == null) {
            return new HookStatus(id(), pluginName(), HookStatus.State.FAILED, "OutpostCaptureEvent mismatch", 0L);
        }

        boolean ok = ctx.bridge().registerEvent(
                id(), cl, "com.turtle.bfdungeon.api.event.OutpostCaptureEvent", true, ev -> {
                    try {
                        UUID uuid = (UUID) getCapturerUuid.invoke(ev);
                        ctx.runOnPlayerMain(uuid, p -> {
                            ctx.tracking().setPlayerContext(p, "dungeon:outpost");
                            ctx.tracking().recordFeature(p, "bfdungeon", FeatureKind.ADOPTION, "Chiếm Outpost (BF-Dungeon)");
                            ctx.tracking().markEngaged(p);
                            triggers.incrementAndGet();
                        });
                    } catch (Throwable t) {
                        ctx.bridge().warnThrottled(id(), t);
                    }
                }
        );

        return ok
                ? new HookStatus(id(), pluginName(), HookStatus.State.ACTIVE, "OutpostCaptureEvent", 0L)
                : new HookStatus(id(), pluginName(), HookStatus.State.FAILED, "register failed", 0L);
    }

    @Override
    public long triggerCount() {
        return triggers.get();
    }
}
