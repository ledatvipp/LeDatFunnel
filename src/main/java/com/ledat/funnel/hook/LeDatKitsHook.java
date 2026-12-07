package com.ledat.funnel.hook;

import com.ledat.funnel.model.FeatureKind;
import com.ledat.funnel.model.HookStatus;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.lang.invoke.MethodHandle;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Hooks {@code LeDatKits} claim, first-join grant, and claim failure events.
 */
public final class LeDatKitsHook implements PluginHook {

    private final AtomicLong triggers = new AtomicLong();

    @Override
    public String id() {
        return "ledat-kits";
    }

    @Override
    public String pluginName() {
        return "LeDatKits";
    }

    @Override
    public HookStatus install(HookContext ctx) {
        Plugin target = Bukkit.getPluginManager().getPlugin(pluginName());
        if (target == null || !target.isEnabled()) {
            return new HookStatus(id(), pluginName(), HookStatus.State.NOT_INSTALLED, "not enabled", 0L);
        }
        ClassLoader cl = target.getClass().getClassLoader();
        DynamicEventBridge bridge = ctx.bridge();

        int wired = 0;
        if (wireKitEvent(ctx, bridge, cl, "vn.ledat.kits.api.event.KitClaimEvent", false)) {
            wired++;
        }
        if (wireKitEvent(ctx, bridge, cl, "vn.ledat.kits.api.event.KitFirstJoinGrantEvent", false)) {
            wired++;
        }
        if (wireKitEvent(ctx, bridge, cl, "vn.ledat.kits.api.event.KitClaimFailEvent", true)) {
            wired++;
        }

        return wired > 0
                ? new HookStatus(id(), pluginName(), HookStatus.State.ACTIVE, wired + " kit events", 0L)
                : new HookStatus(id(), pluginName(), HookStatus.State.FAILED, "no LeDatKits events wired", 0L);
    }

    private boolean wireKitEvent(
            HookContext ctx,
            DynamicEventBridge bridge,
            ClassLoader cl,
            String eventClassName,
            boolean failure
    ) {
        Class<?> evClass = DynamicEventBridge.loadClass(cl, eventClassName);
        MethodHandle playerMethod = DynamicEventBridge.findVirtual(evClass, "player", Player.class);
        if (playerMethod == null) {
            return false;
        }
        return bridge.registerEvent(id(), cl, eventClassName, true, ev -> {
            try {
                Player player = (Player) playerMethod.invoke(ev);
                ctx.runOnPlayerMain(player, p -> {
                    if (failure) {
                        ctx.tracking().setPlayerContext(p, "kits:fail");
                        ctx.tracking().recordFeature(p, "friction:kit_claim_fail", FeatureKind.FRICTION, "Nhận Kit thất bại");
                    } else {
                        ctx.tracking().setPlayerContext(p, "kits:claim");
                        ctx.tracking().recordFeature(p, "kits", FeatureKind.ADOPTION, "Nhận Kit");
                        ctx.tracking().markEngaged(p);
                    }
                    triggers.incrementAndGet();
                });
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
