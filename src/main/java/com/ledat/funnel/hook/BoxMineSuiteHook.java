package com.ledat.funnel.hook;

import com.ledat.funnel.core.FeatureRegistry;
import com.ledat.funnel.model.FeatureKind;
import com.ledat.funnel.model.HookStatus;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.plugin.Plugin;

import java.lang.invoke.MethodHandle;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Hooks MineRua BoxMine ecosystem addons ({@code BM-Charms}, {@code BM-Enchant}, {@code BM-WishingWell},
 * {@code BM-BossSoul}, {@code BM-Miner}, {@code RozenVault}) via verified InventoryHolders, RAM stores, and commands.
 */
public final class BoxMineSuiteHook implements PluginHook {

    private final AtomicLong triggers = new AtomicLong();
    private final ConcurrentHashMap<UUID, Integer> lastCharmCounts = new ConcurrentHashMap<>();

    private Class<?> enchantSessionClass;
    private Class<?> wishingWellHolderClass;
    private Class<?> rozenVaultHolderClass;
    private Object charmStore;
    private MethodHandle charmTotalCount;

    @Override
    public String id() {
        return "boxmine-suite";
    }

    @Override
    public String pluginName() {
        return "BM-Charms/Enchant/Well/Vault";
    }

    @Override
    public HookStatus install(HookContext ctx) {
        int wired = 0;

        Plugin ench = Bukkit.getPluginManager().getPlugin("BM-Enchant");
        if (ench != null && ench.isEnabled()) {
            enchantSessionClass = DynamicEventBridge.loadClass(
                    ench.getClass().getClassLoader(), "me.bm.bmenchant.gui.MenuSession");
            if (enchantSessionClass != null) {
                wired++;
            }
        }

        Plugin well = Bukkit.getPluginManager().getPlugin("BM-WishingWell");
        if (well != null && well.isEnabled()) {
            wishingWellHolderClass = DynamicEventBridge.loadClass(
                    well.getClass().getClassLoader(), "com.mineturtle.bmwishingwell.ui.Menu$Holder");
            if (wishingWellHolderClass != null) {
                wired++;
            }
        }

        Plugin vault = Bukkit.getPluginManager().getPlugin("RozenVault");
        if (vault != null && vault.isEnabled()) {
            rozenVaultHolderClass = DynamicEventBridge.loadClass(
                    vault.getClass().getClassLoader(), "dev.rozen.vault.VaultHolder");
            if (rozenVaultHolderClass != null) {
                wired++;
            }
        }

        Plugin charms = Bukkit.getPluginManager().getPlugin("BM-Charms");
        if (charms != null && charms.isEnabled()) {
            ClassLoader cl = charms.getClass().getClassLoader();
            Class<?> storeClass = DynamicEventBridge.loadClass(cl, "dev.boxmine.charms.CharmDataStore");
            MethodHandle getStore = DynamicEventBridge.findVirtual(charms.getClass(), "store", storeClass);
            if (getStore != null && storeClass != null) {
                try {
                    Object storeObj = getStore.invoke(charms);
                    MethodHandle total = DynamicEventBridge.findVirtual(storeClass, "totalCount", int.class, UUID.class);
                    if (storeObj != null && total != null) {
                        charmStore = storeObj;
                        charmTotalCount = total;
                        wired++;
                    }
                } catch (Throwable ignored) {
                }
            }
        }

        boolean hasBossSoul = isEnabled("BM-BossSoul");
        boolean hasMiner = isEnabled("BM-Miner");
        if (hasBossSoul) wired++;
        if (hasMiner) wired++;

        if (wired == 0) {
            return new HookStatus(id(), pluginName(), HookStatus.State.NOT_INSTALLED, "not enabled", 0L);
        }

        if (enchantSessionClass != null || wishingWellHolderClass != null || rozenVaultHolderClass != null) {
            Bukkit.getPluginManager().registerEvent(
                    InventoryOpenEvent.class,
                    new Listener() {
                    },
                    EventPriority.MONITOR,
                    (listener, raw) -> {
                        if (!(raw instanceof InventoryOpenEvent ev) || !(ev.getPlayer() instanceof Player player)) {
                            return;
                        }
                        Object holder = ev.getInventory().getHolder();
                        if (holder == null) {
                            return;
                        }
                        if (enchantSessionClass != null && enchantSessionClass.isInstance(holder)) {
                            trackAdoption(ctx, player, "bm_enchant");
                        } else if (wishingWellHolderClass != null && wishingWellHolderClass.isInstance(holder)) {
                            trackAdoption(ctx, player, "bm_wishing_well");
                        } else if (rozenVaultHolderClass != null && rozenVaultHolderClass.isInstance(holder)) {
                            trackAdoption(ctx, player, "rozen_vault");
                        }
                    },
                    ctx.plugin(),
                    true
            );
        }

        ctx.tracking().registerCommandObserver((player, label) -> {
            switch (label) {
                case "charm", "charms" -> {
                    if (charms != null && charms.isEnabled()) trackAdoption(ctx, player, "bm_charms");
                }
                case "bosssoul", "soul" -> {
                    if (hasBossSoul) trackAdoption(ctx, player, "bm_boss_soul");
                }
                case "miner", "bmminer" -> {
                    if (hasMiner) trackAdoption(ctx, player, "bm_miner");
                }
                case "bmenchant", "bmtable" -> {
                    if (enchantSessionClass != null) trackAdoption(ctx, player, "bm_enchant");
                }
                case "wishingwell", "wish" -> {
                    if (wishingWellHolderClass != null) trackAdoption(ctx, player, "bm_wishing_well");
                }
                default -> {
                }
            }
        });

        return new HookStatus(id(), pluginName(), HookStatus.State.ACTIVE, wired + " BoxMine modules", 0L);
    }

    @Override
    public void pollOnline(Player player, HookContext ctx) {
        if (charmStore == null || charmTotalCount == null) {
            return;
        }
        try {
            UUID uuid = player.getUniqueId();
            int count = (int) charmTotalCount.invoke(charmStore, uuid);
            Integer prev = lastCharmCounts.put(uuid, count);
            if (count > 0 && (prev == null || count > prev)) {
                ctx.tracking().recordFeature(player, "bm_charms", FeatureKind.ADOPTION,
                        FeatureRegistry.defaultDisplayName("bm_charms"));
                triggers.incrementAndGet();
            }
        } catch (Throwable t) {
            ctx.bridge().warnThrottled(id(), t);
        }
    }

    @Override
    public void onPlayerQuit(Player player, HookContext ctx) {
        if (player != null) {
            lastCharmCounts.remove(player.getUniqueId());
        }
    }

    private void trackAdoption(HookContext ctx, Player player, String key) {
        ctx.runOnPlayerMain(player, p -> {
            ctx.tracking().setPlayerContext(p, key);
            ctx.tracking().recordFeature(p, key, FeatureKind.ADOPTION, FeatureRegistry.defaultDisplayName(key));
            ctx.tracking().markUsedMenuOrCmd(p);
            triggers.incrementAndGet();
        });
    }

    private static boolean isEnabled(String name) {
        Plugin p = Bukkit.getPluginManager().getPlugin(name);
        return p != null && p.isEnabled();
    }

    @Override
    public long triggerCount() {
        return triggers.get();
    }
}
