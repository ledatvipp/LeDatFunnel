package com.ledat.funnel.hook;

import com.ledat.funnel.model.FeatureKind;
import com.ledat.funnel.model.FunnelDef;
import com.ledat.funnel.model.FunnelMode;
import com.ledat.funnel.model.HookStatus;
import com.ledat.funnel.model.StepDef;
import com.ledat.funnel.model.TriggerType;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.lang.invoke.MethodHandle;
import java.lang.reflect.Field;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Hooks {@code LeDatBlackMarket} snapshot {@code StockBook} purchase counts to measure
 * black market browse-to-buy conversion and window-shopping drop-off friction.
 */
public final class LeDatBlackMarketHook implements PluginHook {

    public static final String FUNNEL_KEY = "blackmarket_funnel";
    private static final Set<String> BM_CMDS = Set.of("blackmarket", "choden", "bm");

    private final AtomicLong triggers = new AtomicLong();
    private final ConcurrentHashMap<UUID, Integer> lastBought = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, Boolean> openedBm = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, Boolean> boughtAny = new ConcurrentHashMap<>();

    private Object marketService;
    private Field snapshotField;
    private MethodHandle snapBook;
    private Field bookLinesField;
    private MethodHandle stockBought;
    private FunnelDef funnelDef;

    @Override
    public String id() {
        return "ledat-blackmarket";
    }

    @Override
    public String pluginName() {
        return "LeDatBlackMarket";
    }

    @Override
    public HookStatus install(HookContext ctx) {
        Plugin target = Bukkit.getPluginManager().getPlugin(pluginName());
        if (target == null || !target.isEnabled()) {
            return new HookStatus(id(), pluginName(), HookStatus.State.NOT_INSTALLED, "not enabled", 0L);
        }
        ClassLoader cl = target.getClass().getClassLoader();
        Class<?> pluginClass = DynamicEventBridge.loadClass(cl, "vn.ledat.blackmarket.BlackMarketPlugin");
        Class<?> svcClass = DynamicEventBridge.loadClass(cl, "vn.ledat.blackmarket.service.MarketService");
        Class<?> snapClass = DynamicEventBridge.loadClass(cl, "vn.ledat.blackmarket.market.MarketSnapshot");
        Class<?> bookClass = DynamicEventBridge.loadClass(cl, "vn.ledat.blackmarket.market.StockBook");

        Field marketField = DynamicEventBridge.findField(pluginClass, "market");
        snapshotField = DynamicEventBridge.findField(svcClass, "snapshot");
        snapBook = DynamicEventBridge.findVirtual(snapClass, "book", bookClass);
        bookLinesField = DynamicEventBridge.findField(bookClass, "lines");
        stockBought = DynamicEventBridge.findVirtual(bookClass, "bought", int.class, String.class, UUID.class);

        if (marketField == null || snapshotField == null || snapBook == null || bookLinesField == null || stockBought == null) {
            return new HookStatus(id(), pluginName(), HookStatus.State.FAILED, "MarketService/StockBook mismatch", 0L);
        }

        try {
            marketService = marketField.get(target);
        } catch (Throwable t) {
            return new HookStatus(id(), pluginName(), HookStatus.State.FAILED, "market field error", 0L);
        }
        if (marketService == null) {
            return new HookStatus(id(), pluginName(), HookStatus.State.FAILED, "marketService null", 0L);
        }

        funnelDef = new FunnelDef(
                FUNNEL_KEY,
                "Phễu Chợ Đen (BlackMarket)",
                FunnelMode.SESSION,
                Material.ENDER_CHEST,
                List.of(
                        new StepDef(1, "Mở Chợ Đen", TriggerType.EXTERNAL, "", List.of(), 0),
                        new StepDef(2, "Mua hàng Chợ Đen", TriggerType.EXTERNAL, "", List.of(), 0)
                )
        );
        ctx.tracking().registerDynamicFunnel(funnelDef);
        ctx.tracking().registerCommandObserver((player, label) -> {
            if (BM_CMDS.contains(label)) {
                UUID uuid = player.getUniqueId();
                if (openedBm.size() > 2048) {
                    openedBm.clear();
                }
                openedBm.put(uuid, Boolean.TRUE);
                ctx.tracking().setPlayerContext(player, "shop:blackmarket");
                ctx.tracking().recordStep(player, FUNNEL_KEY, 1, funnelDef);
                ctx.tracking().markUsedMenuOrCmd(player);
                triggers.incrementAndGet();
            }
        });

        return new HookStatus(id(), pluginName(), HookStatus.State.ACTIVE, "StockBook delta + funnel", 0L);
    }

    @Override
    public void pollOnline(Player player, HookContext ctx) {
        if (marketService == null || snapshotField == null || snapBook == null || bookLinesField == null || stockBought == null) {
            return;
        }
        try {
            Object snapshot = snapshotField.get(marketService);
            if (snapshot == null) {
                return;
            }
            Object book = snapBook.invoke(snapshot);
            if (book == null) {
                return;
            }
            Object rawLines = bookLinesField.get(book);
            if (!(rawLines instanceof Map<?, ?> lines) || lines.isEmpty()) {
                return;
            }
            UUID uuid = player.getUniqueId();
            int total = 0;
            for (Object key : List.copyOf(lines.keySet())) {
                if (key instanceof String offerId) {
                    total += (int) stockBought.invoke(book, offerId, uuid);
                }
            }
            if (lastBought.size() > 2048) {
                lastBought.clear();
            }
            Integer prev = lastBought.put(uuid, total);
            if (prev != null && total > prev) {
                if (boughtAny.size() > 2048) {
                    boughtAny.clear();
                }
                boughtAny.put(uuid, Boolean.TRUE);
                ctx.tracking().setPlayerContext(player, "shop:blackmarket");
                ctx.tracking().recordFeature(player, "blackmarket", FeatureKind.ADOPTION, "Mua Chợ Đen (BlackMarket)");
                ctx.tracking().recordStep(player, FUNNEL_KEY, 1, funnelDef);
                ctx.tracking().recordStep(player, FUNNEL_KEY, 2, funnelDef);
                ctx.tracking().markUsedMenuOrCmd(player);
                triggers.incrementAndGet();
            }
        } catch (Throwable t) {
            ctx.bridge().warnThrottled(id(), t);
        }
    }

    @Override
    public void onPlayerQuit(Player player, HookContext ctx) {
        if (player == null) {
            return;
        }
        UUID uuid = player.getUniqueId();
        if (openedBm.containsKey(uuid) && !boughtAny.containsKey(uuid)) {
            ctx.tracking().recordFeature(player, "friction:blackmarket_no_buy", FeatureKind.FRICTION,
                    "Xem Chợ Đen nhưng không mua");
            triggers.incrementAndGet();
        }
        onPlayerQuit(uuid);
    }

    @Override
    public void onPlayerQuit(UUID playerId) {
        lastBought.remove(playerId);
        openedBm.remove(playerId);
        boughtAny.remove(playerId);
    }

    @Override
    public long triggerCount() {
        return triggers.get();
    }
}
