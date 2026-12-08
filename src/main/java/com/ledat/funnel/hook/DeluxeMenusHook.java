package com.ledat.funnel.hook;

import com.ledat.funnel.model.HookStatus;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.Plugin;

import java.lang.invoke.MethodHandle;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Hooks {@code DeluxeMenus} by inspecting {@code MenuHolder} on {@code InventoryOpenEvent}
 * and {@code InventoryClickEvent} to resolve clicked items, PlayerPoints prices, and LuckPerms ranks.
 */
public final class DeluxeMenusHook implements PluginHook {

    private final AtomicLong triggers = new AtomicLong();

    @Override
    public String id() {
        return "deluxe-menus";
    }

    @Override
    public String pluginName() {
        return "DeluxeMenus";
    }

    @Override
    public HookStatus install(HookContext ctx) {
        Plugin target = Bukkit.getPluginManager().getPlugin(pluginName());
        if (target == null || !target.isEnabled()) {
            return new HookStatus(id(), pluginName(), HookStatus.State.NOT_INSTALLED, "not enabled", 0L);
        }
        ClassLoader cl = target.getClass().getClassLoader();
        Class<?> holderClass = DynamicEventBridge.loadClass(cl, "com.extendedclip.deluxemenus.menu.MenuHolder");
        MethodHandle getMenuName = DynamicEventBridge.findVirtual(holderClass, "getMenuName", String.class);
        if (holderClass == null || getMenuName == null) {
            return new HookStatus(id(), pluginName(), HookStatus.State.FAILED, "MenuHolder missing", 0L);
        }

        Bukkit.getPluginManager().registerEvent(
                InventoryOpenEvent.class,
                new Listener() {
                },
                EventPriority.MONITOR,
                (listener, rawEvent) -> {
                    if (!(rawEvent instanceof InventoryOpenEvent ev)) {
                        return;
                    }
                    if (!(ev.getPlayer() instanceof Player player)) {
                        return;
                    }
                    Object holder = ev.getInventory().getHolder(false);
                    if (!holderClass.isInstance(holder)) {
                        return;
                    }
                    try {
                        String menuName = (String) getMenuName.invoke(holder);
                        ctx.runOnPlayerMain(player, p -> {
                            ctx.tracking().handleMenuOpen(p, "dm", menuName);
                            triggers.incrementAndGet();
                        });
                    } catch (Throwable t) {
                        ctx.bridge().warnThrottled(id(), t);
                    }
                },
                ctx.plugin(),
                true
        );

        // Must run at LOWEST before DeluxeMenus processes click actions/commands at NORMAL/HIGHEST
        Bukkit.getPluginManager().registerEvent(
                InventoryClickEvent.class,
                new Listener() {
                },
                EventPriority.LOWEST,
                (listener, rawEvent) -> {
                    if (!(rawEvent instanceof InventoryClickEvent ev)) {
                        return;
                    }
                    if (!(ev.getWhoClicked() instanceof Player player)) {
                        return;
                    }
                    Object topHolder = ev.getView().getTopInventory().getHolder(false);
                    if (!holderClass.isInstance(topHolder)) {
                        return;
                    }
                    if (ev.getClickedInventory() != ev.getView().getTopInventory()) {
                        return;
                    }
                    ItemStack clicked = ev.getCurrentItem();
                    if (clicked == null || clicked.getType().isAir()) {
                        return;
                    }
                    try {
                        String menuName = (String) getMenuName.invoke(topHolder);
                        String itemTitle = extractItemDisplayName(clicked);
                        ctx.tracking().recordMenuClick(player, "dm", menuName, ev.getRawSlot(), itemTitle);
                    } catch (Throwable t) {
                        ctx.bridge().warnThrottled(id(), t);
                    }
                },
                ctx.plugin(),
                false
        );

        return new HookStatus(id(), pluginName(), HookStatus.State.ACTIVE, "MenuHolder open + click bridge", 0L);
    }

    private static String extractItemDisplayName(ItemStack item) {
        if (item == null || item.getType().isAir() || !item.hasItemMeta()) {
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
