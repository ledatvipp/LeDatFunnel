package com.ledat.funnel.listener;

import com.ledat.funnel.service.ReportService;
import com.ledat.funnel.service.TrackingService;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerResourcePackStatusEvent;

/**
 * Listens to player session lifecycle events on the owning thread.
 */
public final class SessionListener implements Listener {

    private final TrackingService tracking;
    private final ReportService reports;

    public SessionListener(TrackingService tracking, ReportService reports) {
        this.tracking = tracking;
        this.reports = reports;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        tracking.handleJoin(event.getPlayer(), false);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        tracking.handleQuit(event.getPlayer(), event.getReason());
        reports.clearFilter(event.getPlayer().getUniqueId());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onResourcePack(PlayerResourcePackStatusEvent event) {
        PlayerResourcePackStatusEvent.Status status = event.getStatus();
        boolean failed = status == PlayerResourcePackStatusEvent.Status.DECLINED
                || status == PlayerResourcePackStatusEvent.Status.FAILED_DOWNLOAD
                || status == PlayerResourcePackStatusEvent.Status.INVALID_URL
                || status == PlayerResourcePackStatusEvent.Status.FAILED_RELOAD;
        boolean loaded = status == PlayerResourcePackStatusEvent.Status.SUCCESSFULLY_LOADED;
        if (failed || loaded) {
            tracking.handleResourcePackStatus(event.getPlayer(), failed, loaded);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onWorldChange(PlayerChangedWorldEvent event) {
        tracking.handleWorldChange(event.getPlayer(), event.getPlayer().getWorld().getName());
    }
}
