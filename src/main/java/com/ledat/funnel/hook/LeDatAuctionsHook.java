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
import java.lang.reflect.Field;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Hooks {@code LeDatAuctions} browse/listing/claim states and detects seller capacity caps
 * or unclaimed auction payouts at disconnect time.
 */
public final class LeDatAuctionsHook implements PluginHook {

    public static final String FUNNEL_KEY = "ledat_auctions_funnel";
    private static final String HOLDER_CLASS = "org.ledat.auctions.gui.AuctionGuiHolder";
    private static final Set<String> AH_CMDS = Set.of("ah", "auction", "ledatauctions", "auc");

    private record AucSnapshot(int active, int history, int claims) {
    }

    private static final long HIST_POLL_COOLDOWN_MS = 60_000L;

    private final AtomicLong triggers = new AtomicLong();
    private final ConcurrentHashMap<UUID, AucSnapshot> snapshots = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, Long> lastHistPollMs = new ConcurrentHashMap<>();

    private Object auctionService;
    private MethodHandle activeCountMethod;
    private MethodHandle claimCountMethod;
    private MethodHandle remainingCapMethod;
    private MethodHandle historyForMethod;
    private FunnelDef funnelDef;

    @Override
    public String id() {
        return "ledat-auctions";
    }

    @Override
    public String pluginName() {
        return "LeDatAuctions";
    }

    @Override
    public HookStatus install(HookContext ctx) {
        Plugin target = Bukkit.getPluginManager().getPlugin(pluginName());
        if (target == null || !target.isEnabled()) {
            return new HookStatus(id(), pluginName(), HookStatus.State.NOT_INSTALLED, "not enabled", 0L);
        }
        ClassLoader cl = target.getClass().getClassLoader();
        Class<?> pluginClass = DynamicEventBridge.loadClass(cl, "org.ledat.auctions.LeDatAuctionsPlugin");
        Class<?> svcClass = DynamicEventBridge.loadClass(cl, "org.ledat.auctions.service.AuctionService");

        Field svcField = DynamicEventBridge.findField(pluginClass, "auctionService");
        activeCountMethod = DynamicEventBridge.findVirtual(svcClass, "activeCountBySeller", int.class, UUID.class);
        claimCountMethod = DynamicEventBridge.findVirtual(svcClass, "claimCountFor", int.class, UUID.class);
        remainingCapMethod = DynamicEventBridge.findVirtual(svcClass, "remainingListingCapacity", int.class, Player.class);
        historyForMethod = DynamicEventBridge.findVirtual(svcClass, "historyFor", List.class, UUID.class, int.class);

        if (svcField == null || activeCountMethod == null || claimCountMethod == null) {
            return new HookStatus(id(), pluginName(), HookStatus.State.FAILED, "AuctionService mismatch", 0L);
        }

        try {
            auctionService = svcField.get(target);
        } catch (Throwable t) {
            return new HookStatus(id(), pluginName(), HookStatus.State.FAILED, "auctionService field error", 0L);
        }
        if (auctionService == null) {
            return new HookStatus(id(), pluginName(), HookStatus.State.FAILED, "auctionService null", 0L);
        }

        funnelDef = new FunnelDef(
                FUNNEL_KEY,
                "Phễu Đấu Giá (LeDatAuctions)",
                FunnelMode.SESSION,
                Material.GOLD_INGOT,
                List.of(
                        new StepDef(1, "Mở Đấu Giá (/ah)", TriggerType.EXTERNAL, "", List.of(), 0),
                        new StepDef(2, "Đăng bán / Giao dịch AH", TriggerType.EXTERNAL, "", List.of(), 0)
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
                            ctx.tracking().setPlayerContext(p, "auctions:ledatauctions");
                            ctx.tracking().recordStep(p, FUNNEL_KEY, 1, funnelDef);
                            ctx.tracking().markUsedMenuOrCmd(p);
                            triggers.incrementAndGet();
                        });
                    }
                }
        );

        ctx.tracking().registerCommandObserver((player, label) -> {
            if (AH_CMDS.contains(label)) {
                ctx.tracking().setPlayerContext(player, "auctions:ledatauctions");
                ctx.tracking().recordStep(player, FUNNEL_KEY, 1, funnelDef);
                ctx.tracking().markUsedMenuOrCmd(player);
                triggers.incrementAndGet();
            }
        });

        return new HookStatus(id(), pluginName(), HookStatus.State.ACTIVE, "AuctionService + GUI + Friction", 0L);
    }

    @Override
    public void pollOnline(Player player, HookContext ctx) {
        if (auctionService == null || activeCountMethod == null || claimCountMethod == null) {
            return;
        }
        UUID uuid = player.getUniqueId();
        try {
            int active = (int) activeCountMethod.invoke(auctionService, uuid);
            int claims = (int) claimCountMethod.invoke(auctionService, uuid);
            AucSnapshot prev = snapshots.get(uuid);
            int histSize = prev != null ? prev.history() : 0;
            long nowMs = System.currentTimeMillis();
            boolean activeChanged = prev == null || active != prev.active();
            long prevHistMs = lastHistPollMs.getOrDefault(uuid, 0L);
            if (historyForMethod != null && (activeChanged || (nowMs - prevHistMs) >= HIST_POLL_COOLDOWN_MS)) {
                List<?> h = (List<?>) historyForMethod.invoke(auctionService, uuid, 20);
                histSize = h != null ? h.size() : 0;
                if (lastHistPollMs.size() > 2048) {
                    lastHistPollMs.clear();
                }
                lastHistPollMs.put(uuid, nowMs);
            }
            if (remainingCapMethod != null && active > 0) {
                int cap = (int) remainingCapMethod.invoke(auctionService, player);
                if (cap <= 0) {
                    ctx.tracking().recordFeature(player, "friction:auction_cap_hit", FeatureKind.FRICTION,
                            "Đấu giá bị đầy slot đăng bán");
                }
            }
            AucSnapshot next = new AucSnapshot(active, histSize, claims);
            if (snapshots.size() > 2048) {
                snapshots.clear();
            }
            snapshots.put(uuid, next);
            if (prev != null && (active > prev.active() || histSize > prev.history())) {
                ctx.tracking().setPlayerContext(player, "auctions:ledatauctions");
                ctx.tracking().recordFeature(player, "auctions", FeatureKind.ADOPTION, "Đấu giá Auctions");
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
        AucSnapshot snap = snapshots.get(uuid);
        if (snap != null && snap.claims() > 0) {
            ctx.tracking().recordFeature(player, "friction:auction_unclaimed", FeatureKind.FRICTION,
                    "Thoát khi còn đồ AH chưa nhận");
            triggers.incrementAndGet();
        }
        onPlayerQuit(uuid);
    }

    @Override
    public void onPlayerQuit(UUID playerId) {
        snapshots.remove(playerId);
        lastHistPollMs.remove(playerId);
    }

    @Override
    public long triggerCount() {
        return triggers.get();
    }
}
