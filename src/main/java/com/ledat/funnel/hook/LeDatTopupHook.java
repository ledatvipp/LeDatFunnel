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
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.plugin.Plugin;

import java.lang.invoke.MethodHandle;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Hooks {@code LeDatTopup} ({@code AutoTopupBankingApi}) to track the 5-step topup conversion funnel,
 * payment drop-off friction (expired/cancelled/underpaid), referral attribution, and MONETIZATION/ACQUISITION segments.
 */
public final class LeDatTopupHook implements PluginHook {

    public static final String FUNNEL_KEY = "topup_funnel";
    private static final long POLL_COOLDOWN_MS = 60_000L;
    private static final Set<String> TOPUP_CMDS = Set.of("topup", "nap", "napthe", "naptien", "donate");

    private final AtomicLong triggers = new AtomicLong();
    private final ConcurrentHashMap<UUID, Long> lastPollMs = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, Boolean> touchedTopup = new ConcurrentHashMap<>();

    private HookContext savedCtx;
    private FunnelDef funnelDef;
    private Class<?> apiClass;
    private volatile Object cachedApi;
    private MethodHandle getPlayerSummary;
    private MethodHandle getReferrer;
    private MethodHandle getLatestPendingView;
    private MethodHandle summaryLifetime;
    private MethodHandle summaryMonthTotal;
    private MethodHandle summaryStreak;
    private MethodHandle summaryComebackConsumed;
    private MethodHandle pendingStatus;
    private MethodHandle pendingCouponCode;
    private MethodHandle guiHolderGetType;

    @Override
    public String id() {
        return "ledat-topup";
    }

    @Override
    public String pluginName() {
        return "LeDatTopup";
    }

    @Override
    public HookStatus install(HookContext ctx) {
        this.savedCtx = ctx;
        Plugin target = Bukkit.getPluginManager().getPlugin(pluginName());
        if (target == null || !target.isEnabled()) {
            return new HookStatus(id(), pluginName(), HookStatus.State.NOT_INSTALLED, "not enabled", 0L);
        }
        ClassLoader cl = target.getClass().getClassLoader();
        apiClass = DynamicEventBridge.loadClass(cl, "com.ledata.autotopupbanking.api.AutoTopupBankingApi");
        Class<?> summaryClass = DynamicEventBridge.loadClass(cl, "com.ledata.autotopupbanking.api.PlayerSummary");
        Class<?> pendingViewClass = DynamicEventBridge.loadClass(cl, "com.ledata.autotopupbanking.api.PendingView");

        Class<?> guiHolderClass = DynamicEventBridge.loadClass(cl, "com.ledata.autotopupbanking.gui.GuiHolder");
        Class<?> guiTypeClass = DynamicEventBridge.loadClass(cl, "com.ledata.autotopupbanking.gui.GuiType");

        getPlayerSummary = DynamicEventBridge.findVirtual(apiClass, "getPlayerSummary", CompletableFuture.class, UUID.class);
        getReferrer = DynamicEventBridge.findVirtual(apiClass, "getReferrer", CompletableFuture.class, UUID.class);
        getLatestPendingView = DynamicEventBridge.findVirtual(apiClass, "getLatestPendingView", CompletableFuture.class, UUID.class);
        summaryLifetime = DynamicEventBridge.findVirtual(summaryClass, "lifetimeTotal", long.class);
        summaryMonthTotal = DynamicEventBridge.findVirtual(summaryClass, "monthTotal", long.class);
        summaryStreak = DynamicEventBridge.findVirtual(summaryClass, "streakCount", int.class);
        summaryComebackConsumed = DynamicEventBridge.findVirtual(summaryClass, "comebackConsumed", boolean.class);
        pendingStatus = DynamicEventBridge.findAnyVirtual(pendingViewClass, "status", Enum.class);
        pendingCouponCode = DynamicEventBridge.findVirtual(pendingViewClass, "couponCode", String.class);
        guiHolderGetType = guiHolderClass != null && guiTypeClass != null
                ? DynamicEventBridge.findAnyVirtual(guiHolderClass, "getType", guiTypeClass)
                : null;

        if (apiClass == null || getPlayerSummary == null || summaryLifetime == null) {
            return new HookStatus(id(), pluginName(), HookStatus.State.FAILED, "AutoTopupBankingApi mismatch", 0L);
        }

        funnelDef = new FunnelDef(
                FUNNEL_KEY,
                "Phễu Nạp Xu (Topup)",
                FunnelMode.SESSION,
                Material.EMERALD,
                List.of(
                        new StepDef(1, "Mở menu Nạp (/topup)", TriggerType.EXTERNAL, "", List.of(), 0),
                        new StepDef(2, "Tạo đơn / Chờ QR thanh toán", TriggerType.EXTERNAL, "", List.of(), 0),
                        new StepDef(3, "Thanh toán thành công (PAID)", TriggerType.EXTERNAL, "", List.of(), 0),
                        new StepDef(4, "Nạp lặp lại / Comeback", TriggerType.EXTERNAL, "", List.of(), 0),
                        new StepDef(5, "Chuyển xu sang cụm", TriggerType.EXTERNAL, "", List.of(), 0)
                )
        );
        ctx.tracking().registerDynamicFunnel(funnelDef);
        ctx.tracking().registerCommandObserver((player, label) -> {
            if (TOPUP_CMDS.contains(label)) {
                touchedTopup.put(player.getUniqueId(), Boolean.TRUE);
                ctx.tracking().setPlayerContext(player, "topup:banking");
                ctx.tracking().recordFeature(player, "topup_open", FeatureKind.ADOPTION, "Mở menu Nạp (/topup)");
                ctx.tracking().recordStep(player, FUNNEL_KEY, 1, funnelDef);
                lastPollMs.remove(player.getUniqueId());
                triggers.incrementAndGet();
            }
        });

        // Observe Topup / Card / ChuyenXu GUI clicks (e.g. opened via NPC or menu without command)
        Bukkit.getPluginManager().registerEvent(
                InventoryClickEvent.class,
                new Listener() {
                },
                EventPriority.MONITOR,
                (listener, rawEvent) -> {
                    if (!(rawEvent instanceof InventoryClickEvent ev)) {
                        return;
                    }
                    if (!(ev.getWhoClicked() instanceof Player player)) {
                        return;
                    }
                    InventoryHolder holder = ev.getView().getTopInventory().getHolder();
                    if (holder == null) {
                        return;
                    }
                    String holderName = holder.getClass().getName();
                    if (!holderName.startsWith("com.ledata.autotopupbanking.")) {
                        return;
                    }
                    String guiTag = "";
                    if (guiHolderGetType != null) {
                        try {
                            Object gType = guiHolderGetType.invoke(holder);
                            if (gType != null) {
                                guiTag = gType.toString().toUpperCase(Locale.ROOT);
                            }
                        } catch (Throwable ignored) {
                        }
                    }
                    touchedTopup.put(player.getUniqueId(), Boolean.TRUE);
                    ctx.tracking().recordFeature(player, "topup_open", FeatureKind.ADOPTION, "Mở menu Nạp (/topup)");
                    ctx.tracking().recordStep(player, FUNNEL_KEY, 1, funnelDef);
                    if (guiTag.contains("CARD")) {
                        ctx.tracking().setPlayerContext(player, "topup:card");
                        ctx.tracking().recordFeature(player, "topup_card", FeatureKind.ADOPTION, "Nạp thẻ cào (/topup)");
                    } else if (guiTag.contains("TRANSFER") || guiTag.contains("CHUYENXU")) {
                        ctx.tracking().setPlayerContext(player, "topup:chuyenxu");
                        ctx.tracking().recordFeature(player, "chuyenxu_gui_open", FeatureKind.ADOPTION, "Mở GUI Chuyển Xu");
                        ctx.tracking().recordStep(player, FUNNEL_KEY, 5, funnelDef);
                    } else {
                        ctx.tracking().setPlayerContext(player, "topup:banking");
                    }
                    triggers.incrementAndGet();
                },
                ctx.plugin(),
                false
        );

        return new HookStatus(id(), pluginName(), HookStatus.State.ACTIVE, "AutoTopupBankingApi (GUI + Card/Bank + Comeback)", 0L);
    }

    @Override
    @SuppressWarnings("unchecked")
    public void pollOnline(Player player, HookContext ctx) {
        if (apiClass == null || getPlayerSummary == null) {
            return;
        }
        UUID uuid = player.getUniqueId();
        long nowMs = System.currentTimeMillis();
        Long prev = lastPollMs.get(uuid);
        if (prev != null && (nowMs - prev) < POLL_COOLDOWN_MS) {
            return;
        }
        if (lastPollMs.size() > 2048) {
            lastPollMs.clear();
        }
        lastPollMs.put(uuid, nowMs);

        Object api = cachedApi;
        if (api == null) {
            api = Bukkit.getServicesManager().load(apiClass);
            if (api == null) {
                return;
            }
            cachedApi = api;
        }

        try {
            CompletableFuture<Optional<Object>> sumFuture = (CompletableFuture<Optional<Object>>) getPlayerSummary.invoke(api, uuid);
            if (sumFuture != null) {
                sumFuture.whenComplete((opt, err) -> {
                    if (err == null && opt != null && opt.isPresent()) {
                        handleSummary(uuid, opt.get(), ctx);
                    }
                });
            }
            if (getReferrer != null) {
                CompletableFuture<Optional<Object>> refFuture = (CompletableFuture<Optional<Object>>) getReferrer.invoke(api, uuid);
                if (refFuture != null) {
                    refFuture.whenComplete((opt, err) -> {
                        if (err == null && opt != null && opt.isPresent()) {
                            ctx.runOnPlayerMain(uuid, p -> {
                                ctx.tracking().updatePlayerProfile(p, PlayerPdcCodec.BIT_REFERRED, 0);
                                ctx.tracking().recordFeature(p, "topup_referral", FeatureKind.ADOPTION, "Liên kết giới thiệu Nạp");
                                triggers.incrementAndGet();
                            });
                        }
                    });
                }
            }
            if (touchedTopup.containsKey(uuid) && getLatestPendingView != null && pendingStatus != null) {
                CompletableFuture<Optional<Object>> pendFuture = (CompletableFuture<Optional<Object>>) getLatestPendingView.invoke(api, uuid);
                if (pendFuture != null) {
                    pendFuture.whenComplete((opt, err) -> {
                        if (err == null && opt != null && opt.isPresent()) {
                            handlePending(uuid, opt.get(), ctx);
                        }
                    });
                }
            }
        } catch (Throwable t) {
            ctx.bridge().warnThrottled(id(), t);
        }
    }

    private void handleSummary(UUID uuid, Object summary, HookContext ctx) {
        try {
            long lifetime = (long) summaryLifetime.invoke(summary);
            long monthTotal = summaryMonthTotal != null ? (long) summaryMonthTotal.invoke(summary) : 0L;
            int streak = summaryStreak != null ? (int) summaryStreak.invoke(summary) : 0;
            boolean comebackConsumed = summaryComebackConsumed != null && (boolean) summaryComebackConsumed.invoke(summary);
            if (lifetime <= 0L && monthTotal <= 0L) {
                return;
            }
            int flags = PlayerPdcCodec.BIT_PAYER | (streak > 1 ? PlayerPdcCodec.BIT_REPEAT_PAYER : 0);
            ctx.runOnPlayerMain(uuid, p -> {
                ctx.tracking().updatePlayerProfile(p, flags, 0);
                ctx.tracking().recordFeature(p, "topup_paid", FeatureKind.ADOPTION, "Nạp thành công (Topup)");
                ctx.tracking().recordStep(p, FUNNEL_KEY, 3, funnelDef);
                if (streak > 1) {
                    ctx.tracking().recordStep(p, FUNNEL_KEY, 4, funnelDef);
                }
                if (comebackConsumed) {
                    ctx.tracking().recordFeature(p, "topup_comeback", FeatureKind.ADOPTION, "Ưu đãi Comeback Topup");
                }
                triggers.incrementAndGet();
            });
        } catch (Throwable t) {
            if (savedCtx != null) {
                savedCtx.bridge().warnThrottled(id(), t);
            }
        }
    }

    private void handlePending(UUID uuid, Object pendingView, HookContext ctx) {
        try {
            Enum<?> status = (Enum<?>) pendingStatus.invoke(pendingView);
            if (status == null) {
                return;
            }
            String couponCode = pendingCouponCode != null ? (String) pendingCouponCode.invoke(pendingView) : null;
            boolean hasCoupon = couponCode != null && !couponCode.isBlank();
            String name = status.name();
            ctx.runOnPlayerMain(uuid, p -> {
                if (hasCoupon) {
                    ctx.tracking().recordFeature(p, "topup_coupon", FeatureKind.ADOPTION, "Áp dụng Coupon nạp xu");
                }
                switch (name) {
                    case "PENDING" -> {
                        ctx.tracking().recordStep(p, FUNNEL_KEY, 2, funnelDef);
                        triggers.incrementAndGet();
                    }
                    case "PAID" -> {
                        ctx.tracking().updatePlayerProfile(p, PlayerPdcCodec.BIT_PAYER, 0);
                        ctx.tracking().recordStep(p, FUNNEL_KEY, 3, funnelDef);
                        touchedTopup.remove(uuid);
                        triggers.incrementAndGet();
                    }
                    case "EXPIRED" -> {
                        ctx.tracking().recordFeature(p, "friction:topup_expired", FeatureKind.FRICTION, "Đơn nạp hết hạn (Chưa thanh toán)");
                        touchedTopup.remove(uuid);
                        triggers.incrementAndGet();
                    }
                    case "CANCELLED" -> {
                        ctx.tracking().recordFeature(p, "friction:topup_cancelled", FeatureKind.FRICTION, "Hủy đơn nạp");
                        touchedTopup.remove(uuid);
                        triggers.incrementAndGet();
                    }
                    case "UNDERPAID" -> {
                        ctx.tracking().recordFeature(p, "friction:topup_underpaid", FeatureKind.FRICTION, "Chuyển khoản thiếu tiền nạp");
                        touchedTopup.remove(uuid);
                        triggers.incrementAndGet();
                    }
                    default -> {
                    }
                }
            });
        } catch (Throwable t) {
            if (savedCtx != null) {
                savedCtx.bridge().warnThrottled(id(), t);
            }
        }
    }

    @Override
    public void onPlayerQuit(UUID playerId) {
        lastPollMs.remove(playerId);
        touchedTopup.remove(playerId);
    }

    @Override
    public long triggerCount() {
        return triggers.get();
    }
}
