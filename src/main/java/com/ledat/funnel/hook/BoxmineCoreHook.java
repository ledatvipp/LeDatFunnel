package com.ledat.funnel.hook;

import com.ledat.funnel.model.FeatureKind;
import com.ledat.funnel.model.HookStatus;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.lang.invoke.MethodHandle;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Hooks {@code BoxmineCore} gameplay milestones (custom ore mining, pet capture, electric blocks).
 */
public final class BoxmineCoreHook implements PluginHook {

    private final AtomicLong triggers = new AtomicLong();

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

        return wired > 0
                ? new HookStatus(id(), pluginName(), HookStatus.State.ACTIVE, wired + " boxmine events", 0L)
                : new HookStatus(id(), pluginName(), HookStatus.State.FAILED, "events missing", 0L);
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
