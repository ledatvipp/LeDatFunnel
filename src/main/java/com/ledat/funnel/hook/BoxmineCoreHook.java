package com.ledat.funnel.hook;

import com.ledat.funnel.core.FeatureRegistry;
import com.ledat.funnel.model.FeatureKind;
import com.ledat.funnel.model.HookStatus;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.lang.invoke.MethodHandle;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Hooks {@code BoxmineCore} gameplay milestones (custom ore mining, pet capture, electric blocks, rebirth RAM polling).
 */
public final class BoxmineCoreHook implements PluginHook {

    private final AtomicLong triggers = new AtomicLong();
    private final ConcurrentHashMap<UUID, Integer> lastRebirths = new ConcurrentHashMap<>();

    private Object progressManager;
    private MethodHandle isLoadedMethod;
    private MethodHandle rebirthsMethod;

    @Override
    public String id() {
        return "boxmine-core";
    }

    @Override
    public String pluginName() {
        return "BoxmineCore";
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

        if (wireFeatureEvent(ctx, bridge, cl, "dev.duxg.boxminecore.api.BoxmineOreMinedEvent",
                "boxmine_mine", "Đào BoxMine")) {
            wired++;
        }
        if (wireFeatureEvent(ctx, bridge, cl, "dev.duxg.boxminecore.api.BoxminePetCapturedEvent",
                "boxmine_pet", "Bắt Pet BoxMine")) {
            wired++;
        }
        if (wireFeatureEvent(ctx, bridge, cl, "dev.duxg.boxminecore.api.BoxmineElectricBlockPlacedEvent",
                "boxmine_electric", "Đặt khối điện BoxMine")) {
            wired++;
        }

        MethodHandle getPm = DynamicEventBridge.findVirtual(
                target.getClass(), "getProgressManager",
                DynamicEventBridge.loadClass(cl, "dev.duxg.boxminecore.manager.ProgressManager"));
        if (getPm != null) {
            try {
                Object pm = getPm.invoke(target);
                if (pm != null) {
                    MethodHandle loaded = DynamicEventBridge.findVirtual(pm.getClass(), "isLoaded", boolean.class, UUID.class);
                    MethodHandle reb = DynamicEventBridge.findVirtual(pm.getClass(), "rebirths", int.class, UUID.class);
                    if (loaded != null && reb != null) {
                        progressManager = pm;
                        isLoadedMethod = loaded;
                        rebirthsMethod = reb;
                        wired++;
                    }
                }
            } catch (Throwable ignored) {
            }
        }

        return wired > 0
                ? new HookStatus(id(), pluginName(), HookStatus.State.ACTIVE, wired + " boxmine signals", 0L)
                : new HookStatus(id(), pluginName(), HookStatus.State.FAILED, "events missing", 0L);
    }

    @Override
    public void pollOnline(Player player, HookContext ctx) {
        if (progressManager == null || isLoadedMethod == null || rebirthsMethod == null) {
            return;
        }
        try {
            UUID uuid = player.getUniqueId();
            if (!(boolean) isLoadedMethod.invoke(progressManager, uuid)) {
                return;
            }
            int rebirths = (int) rebirthsMethod.invoke(progressManager, uuid);
            Integer prev = lastRebirths.put(uuid, rebirths);
            if (rebirths > 0 && (prev == null || rebirths > prev)) {
                ctx.tracking().recordFeature(player, "boxmine_rebirth", FeatureKind.ADOPTION,
                        FeatureRegistry.defaultDisplayName("boxmine_rebirth"));
                triggers.incrementAndGet();
            }
        } catch (Throwable t) {
            ctx.bridge().warnThrottled(id(), t);
        }
    }

    @Override
    public void onPlayerQuit(Player player, HookContext ctx) {
        if (player != null) {
            lastRebirths.remove(player.getUniqueId());
        }
    }

    @Override
    public long triggerCount() {
        return triggers.get();
    }

    private boolean wireFeatureEvent(
            HookContext ctx,
            DynamicEventBridge bridge,
            ClassLoader cl,
            String eventFqn,
            String featureKey,
            String label
    ) {
        Class<?> evClass = DynamicEventBridge.loadClass(cl, eventFqn);
        MethodHandle getPlayer = DynamicEventBridge.findVirtual(evClass, "getPlayer", Player.class);
        if (getPlayer == null) {
            return false;
        }
        return bridge.registerEvent(id(), cl, eventFqn, true, ev -> {
            try {
                Player player = (Player) getPlayer.invoke(ev);
                ctx.runOnPlayerMain(player, p -> {
                    ctx.tracking().recordFeature(p, featureKey, FeatureKind.ADOPTION, label);
                    ctx.tracking().markEngaged(p);
                    triggers.incrementAndGet();
                });
            } catch (Throwable t) {
                bridge.warnThrottled(id(), t);
            }
        });
    }
}
