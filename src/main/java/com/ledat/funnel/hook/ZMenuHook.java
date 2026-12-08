package com.ledat.funnel.hook;

import com.ledat.funnel.model.HookStatus;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.Plugin;

import java.lang.invoke.MethodHandle;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Hooks {@code zMenu} via {@code PlayerOpenInventoryEvent} and {@code InventoryClickEvent} to track
 * menu breadcrumbs, {@code menu-open} funnel steps, feature adoption, item clicks, and PlayerPoints menu attribution.
 */
public final class ZMenuHook implements PluginHook {

    private static final ClassValue<Boolean> ZMENU_HOLDER_CACHE = new ClassValue<>() {
        @Override
        protected Boolean computeValue(Class<?> type) {
            return type.getName().toLowerCase(Locale.ROOT).contains("maxlego08");
        }
    };

    private record OpenMenuState(String fileName, int inventoryHash) {
    }

    private final AtomicLong triggers = new AtomicLong();
    private final ConcurrentHashMap<UUID, OpenMenuState> openMenus = new ConcurrentHashMap<>();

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
        Class<?> engineClass = DynamicEventBridge.loadClass(cl, "fr.maxlego08.menu.api.engine.InventoryEngine");
        MethodHandle engineGetMenuInv = DynamicEventBridge.findAnyVirtual(engineClass, "getMenuInventory", invClass);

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
                            openMenus.put(player.getUniqueId(), new OpenMenuState(fileName, 0));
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
                        if (holder == null || !ZMENU_HOLDER_CACHE.get(holder.getClass())) {
                            return;
                        }
                        String resolvedName = resolveMenuNameFromHolder(holder, engineClass, engineGetMenuInv, getFileName);
                        if (resolvedName != null && !resolvedName.isBlank()) {
                            openMenus.put(player.getUniqueId(),
                                    new OpenMenuState(resolvedName, System.identityHashCode(ev.getInventory())));
                        } else {
                            openMenus.computeIfPresent(player.getUniqueId(), (uuid, prev) ->
                                    new OpenMenuState(prev.fileName(), System.identityHashCode(ev.getInventory())));
                        }
                    },
                    ctx.plugin(),
                    true
            );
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
                        var top = ev.getView().getTopInventory();
                        if (top == null || ev.getClickedInventory() != top) {
                            return;
                        }
                        InventoryHolder topHolder = top.getHolder(false);
                        String menuName = resolveMenuNameFromHolder(topHolder, engineClass, engineGetMenuInv, getFileName);
                        if (menuName == null || menuName.isBlank()) {
                            OpenMenuState state = openMenus.get(player.getUniqueId());
                            if (state != null) {
                                menuName = state.fileName();
                            }
                        }
                        if (menuName == null || menuName.isBlank()) {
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
                        if (!(rawEvent instanceof InventoryCloseEvent ev)) {
                            return;
                        }
                        int closedHash = System.identityHashCode(ev.getInventory());
                        openMenus.computeIfPresent(ev.getPlayer().getUniqueId(), (uuid, state) ->
                                (state.inventoryHash() == 0 || state.inventoryHash() == closedHash) ? null : state);
                    },
                    ctx.plugin(),
                    false
            );
        }

        return ok
                ? new HookStatus(id(), pluginName(), HookStatus.State.ACTIVE, "PlayerOpenInventory + Click bridge", 0L)
                : new HookStatus(id(), pluginName(), HookStatus.State.FAILED, "register failed", 0L);
    }

    private static String resolveMenuNameFromHolder(
            InventoryHolder holder,
            Class<?> engineClass,
            MethodHandle engineGetMenuInv,
            MethodHandle getFileName
    ) {
        if (holder == null || engineClass == null || engineGetMenuInv == null || getFileName == null) {
            return null;
        }
        if (!engineClass.isInstance(holder)) {
            return null;
        }
        try {
            Object menuInv = engineGetMenuInv.invoke(holder);
            if (menuInv == null) {
                return null;
            }
            Object rawName = getFileName.invoke(menuInv);
            return rawName == null ? null : String.valueOf(rawName);
        } catch (Throwable ignored) {
            return null;
        }
    }

    @Override
    public void onPlayerQuit(Player player, HookContext ctx) {
        if (player != null) {
            openMenus.remove(player.getUniqueId());
        }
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
