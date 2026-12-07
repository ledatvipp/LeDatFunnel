package com.ledat.funnel.gui;

import com.ledat.funnel.core.InsightRules;
import com.ledat.funnel.core.RetentionMath;
import com.ledat.funnel.model.ChurnReport;
import com.ledat.funnel.model.CohortReport;
import com.ledat.funnel.model.EconEntry;
import com.ledat.funnel.model.EconReport;
import com.ledat.funnel.model.FeatureEntry;
import com.ledat.funnel.model.FeatureKind;
import com.ledat.funnel.model.Filter;
import com.ledat.funnel.model.FunnelReport;
import com.ledat.funnel.model.HeatLayer;
import com.ledat.funnel.model.HotspotEntry;
import com.ledat.funnel.model.Insight;
import com.ledat.funnel.model.PlayerSegment;
import com.ledat.funnel.model.QuitReasonCode;
import com.ledat.funnel.model.SegmentDimension;
import com.ledat.funnel.model.SegmentEntry;
import com.ledat.funnel.model.SegmentReport;
import com.ledat.funnel.model.StepReport;
import com.ledat.funnel.service.ReportService;
import com.ledat.funnel.service.ReportService.HubSummary;
import com.ledat.funnel.service.TrackingService;
import com.ledat.funnel.storage.FunnelRepository.DictEntry;
import com.ledat.funnel.template.sound.SoundPalette;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import vn.ledat.platform.api.LeDatPlatformApi;
import vn.ledat.platform.api.bedrockform.BedrockFormService;

import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Bedrock SimpleForm navigation tree mirroring {@link FunnelMenus} for Geyser/Floodgate players.
 */
public final class BedrockMenus {

    private final Plugin plugin;
    private final LeDatPlatformApi platform;
    private final TrackingService tracking;
    private final ReportService reports;
    private final FilterDialog filterDialog;
    private final HelpDialog helpDialog;

    public BedrockMenus(
            Plugin plugin,
            LeDatPlatformApi platform,
            TrackingService tracking,
            ReportService reports,
            FilterDialog filterDialog,
            HelpDialog helpDialog
    ) {
        this.plugin = plugin;
        this.platform = platform;
        this.tracking = tracking;
        this.reports = reports;
        this.filterDialog = filterDialog;
        this.helpDialog = helpDialog;
    }

    public void openHub(Player player) {
        Filter filter = reports.getFilter(player.getUniqueId());
        reports.loadHubSummary(filter).whenComplete((summary, error) ->
                platform.scheduler().scoped(plugin).runOnlinePlayer(player.getUniqueId(), online -> {
                    if (error != null) {
                        platform.languages().send(online, plugin, "report.failed", Map.of());
                        SoundPalette.ERROR.play(platform, plugin, online);
                        return;
                    }
                    showHubForm(online, summary);
                }));
    }

    private void showHubForm(Player player, HubSummary summary) {
        String locale = platform.languages().resolveLocale(player);
        Filter f = summary.filter();
        ChurnReport churn = summary.churn();
        String insightText = resolveInsightPlain(locale, churn.insight());

        BedrockFormService.SimpleBuilder form = platform.forms().simple(plugin, "funnel:hub")
                .title(text(locale, "bedrock.hub-title", Map.of()))
                .content(text(locale, "bedrock.hub-content", Map.of(
                        "range", f.rangeDays() + "d",
                        "server", serverLabel(locale, f.serverId()),
                        "insight", insightText,
                        "early_pct", InsightRules.formatPct(churn.earlyQuitPct()),
                        "d1", InsightRules.formatPct(churn.cohort().d1Pct())
                )))
                .button("funnels", text(locale, "bedrock.btn-funnels", Map.of("count", String.valueOf(summary.funnelCount()))),
                        click -> openFunnelList(click.player()))
                .button("churn", text(locale, "bedrock.btn-churn", Map.of("total", String.valueOf(churn.totalQuits()))),
                        click -> openChurn(click.player()))
                .button("features", text(locale, "bedrock.btn-features", Map.of("count", String.valueOf(summary.activeFeatureCount()))),
                        click -> openFeatures(click.player(), FeatureKind.ADOPTION))
                .button("economy", text(locale, "bedrock.btn-economy", Map.of("count", String.valueOf(summary.econSourceCount()))),
                        click -> openEconomy(click.player(), 0))
                .button("segments", text(locale, "bedrock.btn-segments", Map.of()),
                        click -> openSegments(click.player(), SegmentDimension.PLATFORM))
                .button("heatmap", text(locale, "bedrock.btn-heatmap", Map.of("worlds", String.valueOf(summary.worldCount()))),
                        click -> openHeatmapWorlds(click.player()))
                .button("filter", text(locale, "bedrock.btn-filter", Map.of()),
                        click -> filterDialog.open(click.player(), this::openHub))
                .button("help", text(locale, "bedrock.btn-help", Map.of()),
                        click -> helpDialog.open(click.player()));

        SoundPalette.OPEN.play(platform, plugin, player);
        form.open(player);
    }

    public void openFunnelList(Player player) {
        Filter filter = reports.getFilter(player.getUniqueId());
        reports.loadFunnelList(filter).whenComplete((list, error) ->
                platform.scheduler().scoped(plugin).runOnlinePlayer(player.getUniqueId(), online -> {
                    if (error != null) {
                        platform.languages().send(online, plugin, "report.failed", Map.of());
                        return;
                    }
                    String locale = platform.languages().resolveLocale(online);
                    BedrockFormService.SimpleBuilder form = platform.forms().simple(plugin, "funnel:list")
                            .title(text(locale, "bedrock.list-title", Map.of("server", serverLabel(locale, filter.serverId()))))
                            .content(text(locale, "bedrock.list-content", Map.of()));
                    for (FunnelReport report : list) {
                        form.button(report.funnelFullName(),
                                text(locale, "bedrock.list-btn", Map.of(
                                        "name", report.displayName(),
                                        "completion", InsightRules.formatPct(report.completionPct())
                                )),
                                click -> openFunnelDetail(click.player(), report.funnelFullName()));
                    }
                    form.button("back", text(locale, "bedrock.btn-back", Map.of()), click -> openHub(click.player()));
                    form.open(online);
                }));
    }

    public void openFunnelDetail(Player player, String fullFunnelName) {
        Filter filter = reports.getFilter(player.getUniqueId());
        reports.loadFunnelDetail(fullFunnelName, filter).whenComplete((report, error) ->
                platform.scheduler().scoped(plugin).runOnlinePlayer(player.getUniqueId(), online -> {
                    if (error != null) {
                        platform.languages().send(online, plugin, "report.failed", Map.of());
                        return;
                    }
                    String locale = platform.languages().resolveLocale(online);
                    String bottleneck = report.bottleneckStep() > 0
                            ? String.valueOf(report.bottleneckStep())
                            : platform.languages().plain(plugin, locale, "stats.no-bottleneck", Map.of());
                    StringBuilder content = new StringBuilder(platform.languages().plain(plugin, locale, "bedrock.detail-content", Map.of(
                            "funnel", report.displayName(),
                            "range", filter.rangeDays() + "d",
                            "started", String.valueOf(report.started()),
                            "completion", InsightRules.formatPct(report.completionPct()),
                            "bottleneck", bottleneck
                    )));
                    for (StepReport step : report.steps()) {
                        content.append('\n').append(platform.languages().plain(plugin, locale, "bedrock.detail-step-line", Map.of(
                                "step", String.valueOf(step.step()),
                                "name", step.name(),
                                "reached", String.valueOf(step.reached()),
                                "from_prev", InsightRules.formatPct(step.fromPrevPct()),
                                "quit_here", String.valueOf(step.quitHere())
                        )));
                    }
                    platform.forms().simple(plugin, "funnel:detail")
                            .title(text(locale, "bedrock.detail-title", Map.of(
                                    "funnel", report.displayName(),
                                    "range", filter.rangeDays() + "d"
                            )))
                            .content(Component.text(content.toString()))
                            .button("back", text(locale, "bedrock.btn-back", Map.of()), click -> openFunnelList(click.player()))
                            .open(online);
                }));
    }

    public void openChurn(Player player) {
        Filter filter = reports.getFilter(player.getUniqueId());
        reports.loadChurn(filter).whenComplete((report, error) ->
                platform.scheduler().scoped(plugin).runOnlinePlayer(player.getUniqueId(), online -> {
                    if (error != null) {
                        platform.languages().send(online, plugin, "report.failed", Map.of());
                        return;
                    }
                    String locale = platform.languages().resolveLocale(online);
                    CohortReport c = report.cohort();
                    String segLabel = platform.languages().plain(plugin, locale, report.segment().langKey(), Map.of());
                    StringBuilder body = new StringBuilder(platform.languages().plain(plugin, locale, "bedrock.churn-content", Map.ofEntries(
                            Map.entry("segment", segLabel),
                            Map.entry("total", String.valueOf(report.totalQuits())),
                            Map.entry("early_pct", InsightRules.formatPct(report.earlyQuitPct())),
                            Map.entry("new_players", String.valueOf(c.newPlayers())),
                            Map.entry("d1", InsightRules.formatPct(c.d1Pct())),
                            Map.entry("d3", InsightRules.formatPct(c.d3Pct())),
                            Map.entry("d7", InsightRules.formatPct(c.d7Pct())),
                            Map.entry("d14", InsightRules.formatPct(c.d14Pct())),
                            Map.entry("d30", InsightRules.formatPct(c.d30Pct())),
                            Map.entry("moved", InsightRules.formatPct(c.m5MovedPct())),
                            Map.entry("engaged", InsightRules.formatPct(c.m5EngagedPct())),
                            Map.entry("cmd_gui", InsightRules.formatPct(c.m5CmdGuiPct())),
                            Map.entry("death", InsightRules.formatPct(c.m5DeathPct())),
                            Map.entry("insight", resolveInsightPlain(locale, report.insight()))
                    )));
                    report.byReason().entrySet().stream()
                            .filter(e -> e.getValue() > 0)
                            .sorted(Map.Entry.<QuitReasonCode, Long>comparingByValue(Comparator.reverseOrder()))
                            .forEach(entry -> {
                                String reasonName = platform.languages().plain(plugin, locale, entry.getKey().langKey(), Map.of());
                                double pct = RetentionMath.percentage(entry.getValue(), report.totalQuits());
                                body.append('\n').append(platform.languages().plain(plugin, locale, "bedrock.churn-reason-line", Map.of(
                                        "reason", reasonName,
                                        "count", String.valueOf(entry.getValue()),
                                        "pct", InsightRules.formatPct(pct)
                                )));
                            });

                    platform.forms().simple(plugin, "funnel:churn")
                            .title(text(locale, "bedrock.churn-title", Map.of("range", filter.rangeDays() + "d")))
                            .content(Component.text(body.toString()))
                            .button("filter", text(locale, "bedrock.btn-filter", Map.of()),
                                    click -> filterDialog.open(click.player(), this::openChurn))
                            .button("back", text(locale, "bedrock.btn-back", Map.of()),
                                    click -> openHub(click.player()))
                            .open(online);
                }));
    }

    public void openFeatures(Player player, FeatureKind kind) {
        Filter filter = reports.getFilter(player.getUniqueId());
        reports.loadFeatures(filter, kind, 15).whenComplete((report, error) ->
                platform.scheduler().scoped(plugin).runOnlinePlayer(player.getUniqueId(), online -> {
                    if (error != null) {
                        platform.languages().send(online, plugin, "report.failed", Map.of());
                        return;
                    }
                    String locale = platform.languages().resolveLocale(online);
                    String kindLabel = platform.languages().plain(plugin, locale, kind.langKey(), Map.of());
                    StringBuilder body = new StringBuilder(platform.languages().plain(plugin, locale, "bedrock.features-content", Map.of(
                            "kind", kindLabel,
                            "uses", String.valueOf(report.totalUses()),
                            "unique", String.valueOf(report.totalUnique())
                    )));
                    int rank = 1;
                    for (FeatureEntry entry : report.entries()) {
                        body.append('\n').append(platform.languages().plain(plugin, locale, "bedrock.features-line", Map.of(
                                "rank", String.valueOf(rank++),
                                "name", entry.displayName(),
                                "unique", String.valueOf(entry.uniqueUsers()),
                                "uses", String.valueOf(entry.uses()),
                                "pct", InsightRules.formatPct(entry.sharePct())
                        )));
                    }
                    FeatureKind otherKind = kind == FeatureKind.ADOPTION ? FeatureKind.FRICTION : FeatureKind.ADOPTION;
                    String otherLabel = platform.languages().plain(plugin, locale, otherKind.langKey(), Map.of());
                    platform.forms().simple(plugin, "funnel:features")
                            .title(text(locale, "bedrock.features-title", Map.of("kind", kindLabel, "range", filter.rangeDays() + "d")))
                            .content(Component.text(body.toString()))
                            .button("toggle", text(locale, "bedrock.btn-features-toggle", Map.of("kind", otherLabel)),
                                    click -> openFeatures(click.player(), otherKind))
                            .button("filter", text(locale, "bedrock.btn-filter", Map.of()),
                                    click -> filterDialog.open(click.player(), p -> openFeatures(p, kind)))
                            .button("back", text(locale, "bedrock.btn-back", Map.of()),
                                    click -> openHub(click.player()))
                            .open(online);
                }));
    }

    public void openEconomy(Player player, int tab) {
        Filter filter = reports.getFilter(player.getUniqueId());
        reports.loadEconomy(filter).whenComplete((report, error) ->
                platform.scheduler().scoped(plugin).runOnlinePlayer(player.getUniqueId(), online -> {
                    if (error != null) {
                        platform.languages().send(online, plugin, "report.failed", Map.of());
                        return;
                    }
                    String locale = platform.languages().resolveLocale(online);
                    int activeTab = Math.max(0, Math.min(2, tab));
                    int nextTab = (activeTab + 1) % 3;
                    List<EconEntry> list = switch (activeTab) {
                        case 1 -> report.topPaidSources();
                        case 2 -> report.topSinks();
                        default -> report.topFreeSources();
                    };
                    String tabKey = switch (activeTab) {
                        case 1 -> "gui.economy.tab-name-paid";
                        case 2 -> "gui.economy.tab-name-spend";
                        default -> "gui.economy.tab-name-free";
                    };
                    String nextKey = switch (nextTab) {
                        case 1 -> "gui.economy.tab-name-paid";
                        case 2 -> "gui.economy.tab-name-spend";
                        default -> "gui.economy.tab-name-free";
                    };
                    String tabLabel = platform.languages().plain(plugin, locale, tabKey, Map.of());
                    String nextLabel = platform.languages().plain(plugin, locale, nextKey, Map.of());

                    StringBuilder body = new StringBuilder(platform.languages().plain(plugin, locale, "bedrock.economy-content", Map.of(
                            "tab", tabLabel,
                            "free_rate", String.format(Locale.ROOT, "%.1f", report.freeEarnPerHour()),
                            "spend_rate", String.format(Locale.ROOT, "%.1f", report.spendPerHour()),
                            "sink_pct", InsightRules.formatPct(report.sinkRatioPct()),
                            "hours", String.format(Locale.ROOT, "%.1f", report.activePlayerMinutes() / 60.0)
                    )));
                    int rank = 1;
                    for (EconEntry entry : list.stream().limit(10).toList()) {
                        body.append('\n').append(platform.languages().plain(plugin, locale, "bedrock.economy-line", Map.of(
                                "rank", String.valueOf(rank++),
                                "name", entry.displayName(),
                                "amount", String.valueOf(entry.totalAmount()),
                                "unique", String.valueOf(entry.uniqueUsers()),
                                "pct", InsightRules.formatPct(entry.sharePct())
                        )));
                    }
                    platform.forms().simple(plugin, "funnel:economy")
                            .title(text(locale, "bedrock.economy-title", Map.of("tab", tabLabel, "range", filter.rangeDays() + "d")))
                            .content(Component.text(body.toString()))
                            .button("toggle", text(locale, "bedrock.btn-economy-toggle", Map.of("tab", nextLabel)),
                                    click -> openEconomy(click.player(), nextTab))
                            .button("filter", text(locale, "bedrock.btn-filter", Map.of()),
                                    click -> filterDialog.open(click.player(), p -> openEconomy(p, activeTab)))
                            .button("back", text(locale, "bedrock.btn-back", Map.of()),
                                    click -> openHub(click.player()))
                            .open(online);
                }));
    }

    public void openSegments(Player player, SegmentDimension dim) {
        Filter filter = reports.getFilter(player.getUniqueId());
        reports.loadSegments(filter, dim).whenComplete((report, error) ->
                platform.scheduler().scoped(plugin).runOnlinePlayer(player.getUniqueId(), online -> {
                    if (error != null) {
                        platform.languages().send(online, plugin, "report.failed", Map.of());
                        return;
                    }
                    String locale = platform.languages().resolveLocale(online);
                    String dimLabel = platform.languages().plain(plugin, locale, dim.langKey(), Map.of());
                    SegmentDimension nextDim = dim.next();
                    String nextLabel = platform.languages().plain(plugin, locale, nextDim.langKey(), Map.of());

                    StringBuilder body = new StringBuilder(platform.languages().plain(plugin, locale, "bedrock.segments-content", Map.of(
                            "dim", dimLabel,
                            "insight", resolveInsightPlain(locale, report.insight())
                    )));
                    for (SegmentEntry e : report.entries()) {
                        String bucketLabel = platform.languages().plain(plugin, locale, dim.bucketLangKey(e.bucket()), Map.of());
                        body.append('\n').append(platform.languages().plain(plugin, locale, "bedrock.segments-line", Map.of(
                                "bucket", bucketLabel,
                                "active", String.valueOf(e.activeUsers()),
                                "avg_mins", String.format(Locale.ROOT, "%.1f", e.avgSessionMinutes()),
                                "early_pct", InsightRules.formatPct(e.earlyQuitPct()),
                                "d1", InsightRules.formatPct(e.d1Pct()),
                                "payer_pct", InsightRules.formatPct(e.payerConversionPct())
                        )));
                    }
                    platform.forms().simple(plugin, "funnel:segments")
                            .title(text(locale, "bedrock.segments-title", Map.of("dim", dimLabel, "range", filter.rangeDays() + "d")))
                            .content(Component.text(body.toString()))
                            .button("toggle", text(locale, "bedrock.btn-segments-toggle", Map.of("dim", nextLabel)),
                                    click -> openSegments(click.player(), nextDim))
                            .button("filter", text(locale, "bedrock.btn-filter", Map.of()),
                                    click -> filterDialog.open(click.player(), p -> openSegments(p, dim)))
                            .button("back", text(locale, "bedrock.btn-back", Map.of()),
                                    click -> openHub(click.player()))
                            .open(online);
                }));
    }

    public void openHeatmapWorlds(Player player) {
        Filter filter = reports.getFilter(player.getUniqueId());
        reports.loadHeatmapWorlds(filter).whenComplete((worlds, error) ->
                platform.scheduler().scoped(plugin).runOnlinePlayer(player.getUniqueId(), online -> {
                    if (error != null) {
                        platform.languages().send(online, plugin, "report.failed", Map.of());
                        return;
                    }
                    String locale = platform.languages().resolveLocale(online);
                    BedrockFormService.SimpleBuilder form = platform.forms().simple(plugin, "funnel:heatmap")
                            .title(text(locale, "bedrock.heatmap-title", Map.of("server", serverLabel(locale, filter.serverId()))))
                            .content(text(locale, "bedrock.heatmap-content", Map.of()));
                    for (DictEntry world : worlds) {
                        String worldName = ReportService.localName(world.name());
                        form.button(world.name(), Component.text(worldName + " (" + ReportService.serverOf(world.name()) + ")"),
                                click -> openHotspots(click.player(), world.name(), HeatLayer.QUIT_NEWBIE));
                    }
                    form.button("back", text(locale, "bedrock.btn-back", Map.of()), click -> openHub(click.player()));
                    form.open(online);
                }));
    }

    public void openHotspots(Player player, String fullWorldName, HeatLayer layer) {
        Filter filter = reports.getFilter(player.getUniqueId());
        reports.loadHotspots(fullWorldName, layer, filter.rangeDays(), 12).whenComplete((entries, error) ->
                platform.scheduler().scoped(plugin).runOnlinePlayer(player.getUniqueId(), online -> {
                    if (error != null) {
                        platform.languages().send(online, plugin, "report.failed", Map.of());
                        return;
                    }
                    String locale = platform.languages().resolveLocale(online);
                    String layerName = platform.languages().plain(plugin, locale, layer.langKey(), Map.of());
                    BedrockFormService.SimpleBuilder form = platform.forms().simple(plugin, "funnel:hotspots")
                            .title(text(locale, "bedrock.hotspots-title", Map.of(
                                    "world", ReportService.localName(fullWorldName),
                                    "layer", layerName
                            )))
                            .content(text(locale, "bedrock.hotspots-content", Map.of()));
                    int rank = 1;
                    for (HotspotEntry entry : entries) {
                        final int r = rank++;
                        form.button("hs_" + r,
                                text(locale, "bedrock.hotspot-btn", Map.of(
                                        "rank", String.valueOf(r),
                                        "x", String.valueOf(entry.centerX()),
                                        "z", String.valueOf(entry.centerZ()),
                                        "hits", String.valueOf(entry.hits())
                                )),
                                click -> FunnelMenus.teleportToHotspot(plugin, platform, tracking, click.player(), entry));
                    }
                    form.button("back", text(locale, "bedrock.btn-back", Map.of()), click -> openHeatmapWorlds(click.player()));
                    form.open(online);
                }));
    }

    private String resolveInsightPlain(String locale, Insight insight) {
        Map<String, String> ph = insight.placeholders();
        if (ph.containsKey("reason")) {
            Map<String, String> copy = new HashMap<>(ph);
            copy.put("reason", platform.languages().plain(plugin, locale, ph.get("reason"), Map.of()));
            ph = copy;
        }
        return platform.languages().plain(plugin, locale, insight.messageKey(), ph);
    }

    private String serverLabel(String locale, String serverId) {
        return "all".equalsIgnoreCase(serverId)
                ? platform.languages().plain(plugin, locale, "dialog.filter.server-all", Map.of())
                : serverId;
    }

    private Component text(String locale, String key, Map<String, String> placeholders) {
        return platform.languages().component(plugin, locale, key, placeholders);
    }
}
