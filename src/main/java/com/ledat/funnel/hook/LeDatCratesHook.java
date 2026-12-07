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
 * Hooks {@code LeDatCrates} spins, keys, and GUI openings to measure crate conversion
 * and zero-key friction.
 */
public final class LeDatCratesHook implements PluginHook {

    public static final String FUNNEL_KEY = "ledat_crates_session";
    private static final String HOLDER_CLASS = "org.ledat.leDatCrates.CrateGuiHolder";
    private static final Set<String> CRATE_CMDS = Set.of("crates", "crate");

    private final AtomicLong triggers = new AtomicLong();
    private final ConcurrentHashMap<UUID, Integer> lastSpins = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, Boolean> openedCrate = new ConcurrentHashMap<>();

    private Object crateManager;
    private MethodHandle getTotalSpins;
    private MethodHandle getTotalKeys;
    private FunnelDef funnelDef;

    @Override
    public String id() {
        return "ledat-crates";
    }

    @Override
    public String pluginName() {
        return "LeDatCrates";
    }

    @Override
    public HookStatus install(HookContext ctx) {
        Plugin target = Bukkit.getPluginManager().getPlugin(pluginName());
        if (target == null || !target.isEnabled()) {
            return new HookStatus(id(), pluginName(), HookStatus.State.NOT_INSTALLED, "not enabled", 0L);
        }
        ClassLoader cl = target.getClass().getClassLoader();
        Class<?> pluginClass = DynamicEventBridge.loadClass(cl, "org.ledat.leDatCrates.LeDatCrates");
        Class<?> mgrClass = DynamicEventBridge.loadClass(cl, "org.ledat.leDatCrates.CrateManager");

        MethodHandle getMgr = DynamicEventBridge.findVirtual(pluginClass, "getCrateManager", mgrClass);
        getTotalSpins = DynamicEventBridge.findVirtual(mgrClass, "getTotalSpins", int.class, Player.class);
        getTotalKeys = DynamicEventBridge.findVirtual(mgrClass, "getTotalKeys", int.class, Player.class);
        if (getMgr == null || getTotalSpins == null || getTotalKeys == null) {
            return new HookStatus(id(), pluginName(), HookStatus.State.FAILED, "CrateManager mismatch", 0L);
        }

        try {
            crateManager = getMgr.invoke(target);
        } catch (Throwable t) {
            return new HookStatus(id(), pluginName(), HookStatus.State.FAILED, "crateManager error", 0L);
        }
        if (crateManager == null) {
            return new HookStatus(id(), pluginName(), HookStatus.State.FAILED, "crateManager null", 0L);
        }

        funnelDef = new FunnelDef(
                FUNNEL_KEY,
                "Phễu Mở Hòm (LeDatCrates)",
                FunnelMode.SESSION,
                Material.CHEST,
                List.of(
                        new StepDef(1, "Mở GUI Hòm", TriggerType.EXTERNAL, "", List.of(), 0),
                        new StepDef(2, "Sở hữu Chìa Khóa", TriggerType.EXTERNAL, "", List.of(), 0),
                        new StepDef(3, "Quay Hòm thành công", TriggerType.EXTERNAL, "", List.of(), 0)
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
                        ctx.runOnPlayerMain(player, p -> onOpenGui(p, ctx));
                    }
                }
        );

        ctx.tracking().registerCommandObserver((player, label) -> {
            if (CRATE_CMDS.contains(label)) {
                onOpenGui(player, ctx);
            }
        });

        return new HookStatus(id(), pluginName(), HookStatus.State.ACTIVE, "CrateManager + CrateGuiHolder", 0L);
    }

    private void onOpenGui(Player player, HookContext ctx) {
        try {
            if (openedCrate.size() > 2048) {
                openedCrate.clear();
            }
            openedCrate.put(player.getUniqueId(), Boolean.TRUE);
            int keys = (int) getTotalKeys.invoke(crateManager, player);
            ctx.tracking().setPlayerContext(player, "crates");
            ctx.tracking().recordStep(player, FUNNEL_KEY, 1, funnelDef);
            if (keys > 0) {
                ctx.tracking().recordStep(player, FUNNEL_KEY, 2, funnelDef);
            } else {
                ctx.tracking().recordFeature(player, "friction:crate_no_key", FeatureKind.FRICTION,
                        "Mở GUI hòm nhưng thiếu chìa khóa");
            }
            ctx.tracking().markUsedMenuOrCmd(player);
            triggers.incrementAndGet();
        } catch (Throwable t) {
            ctx.bridge().warnThrottled(id(), t);
        }
    }

    @Override
    public void pollOnline(Player player, HookContext ctx) {
        if (crateManager == null || getTotalSpins == null) {
            return;
        }
        UUID uuid = player.getUniqueId();
        try {
            int spins = (int) getTotalSpins.invoke(crateManager, player);
            int keys = getTotalKeys != null ? (int) getTotalKeys.invoke(crateManager, player) : 0;
            if (keys > 0 && openedCrate.containsKey(uuid)) {
                ctx.tracking().recordStep(player, FUNNEL_KEY, 1, funnelDef);
                ctx.tracking().recordStep(player, FUNNEL_KEY, 2, funnelDef);
            }
            if (lastSpins.size() > 2048) {
                lastSpins.clear();
            }
            Integer prev = lastSpins.put(uuid, spins);
            if (prev != null && spins > prev) {
                ctx.tracking().setPlayerContext(player, "crates");
                ctx.tracking().recordFeature(player, "crates", FeatureKind.ADOPTION, "Mở hòm Crates");
                ctx.tracking().recordStep(player, FUNNEL_KEY, 1, funnelDef);
                ctx.tracking().recordStep(player, FUNNEL_KEY, 2, funnelDef);
                ctx.tracking().recordStep(player, FUNNEL_KEY, 3, funnelDef);
                ctx.tracking().markEngaged(player);
                triggers.incrementAndGet();
            }
        } catch (Throwable t) {
            ctx.bridge().warnThrottled(id(), t);
        }
    }

    @Override
    public void onPlayerQuit(UUID playerId) {
        lastSpins.remove(playerId);
        openedCrate.remove(playerId);
    }

    @Override
    public long triggerCount() {
        return triggers.get();
    }
}
