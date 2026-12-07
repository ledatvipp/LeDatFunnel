package com.ledat.funnel.hook;

import com.ledat.funnel.model.HookStatus;
import org.bukkit.entity.Player;

import java.util.UUID;

/**
 * Contract for optional zero-dependency integrations with external server plugins.
 */
public interface PluginHook {

    /**
     * Config identifier under {@code hooks.<id>} (e.g. {@code tutien-core}).
     */
    String id();

    /**
     * Primary Bukkit plugin name displayed in {@code /funnel hooks}.
     */
    String pluginName();

    /**
     * Inspects target plugin availability and wires any event bridges or RAM handles.
     */
    HookStatus install(HookContext ctx);

    /**
     * Optional O(1) in-memory state check run on join, periodic sampler, and quit.
     */
    default void pollOnline(Player player, HookContext ctx) {
    }

    /**
     * Optional cleanup for per-session hook deltas when a player disconnects.
     */
    default void onPlayerQuit(UUID playerId) {
    }

    /**
     * Optional quit-time inspection invoked before {@code TrackingService} finalizes the session.
     */
    default void onPlayerQuit(Player player, HookContext ctx) {
        if (player != null) {
            onPlayerQuit(player.getUniqueId());
        }
    }

    /**
     * Optional resource cleanup on plugin disable or reload.
     */
    default void uninstall() {
    }

    /**
     * Total observed events or state transitions recorded by this hook since enable.
     */
    default long triggerCount() {
        return 0L;
    }
}
