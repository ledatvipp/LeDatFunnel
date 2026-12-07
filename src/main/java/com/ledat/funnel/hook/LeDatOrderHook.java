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
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.plugin.Plugin;

import java.lang.invoke.MethodHandle;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Hooks {@code LeDatOrder} GUI opens and order creation deltas for marketplace demand tracking.
 */
public final class LeDatOrderHook implements PluginHook {

    public static final String FUNNEL_KEY = "ledat_order_funnel";
    private static final String HOLDER_CLASS = "org.nexus.leDatOrder.gui.holders.GUIHolder";
    private static final Set<String> ORDER_CMDS = Set.of("order", "orders", "dathang");

    private final AtomicLong triggers = new AtomicLong();
    private final ConcurrentHashMap<UUID, Integer> lastOrderCount = new ConcurrentHashMap<>();

    private Object orderManager;
    private MethodHandle getOrdersByPlayer;
    private FunnelDef funnelDef;

    @Override
    public String id() {
        return "ledat-order";
    }

    @Override
    public String pluginName() {
        return "LeDatOrder";
    }

    @Override
    public HookStatus install(HookContext ctx) {
        Plugin target = Bukkit.getPluginManager().getPlugin(pluginName());
        if (target == null || !target.isEnabled()) {
            return new HookStatus(id(), pluginName(), HookStatus.State.NOT_INSTALLED, "not enabled", 0L);
        }
        ClassLoader cl = target.getClass().getClassLoader();
        Class<?> pluginClass = DynamicEventBridge.loadClass(cl, "org.nexus.leDatOrder.LeDatOrder");
        Class<?> mgrClass = DynamicEventBridge.loadClass(cl, "org.nexus.leDatOrder.managers.OrderManager");

        MethodHandle getMgr = DynamicEventBridge.findVirtual(pluginClass, "getOrderManager", mgrClass);
        getOrdersByPlayer = DynamicEventBridge.findVirtual(mgrClass, "getOrdersByPlayer", List.class, UUID.class);
        if (getMgr == null || getOrdersByPlayer == null) {
            return new HookStatus(id(), pluginName(), HookStatus.State.FAILED, "OrderManager mismatch", 0L);
        }

        try {
            orderManager = getMgr.invoke(target);
        } catch (Throwable t) {
            return new HookStatus(id(), pluginName(), HookStatus.State.FAILED, "orderManager error", 0L);
        }
        if (orderManager == null) {
            return new HookStatus(id(), pluginName(), HookStatus.State.FAILED, "orderManager null", 0L);
        }

        funnelDef = new FunnelDef(
                FUNNEL_KEY,
                "Phễu Đặt Hàng (LeDatOrder)",
                FunnelMode.SESSION,
                Material.PAPER,
                List.of(
                        new StepDef(1, "Mở Chợ Đặt Hàng", TriggerType.EXTERNAL, "", List.of(), 0),
                        new StepDef(2, "Tạo đơn đặt hàng", TriggerType.EXTERNAL, "", List.of(), 0)
                )
        );
        ctx.tracking().registerDynamicFunnel(funnelDef);

        ctx.bridge().registerEvent(
                id(), InventoryOpenEvent.class.getClassLoader(), InventoryOpenEvent.class.getName(), true, ev -> {
                    if (!(ev instanceof InventoryOpenEvent openEv) || !(openEv.getPlayer() instanceof Player player)) {
                        return;
                    }
                    var holder = openEv.getInventory().getHolder();
                    if (holder != null && HOLDER_CLASS.equals(holder.getClass().getName())) {
                        ctx.runOnPlayerMain(player, p -> {
                            ctx.tracking().setPlayerContext(p, "order:ledatorder");
                            ctx.tracking().recordStep(p, FUNNEL_KEY, 1, funnelDef);
                            ctx.tracking().markUsedMenuOrCmd(p);
                            triggers.incrementAndGet();
                        });
                    }
                }
        );

        ctx.tracking().registerCommandObserver((player, label) -> {
            if (ORDER_CMDS.contains(label)) {
                ctx.tracking().setPlayerContext(player, "order:ledatorder");
                ctx.tracking().recordStep(player, FUNNEL_KEY, 1, funnelDef);
                ctx.tracking().markUsedMenuOrCmd(player);
                triggers.incrementAndGet();
            }
        });

        return new HookStatus(id(), pluginName(), HookStatus.State.ACTIVE, "OrderManager + GUIHolder", 0L);
    }

    @Override
    public void pollOnline(Player player, HookContext ctx) {
        if (orderManager == null || getOrdersByPlayer == null) {
            return;
        }
        try {
            List<?> orders = (List<?>) getOrdersByPlayer.invoke(orderManager, player.getUniqueId());
            int count = orders != null ? orders.size() : 0;
            if (lastOrderCount.size() > 2048) {
                lastOrderCount.clear();
            }
            Integer prev = lastOrderCount.put(player.getUniqueId(), count);
            if (prev != null && count > prev) {
                ctx.tracking().setPlayerContext(player, "order:create");
                ctx.tracking().recordFeature(player, "orders", FeatureKind.ADOPTION, "Đặt hàng LeDatOrder");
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
    public void onPlayerQuit(UUID playerId) {
        lastOrderCount.remove(playerId);
    }

    @Override
    public long triggerCount() {
        return triggers.get();
    }
}
