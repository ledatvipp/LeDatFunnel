package com.ledat.funnel.hook;

import com.ledat.funnel.service.TrackingService;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import vn.ledat.platform.api.LeDatPlatformApi;

import java.util.UUID;
import java.util.function.Consumer;

/**
 * Shared runtime context passed to {@link PluginHook} implementations.
 */
public final class HookContext {

    private final Plugin plugin;
    private final LeDatPlatformApi platform;
    private final TrackingService tracking;
    private final DynamicEventBridge bridge;

    public HookContext(
            Plugin plugin,
            LeDatPlatformApi platform,
            TrackingService tracking,
            DynamicEventBridge bridge
    ) {
        this.plugin = plugin;
        this.platform = platform;
        this.tracking = tracking;
        this.bridge = bridge;
    }

    public Plugin plugin() {
        return plugin;
    }

    public LeDatPlatformApi platform() {
        return platform;
    }

    public TrackingService tracking() {
        return tracking;
    }

    public DynamicEventBridge bridge() {
        return bridge;
    }

    /**
     * Executes {@code action} safely on the primary/player thread so PDC & session mutations are thread-safe.
     */
    public void runOnPlayerMain(Player player, Consumer<Player> action) {
        if (player == null || action == null) {
            return;
        }
        if (Bukkit.isPrimaryThread()) {
            if (player.isOnline()) {
                action.accept(player);
            }
            return;
        }
        UUID uuid = player.getUniqueId();
        platform.scheduler().scoped(plugin).runOnlinePlayer(uuid, action);
    }

    /**
     * Resolves {@code uuid} to an online player on the main thread before running {@code action}.
     */
    public void runOnPlayerMain(UUID uuid, Consumer<Player> action) {
        if (uuid == null || action == null) {
            return;
        }
        if (Bukkit.isPrimaryThread()) {
            Player online = Bukkit.getPlayer(uuid);
            if (online != null && online.isOnline()) {
                action.accept(online);
            }
            return;
        }
        platform.scheduler().scoped(plugin).runOnlinePlayer(uuid, action);
    }
}
