package com.ledat.funnel.hook;

import com.ledat.funnel.core.FeatureRegistry;
import com.ledat.funnel.model.FeatureKind;
import com.ledat.funnel.model.HookStatus;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.lang.invoke.MethodHandle;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Hooks {@code LeDatMMOUpgrade} via {@code OperationCommittedEvent}
 * to quantify equipment upgrade engagement and failure rates.
 */
public final class LeDatMmoUpgradeHook implements PluginHook {

    private final AtomicLong triggers = new AtomicLong();

    @Override
    public String id() {
        return "ledat-mmoupgrade";
    }

    @Override
    public String pluginName() {
        return "LeDatMMOUpgrade";
    }

    @Override
    public HookStatus install(HookContext ctx) {
        Plugin target = Bukkit.getPluginManager().getPlugin(pluginName());
        if (target == null || !target.isEnabled()) {
            return new HookStatus(id(), pluginName(), HookStatus.State.NOT_INSTALLED, "not enabled", 0L);
        }
        ClassLoader cl = target.getClass().getClassLoader();
        Class<?> evClass = DynamicEventBridge.loadClass(cl, "com.ledat.mmoupgrade.api.event.OperationCommittedEvent");
        MethodHandle getPlayer = DynamicEventBridge.findVirtual(evClass, "getPlayer", Player.class);
        MethodHandle isSuccess = DynamicEventBridge.findVirtual(evClass, "isSuccess", boolean.class);
        if (getPlayer == null || isSuccess == null) {
            return new HookStatus(id(), pluginName(), HookStatus.State.FAILED, "OperationCommittedEvent mismatch", 0L);
        }

        boolean ok = ctx.bridge().registerEvent(
                id(), cl, "com.ledat.mmoupgrade.api.event.OperationCommittedEvent", true, ev -> {
                    try {
                        Player player = (Player) getPlayer.invoke(ev);
                        boolean success = (boolean) isSuccess.invoke(ev);
                        ctx.runOnPlayerMain(player, p -> {
                            ctx.tracking().markEngaged(p);
                            if (success) {
                                ctx.tracking().recordFeature(p, "mmoupgrade", FeatureKind.ADOPTION,
                                        FeatureRegistry.defaultDisplayName("mmoupgrade"));
                            } else {
                                ctx.tracking().setPlayerContext(p, "mmoupgrade_fail");
                                ctx.tracking().recordFeature(p, "friction:mmoupgrade_fail", FeatureKind.FRICTION,
                                        FeatureRegistry.defaultDisplayName("friction:mmoupgrade_fail"));
                            }
                            triggers.incrementAndGet();
                        });
                    } catch (Throwable t) {
                        ctx.bridge().warnThrottled(id(), t);
                    }
                });

        return ok
                ? new HookStatus(id(), pluginName(), HookStatus.State.ACTIVE, "OperationCommittedEvent", 0L)
                : new HookStatus(id(), pluginName(), HookStatus.State.FAILED, "register failed", 0L);
    }

    @Override
    public long triggerCount() {
        return triggers.get();
    }
}
