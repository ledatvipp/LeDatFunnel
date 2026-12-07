package com.ledat.funnel.hook;

import com.ledat.funnel.model.FeatureKind;
import com.ledat.funnel.model.HookStatus;
import org.bukkit.Bukkit;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.lang.invoke.MethodHandle;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Predicate;

/**
 * Hooks {@code LeDatClone-Backend} / {@code TurtleClone} to exclude fake clones and bots
 * from all funnels, retention cohorts, churn diagnostics, heatmaps, and PlayerPoints velocity metrics.
 */
public final class LeDatCloneHook implements PluginHook {

    private final AtomicLong triggers = new AtomicLong();

    private Class<?> exclusionApiClass;
    private volatile Object cachedExclusionApi;
    private MethodHandle isFakeMethod;

    @Override
    public String id() {
        return "ledat-clone";
    }

    @Override
    public String pluginName() {
        return "LeDatClone-Backend";
    }

    @Override
    public HookStatus install(HookContext ctx) {
        Plugin target = Bukkit.getPluginManager().getPlugin("LeDatClone-Backend");
        if (target == null || !target.isEnabled()) {
            target = Bukkit.getPluginManager().getPlugin("TurtleClone");
        }
        if (target == null || !target.isEnabled()) {
            return new HookStatus(id(), pluginName(), HookStatus.State.NOT_INSTALLED, "not enabled", 0L);
        }

        ClassLoader cl = target.getClass().getClassLoader();
        exclusionApiClass = DynamicEventBridge.loadClass(
                cl, "com.turtle.turtleclone.api.exclusion.FakePlayerExclusionApi");
        if (exclusionApiClass == null) {
            return new HookStatus(id(), target.getName(), HookStatus.State.FAILED, "FakePlayerExclusionApi missing", 0L);
        }
        isFakeMethod = DynamicEventBridge.findVirtual(exclusionApiClass, "isFake", boolean.class, UUID.class);
        if (isFakeMethod == null) {
            return new HookStatus(id(), target.getName(), HookStatus.State.FAILED, "isFake(UUID) missing", 0L);
        }

        Predicate<UUID> fakeCheck = this::checkFakeUuid;
        ctx.tracking().setFakePlayerPredicate(fakeCheck);

        int events = 0;
        Class<?> botAttackClass = DynamicEventBridge.loadClass(cl, "com.turtle.turtleclone.plugin.event.bot.BotAttackEvent");
        MethodHandle getTarget = DynamicEventBridge.findVirtual(botAttackClass, "getTarget", Entity.class);
        if (getTarget != null && ctx.bridge().registerEvent(
                id(), cl, "com.turtle.turtleclone.plugin.event.bot.BotAttackEvent", true, ev -> {
                    try {
                        Entity entity = (Entity) getTarget.invoke(ev);
                        if (entity instanceof Player victim) {
                            ctx.runOnPlayerMain(victim, p -> {
                                ctx.tracking().recordFeature(p, "clone_bot_combat", FeatureKind.ADOPTION, "Giao tranh với Bot/Clone");
                                triggers.incrementAndGet();
                            });
                        }
                    } catch (Throwable t) {
                        ctx.bridge().warnThrottled(id(), t);
                    }
                })) {
            events++;
        }

        return new HookStatus(id(), target.getName(), HookStatus.State.ACTIVE,
                "FakePlayerExclusionApi + " + events + " bot event", 0L);
    }

    private boolean checkFakeUuid(UUID uuid) {
        if (uuid == null || exclusionApiClass == null || isFakeMethod == null) {
            return false;
        }
        Object api = cachedExclusionApi;
        if (api == null) {
            api = Bukkit.getServicesManager().load(exclusionApiClass);
            if (api == null) {
                return false;
            }
            cachedExclusionApi = api;
        }
        try {
            boolean fake = (boolean) isFakeMethod.invoke(api, uuid);
            if (fake) {
                triggers.incrementAndGet();
            }
            return fake;
        } catch (Throwable ignored) {
            return false;
        }
    }

    @Override
    public long triggerCount() {
        return triggers.get();
    }
}
