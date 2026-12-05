package com.ledat.funnel.gui;

import com.ledat.funnel.model.Filter;
import com.ledat.funnel.model.PlayerSegment;
import com.ledat.funnel.service.ReportService;
import com.ledat.funnel.template.sound.SoundPalette;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import vn.ledat.platform.api.LeDatPlatformApi;
import vn.ledat.platform.api.dialog.DialogButton;
import vn.ledat.platform.api.dialog.DialogDisplayMode;
import vn.ledat.platform.api.dialog.DialogInputSpec;
import vn.ledat.platform.api.dialog.DialogInputType;
import vn.ledat.platform.api.dialog.PlatformDialog;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Native/fallback dialog for editing an admin's active {@link Filter}.
 */
public final class FilterDialog {

    private static final int MAX_SERVERS = 12;

    private final Plugin plugin;
    private final LeDatPlatformApi platform;
    private final ReportService reports;

    public FilterDialog(Plugin plugin, LeDatPlatformApi platform, ReportService reports) {
        this.plugin = plugin;
        this.platform = platform;
        this.reports = reports;
    }

    public void open(Player player, Consumer<Player> onApplied) {
        Filter current = reports.getFilter(player.getUniqueId());
        reports.listServers().whenComplete((servers, error) ->
                platform.scheduler().scoped(plugin).runOnlinePlayer(player.getUniqueId(), online -> {
                    List<String> serverList = error == null && servers != null
                            ? servers
                            : List.of(current.serverId());
                    openBuiltDialog(online, current, serverList, onApplied);
                }));
    }

    private void openBuiltDialog(Player player, Filter current, List<String> servers, Consumer<Player> onApplied) {
        String locale = platform.languages().resolveLocale(player);

        DialogInputSpec.Builder rangeSpec = DialogInputSpec.builder("range", DialogInputType.SINGLE_OPTION)
                .label(text(locale, "dialog.filter.range"))
                .option("7d", Component.text("7d"), current.rangeDays() == 7)
                .option("30d", Component.text("30d"), current.rangeDays() == 30)
                .option("90d", Component.text("90d"), current.rangeDays() == 90);

        Set<String> allowedServers = new LinkedHashSet<>();
        allowedServers.add("all");
        DialogInputSpec.Builder serverSpec = DialogInputSpec.builder("server", DialogInputType.SINGLE_OPTION)
                .label(text(locale, "dialog.filter.server"))
                .option("all", text(locale, "dialog.filter.server-all"), "all".equalsIgnoreCase(current.serverId()));
        int added = 0;
        for (String srv : servers) {
            if (srv == null || srv.isBlank() || "all".equalsIgnoreCase(srv)) {
                continue;
            }
            if (added >= MAX_SERVERS) {
                break;
            }
            allowedServers.add(srv);
            serverSpec.option(srv, Component.text(srv), srv.equalsIgnoreCase(current.serverId()));
            added++;
        }

        DialogInputSpec.Builder segmentSpec = DialogInputSpec.builder("segment", DialogInputType.SINGLE_OPTION)
                .label(text(locale, "dialog.filter.segment"))
                .option("all", text(locale, PlayerSegment.ALL.langKey()), current.segment() == PlayerSegment.ALL)
                .option("new", text(locale, PlayerSegment.NEW.langKey()), current.segment() == PlayerSegment.NEW)
                .option("returning", text(locale, PlayerSegment.RETURNING.langKey()), current.segment() == PlayerSegment.RETURNING);

        PlatformDialog dialog = platform.dialogs().dialog(plugin, "funnel:filter")
                .title(text(locale, "dialog.filter.title"))
                .body(text(locale, "dialog.filter.body"))
                .input(rangeSpec.build())
                .input(serverSpec.build())
                .input(segmentSpec.build())
                .button(DialogButton.confirm(
                        text(locale, "dialog.filter.apply"),
                        text(locale, "dialog.filter.apply-tooltip"),
                        click -> applySelection(click.player(),
                                click.input("range"),
                                click.input("server"),
                                click.input("segment"),
                                allowedServers,
                                current,
                                onApplied)))
                .button(DialogButton.cancel(
                        text(locale, "dialog.filter.cancel"),
                        text(locale, "dialog.filter.cancel-tooltip"),
                        click -> SoundPalette.CANCEL.play(platform, plugin, click.player())))
                .nativeColumns(2)
                .mode(DialogDisplayMode.AUTO)
                .canCloseWithEscape(true)
                .build();

        SoundPalette.OPEN.play(platform, plugin, player);
        platform.dialogs().tryOpen(player, dialog);
    }

    private void applySelection(
            Player player,
            String rawRange,
            String rawServer,
            String rawSegment,
            Set<String> allowedServers,
            Filter current,
            Consumer<Player> onApplied
    ) {
        Integer range = switch (rawRange == null ? "" : rawRange.trim()) {
            case "7d" -> 7;
            case "30d" -> 30;
            case "90d" -> 90;
            default -> null;
        };
        String server = rawServer == null ? null : allowedServers.stream()
                .filter(s -> s.equalsIgnoreCase(rawServer.trim()))
                .findFirst()
                .orElse(null);
        PlayerSegment segment = PlayerSegment.fromCli(rawSegment);

        if (range == null || server == null || segment == null) {
            SoundPalette.DENIED.play(platform, plugin, player);
            platform.languages().send(player, plugin, "filter.invalid", Map.of());
            return;
        }

        Filter next = new Filter(range, server, segment);
        if (!next.equals(current)) {
            reports.setFilter(player.getUniqueId(), next);
        }
        platform.dialogs().close(player, true);
        SoundPalette.CONFIRM.play(platform, plugin, player);
        platform.languages().send(player, plugin, "filter.saved", Map.of());
        if (onApplied != null) {
            onApplied.accept(player);
        }
    }

    private Component text(String locale, String key) {
        return platform.languages().component(plugin, locale, key, Map.of());
    }
}
