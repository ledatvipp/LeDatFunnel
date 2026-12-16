package com.ledat.funnel.hook;

import com.ledat.funnel.model.FeatureKind;
import com.ledat.funnel.model.HookStatus;
import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;

import java.lang.invoke.MethodHandle;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Hooks {@code LeDatShop} buy/sell events for shop engagement and PlayerPoints breadcrumb context.
 */
public final class LeDatShopHook implements PluginHook {

    private final AtomicLong triggers = new AtomicLong();

    @Override
    public String id() {
        return "ledat-shop";
    }

    @Override
    public String pluginName() {
        return "LeDatShop";
    }

    @Override
    public HookStatus install(HookContext ctx) {
        Plugin target = Bukkit.getPluginManager().getPlugin(pluginName());
        if (target == null || !target.isEnabled()) {
            return new HookStatus(id(), pluginName(), HookStatus.State.NOT_INSTALLED, "not enabled", 0L);
        }
        ClassLoader cl = target.getClass().getClassLoader();
        DynamicEventBridge bridge = ctx.bridge();

        Class<?> buyClass = DynamicEventBridge.loadClass(cl, "org.ledat.leDatShop.api.event.ShopBuyEvent");
        Class<?> sellClass = DynamicEventBridge.loadClass(cl, "org.ledat.leDatShop.api.event.ShopSellEvent");
        MethodHandle buyPlayerId = DynamicEventBridge.findVirtual(buyClass, "getPlayerId", UUID.class);
        MethodHandle buyCategoryId = DynamicEventBridge.findVirtual(buyClass, "getCategoryId", String.class);
        MethodHandle buyEconType = DynamicEventBridge.findVirtual(buyClass, "getEconomyType", String.class);
        MethodHandle buyTotalPrice = DynamicEventBridge.findVirtual(buyClass, "getTotalPrice", double.class);
        MethodHandle sellPlayerId = DynamicEventBridge.findVirtual(sellClass, "getPlayerId", UUID.class);

        int wired = 0;
        if (buyPlayerId != null && bridge.registerEvent(
                id(), cl, "org.ledat.leDatShop.api.event.ShopBuyEvent", true, ev -> {
                    try {
                        UUID uuid = (UUID) buyPlayerId.invoke(ev);
                        String category = buyCategoryId != null ? (String) buyCategoryId.invoke(ev) : "";
                        String econType = buyEconType != null ? (String) buyEconType.invoke(ev) : "";
                        double price = buyTotalPrice != null ? (double) buyTotalPrice.invoke(ev) : 0.0;
                        String cleanCat = category != null ? category.trim() : "";
                        String ctxTag = !cleanCat.isBlank()
                                ? "shop:" + cleanCat
                                : "shop:buy";
                        boolean pointsShop = econType != null && (econType.toLowerCase().contains("point")
                                || econType.toLowerCase().contains("xu")
                                || econType.toLowerCase().contains("pp"));
                        ctx.runOnPlayerMain(uuid, p -> {
                            ctx.tracking().setPlayerContext(p, pointsShop && price > 0 ? "shop_pp:" + cleanCat : ctxTag);
                            ctx.tracking().recordFeature(p, "shop", FeatureKind.ADOPTION, "Mua/Bán Shop");
                            ctx.tracking().markEngaged(p);
                            triggers.incrementAndGet();
                        });
                    } catch (Throwable t) {
                        bridge.warnThrottled(id(), t);
                    }
                })) {
            wired++;
        }

        if (sellPlayerId != null && bridge.registerEvent(
                id(), cl, "org.ledat.leDatShop.api.event.ShopSellEvent", true, ev -> {
                    try {
                        UUID uuid = (UUID) sellPlayerId.invoke(ev);
                        ctx.runOnPlayerMain(uuid, p -> {
                            ctx.tracking().setPlayerContext(p, "shop:sell");
                            ctx.tracking().recordFeature(p, "shop", FeatureKind.ADOPTION, "Mua/Bán Shop");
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
                ? new HookStatus(id(), pluginName(), HookStatus.State.ACTIVE, wired + " shop events", 0L)
                : new HookStatus(id(), pluginName(), HookStatus.State.FAILED, "no LeDatShop events wired", 0L);
    }

    @Override
    public long triggerCount() {
        return triggers.get();
    }
}
