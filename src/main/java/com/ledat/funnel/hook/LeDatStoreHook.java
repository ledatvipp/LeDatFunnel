package com.ledat.funnel.hook;

import com.ledat.funnel.core.PlayerPdcCodec;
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
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Hooks {@code LeDatStore} session basket and Sepay payment states to trace browse-to-paid conversion
 * and cart/QR drop-off friction.
 */
public final class LeDatStoreHook implements PluginHook {

    public static final String FUNNEL_KEY = "ledat_store_funnel";
    private static final Set<String> STORE_CMDS = Set.of("store", "cuahang", "webstore");

    private final AtomicLong triggers = new AtomicLong();
    private final ConcurrentHashMap<UUID, Boolean> hadBasket = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, Boolean> paidInSession = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, Integer> lastStage = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Boolean> seenTerminalOrders = new ConcurrentHashMap<>();

    private Object sessionService;
    private Object sepayService;
    private MethodHandle getSession;
    private MethodHandle currentCategory;
    private MethodHandle selectedProduct;
    private MethodHandle isBasketEmpty;
    private MethodHandle paymentProcessing;
    private MethodHandle getPendingOrder;
    private MethodHandle orderIdMethod;
    private MethodHandle orderStatusMethod;
    private FunnelDef funnelDef;

    @Override
    public String id() {
        return "ledat-store";
    }

    @Override
    public String pluginName() {
        return "LeDatStore";
    }

    @Override
    public HookStatus install(HookContext ctx) {
        Plugin target = Bukkit.getPluginManager().getPlugin(pluginName());
        if (target == null || !target.isEnabled()) {
            return new HookStatus(id(), pluginName(), HookStatus.State.NOT_INSTALLED, "not enabled", 0L);
        }
        ClassLoader cl = target.getClass().getClassLoader();
        Class<?> pluginClass = DynamicEventBridge.loadClass(cl, "dev.ledat.store.LeDatStorePlugin");
        Class<?> sessSvcClass = DynamicEventBridge.loadClass(cl, "dev.ledat.store.service.StoreSessionService");
        Class<?> sessClass = DynamicEventBridge.loadClass(cl, "dev.ledat.store.model.StoreSession");
        Class<?> sepaySvcClass = DynamicEventBridge.loadClass(cl, "dev.ledat.store.service.sepay.SepayPaymentService");
        Class<?> orderClass = DynamicEventBridge.loadClass(cl, "dev.ledat.store.model.PendingCashOrder");

        MethodHandle getSessSvc = DynamicEventBridge.findVirtual(pluginClass, "sessionService", sessSvcClass);
        MethodHandle getSepaySvc = DynamicEventBridge.findVirtual(pluginClass, "sepayPaymentService", sepaySvcClass);
        getSession = DynamicEventBridge.findVirtual(sessSvcClass, "get", sessClass, UUID.class);
        currentCategory = DynamicEventBridge.findVirtual(sessClass, "currentCategoryId", String.class);
        selectedProduct = DynamicEventBridge.findVirtual(sessClass, "selectedProductKey", String.class);
        isBasketEmpty = DynamicEventBridge.findVirtual(sessClass, "isBasketEmpty", boolean.class);
        paymentProcessing = DynamicEventBridge.findVirtual(sessClass, "paymentProcessing", boolean.class);
        getPendingOrder = DynamicEventBridge.findVirtual(sepaySvcClass, "getPendingOrder", orderClass, UUID.class);
        orderIdMethod = DynamicEventBridge.findVirtual(orderClass, "orderId", String.class);
        orderStatusMethod = DynamicEventBridge.findAnyVirtual(orderClass, "status", Enum.class);

        if (getSessSvc == null || getSession == null || isBasketEmpty == null) {
            return new HookStatus(id(), pluginName(), HookStatus.State.FAILED, "StoreSessionService mismatch", 0L);
        }

        try {
            sessionService = getSessSvc.invoke(target);
            sepayService = getSepaySvc != null ? getSepaySvc.invoke(target) : null;
        } catch (Throwable t) {
            return new HookStatus(id(), pluginName(), HookStatus.State.FAILED, "service lookup error", 0L);
        }
        if (sessionService == null) {
            return new HookStatus(id(), pluginName(), HookStatus.State.FAILED, "sessionService null", 0L);
        }

        funnelDef = new FunnelDef(
                FUNNEL_KEY,
                "Phễu Mua Hàng LeDatStore",
                FunnelMode.SESSION,
                Material.EMERALD_BLOCK,
                List.of(
                        new StepDef(1, "Mở Store (/store)", TriggerType.EXTERNAL, "", List.of(), 0),
                        new StepDef(2, "Xem danh mục / sản phẩm", TriggerType.EXTERNAL, "", List.of(), 0),
                        new StepDef(3, "Thêm vào giỏ hàng", TriggerType.EXTERNAL, "", List.of(), 0),
                        new StepDef(4, "Tạo đơn thanh toán QR", TriggerType.EXTERNAL, "", List.of(), 0),
                        new StepDef(5, "Thanh toán thành công", TriggerType.EXTERNAL, "", List.of(), 0)
                )
        );
        ctx.tracking().registerDynamicFunnel(funnelDef);
        ctx.tracking().registerCommandObserver((player, label) -> {
            if (STORE_CMDS.contains(label)) {
                ctx.tracking().setPlayerContext(player, "shop:ledatstore");
                ctx.tracking().recordFeature(player, "store_browse", FeatureKind.ADOPTION, "Duyệt Store (/store)");
                ctx.tracking().recordStep(player, FUNNEL_KEY, 1, funnelDef);
                ctx.tracking().markUsedMenuOrCmd(player);
                triggers.incrementAndGet();
            }
        });

        return new HookStatus(id(), pluginName(), HookStatus.State.ACTIVE, "StoreSession + Sepay (5 steps)", 0L);
    }

    @Override
    public void pollOnline(Player player, HookContext ctx) {
        if (sessionService == null || getSession == null) {
            return;
        }
        UUID uuid = player.getUniqueId();
        try {
            Object sess = getSession.invoke(sessionService, uuid);
            int stage = 0;
            if (sess != null) {
                stage = 1;
                String cat = currentCategory != null ? (String) currentCategory.invoke(sess) : null;
                String prod = selectedProduct != null ? (String) selectedProduct.invoke(sess) : null;
                if ((cat != null && !cat.isBlank()) || (prod != null && !prod.isBlank())) {
                    stage = 2;
                }
                if (!(boolean) isBasketEmpty.invoke(sess)) {
                    if (hadBasket.size() > 2048) {
                        hadBasket.clear();
                    }
                    hadBasket.put(uuid, Boolean.TRUE);
                    stage = 3;
                }
                if (paymentProcessing != null && (boolean) paymentProcessing.invoke(sess)) {
                    stage = 4;
                }
            }

            if (sepayService != null && getPendingOrder != null && orderStatusMethod != null) {
                Object pending = getPendingOrder.invoke(sepayService, uuid);
                if (pending != null) {
                    Enum<?> status = (Enum<?>) orderStatusMethod.invoke(pending);
                    String oid = orderIdMethod != null ? (String) orderIdMethod.invoke(pending) : "";
                    if (status != null) {
                        switch (status.name()) {
                            case "PENDING" -> stage = Math.max(stage, 4);
                            case "PAID" -> {
                                stage = 5;
                                if (paidInSession.size() > 2048) {
                                    paidInSession.clear();
                                }
                                if (paidInSession.putIfAbsent(uuid, Boolean.TRUE) == null) {
                                    ctx.tracking().updatePlayerProfile(player, PlayerPdcCodec.BIT_PAYER, 0);
                                    ctx.tracking().recordFeature(player, "store_paid", FeatureKind.ADOPTION, "Mua hàng LeDatStore");
                                }
                            }
                            case "EXPIRED" -> recordTerminalFriction(player, oid, "friction:store_qr_expired",
                                    "Đơn QR LeDatStore hết hạn", ctx);
                            case "CANCELLED" -> recordTerminalFriction(player, oid, "friction:store_qr_cancelled",
                                    "Hủy đơn QR LeDatStore", ctx);
                            default -> {
                            }
                        }
                    }
                }
            }

            if (stage > 0) {
                int prevStage = lastStage.getOrDefault(uuid, 0);
                if (stage > prevStage) {
                    if (lastStage.size() > 2048) {
                        lastStage.clear();
                    }
                    lastStage.put(uuid, stage);
                    ctx.tracking().setPlayerContext(player, "shop:ledatstore");
                    ctx.tracking().recordFeature(player, "store_browse", FeatureKind.ADOPTION, "Duyệt Store (/store)");
                    for (int s = 1; s <= stage; s++) {
                        ctx.tracking().recordStep(player, FUNNEL_KEY, s, funnelDef);
                    }
                    triggers.incrementAndGet();
                }
            }
        } catch (Throwable t) {
            ctx.bridge().warnThrottled(id(), t);
        }
    }

    private void recordTerminalFriction(Player player, String orderId, String key, String label, HookContext ctx) {
        String token = (orderId != null && !orderId.isBlank() ? orderId : player.getUniqueId().toString()) + ":" + key;
        if (seenTerminalOrders.size() > 2048) {
            seenTerminalOrders.clear();
        }
        if (seenTerminalOrders.putIfAbsent(token, Boolean.TRUE) == null) {
            ctx.tracking().recordFeature(player, key, FeatureKind.FRICTION, label);
            triggers.incrementAndGet();
        }
    }

    @Override
    public void onPlayerQuit(Player player, HookContext ctx) {
        if (player == null) {
            return;
        }
        UUID uuid = player.getUniqueId();
        if (hadBasket.containsKey(uuid) && !paidInSession.containsKey(uuid)) {
            ctx.tracking().recordFeature(player, "friction:store_cart_abandon", FeatureKind.FRICTION,
                    "Bỏ giỏ hàng Store chưa mua");
            triggers.incrementAndGet();
        }
        onPlayerQuit(uuid);
    }

    @Override
    public void onPlayerQuit(UUID playerId) {
        hadBasket.remove(playerId);
        paidInSession.remove(playerId);
        lastStage.remove(playerId);
    }

    @Override
    public long triggerCount() {
        return triggers.get();
    }
}
