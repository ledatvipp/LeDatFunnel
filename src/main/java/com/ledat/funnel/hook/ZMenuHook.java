package com.ledat.funnel.hook;

import com.ledat.funnel.model.HookStatus;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.Plugin;

import java.lang.invoke.MethodHandle;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Hooks {@code zMenu} via {@code PlayerOpenInventoryEvent} and {@code InventoryClickEvent} to track
 * menu breadcrumbs, {@code menu-open} funnel steps, feature adoption, item clicks, and PlayerPoints menu attribution.
 */
public final class ZMenuHook implements PluginHook {

    private final AtomicLong triggers = new AtomicLong();
    private final ConcurrentHashMap<UUID, String> openMenus = new ConcurrentHashMap<>();

    @Override
    public String id() {
        return "zmenu";
    }

    @Override
    public String pluginName() {
        return "zMenu";
    }

    @Override
    public HookStatus install(HookContext ctx) {
        Plugin target = Bukkit.getPluginManager().getPlugin(pluginName());
        if (target == null || !target.isEnabled()) {
            return new HookStatus(id(), pluginName(), HookStatus.State.NOT_INSTALLED, "not enabled", 0L);
        }
        ClassLoader cl = target.getClass().getClassLoader();
        Class<?> evClass = DynamicEventBridge.loadClass(cl, "fr.maxlego08.menu.api.event.events.PlayerOpenInventoryEvent");
        Class<?> invClass = DynamicEventBridge.loadClass(cl, "fr.maxlego08.menu.api.Inventory");

        MethodHandle getPlayer = DynamicEventBridge.findVirtual(evClass, "getPlayer", Player.class);
        MethodHandle getInv = DynamicEventBridge.findVirtual(evClass, "getInventory", invClass);
        MethodHandle getFileName = DynamicEventBridge.findVirtual(invClass, "getFileName", String.class);

        if (getPlayer == null || getInv == null || getFileName == null) {
            return new HookStatus(id(), pluginName(), HookStatus.State.FAILED, "zMenu API mismatch", 0L);
        }

        boolean ok = ctx.bridge().registerEvent(
                id(), cl, "fr.maxlego08.menu.api.event.events.PlayerOpenInventoryEvent", true, ev -> {
                    try {
                        Player player = (Player) getPlayer.invoke(ev);
                        Object inv = getInv.invoke(ev);
                        String fileName = inv != null ? (String) getFileName.invoke(inv) : "";
                        if (player != null && fileName != null && !fileName.isBlank()) {
                            openMenus.put(player.getUniqueId(), fileName);
                        }
                        ctx.runOnPlayerMain(player, p -> {
                            ctx.tracking().handleMenuOpen(p, "zmenu", fileName);
                            triggers.incrementAndGet();
                        });
                    } catch (Throwable t) {
                        ctx.bridge().warnThrottled(id(), t);
                    }
                }
        );

        if (ok) {
            // Must run at LOWEST before zMenu processes click actions at NORMAL/HIGHEST
            Bukkit.getPluginManager().registerEvent(
                    InventoryClickEvent.class,
                    new Listener() {
                    },
                    EventPriority.LOWEST,
                    (listener, rawEvent) -> {
                        if (!(rawEvent instanceof InventoryClickEvent ev) || !(ev.getWhoClicked() instanceof Player player)) {
                            return;
                        }
                        String menuName = openMenus.get(player.getUniqueId());
                        if (menuName == null || ev.getClickedInventory() != ev.getView().getTopInventory()) {
                            return;
                        }
                        ItemStack clicked = ev.getCurrentItem();
                        if (clicked == null || clicked.getType().isAir()) {
                            return;
                        }
                        ctx.tracking().recordMenuClick(player, "zmenu", menuName, ev.getRawSlot(), extractItemDisplayName(clicked));
                    },
                    ctx.plugin(),
                    false
            );
            Bukkit.getPluginManager().registerEvent(
                    InventoryCloseEvent.class,
                    new Listener() {
                    },
                    EventPriority.MONITOR,
                    (listener, rawEvent) -> {
                        if (rawEvent instanceof InventoryCloseEvent ev) {
                            openMenus.remove(ev.getPlayer().getUniqueId());
                        }
                    },
                    ctx.plugin(),
                    false
            );
        }

        return ok
                ? new HookStatus(id(), pluginName(), HookStatus.State.ACTIVE, "PlayerOpenInventory + Click bridge", 0L)
                : new HookStatus(id(), pluginName(), HookStatus.State.FAILED, "register failed", 0L);
    }

    @Override
    public void onPlayerQuit(Player player, HookContext ctx) {
        if (player != null) {
            openMenus.remove(player.getUniqueId());
        }
    }

    private static String extractItemDisplayName(ItemStack item) {
        if (item == null || item.getType().isAir()) {
            return "";
        }
        ItemMeta meta = item.getItemMeta();
        if (meta == null || !meta.hasDisplayName() || meta.displayName() == null) {
            return "";
        }
        return PlainTextComponentSerializer.plainText().serialize(meta.displayName());
    }

    @Override
    public long triggerCount() {
        return triggers.get();
    }
}
