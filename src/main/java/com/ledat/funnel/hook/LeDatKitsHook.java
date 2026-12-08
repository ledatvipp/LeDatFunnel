package com.ledat.funnel.hook;

import com.ledat.funnel.model.FeatureKind;
import com.ledat.funnel.model.HookStatus;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.lang.invoke.MethodHandle;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Hooks {@code LeDatKits} claim, first-join grant, and genuine claim failure events.
 */
public final class LeDatKitsHook implements PluginHook {

    private static final Set<String> NON_ERROR_FAILURE_CODES = Set.of(
            "NO_PERMISSION",
            "COOLDOWN",
            "RATE_LIMITED"
    );

    private enum KitEventMode {
        CLAIM,
        FIRST_JOIN_GRANT,
        CLAIM_FAIL
    }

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
        if (wireKitEvent(ctx, bridge, cl, "vn.ledat.kits.api.event.KitClaimEvent", KitEventMode.CLAIM)) {
            wired++;
        }
        if (wireKitEvent(ctx, bridge, cl, "vn.ledat.kits.api.event.KitFirstJoinGrantEvent", KitEventMode.FIRST_JOIN_GRANT)) {
            wired++;
        }
        if (wireKitEvent(ctx, bridge, cl, "vn.ledat.kits.api.event.KitClaimFailEvent", KitEventMode.CLAIM_FAIL)) {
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
            KitEventMode mode
    ) {
        Class<?> evClass = DynamicEventBridge.loadClass(cl, eventClassName);
        MethodHandle playerMethod = DynamicEventBridge.findVirtual(evClass, "player", Player.class);
        if (playerMethod == null) {
            return false;
        }
        MethodHandle outcomeMethod = null;
        MethodHandle failureCodeMethod = null;
        if (mode == KitEventMode.CLAIM_FAIL) {
            Class<?> outcomeClass = DynamicEventBridge.loadClass(cl, "vn.ledat.kits.api.model.KitClaimOutcome");
            outcomeMethod = DynamicEventBridge.findVirtual(evClass, "outcome", outcomeClass);
            failureCodeMethod = DynamicEventBridge.findVirtual(outcomeClass, "failureCode", String.class);
        }
        final MethodHandle finalOutcome = outcomeMethod;
        final MethodHandle finalFailureCode = failureCodeMethod;

        return bridge.registerEvent(id(), cl, eventClassName, true, ev -> {
            try {
                Player player = (Player) playerMethod.invoke(ev);
                final String failureCode = extractFailureCode(ev, finalOutcome, finalFailureCode);
                ctx.runOnPlayerMain(player, p -> {
                    switch (mode) {
                        case CLAIM -> {
                            ctx.tracking().setPlayerContext(p, "kits:claim");
                            ctx.tracking().recordFeature(p, "kits", FeatureKind.ADOPTION, "Nhận Kit");
                            ctx.tracking().markEngaged(p);
                        }
                        case FIRST_JOIN_GRANT -> {
                            // Auto-grant on first join must not overwrite player quit context as kits:claim.
                        }
                        case CLAIM_FAIL -> {
                            String frictionKey = resolveFrictionKey(failureCode);
                            if (frictionKey != null) {
                                ctx.tracking().setPlayerContext(p, "kits:fail");
                                ctx.tracking().recordFeature(p, frictionKey, FeatureKind.FRICTION, "Nhận Kit thất bại");
                            }
                        }
                    }
                    triggers.incrementAndGet();
                });
            } catch (Throwable t) {
                bridge.warnThrottled(id(), t);
            }
        });
    }

    private static String extractFailureCode(
            Object event,
            MethodHandle outcomeMethod,
            MethodHandle failureCodeMethod
    ) {
        if (event == null || outcomeMethod == null || failureCodeMethod == null) {
            return null;
        }
        try {
            Object outcome = outcomeMethod.invoke(event);
            if (outcome == null) {
                return null;
            }
            Object rawCode = failureCodeMethod.invoke(outcome);
            return rawCode == null ? null : String.valueOf(rawCode);
        } catch (Throwable ignored) {
            return null;
        }
    }

    static String resolveFrictionKey(String failureCode) {
        if (failureCode != null && !failureCode.isBlank()) {
            String normalized = failureCode.trim().toUpperCase(Locale.ROOT);
            if (NON_ERROR_FAILURE_CODES.contains(normalized)) {
                return null;
            }
        }
        return "friction:kit_claim_fail";
    }

    @Override
    public long triggerCount() {
        return triggers.get();
    }
}
