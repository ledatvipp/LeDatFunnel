package com.ledat.funnel.gui;

import com.ledat.funnel.template.sound.SoundPalette;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import vn.ledat.platform.api.LeDatPlatformApi;

import java.util.List;
import java.util.Map;

/**
 * Notice dialog explaining LeDatFunnel metrics and terminology.
 */
public final class HelpDialog {

    private final Plugin plugin;
    private final LeDatPlatformApi platform;

    public HelpDialog(Plugin plugin, LeDatPlatformApi platform) {
        this.plugin = plugin;
        this.platform = platform;
    }

    public void open(Player player) {
        String locale = platform.languages().resolveLocale(player);
        Component title = platform.languages().component(plugin, locale, "dialog.help.title", Map.of());
        List<Component> body = platform.languages().componentList(plugin, locale, "dialog.help.body", List.of(), Map.of());
        SoundPalette.OPEN.play(platform, plugin, player);
        platform.dialogs().notice(player, plugin, "funnel:help", title, body, click -> { });
    }
}
