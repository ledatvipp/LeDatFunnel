package com.ledat.funnel.hook;

import com.ledat.funnel.core.MenuEconCatalog;
import com.ledat.funnel.model.HookStatus;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.Plugin;

import java.lang.reflect.Method;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Hooks {@code KAMenu} via inventory open/click events and reflection metadata extraction
 * to track menu opens, clicks, and Xu spend/earn attribution.
 */
public final class KaMenuHook implements PluginHook {

    private static final ClassValue<Boolean> KA_MENU_HOLDER_CACHE = new ClassValue<>() {
        @Override
        protected Boolean computeValue(Class<?> type) {
            String cls = type.getName().toLowerCase(Locale.ROOT);
            return cls.contains("kamenu") || cls.contains("katacr");
        }
    };

    private final AtomicLong triggers = new AtomicLong();
    private final Map<Class<?>, Method> menuNameAccessors = new ConcurrentHashMap<>();

    @Override
    public String id() {
        return "kamenu";
    }

    @Override
    public String pluginName() {
        return "KAMenu";
    }

    @Override
    public HookStatus install(HookContext ctx) {
        Plugin target = Bukkit.getPluginManager().getPlugin("KAMenu");
        if (target == null) {
            target = Bukkit.getPluginManager().getPlugin("KaMenu");
        }
        if (target == null || !target.isEnabled()) {
            return new HookStatus(id(), pluginName(), HookStatus.State.NOT_INSTALLED, "not enabled", 0L);
        }

        Bukkit.getPluginManager().registerEvent(
                InventoryOpenEvent.class,
                new Listener() {
                },
                EventPriority.MONITOR,
                (listener, rawEvent) -> {
                    if (!(rawEvent instanceof InventoryOpenEvent ev) || !(ev.getPlayer() instanceof Player player)) {
                        return;
                    }
                    InventoryHolder holder = ev.getInventory().getHolder(false);
                    if (!isKaMenuHolder(holder)) {
                        return;
                    }
                    String title = PlainTextComponentSerializer.plainText().serialize(ev.getView().title());
                    String menuName = extractMenuName(holder, title);
                    if (menuName.isBlank()) {
                        return;
                    }
                    ctx.runOnPlayerMain(player, p -> {
                        ctx.tracking().handleMenuOpen(p, "kamenu", menuName);
                        triggers.incrementAndGet();
                    });
                },
                ctx.plugin(),
                true
        );

        Bukkit.getPluginManager().registerEvent(
                InventoryClickEvent.class,
                new Listener() {
                },
                EventPriority.LOWEST,
                (listener, rawEvent) -> {
                    if (!(rawEvent instanceof InventoryClickEvent ev) || !(ev.getWhoClicked() instanceof Player player)) {
                        return;
                    }
                    var top = ev.getView().getTopInventory();
                    if (top == null || ev.getClickedInventory() != top) {
                        return;
                    }
                    InventoryHolder holder = top.getHolder(false);
                    if (!isKaMenuHolder(holder)) {
                        return;
                    }
                    ItemStack clicked = ev.getCurrentItem();
                    if (clicked == null || clicked.getType().isAir()) {
                        return;
                    }
                    String title = PlainTextComponentSerializer.plainText().serialize(ev.getView().title());
                    String menuName = extractMenuName(holder, title);
                    String itemTitle = extractItemDisplayName(clicked);
                    ctx.tracking().recordMenuClick(player, "kamenu", menuName, ev.getRawSlot(), itemTitle);
                },
                ctx.plugin(),
                false
        );

        return new HookStatus(id(), pluginName(), HookStatus.State.ACTIVE, "KAMenu inventory open + click bridge", 0L);
    }

    private static boolean isKaMenuHolder(InventoryHolder holder) {
        return holder != null && KA_MENU_HOLDER_CACHE.get(holder.getClass());
    }

    private String extractMenuName(InventoryHolder holder, String title) {
        if (holder != null) {
            Method accessor = menuNameAccessors.computeIfAbsent(holder.getClass(), KaMenuHook::findMenuNameMethod);
            if (accessor != null) {
                try {
                    Object res = accessor.invoke(holder);
                    if (res != null) {
                        String raw = String.valueOf(res).trim();
                        if (!raw.isBlank()) {
                            return raw;
                        }
                    }
                } catch (Throwable ignored) {
                }
            }
        }
        String cleanTitle = MenuEconCatalog.stripColors(title);
        return cleanTitle.isBlank() ? "kamenu" : MenuEconCatalog.buildItemSlug(cleanTitle);
    }

    private static Method findMenuNameMethod(Class<?> cls) {
        for (String candidate : new String[] { "getMenuName", "getMenuId", "getFileName", "getId", "getName" }) {
            try {
                Method m = cls.getMethod(candidate);
                if (m.getParameterCount() == 0 && (m.getReturnType() == String.class || !m.getReturnType().isPrimitive())) {
                    m.setAccessible(true);
                    return m;
                }
            } catch (NoSuchMethodException ignored) {
            }
        }
        return null;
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
