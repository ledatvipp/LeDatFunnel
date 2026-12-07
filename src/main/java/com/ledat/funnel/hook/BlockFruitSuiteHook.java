package com.ledat.funnel.hook;

import com.ledat.funnel.model.FeatureKind;
import com.ledat.funnel.model.FunnelDef;
import com.ledat.funnel.model.FunnelMode;
import com.ledat.funnel.model.HookStatus;
import com.ledat.funnel.model.StepDef;
import com.ledat.funnel.model.TriggerType;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.lang.invoke.MethodHandle;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Hooks the BlockFruit module stack ({@code BF-Core}, {@code BF-DevilFruit}, {@code BF-RaidAltar})
 * with 15-second event throttling on high-frequency grinding events.
 */
public final class BlockFruitSuiteHook implements PluginHook {

    public static final String FUNNEL_KEY = "bf_core_progression";
    private static final long THROTTLE_MS = 15_000L;
    private static final Set<String> BF_CMDS = Set.of("pvp", "yenbinh", "devilfruit", "bra");

    private final AtomicLong triggers = new AtomicLong();
    private final ConcurrentHashMap<UUID, Long> lastFruitGainMs = new ConcurrentHashMap<>();

    private MethodHandle getHakiPoint;
    private MethodHandle getLogiaPoint;
    private FunnelDef funnelDef;

    @Override
    public String id() {
        return "bf-suite";
    }

    @Override
    public String pluginName() {
        return "BF-Core/Fruit";
    }

    @Override
    public HookStatus install(HookContext ctx) {
        Plugin bfCore = Bukkit.getPluginManager().getPlugin("BF-Core");
        Plugin bfFruit = Bukkit.getPluginManager().getPlugin("BF-DevilFruit");
        Plugin bfRaid = Bukkit.getPluginManager().getPlugin("BF-RaidAltar");
        if (!isEnabled(bfCore) && !isEnabled(bfFruit) && !isEnabled(bfRaid)) {
            return new HookStatus(id(), pluginName(), HookStatus.State.NOT_INSTALLED, "not enabled", 0L);
        }

        funnelDef = new FunnelDef(
                FUNNEL_KEY,
                "Tiến Trình BlockFruit",
                FunnelMode.ONBOARDING,
                Material.BLAZE_POWDER,
                List.of(
                        new StepDef(1, "Cày Trái Ác Quỷ", TriggerType.EXTERNAL, "", List.of(), 0),
                        new StepDef(2, "Mở khóa Haki / Logia", TriggerType.EXTERNAL, "", List.of(), 0),
                        new StepDef(3, "Kích hoạt Raid Altar", TriggerType.EXTERNAL, "", List.of(), 0)
                )
        );
        ctx.tracking().registerDynamicFunnel(funnelDef);

        DynamicEventBridge bridge = ctx.bridge();
        int wired = 0;

        if (isEnabled(bfCore)) {
            ClassLoader cl = bfCore.getClass().getClassLoader();
            Class<?> api = DynamicEventBridge.loadClass(cl, "com.turtle.bfcore.api.BFCoreAPI");
            getHakiPoint = DynamicEventBridge.findStatic(api, "getHakiPoint", double.class, Entity.class);
            getLogiaPoint = DynamicEventBridge.findStatic(api, "getLogiaPoint", double.class, Entity.class);
            if (getHakiPoint != null || getLogiaPoint != null) {
                wired++;
            }
        }

        if (isEnabled(bfFruit)) {
            ClassLoader cl = bfFruit.getClass().getClassLoader();
            Class<?> xpClass = DynamicEventBridge.loadClass(cl, "com.devilfruit.api.event.DevilFruitXpGainEvent");
            MethodHandle xpPlayer = DynamicEventBridge.findVirtual(xpClass, "getPlayer", Player.class);
            if (xpPlayer != null && bridge.registerEvent(
                    id(), cl, "com.devilfruit.api.event.DevilFruitXpGainEvent", true, ev -> {
                        try {
                            Player p = (Player) xpPlayer.invoke(ev);
                            onFruitGrind(p, ctx);
                        } catch (Throwable t) {
                            bridge.warnThrottled(id(), t);
                        }
                    })) {
                wired++;
            }

            Class<?> moneyClass = DynamicEventBridge.loadClass(cl, "com.devilfruit.api.event.DevilFruitMoneyGainEvent");
            MethodHandle moneyPlayer = DynamicEventBridge.findVirtual(moneyClass, "getPlayer", OfflinePlayer.class);
            if (moneyPlayer != null && bridge.registerEvent(
                    id(), cl, "com.devilfruit.api.event.DevilFruitMoneyGainEvent", true, ev -> {
                        try {
                            OfflinePlayer op = (OfflinePlayer) moneyPlayer.invoke(ev);
                            if (op != null && op.isOnline()) {
                                onFruitGrind(op.getPlayer(), ctx);
                            }
                        } catch (Throwable t) {
                            bridge.warnThrottled(id(), t);
                        }
                    })) {
                wired++;
            }
        }

        if (isEnabled(bfRaid)) {
            ClassLoader cl = bfRaid.getClass().getClassLoader();
            Class<?> raidClass = DynamicEventBridge.loadClass(cl, "com.pawlnguyxnn.bfraidaltar.api.event.RaidAltarActivateEvent");
            MethodHandle raidPlayer = DynamicEventBridge.findAnyVirtual(raidClass, "getPlayer", Player.class);
            if (raidPlayer != null && bridge.registerEvent(
                    id(), cl, "com.pawlnguyxnn.bfraidaltar.api.event.RaidAltarActivateEvent", true, ev -> {
                        try {
                            Player player = (Player) raidPlayer.invoke(ev);
                            ctx.runOnPlayerMain(player, p -> {
                                ctx.tracking().setPlayerContext(p, "bf:raid");
                                ctx.tracking().recordFeature(p, "bf_raid", FeatureKind.ADOPTION,
                                        "Kích hoạt Raid Altar (BF)");
                                ctx.tracking().recordStep(p, FUNNEL_KEY, 1, funnelDef);
                                ctx.tracking().recordStep(p, FUNNEL_KEY, 3, funnelDef);
                                ctx.tracking().markEngaged(p);
                                triggers.incrementAndGet();
                            });
                        } catch (Throwable t) {
                            bridge.warnThrottled(id(), t);
                        }
                    })) {
                wired++;
            }
        }

        ctx.tracking().registerCommandObserver((player, label) -> {
            if (BF_CMDS.contains(label)) {
                String tag = ("pvp".equals(label) || "yenbinh".equals(label)) ? "bf:pvp_toggle" : "bf:" + label;
                ctx.tracking().setPlayerContext(player, tag);
                ctx.tracking().markUsedMenuOrCmd(player);
                triggers.incrementAndGet();
            }
        });

        return wired > 0
                ? new HookStatus(id(), pluginName(), HookStatus.State.ACTIVE, wired + " BlockFruit signals", 0L)
                : new HookStatus(id(), pluginName(), HookStatus.State.FAILED, "no BlockFruit APIs wired", 0L);
    }

    private void onFruitGrind(Player player, HookContext ctx) {
        if (player == null || !player.isOnline()) {
            return;
        }
        UUID uuid = player.getUniqueId();
        long now = System.currentTimeMillis();
        Long prev = lastFruitGainMs.get(uuid);
        if (prev != null && (now - prev) < THROTTLE_MS) {
            return;
        }
        if (lastFruitGainMs.size() > 2048) {
            lastFruitGainMs.clear();
        }
        lastFruitGainMs.put(uuid, now);
        ctx.runOnPlayerMain(player, p -> {
            ctx.tracking().setPlayerContext(p, "bf:devilfruit");
            ctx.tracking().recordFeature(p, "bf_devilfruit", FeatureKind.ADOPTION, "Cày Trái Ác Quỷ (BF)");
            ctx.tracking().recordStep(p, FUNNEL_KEY, 1, funnelDef);
            ctx.tracking().markEngaged(p);
            triggers.incrementAndGet();
        });
    }

    @Override
    public void pollOnline(Player player, HookContext ctx) {
        if (getHakiPoint == null && getLogiaPoint == null) {
            return;
        }
        try {
            double haki = getHakiPoint != null ? (double) getHakiPoint.invoke(player) : 0.0;
            double logia = getLogiaPoint != null ? (double) getLogiaPoint.invoke(player) : 0.0;
            if (haki > 0.0 || logia > 0.0) {
                ctx.tracking().recordStep(player, FUNNEL_KEY, 1, funnelDef);
                ctx.tracking().recordStep(player, FUNNEL_KEY, 2, funnelDef);
            }
        } catch (Throwable t) {
            ctx.bridge().warnThrottled(id(), t);
        }
    }

    @Override
    public void onPlayerQuit(UUID playerId) {
        lastFruitGainMs.remove(playerId);
    }

    @Override
    public long triggerCount() {
        return triggers.get();
    }

    private static boolean isEnabled(Plugin p) {
        return p != null && p.isEnabled();
    }
}
