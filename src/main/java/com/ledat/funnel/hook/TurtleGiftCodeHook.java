package com.ledat.funnel.hook;

import com.ledat.funnel.model.FeatureKind;
import com.ledat.funnel.model.HookStatus;
import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;

import java.lang.invoke.MethodHandle;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Hooks {@code TurtleGiftCode} redemptions for giftcode adoption and free PlayerPoints command attribution.
 */
public final class TurtleGiftCodeHook implements PluginHook {

    private final AtomicLong triggers = new AtomicLong();

    @Override
    public String id() {
        return "turtle-giftcode";
    }

    @Override
    public String pluginName() {
        return "TurtleGiftCode";
    }

    @Override
    public HookStatus install(HookContext ctx) {
        Plugin target = Bukkit.getPluginManager().getPlugin(pluginName());
        if (target == null || !target.isEnabled()) {
            return new HookStatus(id(), pluginName(), HookStatus.State.NOT_INSTALLED, "not enabled", 0L);
        }
        ClassLoader cl = target.getClass().getClassLoader();
        Class<?> evClass = DynamicEventBridge.loadClass(cl, "com.turtlegiftcode.api.PersonalCodeRedeemedEvent");
        MethodHandle playerMethod = DynamicEventBridge.findVirtual(evClass, "player", UUID.class);
        if (playerMethod == null) {
            return new HookStatus(id(), pluginName(), HookStatus.State.FAILED, "PersonalCodeRedeemedEvent mismatch", 0L);
        }

        boolean ok = ctx.bridge().registerEvent(
                id(), cl, "com.turtlegiftcode.api.PersonalCodeRedeemedEvent", true, ev -> {
                    try {
                        UUID uuid = (UUID) playerMethod.invoke(ev);
                        ctx.runOnPlayerMain(uuid, p -> {
                            ctx.tracking().setPlayerContext(p, "giftcode:redeem");
                            ctx.tracking().recordFeature(p, "giftcode", FeatureKind.ADOPTION, "Nhập GiftCode");
                            ctx.tracking().markEngaged(p);
                            triggers.incrementAndGet();
                        });
                    } catch (Throwable t) {
                        ctx.bridge().warnThrottled(id(), t);
                    }
                }
        );

        return ok
                ? new HookStatus(id(), pluginName(), HookStatus.State.ACTIVE, "PersonalCodeRedeemedEvent", 0L)
                : new HookStatus(id(), pluginName(), HookStatus.State.FAILED, "register failed", 0L);
    }

    @Override
    public long triggerCount() {
        return triggers.get();
    }
}
