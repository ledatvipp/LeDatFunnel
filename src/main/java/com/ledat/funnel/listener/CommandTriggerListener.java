package com.ledat.funnel.listener;

import com.ledat.funnel.service.TrackingService;
import org.bukkit.Bukkit;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;

import java.util.Locale;

/**
 * Captures command usage for the 5-minute onboarding checklist, {@code command} funnel triggers,
 * and unknown-command friction signals.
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
        String fullToken = space < 0 ? message.substring(1) : message.substring(1, space);
        if (fullToken.isBlank()) {
            return;
        }
        String lowerFull = fullToken.toLowerCase(Locale.ROOT);
        int colon = lowerFull.indexOf(':');
        String shortLabel = (colon >= 0 && colon + 1 < lowerFull.length())
                ? lowerFull.substring(colon + 1)
                : lowerFull;
        if (!shortLabel.isBlank()) {
            var known = Bukkit.getServer().getCommandMap().getKnownCommands();
            boolean knownCmd = known.containsKey(lowerFull) || known.containsKey(shortLabel);
            tracking.handleCommand(event.getPlayer(), shortLabel, !knownCmd, message.substring(1));
        }
    }
}
