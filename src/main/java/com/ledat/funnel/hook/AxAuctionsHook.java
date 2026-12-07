package com.ledat.funnel.hook;

import com.ledat.funnel.model.FeatureKind;
import com.ledat.funnel.model.HookStatus;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.lang.invoke.MethodHandle;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Hooks {@code AxAuctions} purchase/sell events for auction adoption and PlayerPoints context.
 */
public final class AxAuctionsHook implements PluginHook {

    private final AtomicLong triggers = new AtomicLong();

    @Override
    public String id() {
        return "ax-auctions";
    }

    @Override
    public String pluginName() {
        return "AxAuctions";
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
        if (wirePlayerEvent(ctx, bridge, cl,
                "com.artillexstudios.axauctions.api.events.AxAuctionsPurchaseEvent", "auctions:purchase")) {
            wired++;
        }
        if (wirePlayerEvent(ctx, bridge, cl,
                "com.artillexstudios.axauctions.api.events.AxAuctionsSellEvent", "auctions:sell")) {
            wired++;
        }

        return wired > 0
                ? new HookStatus(id(), pluginName(), HookStatus.State.ACTIVE, wired + " auction events", 0L)
                : new HookStatus(id(), pluginName(), HookStatus.State.FAILED, "no AxAuctions events wired", 0L);
    }

    private boolean wirePlayerEvent(
            HookContext ctx,
            DynamicEventBridge bridge,
            ClassLoader cl,
            String eventClassName,
            String contextTag
    ) {
        Class<?> evClass = DynamicEventBridge.loadClass(cl, eventClassName);
        MethodHandle getPlayer = DynamicEventBridge.findVirtual(evClass, "getPlayer", Player.class);
        if (getPlayer == null) {
            return false;
        }
        return bridge.registerEvent(id(), cl, eventClassName, true, ev -> {
            try {
                Player player = (Player) getPlayer.invoke(ev);
                ctx.runOnPlayerMain(player, p -> {
                    ctx.tracking().setPlayerContext(p, contextTag);
                    ctx.tracking().recordFeature(p, "auctions", FeatureKind.ADOPTION, "Đấu Giá / Chợ Đen");
                    ctx.tracking().markEngaged(p);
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
