package com.ledat.funnel.command;

import com.ledat.funnel.core.FunnelConfig;
import com.ledat.funnel.core.FunnelConfig.CompileResult;
import com.ledat.funnel.core.FunnelConfig.CompiledConfig;
import com.ledat.funnel.core.FunnelRules;
import com.ledat.funnel.core.HeatmapMath;
import com.ledat.funnel.core.InsightRules;
import com.ledat.funnel.core.RetentionMath;
import com.ledat.funnel.gui.FunnelMenus;
import com.ledat.funnel.hook.HookManager;
import com.ledat.funnel.model.ChurnReport;
import com.ledat.funnel.model.CohortReport;
import com.ledat.funnel.model.DebugSnapshot;
import com.ledat.funnel.model.DurationBucket;
import com.ledat.funnel.model.FeatureEntry;
import com.ledat.funnel.model.FeatureKind;
import com.ledat.funnel.model.Filter;
import com.ledat.funnel.model.FunnelDef;
import com.ledat.funnel.model.FunnelReport;
import com.ledat.funnel.model.HeatLayer;
import com.ledat.funnel.model.HookStatus;
import com.ledat.funnel.model.Insight;
import com.ledat.funnel.model.PlayerSegment;
import com.ledat.funnel.model.QuitReasonCode;
import com.ledat.funnel.model.StepReport;
import com.ledat.funnel.service.FlushService;
import com.ledat.funnel.service.GrafanaExporter;
import com.ledat.funnel.service.ReportService;
import com.ledat.funnel.service.TrackingService;
import com.ledat.funnel.storage.FunnelRepository;
import com.ledat.funnel.storage.FunnelRepository.ChurnQueryResult;
import com.ledat.funnel.storage.FunnelRepository.RawHotspot;
import com.ledat.funnel.template.sound.SoundPalette;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import vn.ledat.platform.api.LeDatPlatformApi;
import vn.ledat.platform.api.command.CommandContext;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Registers and handles the {@code /funnel} command tree via {@code platform.commands()}.
 */
public final class FunnelCommand {

    private static final DateTimeFormatter TIME_FORMAT = DateTimeFormatter.ofPattern("HH:mm:ss");

    private final Plugin plugin;
    private final LeDatPlatformApi platform;
    private final TrackingService tracking;
    private final FlushService flush;
    private final FunnelRepository repository;
    private final ReportService reports;
    private final FunnelMenus menus;
    private final GrafanaExporter grafana;
    private final HookManager hookManager;

    public FunnelCommand(
            Plugin plugin,
            LeDatPlatformApi platform,
            TrackingService tracking,
            FlushService flush,
            FunnelRepository repository,
            ReportService reports,
            FunnelMenus menus,
            GrafanaExporter grafana,
            HookManager hookManager
    ) {
        this.plugin = plugin;
        this.platform = platform;
        this.tracking = tracking;
        this.flush = flush;
        this.repository = repository;
        this.reports = reports;
        this.menus = menus;
        this.grafana = grafana;
        this.hookManager = hookManager;
    }

    public void register() {
        platform.commands().command(plugin, "funnel")
                .permission("ledatfunnel.view")
                .usageKey("command.invalid-usage")
                .rateLimit(4, Duration.ofSeconds(2))
                .executor(ctx -> {
                    if (ctx.sender() instanceof Player player) {
                        menus.openHub(player);
                    } else {
                        sendList(ctx.sender(), "command.root-phase1", Map.of());
                    }
                })
                .subCommand("stats", sub -> sub
                        .permission("ledatfunnel.view")
                        .rateLimit(4, Duration.ofSeconds(2))
                        .wordArgument("funnel")
                        .optionalWordArgument("range")
                        .minArgs(1).maxArgs(2)
                        .suggestions("funnel", ctx -> new ArrayList<>(tracking.allKnownFunnels().keySet()))
                        .suggestions("range", ctx -> List.of("7d", "30d", "90d"))
                        .executor(this::handleStats))
                .subCommand("churn", sub -> sub
                        .permission("ledatfunnel.view")
                        .rateLimit(4, Duration.ofSeconds(2))
                        .optionalWordArgument("range")
                        .optionalWordArgument("segment")
                        .minArgs(0).maxArgs(2)
                        .suggestions("range", ctx -> List.of("7d", "30d", "90d"))
                        .suggestions("segment", ctx -> List.of("all", "new", "returning"))
                        .executor(this::handleChurn))
                .subCommand("features", sub -> sub
                        .permission("ledatfunnel.view")
                        .rateLimit(4, Duration.ofSeconds(2))
                        .optionalWordArgument("range")
                        .optionalWordArgument("kind")
                        .minArgs(0).maxArgs(2)
                        .suggestions("range", ctx -> List.of("7d", "30d", "90d"))
                        .suggestions("kind", ctx -> List.of("adoption", "friction"))
                        .executor(this::handleFeatures))
                .subCommand("hooks", sub -> sub
                        .permission("ledatfunnel.admin")
                        .rateLimit(4, Duration.ofSeconds(2))
                        .exactArgs(0)
                        .executor(this::handleHooks))
                .subCommand("heatmap", sub -> sub
                        .permission("ledatfunnel.view")
                        .rateLimit(4, Duration.ofSeconds(2))
                        .wordArgument("world")
                        .optionalWordArgument("layer")
                        .optionalWordArgument("range")
                        .minArgs(1).maxArgs(3)
                        .suggestions("world", ctx -> Bukkit.getWorlds().stream().map(World::getName).toList())
                        .suggestions("layer", ctx -> List.of("quit_newbie", "quit", "death", "presence", "kill"))
                        .suggestions("range", ctx -> List.of("7d", "14d", "30d"))
                        .executor(this::handleHeatmap))
                .subCommand("step", sub -> sub
                        .permission("ledatfunnel.step")
                        .playerArgument("player")
                        .wordArgument("funnel")
                        .integerArgument("step", 1, 250)
                        .exactArgs(3)
                        .suggestions("funnel", ctx -> new ArrayList<>(tracking.allKnownFunnels().keySet()))
                        .executor(this::handleStep))
                .subCommand("debug", sub -> sub
                        .permission("ledatfunnel.admin")
                        .exactArgs(0)
                        .executor(this::handleDebug))
                .subCommand("grafana", sub -> sub
                        .permission("ledatfunnel.admin")
                        .exactArgs(0)
                        .executor(this::handleGrafana))
                .subCommand("reload", sub -> sub
                        .permission("ledatfunnel.reload")
                        .exactArgs(0)
                        .executor(this::handleReload))
                .register();
    }

    private void handleStats(CommandContext ctx) {
        CommandSender sender = ctx.sender();
        String funnelKey = ctx.arg(0);
        FunnelDef def = tracking.findFunnel(funnelKey);
        if (def == null) {
            send(sender, "stats.not-found", Map.of("funnel", funnelKey));
            return;
        }
        int rangeDays = parseRange(ctx.arg(1, "7d"), 7, 30, 90);
        if (rangeDays < 0) {
            send(sender, "stats.invalid-range", Map.of());
            return;
        }
        CompiledConfig cfg = tracking.config();
        String fullName = cfg.fullFunnelName(def.key());
        Integer funnelId = flush.funnelId(fullName);
        if (funnelId == null) {
            send(sender, "stats.no-data", Map.of());
            return;
        }
        int today = RetentionMath.day(Instant.now().getEpochSecond(), cfg.timezone());
        int fromDay = today - rangeDays + 1;

        repository.queryFunnelAggregates(funnelId, fromDay, today).whenComplete((aggs, error) ->
                platform.scheduler().scoped(plugin).runSender(sender, () -> {
                    if (error != null) {
                        send(sender, "report.failed", Map.of());
                        return;
                    }
                    FunnelReport report = FunnelRules.buildReport(fullName, def, rangeDays, aggs, cfg.minSample());
                    if (report.started() == 0) {
                        send(sender, "stats.no-data", Map.of());
                        return;
                    }
                    String rangeLabel = rangeDays + "d";
                    send(sender, "stats.header", Map.of("funnel", report.displayName(), "range", rangeLabel));
                    String locale = platform.languages().resolveLocale(sender);
                    String bottleneckText = report.bottleneckStep() > 0
                            ? String.valueOf(report.bottleneckStep())
                            : platform.languages().plain(plugin, locale, "stats.no-bottleneck", Map.of());
                    send(sender, "stats.summary", Map.of(
                            "started", String.valueOf(report.started()),
                            "completion", InsightRules.formatPct(report.completionPct()),
                            "bottleneck", bottleneckText
                    ));
                    int limit = Math.min(5, report.steps().size());
                    for (int i = 0; i < limit; i++) {
                        StepReport step = report.steps().get(i);
                        String key = step.fromPrevPct() >= 70.0
                                ? "stats.step-line-good"
                                : (step.fromPrevPct() >= 40.0 ? "stats.step-line-warn" : "stats.step-line-bad");
                        send(sender, key, Map.of(
                                "step", String.valueOf(step.step()),
                                "name", step.name(),
                                "reached", String.valueOf(step.reached()),
                                "from_prev", InsightRules.formatPct(step.fromPrevPct()),
                                "lost", String.valueOf(step.lost()),
                                "quit_here", String.valueOf(step.quitHere()),
                                "avg_time", step.avgSeconds() > 0 ? InsightRules.formatDuration(step.avgSeconds()) : "-"
                        ));
                    }
                }));
    }

    private void handleChurn(CommandContext ctx) {
        CommandSender sender = ctx.sender();
        int rangeDays = parseRange(ctx.arg(0, "7d"), 7, 30, 90);
        if (rangeDays < 0) {
            send(sender, "stats.invalid-range", Map.of());
            return;
        }
        PlayerSegment segment = PlayerSegment.fromCli(ctx.arg(1, "all"));
        if (segment == null) {
            send(sender, "churn.invalid-segment", Map.of());
            return;
        }
        CompiledConfig cfg = tracking.config();
        Integer serverId = flush.serverId(cfg.serverId());
        if (serverId == null) {
            send(sender, "churn.no-data", Map.of());
            return;
        }
        int today = RetentionMath.day(Instant.now().getEpochSecond(), cfg.timezone());
        int fromDay = today - rangeDays + 1;

        repository.queryChurnSummary(serverId, fromDay, today, segment, today).whenComplete((res, error) ->
                platform.scheduler().scoped(plugin).runSender(sender, () -> {
                    if (error != null) {
                        send(sender, "report.failed", Map.of());
                        return;
                    }
                    if (res.totalQuits() == 0 && res.cohort().newPlayers() == 0) {
                        send(sender, "churn.no-data", Map.of());
                        return;
                    }
                    ChurnReport report = buildChurnReport(rangeDays, segment, res, cfg.minSample());
                    String locale = platform.languages().resolveLocale(sender);
                    String segLabel = platform.languages().plain(plugin, locale, segment.langKey(), Map.of());
                    String insightText = resolveInsightText(locale, report.insight());

                    send(sender, "churn.header", Map.of("range", rangeDays + "d", "segment", segLabel));
                    send(sender, "churn.overview", Map.of(
                            "total", String.valueOf(report.totalQuits()),
                            "early_pct", InsightRules.formatPct(report.earlyQuitPct()),
                            "insight", insightText
                    ));
                    CohortReport c = report.cohort();
                    send(sender, "churn.cohort", Map.of(
                            "new_players", String.valueOf(c.newPlayers()),
                            "d1", InsightRules.formatPct(c.d1Pct()),
                            "d3", InsightRules.formatPct(c.d3Pct()),
                            "d7", InsightRules.formatPct(c.d7Pct())
                    ));
                    send(sender, "churn.first-five", Map.of(
                            "moved", InsightRules.formatPct(c.m5MovedPct()),
                            "engaged", InsightRules.formatPct(c.m5EngagedPct()),
                            "cmd_gui", InsightRules.formatPct(c.m5CmdGuiPct()),
                            "death", InsightRules.formatPct(c.m5DeathPct())
                    ));

                    List<Map.Entry<QuitReasonCode, Long>> topReasons = report.byReason().entrySet().stream()
                            .filter(e -> e.getValue() > 0)
                            .sorted(Map.Entry.<QuitReasonCode, Long>comparingByValue(Comparator.reverseOrder()))
                            .limit(4)
                            .toList();
                    for (Map.Entry<QuitReasonCode, Long> entry : topReasons) {
                        String reasonLabel = platform.languages().plain(plugin, locale, entry.getKey().langKey(), Map.of());
                        double pct = RetentionMath.percentage(entry.getValue(), report.totalQuits());
                        send(sender, "churn.reason-line", Map.of(
                                "reason", reasonLabel,
                                "count", String.valueOf(entry.getValue()),
                                "pct", InsightRules.formatPct(pct)
                        ));
                    }
                }));
    }

    private void handleHeatmap(CommandContext ctx) {
        CommandSender sender = ctx.sender();
        String worldName = ctx.arg(0);
        HeatLayer layer = HeatLayer.fromCli(ctx.arg(1, "quit_newbie"));
        if (layer == null) {
            send(sender, "heatmap.invalid-layer", Map.of());
            return;
        }
        int rangeDays = parseRange(ctx.arg(2, "7d"), 7, 14, 30);
        if (rangeDays < 0) {
            send(sender, "heatmap.invalid-range", Map.of());
            return;
        }
        CompiledConfig cfg = tracking.config();
        String fullWorld = cfg.fullWorldName(worldName);
        Integer worldId = flush.worldId(fullWorld);
        if (worldId == null) {
            send(sender, "heatmap.no-data", Map.of());
            return;
        }
        int cellSize = cfg.heatRuleFor(worldName).cellSize();
        int today = RetentionMath.day(Instant.now().getEpochSecond(), cfg.timezone());
        int fromDay = today - rangeDays + 1;

        repository.queryHeatTotal(worldId, layer, fromDay, today)
                .thenCombine(repository.queryHotspots(worldId, layer, fromDay, today, 6),
                        (total, rows) -> new Object[]{total, rows})
                .whenComplete((pair, error) -> platform.scheduler().scoped(plugin).runSender(sender, () -> {
                    if (error != null) {
                        send(sender, "report.failed", Map.of());
                        return;
                    }
                    long total = (Long) pair[0];
                    @SuppressWarnings("unchecked")
                    List<RawHotspot> rows = (List<RawHotspot>) pair[1];
                    if (rows.isEmpty() || total == 0) {
                        send(sender, "heatmap.no-data", Map.of());
                        return;
                    }
                    String locale = platform.languages().resolveLocale(sender);
                    String layerLabel = platform.languages().plain(plugin, locale, layer.langKey(), Map.of());
                    send(sender, "heatmap.header", Map.of(
                            "world", worldName,
                            "layer", layerLabel,
                            "range", rangeDays + "d"
                    ));
                    int rank = 1;
                    for (RawHotspot row : rows) {
                        int cx = HeatmapMath.cellCenter(row.cx(), cellSize);
                        int cz = HeatmapMath.cellCenter(row.cz(), cellSize);
                        double pct = RetentionMath.percentage(row.hits(), total);
                        send(sender, "heatmap.line", Map.of(
                                "rank", String.valueOf(rank++),
                                "x", String.valueOf(cx),
                                "z", String.valueOf(cz),
                                "half", String.valueOf(Math.max(1, cellSize / 2)),
                                "hits", String.valueOf(row.hits()),
                                "pct", InsightRules.formatPct(pct)
                        ));
                    }
                }));
    }

    private void handleStep(CommandContext ctx) {
        CommandSender sender = ctx.sender();
        Player target = ctx.onlinePlayerArg(0).orElse(null);
        if (target == null) {
            send(sender, "command.step.player-not-found", Map.of("player", ctx.arg(0)));
            return;
        }
        String funnelKey = ctx.arg(1);
        FunnelDef def = tracking.findFunnel(funnelKey);
        if (def == null) {
            send(sender, "command.step.invalid-funnel", Map.of("funnel", funnelKey));
            return;
        }
        int step = ctx.intArg(2, 0);
        if (step < 1 || step > def.stepCount()) {
            send(sender, "command.step.invalid-step", Map.of("step", String.valueOf(step), "funnel", funnelKey));
            return;
        }
        platform.scheduler().scoped(plugin).runEntity(target, () -> {
            boolean accepted = tracking.recordStep(target, funnelKey, step, null);
            platform.scheduler().scoped(plugin).runSender(sender, () -> {
                if (accepted) {
                    send(sender, "command.step.success", Map.of(
                            "step", String.valueOf(step),
                            "funnel", funnelKey,
                            "player", target.getName()
                    ));
                } else {
                    send(sender, "command.step.ignored", Map.of());
                }
            });
        });
    }

    private void handleDebug(CommandContext ctx) {
        DebugSnapshot snap = flush.debugSnapshot();
        ZoneId tz = tracking.config().timezone();
        String lastFlushStr = snap.lastFlushEpochSec() > 0
                ? TIME_FORMAT.format(Instant.ofEpochSecond(snap.lastFlushEpochSec()).atZone(tz))
                : "-";
        sendList(ctx.sender(), "debug.lines", Map.ofEntries(
                Map.entry("server_id", snap.serverId()),
                Map.entry("sessions", String.valueOf(snap.activeSessions())),
                Map.entry("funnel_keys", String.valueOf(snap.funnelKeys())),
                Map.entry("cohort_keys", String.valueOf(snap.cohortKeys())),
                Map.entry("quit_keys", String.valueOf(snap.quitKeys())),
                Map.entry("heat_keys", String.valueOf(snap.heatKeys())),
                Map.entry("feature_keys", String.valueOf(snap.featureKeys())),
                Map.entry("active_hooks", String.valueOf(snap.activeHooks())),
                Map.entry("last_flush", lastFlushStr),
                Map.entry("last_duration", String.valueOf(snap.lastFlushDurationMs())),
                Map.entry("dict_size", String.valueOf(snap.dictSize())),
                Map.entry("failures", String.valueOf(snap.consecutiveFailures())),
                Map.entry("dropped", String.valueOf(snap.droppedOnOverflow())),
                Map.entry("last_error", snap.lastError())
        ));
    }

    private void handleFeatures(CommandContext ctx) {
        CommandSender sender = ctx.sender();
        int rangeDays = parseRange(ctx.arg(0, "7d"), 7, 30, 90);
        if (rangeDays < 0) {
            send(sender, "stats.invalid-range", Map.of());
            return;
        }
        FeatureKind kind = FeatureKind.fromCli(ctx.arg(1, "adoption"));
        if (kind == null) {
            send(sender, "features.invalid-kind", Map.of());
            return;
        }
        CompiledConfig cfg = tracking.config();
        Filter filter = new Filter(rangeDays, cfg.serverId(), PlayerSegment.ALL);
        reports.loadFeatures(filter, kind, 10).whenComplete((report, error) ->
                platform.scheduler().scoped(plugin).runSender(sender, () -> {
                    if (error != null || report == null) {
                        send(sender, "report.failed", Map.of());
                        return;
                    }
                    if (report.entries().isEmpty()) {
                        send(sender, "features.no-data", Map.of());
                        return;
                    }
                    String locale = platform.languages().resolveLocale(sender);
                    String kindLabel = platform.languages().plain(plugin, locale, kind.langKey(), Map.of());
                    send(sender, "features.header", Map.of(
                            "kind", kindLabel,
                            "range", rangeDays + "d",
                            "server", cfg.serverId()
                    ));
                    int rank = 1;
                    for (FeatureEntry entry : report.entries()) {
                        send(sender, "features.line", Map.of(
                                "rank", String.valueOf(rank++),
                                "name", entry.displayName(),
                                "unique", String.valueOf(entry.uniqueUsers()),
                                "uses", String.valueOf(entry.uses()),
                                "pct", InsightRules.formatPct(entry.sharePct())
                        ));
                    }
                }));
    }

    private void handleHooks(CommandContext ctx) {
        CommandSender sender = ctx.sender();
        List<HookStatus> statuses = hookManager != null ? hookManager.statuses() : List.of();
        long activeCount = statuses.stream().filter(s -> s.state() == HookStatus.State.ACTIVE).count();
        send(sender, "hooks.header", Map.of(
                "active", String.valueOf(activeCount),
                "total", String.valueOf(statuses.size())
        ));
        String locale = platform.languages().resolveLocale(sender);
        for (HookStatus st : statuses) {
            String key = switch (st.state()) {
                case ACTIVE -> "hooks.line-active";
                case DISABLED_CONFIG -> "hooks.line-disabled";
                case NOT_INSTALLED -> "hooks.line-missing";
                case FAILED -> "hooks.line-failed";
            };
            String stateText = platform.languages().plain(plugin, locale, st.state().langKey(), Map.of());
            send(sender, key, Map.of(
                    "plugin", st.pluginName(),
                    "id", st.id(),
                    "state", stateText,
                    "detail", st.detail(),
                    "triggers", String.valueOf(st.triggers())
            ));
        }
    }

    private void handleReload(CommandContext ctx) {
        CommandSender sender = ctx.sender();
        plugin.reloadConfig();
        CompileResult compiled = FunnelConfig.compile(plugin.getConfig());
        for (String w : compiled.warnings()) {
            plugin.getLogger().warning("[config] " + w);
        }
        if (!compiled.isValid()) {
            for (String e : compiled.errors()) {
                plugin.getLogger().severe("[config] " + e);
            }
            send(sender, "command.reload.failed", Map.of());
            if (sender instanceof Player p) {
                SoundPalette.ERROR.play(platform, plugin, p);
            }
            return;
        }
        tracking.updateConfig(compiled.config());
        reports.invalidateAll();
        platform.languages().reload(plugin);
        flush.registerConfiguredEntries();
        send(sender, "command.reload.success", Map.of());
        if (sender instanceof Player p) {
            SoundPalette.CONFIRM.play(platform, plugin, p);
        }
    }

    private void handleGrafana(CommandContext ctx) {
        CommandSender sender = ctx.sender();
        grafana.exportAll().whenComplete((count, error) ->
                platform.scheduler().scoped(plugin).runSender(sender, () -> {
                    if (error != null) {
                        String msg = error.getCause() != null ? error.getCause().getMessage() : error.getMessage();
                        send(sender, "command.grafana.failed", Map.of("error", msg == null ? "unknown" : msg));
                        if (sender instanceof Player p) {
                            SoundPalette.ERROR.play(platform, plugin, p);
                        }
                        return;
                    }
                    send(sender, "command.grafana.success", Map.of("count", String.valueOf(count)));
                    if (sender instanceof Player p) {
                        SoundPalette.CONFIRM.play(platform, plugin, p);
                    }
                }));
    }

    private ChurnReport buildChurnReport(int rangeDays, PlayerSegment segment, ChurnQueryResult res, int minSample) {
        long early = res.byBucket().getOrDefault(DurationBucket.UNDER_1M, 0L)
                + res.byBucket().getOrDefault(DurationBucket.M1_5, 0L);
        double earlyPct = RetentionMath.percentage(early, res.totalQuits());
        Insight insight = InsightRules.forChurn(segment, res.totalQuits(), res.byBucket(), res.byReason(), res.cohort(), minSample);
        return new ChurnReport(rangeDays, segment, res.totalQuits(), earlyPct, res.byBucket(), res.byReason(), res.cohort(), insight);
    }

    private String resolveInsightText(String locale, Insight insight) {
        Map<String, String> ph = insight.placeholders();
        if (ph.containsKey("reason")) {
            String reasonPlain = platform.languages().plain(plugin, locale, ph.get("reason"), Map.of());
            ph = new java.util.HashMap<>(ph);
            ph.put("reason", reasonPlain);
        }
        return platform.languages().plain(plugin, locale, insight.messageKey(), ph);
    }

    private static int parseRange(String raw, int a, int b, int c) {
        if (raw == null || raw.isBlank()) {
            return a;
        }
        String clean = raw.trim().toLowerCase(Locale.ROOT);
        if (clean.equals(a + "d")) return a;
        if (clean.equals(b + "d")) return b;
        if (clean.equals(c + "d")) return c;
        return -1;
    }

    private void send(CommandSender sender, String key, Map<String, String> placeholders) {
        platform.languages().send(sender, plugin, key, placeholders);
    }

    private void sendList(CommandSender sender, String key, Map<String, String> placeholders) {
        platform.languages().sendList(sender, plugin, key, List.of(), placeholders);
    }
}
