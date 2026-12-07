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
 * Hooks {@code TurtlePet} ({@code com.turtle.turtlepet.api.event.*})
 * for pet equip and evolution engagement.
 */
public final class TurtlePetHook implements PluginHook {

    private final AtomicLong triggers = new AtomicLong();

    @Override
    public String id() {
        return "turtle-pet";
    }

    @Override
    public String pluginName() {
        return "TurtlePet";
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

        Class<?> equipClass = DynamicEventBridge.loadClass(cl, "com.turtle.turtlepet.api.event.PlayerPetEquipEvent");
        MethodHandle equipPlayer = DynamicEventBridge.findAnyVirtual(equipClass, "getPlayer", Player.class);
        MethodHandle isEquipped = DynamicEventBridge.findVirtual(equipClass, "isEquipped", boolean.class);
        if (equipPlayer != null && bridge.registerEvent(
                id(), cl, "com.turtle.turtlepet.api.event.PlayerPetEquipEvent", true, ev -> {
                    try {
                        if (isEquipped != null && !(boolean) isEquipped.invoke(ev)) {
                            return;
                        }
                        Player player = (Player) equipPlayer.invoke(ev);
                        ctx.runOnPlayerMain(player, p -> {
                            ctx.tracking().recordFeature(p, "turtle_pet", FeatureKind.ADOPTION,
                                    FeatureRegistry.defaultDisplayName("turtle_pet"));
                            ctx.tracking().markEngaged(p);
                            triggers.incrementAndGet();
                        });
                    } catch (Throwable t) {
                        bridge.warnThrottled(id(), t);
                    }
                })) {
            wired++;
        }

        Class<?> evolveClass = DynamicEventBridge.loadClass(cl, "com.turtle.turtlepet.api.event.PlayerPetEvolveEvent");
        MethodHandle evolvePlayer = DynamicEventBridge.findAnyVirtual(evolveClass, "getPlayer", Player.class);
        if (evolvePlayer != null && bridge.registerEvent(
                id(), cl, "com.turtle.turtlepet.api.event.PlayerPetEvolveEvent", true, ev -> {
                    try {
                        Player player = (Player) evolvePlayer.invoke(ev);
                        ctx.runOnPlayerMain(player, p -> {
                            ctx.tracking().recordFeature(p, "turtle_pet_evolve", FeatureKind.ADOPTION,
                                    FeatureRegistry.defaultDisplayName("turtle_pet_evolve"));
                            ctx.tracking().markEngaged(p);
                            triggers.incrementAndGet();
                        });
                    } catch (Throwable t) {
                        bridge.warnThrottled(id(), t);
                    }
                })) {
            wired++;
        }

        return wired > 0
                ? new HookStatus(id(), pluginName(), HookStatus.State.ACTIVE, wired + " pet events", 0L)
                : new HookStatus(id(), pluginName(), HookStatus.State.FAILED, "events missing", 0L);
    }

    @Override
    public long triggerCount() {
        return triggers.get();
    }
}
