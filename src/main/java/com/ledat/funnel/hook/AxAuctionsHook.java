package com.ledat.funnel.hook;

import com.ledat.funnel.core.FeatureRegistry;
import com.ledat.funnel.model.FeatureKind;
import com.ledat.funnel.model.HookStatus;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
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
                "com.artillexstudios.axauctions.api.events.AxAuctionsPurchaseEvent", "auctions:axauctions:buy")) {
            wired++;
        }
        if (wirePlayerEvent(ctx, bridge, cl,
                "com.artillexstudios.axauctions.api.events.AxAuctionsSellEvent", "auctions:axauctions:sell")) {
            wired++;
        }
        if (wirePreSellBlocked(ctx, bridge, cl)) {
            wired++;
        }
        if (wirePrePurchaseBlocked(ctx, bridge, cl)) {
            wired++;
        }

        return wired > 0
                ? new HookStatus(id(), pluginName(), HookStatus.State.ACTIVE, wired + " auction events", 0L)
                : new HookStatus(id(), pluginName(), HookStatus.State.FAILED, "no AxAuctions events wired", 0L);
    }

    private boolean wirePrePurchaseBlocked(HookContext ctx, DynamicEventBridge bridge, ClassLoader cl) {
        String eventFqn = "com.artillexstudios.axauctions.api.events.AxAuctionsPrePurchaseEvent";
        Class<?> evClass = DynamicEventBridge.loadClass(cl, eventFqn);
        MethodHandle getPlayer = DynamicEventBridge.findVirtual(evClass, "getPlayer", Player.class);
        if (getPlayer == null) {
            return false;
        }
        return bridge.registerEvent(id(), cl, eventFqn, false, ev -> {
            if (!(ev instanceof Cancellable c) || !c.isCancelled()) {
                return;
            }
            try {
                Player player = (Player) getPlayer.invoke(ev);
                ctx.runOnPlayerMain(player, p -> {
                    ctx.tracking().setPlayerContext(p, "auction:buy_blocked");
                    ctx.tracking().recordFeature(p, "friction:auction_purchase_blocked", FeatureKind.FRICTION,
                            FeatureRegistry.defaultDisplayName("friction:auction_purchase_blocked"));
                    triggers.incrementAndGet();
                });
            } catch (Throwable t) {
                bridge.warnThrottled(id(), t);
            }
        });
    }

    private boolean wirePreSellBlocked(HookContext ctx, DynamicEventBridge bridge, ClassLoader cl) {
        String eventFqn = "com.artillexstudios.axauctions.api.events.AxAuctionsPreSellEvent";
        Class<?> evClass = DynamicEventBridge.loadClass(cl, eventFqn);
        MethodHandle getPlayer = DynamicEventBridge.findVirtual(evClass, "getPlayer", Player.class);
        if (getPlayer == null) {
            return false;
        }
        // Must receive cancelled events so policy blockers like BM-AuctionPolicy are detected.
        return bridge.registerEvent(id(), cl, eventFqn, false, ev -> {
            if (!(ev instanceof Cancellable c) || !c.isCancelled()) {
                return;
            }
            try {
                Player player = (Player) getPlayer.invoke(ev);
                ctx.runOnPlayerMain(player, p -> {
                    ctx.tracking().setPlayerContext(p, "auction:restricted");
                    ctx.tracking().recordFeature(p, "friction:auction_restricted_item", FeatureKind.FRICTION,
                            FeatureRegistry.defaultDisplayName("friction:auction_restricted_item"));
                    triggers.incrementAndGet();
                });
            } catch (Throwable t) {
                bridge.warnThrottled(id(), t);
            }
        });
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
