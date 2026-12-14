package com.ledat.funnel.hook;

import com.ledat.funnel.core.FeatureRegistry;
import com.ledat.funnel.model.FeatureKind;
import com.ledat.funnel.model.HookStatus;
import org.bukkit.Bukkit;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.lang.invoke.MethodHandle;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Hooks {@code MythicMobs} ({@code MythicMobDeathEvent}) via zero-dependency MethodHandles
 * to track boss/mob kills and boss-kill economy attribution context.
 */
public final class MythicMobsHook implements PluginHook {

    private final AtomicLong triggers = new AtomicLong();

    @Override
    public String id() {
        return "mythicmobs";
    }

    @Override
    public String pluginName() {
        return "MythicMobs";
    }

    @Override
    public HookStatus install(HookContext ctx) {
        Plugin target = Bukkit.getPluginManager().getPlugin("MythicMobs");
        if (target == null || !target.isEnabled()) {
            return new HookStatus(id(), pluginName(), HookStatus.State.NOT_INSTALLED, "not enabled", 0L);
        }
        ClassLoader cl = target.getClass().getClassLoader();
        Class<?> deathClass = DynamicEventBridge.loadClass(cl, "io.lumine.mythic.bukkit.events.MythicMobDeathEvent");
        if (deathClass == null) {
            return new HookStatus(id(), pluginName(), HookStatus.State.FAILED, "MythicMobDeathEvent not found", 0L);
        }
        MethodHandle getKiller = DynamicEventBridge.findAnyVirtual(deathClass, "getKiller", LivingEntity.class);
        Class<?> mythicMobClass = DynamicEventBridge.loadClass(cl, "io.lumine.mythic.api.mobs.MythicMob");
        MethodHandle getMobType = mythicMobClass != null
                ? DynamicEventBridge.findAnyVirtual(deathClass, "getMobType", mythicMobClass)
                : null;
        MethodHandle getInternalName = mythicMobClass != null
                ? DynamicEventBridge.findAnyVirtual(mythicMobClass, "getInternalName", String.class)
                : null;

        boolean ok = ctx.bridge().registerEvent(
                id(), cl, "io.lumine.mythic.bukkit.events.MythicMobDeathEvent", true, ev -> {
                    try {
                        Object killerObj = getKiller != null ? getKiller.invoke(ev) : null;
                        if (!(killerObj instanceof Player killer)) {
                            return;
                        }
                        String mobSlug = "";
                        if (getMobType != null && getInternalName != null) {
                            Object mobType = getMobType.invoke(ev);
                            if (mobType != null) {
                                String rawName = (String) getInternalName.invoke(mobType);
                                if (rawName != null && !rawName.isBlank()) {
                                    mobSlug = FeatureRegistry.sanitizeKey(rawName);
                                }
                            }
                        }
                        final String bossCtx = mobSlug.isBlank() ? "mythicmobs" : "boss:" + mobSlug;
                        ctx.runOnPlayerMain(killer, p -> {
                            ctx.tracking().markEngaged(p);
                            ctx.tracking().setPlayerContext(p, bossCtx);
                            ctx.tracking().recordFeature(
                                    p, "mythic_kill", FeatureKind.ADOPTION, "Hạ Boss / Quái MythicMobs");
                            triggers.incrementAndGet();
                        });
                    } catch (Throwable t) {
                        ctx.bridge().warnThrottled(id(), t);
                    }
                }
        );

        return ok
                ? new HookStatus(id(), pluginName(), HookStatus.State.ACTIVE, "MythicMobDeathEvent", 0L)
                : new HookStatus(id(), pluginName(), HookStatus.State.FAILED, "register failed", 0L);
    }

    @Override
    public long triggerCount() {
        return triggers.get();
    }
}
