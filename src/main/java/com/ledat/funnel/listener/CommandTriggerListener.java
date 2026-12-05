package com.ledat.funnel.listener;

import com.ledat.funnel.service.TrackingService;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;

import java.util.Locale;

/**
 * Captures command usage for the 5-minute onboarding checklist and {@code command} funnel triggers.
 */
public final class CommandTriggerListener implements Listener {

    private final TrackingService tracking;

    public CommandTriggerListener(TrackingService tracking) {
        this.tracking = tracking;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onCommand(PlayerCommandPreprocessEvent event) {
        String message = event.getMessage();
        if (message.length() < 2 || message.charAt(0) != '/') {
            return;
        }
        int space = message.indexOf(' ');
        String rawLabel = space < 0 ? message.substring(1) : message.substring(1, space);
        int colon = rawLabel.indexOf(':');
        if (colon >= 0 && colon + 1 < rawLabel.length()) {
            rawLabel = rawLabel.substring(colon + 1);
        }
        if (!rawLabel.isBlank()) {
            tracking.handleCommand(event.getPlayer(), rawLabel.toLowerCase(Locale.ROOT));
        }
    }
}
