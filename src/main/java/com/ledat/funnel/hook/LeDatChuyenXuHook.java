package com.ledat.funnel.hook;

import com.ledat.funnel.core.PlayerPdcCodec;
import com.ledat.funnel.model.FeatureKind;
import com.ledat.funnel.model.HookStatus;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.plugin.Plugin;

import java.lang.invoke.MethodHandle;
import java.lang.reflect.Field;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Hooks {@code LeDatChuyenXuLobby} / {@code LeDatChuyenXuBackend} for cluster coin-transfer tracking,
 * backend failure/expiry detection, {@code BIT_PAYER} hydration on target clusters, and {@code topup_funnel} step 5.
 */
public final class LeDatChuyenXuHook implements PluginHook {

    private static final Set<String> CHUYENXU_CMDS = Set.of(
            "transfercoins", "chuyenxushop", "chuyenxu", "transfershop", "cxshop"
    );
    private static final long BACKEND_POLL_INTERVAL_MS = 90_000L;

    private final AtomicLong triggers = new AtomicLong();
    private final AtomicLong lastBackendPollMs = new AtomicLong(0L);
    private final AtomicInteger lastFailedToday = new AtomicInteger(-1);
    private final AtomicInteger lastExpiredToday = new AtomicInteger(-1);
    private final Set<UUID> checkedPlayers = ConcurrentHashMap.newKeySet();

    private volatile boolean isBackend;
    private volatile Object txRepo;
    private volatile String backendServerName;
    private MethodHandle countByStatusToday;
    private MethodHandle playerTotalApplied;

    @Override
    public String id() {
        return "ledat-chuyenxu";
    }

    @Override
    public String pluginName() {
        return "LeDatChuyenXuLobby";
    }

    @Override
    public HookStatus install(HookContext ctx) {
        Plugin target = Bukkit.getPluginManager().getPlugin("LeDatChuyenXuLobby");
        if (target == null || !target.isEnabled()) {
            target = Bukkit.getPluginManager().getPlugin("LeDatChuyenXuBackend");
        }
        if (target == null || !target.isEnabled()) {
            return new HookStatus(id(), pluginName(), HookStatus.State.NOT_INSTALLED, "not enabled", 0L);
        }

        String foundName = target.getName();
        isBackend = "LeDatChuyenXuBackend".equals(foundName);

        ctx.tracking().registerCommandObserver((player, label) -> {
            if (CHUYENXU_CMDS.contains(label)) {
                recordTransferIntent(ctx, player);
            }
        });

        // Catch ChuyenXu GUI opens from NPC/menus when no command is typed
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
                    String cls = holder.getClass().getName();
                    if (cls.startsWith("org.ledat.leDatChuyenXuLobby.")
                            || cls.startsWith("com.ledata.autotopupbanking.service.chuyenxu.")) {
                        ctx.tracking().recordFeature(player, "chuyenxu_gui_open", FeatureKind.ADOPTION, "Mở GUI Chuyển Xu");
                        recordTransferIntent(ctx, player);
                    }
                },
                ctx.plugin(),
                false
        );

        String detail = "Command + GUI + topup funnel step 5";
        if (isBackend) {
            boolean repoOk = initBackendBridge(target);
            detail = repoOk
                    ? "Backend TxRepo (payer + failed/expired sync)"
                    : "Backend Command + PlayerPoints bridge";
        }
        return new HookStatus(id(), foundName, HookStatus.State.ACTIVE, detail, 0L);
    }

    private void recordTransferIntent(HookContext ctx, Player player) {
        ctx.tracking().setPlayerContext(player, "topup:chuyenxu");
        ctx.tracking().recordFeature(player, "chuyenxu", FeatureKind.ADOPTION, "Chuyển Xu (/chuyenxu)");
        ctx.tracking().markEngaged(player);
        if (ctx.tracking().isTrackedFunnel(LeDatTopupHook.FUNNEL_KEY)) {
            ctx.tracking().recordStep(player, LeDatTopupHook.FUNNEL_KEY, 5, null);
        }
        triggers.incrementAndGet();
    }

    private boolean initBackendBridge(Plugin backendPlugin) {
        try {
            Class<?> cls = backendPlugin.getClass();
            Field repoField = cls.getDeclaredField("txRepo");
            Field serverField = cls.getDeclaredField("serverName");
            if (!repoField.trySetAccessible() || !serverField.trySetAccessible()) {
                return false;
            }
            Object repo = repoField.get(backendPlugin);
            Object srv = serverField.get(backendPlugin);
            if (repo == null || srv == null) {
                return false;
            }
            this.txRepo = repo;
            this.backendServerName = String.valueOf(srv);
            Class<?> repoClass = repo.getClass();
            this.countByStatusToday = DynamicEventBridge.findVirtual(
                    repoClass, "countByStatusToday", int.class, String.class, String.class);
            this.playerTotalApplied = DynamicEventBridge.findVirtual(
                    repoClass, "playerTotalAmountApplied", long.class, String.class, UUID.class);
            return this.countByStatusToday != null;
        } catch (Throwable ignored) {
            return false;
        }
    }

    @Override
    public void pollOnline(Player player, HookContext ctx) {
        if (!isBackend || txRepo == null || backendServerName == null || backendServerName.isBlank()) {
            return;
        }
        UUID uuid = player.getUniqueId();

        // Hydrate BIT_PAYER & total ChuyenXu applied once per session on this backend cluster
        if (playerTotalApplied != null && checkedPlayers.size() < 4096 && checkedPlayers.add(uuid)) {
            CompletableFuture.runAsync(() -> {
                try {
                    long applied = (long) playerTotalApplied.invoke(txRepo, backendServerName, uuid);
                    ctx.runOnPlayerMain(uuid, p -> {
                        ctx.tracking().updatePlayerChuyenXuApplied(p, Math.max(0L, applied));
                        if (applied > 0L) {
                            ctx.tracking().updatePlayerProfile(p, PlayerPdcCodec.BIT_PAYER, 0);
                            ctx.tracking().recordFeature(
                                    p, "chuyenxu_received", FeatureKind.ADOPTION, "Nhận Chuyển Xu vào cụm");
                            triggers.incrementAndGet();
                        }
                    });
                } catch (Throwable ignored) {
                }
            });
        }

        // Periodic cluster-wide FAILED / EXPIRED delta check (once every 90s)
        long nowMs = System.currentTimeMillis();
        long prev = lastBackendPollMs.get();
        if ((nowMs - prev) < BACKEND_POLL_INTERVAL_MS || !lastBackendPollMs.compareAndSet(prev, nowMs)) {
            return;
        }
        if (countByStatusToday == null) {
            return;
        }
        CompletableFuture.runAsync(() -> {
            try {
                int failed = (int) countByStatusToday.invoke(txRepo, backendServerName, "FAILED");
                int expired = (int) countByStatusToday.invoke(txRepo, backendServerName, "EXPIRED");
                int prevF = lastFailedToday.getAndSet(failed);
                int prevE = lastExpiredToday.getAndSet(expired);
                boolean failedInc = prevF >= 0 && failed > prevF;
                boolean expiredInc = prevE >= 0 && expired > prevE;
                if (!failedInc && !expiredInc) {
                    return;
                }
                ctx.runOnPlayerMain(uuid, p -> {
                    if (failedInc) {
                        ctx.tracking().recordFeature(
                                p, "friction:chuyenxu_failed", FeatureKind.FRICTION, "Giao dịch Chuyển Xu lỗi");
                        triggers.incrementAndGet();
                    }
                    if (expiredInc) {
                        ctx.tracking().recordFeature(
                                p, "friction:chuyenxu_expired", FeatureKind.FRICTION, "Giao dịch Chuyển Xu hết hạn");
                        triggers.incrementAndGet();
                    }
                });
            } catch (Throwable t) {
                ctx.bridge().warnThrottled(id(), t);
            }
        });
    }

    @Override
    public void onPlayerQuit(UUID playerId) {
        checkedPlayers.remove(playerId);
    }

    @Override
    public long triggerCount() {
        return triggers.get();
    }
}
