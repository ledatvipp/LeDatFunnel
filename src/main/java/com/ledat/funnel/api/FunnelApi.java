package com.ledat.funnel.api;

import org.bukkit.entity.Player;

/**
 * Public API exposed through Bukkit's {@code ServicesManager} for triggering funnel steps.
 */
public interface FunnelApi {

    /**
     * Records a funnel step for an online player on the current server.
     * Must be called on the player's owning thread.
     *
     * @param player    online player
     * @param funnelKey configured funnel key (for example {@code dungeon_run})
     * @param step      1-based step index
     * @return {@code true} if the step was accepted and counted, {@code false} if invalid, exempt, or ignored
     */
    boolean step(Player player, String funnelKey, int step);

    /**
     * Checks whether a funnel key is currently active in the loaded configuration or auto-tracked hooks.
     *
     * @param funnelKey configured funnel key
     * @return {@code true} if tracked
     */
    boolean isTracked(String funnelKey);
}
