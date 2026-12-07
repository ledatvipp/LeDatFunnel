package com.ledat.funnel.listener;

import com.ledat.funnel.service.ReportService;
import com.ledat.funnel.service.TrackingService;
import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerKickEvent;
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

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onKick(PlayerKickEvent event) {
        String plain = PlainTextComponentSerializer.plainText().serialize(event.reason());
        tracking.handleKick(event.getPlayer(), plain);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        tracking.handleQuit(event.getPlayer(), event.getReason());
        reports.clearFilter(event.getPlayer().getUniqueId());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onResourcePack(PlayerResourcePackStatusEvent event) {
        PlayerResourcePackStatusEvent.Status status = event.getStatus();
        String name = status.name();
        boolean failed = status == PlayerResourcePackStatusEvent.Status.DECLINED
                || status == PlayerResourcePackStatusEvent.Status.FAILED_DOWNLOAD
                || status == PlayerResourcePackStatusEvent.Status.INVALID_URL
                || status == PlayerResourcePackStatusEvent.Status.FAILED_RELOAD
                || "DISCARDED".equals(name);
        boolean loaded = status == PlayerResourcePackStatusEvent.Status.SUCCESSFULLY_LOADED;
        if (failed || loaded) {
            tracking.handleResourcePackStatus(event.getPlayer(), failed, loaded, name);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onWorldChange(PlayerChangedWorldEvent event) {
        tracking.handleWorldChange(event.getPlayer(), event.getPlayer().getWorld().getName());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onAsyncChat(AsyncChatEvent event) {
        Player player = event.getPlayer();
        if (!tracking.shouldProcessChat(player.getUniqueId())) {
            return;
        }
        tracking.foliaBridge().runAtEntity(player, () -> {
            if (player.isOnline()) {
                tracking.handleFirstChat(player);
            }
        });
    }
}
