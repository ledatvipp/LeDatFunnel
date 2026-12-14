package com.ledat.funnel.listener;

import com.ledat.funnel.service.TrackingService;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.CraftItemEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.player.PlayerLevelChangeEvent;

/**
 * O(1) gameplay event listeners for engagement, death context, and built-in funnel triggers.
 */
public final class GameplayTriggerListener implements Listener {

    private final TrackingService tracking;

    public GameplayTriggerListener(TrackingService tracking) {
        this.tracking = tracking;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBlockBreak(BlockBreakEvent event) {
        tracking.handleBlockBreak(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDamageByEntity(EntityDamageByEntityEvent event) {
        boolean isPvpTarget = event.getEntity() instanceof Player;
        if (event.getDamager() instanceof Player player) {
            tracking.handleCombatEngage(player, isPvpTarget);
        } else if (event.getDamager() instanceof Projectile projectile
                && projectile.getShooter() instanceof Player player) {
            tracking.handleCombatEngage(player, isPvpTarget);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onEntityDeath(EntityDeathEvent event) {
        if (event instanceof PlayerDeathEvent) {
            return;
        }
        Player killer = event.getEntity().getKiller();
        if (killer != null) {
            tracking.handleMobKill(killer);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerDeath(PlayerDeathEvent event) {
        Player victim = event.getEntity();
        Player killer = victim.getKiller();
        tracking.handlePlayerDeath(victim, killer != null && !killer.equals(victim));
        if (killer != null && !killer.equals(victim)) {
            tracking.handlePlayerKill(killer, victim.getLocation());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onInventoryOpen(InventoryOpenEvent event) {
        if (event.getPlayer() instanceof Player player
                && event.getInventory().getHolder(false) != player) {
            tracking.handleInventoryOpen(player);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onCraftItem(CraftItemEvent event) {
        if (event.getWhoClicked() instanceof Player player) {
            tracking.handleCraftItem(player);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onLevelChange(PlayerLevelChangeEvent event) {
        if (event.getNewLevel() > event.getOldLevel()) {
            tracking.handleLevelUp(event.getPlayer(), event.getNewLevel());
        }
    }
}
