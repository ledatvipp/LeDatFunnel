package com.ledat.funnel.command;

import com.ledat.funnel.core.FunnelConfig;
import com.ledat.funnel.core.FunnelConfig.CompileResult;
import com.ledat.funnel.core.FunnelConfig.CompiledConfig;
import com.ledat.funnel.core.FunnelRules;
import com.ledat.funnel.core.HeatmapMath;
import com.ledat.funnel.core.InsightRules;
import com.ledat.funnel.core.PlayerPdcCodec;
import com.ledat.funnel.core.PlayerSnapshotCodec;
import com.ledat.funnel.core.RetentionMath;
import com.ledat.funnel.gui.FunnelMenus;
import com.ledat.funnel.hook.HookManager;
import com.ledat.funnel.model.ChurnReport;
import com.ledat.funnel.model.CohortReport;
import com.ledat.funnel.model.DebugSnapshot;
import com.ledat.funnel.model.DurationBucket;
import com.ledat.funnel.model.EconEntry;
import com.ledat.funnel.model.EconFlowKind;
import com.ledat.funnel.model.EconReport;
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
import com.ledat.funnel.model.SegmentDimension;
import com.ledat.funnel.model.SegmentEntry;
import com.ledat.funnel.model.SegmentReport;
import com.ledat.funnel.model.StepReport;
import com.ledat.funnel.service.FlushService;
import com.ledat.funnel.service.GrafanaExporter;
import com.ledat.funnel.service.MaintenanceService;
import com.ledat.funnel.service.ReportService;
import com.ledat.funnel.service.TrackingService;
import com.ledat.funnel.storage.FunnelRepository;
import com.ledat.funnel.storage.FunnelRepository.ChurnQueryResult;
import com.ledat.funnel.storage.FunnelRepository.PlayerSnapshotRow;
import com.ledat.funnel.storage.FunnelRepository.RawEconRow;
import com.ledat.funnel.storage.FunnelRepository.RawFeatureRow;
import com.ledat.funnel.storage.FunnelRepository.RawHotspot;
import com.ledat.funnel.storage.FunnelRepository.TableStorageStat;
import com.ledat.funnel.template.sound.SoundPalette;
import net.kyori.adventure.text.minimessage.MiniMessage;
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
    private final MaintenanceService maintenance;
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
        this(plugin, platform, tracking, flush, repository, null, reports, menus, grafana, hookManager);
    }

    public FunnelCommand(
            Plugin plugin,
            LeDatPlatformApi platform,
            TrackingService tracking,
            FlushService flush,
            FunnelRepository repository,
            MaintenanceService maintenance,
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
        this.maintenance = maintenance;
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
                .subCommand("economy", sub -> sub
                        .permission("ledatfunnel.view")
                        .rateLimit(4, Duration.ofSeconds(2))
                        .optionalWordArgument("range")
                        .optionalWordArgument("flow")
                        .minArgs(0).maxArgs(2)
                        .suggestions("range", ctx -> List.of("7d", "30d", "90d"))
                        .suggestions("flow", ctx -> List.of("all", "free", "paid", "spend"))
                        .executor(this::handleEconomy))
                .subCommand("segments", sub -> sub
                        .permission("ledatfunnel.view")
                        .rateLimit(4, Duration.ofSeconds(2))
                        .optionalWordArgument("range")
                        .optionalWordArgument("dim")
                        .minArgs(0).maxArgs(2)
                        .suggestions("range", ctx -> List.of("7d", "30d", "90d"))
                        .suggestions("dim", ctx -> List.of("platform", "monetization", "acquisition", "discord", "checkin"))
                        .executor(this::handleSegments))
                .subCommand("player", sub -> sub
                        .permission("ledatfunnel.view")
                        .rateLimit(4, Duration.ofSeconds(2))
                        .wordArgument("target")
                        .exactArgs(1)
                        .suggestions("target", ctx -> Bukkit.getOnlinePlayers().stream().map(Player::getName).toList())
                        .executor(this::handlePlayer))
                .subCommand("trend", sub -> sub
                        .permission("ledatfunnel.view")
                        .rateLimit(4, Duration.ofSeconds(2))
                        .optionalWordArgument("range")
                        .minArgs(0).maxArgs(1)
                        .suggestions("range", ctx -> List.of("7d", "14d"))
                        .executor(this::handleTrend))
                .subCommand("hooks", sub -> sub
                        .permission("ledatfunnel.admin")
                        .rateLimit(4, Duration.ofSeconds(2))
                        .optionalWordArgument("mode")
                        .minArgs(0).maxArgs(1)
                        .suggestions("mode", ctx -> List.of("all"))
                        .executor(this::handleHooks))
                .subCommand("pdc", sub -> sub
                        .permission("ledatfunnel.admin")
                        .rateLimit(4, Duration.ofSeconds(2))
                        .wordArgument("action")
                        .optionalWordArgument("target")
                        .minArgs(1).maxArgs(2)
                        .suggestions("action", ctx -> List.of("info", "reset", "migrate"))
                        .suggestions("target", ctx -> Bukkit.getOnlinePlayers().stream().map(Player::getName).toList())
                        .executor(this::handlePdc))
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
                .subCommand("storage", sub -> sub
                        .permission("ledatfunnel.admin")
                        .rateLimit(2, Duration.ofSeconds(3))
                        .optionalWordArgument("action")
                        .minArgs(0).maxArgs(1)
                        .suggestions("action", ctx -> List.of("stats", "prune", "compact"))
                        .executor(this::handleStorage))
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
                                "avg_time", step.avgSeconds() > 0 ? InsightRules.formatDuration(step.avgSeconds()) : "-",
                                "fast_pct", InsightRules.formatPct(step.fastPct()),
                                "slow_pct", InsightRules.formatPct(step.slowPct())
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
                            "d7", InsightRules.formatPct(c.d7Pct()),
                            "d14", InsightRules.formatPct(c.d14Pct()),
                            "d30", InsightRules.formatPct(c.d30Pct())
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
                Map.entry("econ_keys", String.valueOf(snap.econKeys())),
                Map.entry("segment_keys", String.valueOf(snap.segmentKeys())),
                Map.entry("active_hooks", String.valueOf(snap.activeHooks())),
                Map.entry("scheduler_mode", snap.schedulerMode()),
                Map.entry("heatmap_scope", snap.heatmapScope()),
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

    private void handleEconomy(CommandContext ctx) {
        CommandSender sender = ctx.sender();
        int rangeDays = parseRange(ctx.arg(0, "7d"), 7, 30, 90);
        if (rangeDays < 0) {
            send(sender, "stats.invalid-range", Map.of());
            return;
        }
        String flow = ctx.arg(1, "all").trim().toLowerCase(Locale.ROOT);
        if (!List.of("all", "free", "paid", "spend").contains(flow)) {
            send(sender, "economy.invalid-flow", Map.of());
            return;
        }
        CompiledConfig cfg = tracking.config();
        Filter filter = new Filter(rangeDays, cfg.serverId(), PlayerSegment.ALL);
        reports.loadEconomy(filter).whenComplete((report, error) ->
                platform.scheduler().scoped(plugin).runSender(sender, () -> {
                    if (error != null || report == null) {
                        send(sender, "report.failed", Map.of());
                        return;
                    }
                    if (report.totalFreeEarned() == 0 && report.totalPaidEarned() == 0
                            && report.totalSpent() == 0 && report.activePlayerMinutes() == 0) {
                        send(sender, "economy.no-data", Map.of());
                        return;
                    }
                    send(sender, "economy.header", Map.of("range", rangeDays + "d", "server", cfg.serverId()));
                    send(sender, "economy.velocity", Map.of(
                            "free_rate", String.format(Locale.ROOT, "%.1f", report.freeEarnPerHour()),
                            "paid_rate", String.format(Locale.ROOT, "%.1f", report.paidEarnPerHour()),
                            "spend_rate", String.format(Locale.ROOT, "%.1f", report.spendPerHour()),
                            "sink_pct", InsightRules.formatPct(report.sinkRatioPct()),
                            "hours", String.format(Locale.ROOT, "%.1f", report.activePlayerMinutes() / 60.0)
                    ));
                    send(sender, "economy.totals", Map.of(
                            "free", String.valueOf(report.totalFreeEarned()),
                            "paid", String.valueOf(report.totalPaidEarned()),
                            "spend", String.valueOf(report.totalSpent()),
                            "p2p", String.valueOf(report.totalP2p())
                    ));
                    if ("all".equals(flow) || "free".equals(flow)) {
                        sendEconList(sender, "economy.section-free", report.topFreeSources());
                    }
                    if ("all".equals(flow) || "paid".equals(flow)) {
                        sendEconList(sender, "economy.section-paid", report.topPaidSources());
                    }
                    if ("all".equals(flow) || "spend".equals(flow)) {
                        sendEconList(sender, "economy.section-spend", report.topSinks());
                    }
                }));
    }

    private void sendEconList(CommandSender sender, String titleKey, List<EconEntry> entries) {
        if (entries.isEmpty()) {
            return;
        }
        send(sender, titleKey, Map.of());
        int rank = 1;
        for (EconEntry e : entries.stream().limit(6).toList()) {
            send(sender, "economy.line", Map.of(
                    "rank", String.valueOf(rank++),
                    "name", e.displayName(),
                    "amount", String.valueOf(e.totalAmount()),
                    "tx", String.valueOf(e.txCount()),
                    "unique", String.valueOf(e.uniqueUsers()),
                    "pct", InsightRules.formatPct(e.sharePct())
            ));
        }
    }

    private void handleSegments(CommandContext ctx) {
        CommandSender sender = ctx.sender();
        int rangeDays = parseRange(ctx.arg(0, "7d"), 7, 30, 90);
        if (rangeDays < 0) {
            send(sender, "stats.invalid-range", Map.of());
            return;
        }
        SegmentDimension dim = SegmentDimension.fromCli(ctx.arg(1, "platform"));
        if (dim == null) {
            send(sender, "segments.invalid-dim", Map.of());
            return;
        }
        CompiledConfig cfg = tracking.config();
        Filter filter = new Filter(rangeDays, cfg.serverId(), PlayerSegment.ALL);
        reports.loadSegments(filter, dim).whenComplete((report, error) ->
                platform.scheduler().scoped(plugin).runSender(sender, () -> {
                    if (error != null || report == null) {
                        send(sender, "report.failed", Map.of());
                        return;
                    }
                    boolean hasData = report.entries().stream().anyMatch(e -> e.activeUsers() > 0 || e.sessions() > 0);
                    if (!hasData) {
                        send(sender, "segments.no-data", Map.of());
                        return;
                    }
                    String locale = platform.languages().resolveLocale(sender);
                    String dimLabel = platform.languages().plain(plugin, locale, dim.langKey(), Map.of());
                    send(sender, "segments.header", Map.of(
                            "dim", dimLabel,
                            "range", rangeDays + "d",
                            "server", cfg.serverId(),
                            "insight", resolveInsightText(locale, report.insight())
                    ));
                    for (SegmentEntry e : report.entries()) {
                        String bucketLabel = platform.languages().plain(plugin, locale, dim.bucketLangKey(e.bucket()), Map.of());
                        send(sender, "segments.line", Map.ofEntries(
                                Map.entry("bucket", bucketLabel),
                                Map.entry("active", String.valueOf(e.activeUsers())),
                                Map.entry("new_users", String.valueOf(e.newUsers())),
                                Map.entry("avg_mins", String.format(Locale.ROOT, "%.1f", e.avgSessionMinutes())),
                                Map.entry("early_pct", InsightRules.formatPct(e.earlyQuitPct())),
                                Map.entry("d1", InsightRules.formatPct(e.d1Pct())),
                                Map.entry("d7", InsightRules.formatPct(e.d7Pct())),
                                Map.entry("payer_pct", InsightRules.formatPct(e.payerConversionPct()))
                        ));
                    }
                }));
    }

    private void handleHooks(CommandContext ctx) {
        CommandSender sender = ctx.sender();
        boolean showAll = "all".equalsIgnoreCase(ctx.arg(0, ""));
        List<HookStatus> statuses = hookManager != null ? hookManager.statuses() : List.of();
        long activeCount = statuses.stream().filter(s -> s.state() == HookStatus.State.ACTIVE).count();
        send(sender, "hooks.header", Map.of(
                "active", String.valueOf(activeCount),
                "total", String.valueOf(statuses.size())
        ));
        String locale = platform.languages().resolveLocale(sender);
        for (HookStatus st : statuses) {
            if (!showAll && st.state() == HookStatus.State.NOT_INSTALLED) {
                continue;
            }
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

    private void handlePdc(CommandContext ctx) {
        CommandSender sender = ctx.sender();
        String action = ctx.arg(0).toLowerCase(Locale.ROOT);
        if ("migrate".equals(action)) {
            tracking.migrateOnlinePdcAsync(migrated ->
                    platform.scheduler().scoped(plugin).runSender(sender, () -> {
                        send(sender, "pdc.migrated", Map.of(
                                "count", String.valueOf(migrated),
                                "version", String.valueOf(PlayerPdcCodec.VERSION)
                        ));
                        if (sender instanceof Player p) {
                            SoundPalette.CONFIRM.play(platform, plugin, p);
                        }
                    }));
            return;
        }
        if (!"info".equals(action) && !"reset".equals(action)) {
            send(sender, "pdc.invalid-action", Map.of());
            return;
        }
        String targetName = ctx.arg(1, "");
        Player target = targetName.isBlank()
                ? (sender instanceof Player p ? p : null)
                : Bukkit.getPlayerExact(targetName);
        if (target == null) {
            if (targetName.isBlank()) {
                send(sender, "command.player-only", Map.of());
            } else {
                send(sender, "command.step.player-not-found", Map.of("player", targetName));
            }
            return;
        }
        if ("reset".equals(action)) {
            tracking.foliaBridge().runAtEntity(target, () -> {
                if (!target.isOnline()) {
                    return;
                }
                tracking.resetPlayerPdc(target);
                platform.scheduler().scoped(plugin).runSender(sender, () -> {
                    send(sender, "pdc.reset-success", Map.of("player", target.getName()));
                    if (sender instanceof Player p) {
                        SoundPalette.CONFIRM.play(platform, plugin, p);
                    }
                });
            });
            return;
        }
        tracking.foliaBridge().runAtEntity(target, () -> {
            if (!target.isOnline()) {
                return;
            }
            TrackingService.PdcInspectSnapshot snap = tracking.inspectPlayerPdc(target);
            platform.scheduler().scoped(plugin).runSender(sender, () -> {
                if (snap == null) {
                    send(sender, "pdc.empty", Map.of("player", target.getName()));
                    return;
                }
                List<String> flags = new ArrayList<>();
                if ((snap.profileFlags() & PlayerPdcCodec.BIT_BEDROCK) != 0) flags.add("Bedrock");
                if ((snap.profileFlags() & PlayerPdcCodec.BIT_PAYER) != 0) flags.add("Payer");
                if ((snap.profileFlags() & PlayerPdcCodec.BIT_REPEAT_PAYER) != 0) flags.add("RepeatPayer");
                if ((snap.profileFlags() & PlayerPdcCodec.BIT_DISCORD_LINKED) != 0) flags.add("Discord");
                if ((snap.profileFlags() & PlayerPdcCodec.BIT_TUTORIAL_DONE) != 0) flags.add("TutorialDone");
                if ((snap.profileFlags() & PlayerPdcCodec.BIT_VIP_RANK) != 0) flags.add("VIPRank");
                if ((snap.profileFlags() & PlayerPdcCodec.BIT_DUNGEON_PLAYER) != 0) flags.add("Dungeon");
                if ((snap.profileFlags() & PlayerPdcCodec.BIT_PVP_PLAYER) != 0) flags.add("PvP");
                if ((snap.profileFlags() & PlayerPdcCodec.BIT_RESURRECTED) != 0) flags.add("Resurrected7d");
                if ((snap.profileFlags() & PlayerPdcCodec.BIT_SOCIAL_PLAYER) != 0) flags.add("Social");

                sendList(sender, "pdc.info", Map.ofEntries(
                        Map.entry("player", snap.playerName()),
                        Map.entry("version", String.valueOf(snap.version())),
                        Map.entry("bytes", String.valueOf(snap.byteSize())),
                        Map.entry("first_day", snap.firstDay() == PlayerPdcCodec.LEGACY_VETERAN_DAY ? "veteran(-1)" : String.valueOf(snap.firstDay())),
                        Map.entry("sessions", String.valueOf(snap.totalSessions())),
                        Map.entry("playtime", String.valueOf(snap.totalPlaytimeMins())),
                        Map.entry("streak", String.valueOf(snap.playStreak())),
                        Map.entry("ret_mask", Integer.toBinaryString(snap.retentionMask())),
                        Map.entry("flags", flags.isEmpty() ? "none" : String.join(", ", flags)),
                        Map.entry("funnels", snap.funnelSummaries().isEmpty() ? "none" : String.join(" | ", snap.funnelSummaries())),
                        Map.entry("state", (snap.corrupted() ? "CORRUPTED" : (snap.dirty() ? "dirty" : "clean")))
                ));
            });
        });
    }

    private void handleStorage(CommandContext ctx) {
        CommandSender sender = ctx.sender();
        String action = ctx.arg(0, "stats").trim().toLowerCase(Locale.ROOT);
        if ("prune".equals(action) || "compact".equals(action)) {
            if (maintenance == null) {
                sender.sendMessage(MiniMessage.miniMessage().deserialize("<red>MaintenanceService chưa được khởi tạo.</red>"));
                return;
            }
            boolean compact = "compact".equals(action);
            sender.sendMessage(MiniMessage.miniMessage().deserialize("<gray>Đang chạy dọn dẹp DB (" + action + ")...</gray>"));
            maintenance.runCleanupNow(compact).whenComplete((summary, error) ->
                    platform.scheduler().scoped(plugin).runSender(sender, () -> {
                        if (error != null || summary == null) {
                            String msg = error != null && error.getMessage() != null ? error.getMessage() : "unknown";
                            sender.sendMessage(MiniMessage.miniMessage().deserialize("<red>Dọn dẹp thất bại: " + msg + "</red>"));
                            return;
                        }
                        if (!summary.lockAcquired()) {
                            sender.sendMessage(MiniMessage.miniMessage().deserialize("<yellow>Một server khác đang giữ lock bảo trì hoặc tác vụ đang chạy.</yellow>"));
                            return;
                        }
                        sender.sendMessage(MiniMessage.miniMessage().deserialize(
                                "<green>Hoàn tất bảo trì DB:</green> <white>" + summary.rowsDeleted() + "</white> dòng cũ · "
                                        + "<white>" + summary.snapshotsDeleted() + "</white> snapshot cũ · "
                                        + "<white>" + summary.dictDeleted() + "</white> dict mồ côi"
                                        + (summary.compacted() ? " <aqua>(đã nén/thu hồi dung lượng)</aqua>" : "")
                        ));
                    }));
            return;
        }
        repository.queryStorageStats().whenComplete((stats, error) ->
                platform.scheduler().scoped(plugin).runSender(sender, () -> {
                    if (error != null || stats == null) {
                        send(sender, "report.failed", Map.of());
                        return;
                    }
                    long totalRows = 0L;
                    long totalBytes = 0L;
                    sender.sendMessage(MiniMessage.miniMessage().deserialize("<gold><bold>=== Thống kê dung lượng DB LeDatFunnel ===</bold></gold>"));
                    for (TableStorageStat s : stats) {
                        totalRows += s.rowCount();
                        totalBytes += s.sizeBytes();
                        sender.sendMessage(MiniMessage.miniMessage().deserialize(
                                "<dark_gray> - </dark_gray><white>" + s.tableName() + "</white>"
                                        + " <gray>| " + s.rowCount() + " dòng | " + formatBytes(s.sizeBytes()) + "</gray>"
                        ));
                    }
                    sender.sendMessage(MiniMessage.miniMessage().deserialize(
                            "<aqua>Tổng cộng:</aqua> <white>" + totalRows + " dòng</white> · <yellow>" + formatBytes(totalBytes) + "</yellow>"
                    ));
                }));
    }

    private static String formatBytes(long bytes) {
        if (bytes < 1024L) {
            return bytes + " B";
        }
        double kb = bytes / 1024.0;
        if (kb < 1024.0) {
            return String.format(Locale.ROOT, "%.1f KB", kb);
        }
        return String.format(Locale.ROOT, "%.2f MB", kb / 1024.0);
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

    private void handlePlayer(CommandContext ctx) {
        CommandSender sender = ctx.sender();
        String target = ctx.arg(0).trim();
        if (target.isEmpty() || target.length() > 36) {
            send(sender, "player.not-found", Map.of("target", target));
            return;
        }
        CompiledConfig cfg = tracking.config();
        repository.queryPlayerSnapshots(target, null).whenComplete((rows, error) ->
                platform.scheduler().scoped(plugin).runSender(sender, () -> {
                    if (error != null) {
                        send(sender, "report.failed", Map.of());
                        return;
                    }
                    if (rows == null || rows.isEmpty()) {
                        send(sender, "player.not-found", Map.of("target", target));
                        return;
                    }
                    String locale = platform.languages().resolveLocale(sender);
                    PlayerSnapshotRow primary = rows.get(0);
                    send(sender, "player.header", Map.of(
                            "player", primary.playerName(),
                            "clusters", String.valueOf(rows.size())
                    ));
                    long nowEpoch = Instant.now().getEpochSecond();
                    ZoneId tz = cfg.timezone();
                    DateTimeFormatter fullFmt = DateTimeFormatter.ofPattern("dd/MM HH:mm").withZone(tz);
                    int shown = 0;
                    for (PlayerSnapshotRow row : rows) {
                        if (shown++ >= 5) {
                            break;
                        }
                        boolean onlineHere = row.serverName().equalsIgnoreCase(cfg.serverId())
                                && Bukkit.getPlayerExact(row.playerName()) != null;
                        String statusText;
                        if (onlineHere) {
                            statusText = platform.languages().plain(plugin, locale, "player.status-online", Map.of());
                        } else if (row.lastQuitEpoch() > 0 && row.lastJoinEpoch() > row.lastQuitEpoch()) {
                            statusText = platform.languages().plain(plugin, locale, "player.status-returned",
                                    Map.of("gap", InsightRules.formatDuration(row.lastJoinEpoch() - row.lastQuitEpoch())));
                        } else if (row.lastQuitEpoch() > 0) {
                            statusText = platform.languages().plain(plugin, locale, "player.status-not-returned",
                                    Map.of("ago", InsightRules.formatDuration(Math.max(0L, nowEpoch - row.lastQuitEpoch()))));
                        } else {
                            statusText = platform.languages().plain(plugin, locale, "player.status-active-only", Map.of());
                        }
                        String reasonLabel = row.lastQuitEpoch() > 0
                                ? platform.languages().plain(plugin, locale, QuitReasonCode.fromId(row.lastQuitReason()).langKey(), Map.of())
                                : "-";
                        String quitTime = row.lastQuitEpoch() > 0
                                ? fullFmt.format(Instant.ofEpochSecond(row.lastQuitEpoch()))
                                : "-";
                        String context = (row.lastQuitContext() == null || row.lastQuitContext().isBlank()) ? "-" : row.lastQuitContext();
                        String brand = (row.clientBrand() == null || row.clientBrand().isBlank()) ? "-" : row.clientBrand();
                        String funnelText = (row.activeFunnel() == null || row.activeFunnel().isBlank())
                                ? "-"
                                : (row.activeFunnel() + " (step " + row.activeStep() + ")");
                        List<PlayerSnapshotCodec.RecentQuit> rq = PlayerSnapshotCodec.parseRecentQuits(row.recentQuits());
                        send(sender, "player.entry-line", Map.ofEntries(
                                Map.entry("server", row.serverName()),
                                Map.entry("status", statusText),
                                Map.entry("quit_time", quitTime),
                                Map.entry("duration", InsightRules.formatDuration(row.lastSessionSecs())),
                                Map.entry("reason", reasonLabel),
                                Map.entry("context", context),
                                Map.entry("world", row.lastWorld().isBlank() ? "-" : row.lastWorld()),
                                Map.entry("ping", String.valueOf(row.lastPingMs())),
                                Map.entry("sessions", String.valueOf(row.totalSessions())),
                                Map.entry("playtime", String.valueOf(row.totalPlaytimeMins())),
                                Map.entry("streak", String.valueOf(row.playStreak())),
                                Map.entry("brand", brand),
                                Map.entry("funnel", funnelText),
                                Map.entry("history_count", String.valueOf(rq.size()))
                        ));
                    }
                }));
    }

    private void handleTrend(CommandContext ctx) {
        CommandSender sender = ctx.sender();
        String rawRange = ctx.arg(0, "7d").trim().toLowerCase(Locale.ROOT);
        int days = "14d".equals(rawRange) ? 14 : ("7d".equals(rawRange) ? 7 : -1);
        if (days < 0) {
            send(sender, "trend.invalid-range", Map.of());
            return;
        }
        CompiledConfig cfg = tracking.config();
        Integer serverId = flush.serverId(cfg.serverId());
        if (serverId == null) {
            send(sender, "trend.no-data", Map.of());
            return;
        }
        int today = RetentionMath.day(Instant.now().getEpochSecond(), cfg.timezone());
        int curFrom = today - days + 1;
        int prevTo = curFrom - 1;
        int prevFrom = prevTo - days + 1;

        var curChurnF = repository.queryChurnSummary(serverId, curFrom, today, PlayerSegment.ALL, today);
        var prevChurnF = repository.queryChurnSummary(serverId, prevFrom, prevTo, PlayerSegment.ALL, today);
        var curEconF = repository.queryEconSummary(serverId, curFrom, today, PlayerSegment.ALL);
        var prevEconF = repository.queryEconSummary(serverId, prevFrom, prevTo, PlayerSegment.ALL);
        var topFrictionF = repository.queryFeatureSummary(serverId, curFrom, today, PlayerSegment.ALL, FeatureKind.FRICTION, 3);

        curChurnF.thenCombine(prevChurnF, (curChurn, prevChurn) -> new Object[]{curChurn, prevChurn})
                .thenCombine(curEconF, (pair, curEcon) -> new Object[]{pair[0], pair[1], curEcon})
                .thenCombine(prevEconF, (triple, prevEcon) -> new Object[]{triple[0], triple[1], triple[2], prevEcon})
                .thenCombine(topFrictionF, (quad, frictions) -> new Object[]{quad[0], quad[1], quad[2], quad[3], frictions})
                .whenComplete((res, error) -> platform.scheduler().scoped(plugin).runSender(sender, () -> {
                    if (error != null || res == null) {
                        send(sender, "report.failed", Map.of());
                        return;
                    }
                    ChurnQueryResult curChurn = (ChurnQueryResult) res[0];
                    ChurnQueryResult prevChurn = (ChurnQueryResult) res[1];
                    @SuppressWarnings("unchecked")
                    List<RawEconRow> curEcon = (List<RawEconRow>) res[2];
                    @SuppressWarnings("unchecked")
                    List<RawEconRow> prevEcon = (List<RawEconRow>) res[3];
                    @SuppressWarnings("unchecked")
                    List<RawFeatureRow> frictions = (List<RawFeatureRow>) res[4];

                    long curNew = curChurn.cohort().newPlayers();
                    long prevNew = prevChurn.cohort().newPlayers();
                    double curEarly = earlyPctOf(curChurn);
                    double prevEarly = earlyPctOf(prevChurn);
                    double curD1 = curChurn.cohort().d1Pct();
                    double prevD1 = prevChurn.cohort().d1Pct();

                    long curSpend = sumEconByKind(curEcon, EconFlowKind.SPEND.id());
                    long prevSpend = sumEconByKind(prevEcon, EconFlowKind.SPEND.id());
                    long curFree = sumEconByKind(curEcon, EconFlowKind.EARN_FREE.id());
                    long curPaid = sumEconByKind(curEcon, EconFlowKind.EARN_PAID.id());
                    double curSinkPct = (curFree + curPaid) > 0 ? (curSpend * 100.0) / (curFree + curPaid) : 0.0;

                    send(sender, "trend.header", Map.of("server", cfg.serverId(), "range", days + "d"));
                    send(sender, "trend.growth", Map.of(
                            "new_cur", String.valueOf(curNew),
                            "new_prev", String.valueOf(prevNew),
                            "new_delta", formatRelDelta(curNew, prevNew),
                            "d1_cur", InsightRules.formatPct(curD1),
                            "d1_delta", formatPointDelta(curD1, prevD1),
                            "early_cur", InsightRules.formatPct(curEarly),
                            "early_delta", formatPointDelta(curEarly, prevEarly)
                    ));
                    send(sender, "trend.economy", Map.of(
                            "spend_cur", String.valueOf(curSpend),
                            "spend_prev", String.valueOf(prevSpend),
                            "spend_delta", formatRelDelta(curSpend, prevSpend),
                            "sink_pct", InsightRules.formatPct(curSinkPct)
                    ));
                    if (!frictions.isEmpty()) {
                        List<String> topNames = new ArrayList<>(frictions.size());
                        for (RawFeatureRow fr : frictions) {
                            String label = (fr.displayName() != null && !fr.displayName().isBlank())
                                    ? fr.displayName()
                                    : fr.featureFullName();
                            topNames.add(label + " (" + fr.uniqueUsers() + ")");
                        }
                        send(sender, "trend.frictions", Map.of("list", String.join(", ", topNames)));
                    }
                }));
    }

    private static double earlyPctOf(ChurnQueryResult res) {
        if (res == null || res.totalQuits() <= 0) {
            return 0.0;
        }
        long early = DurationBucket.sumEarlyQuits(res.byBucket());
        return RetentionMath.percentage(early, res.totalQuits());
    }

    private static long sumEconByKind(List<RawEconRow> rows, int kindId) {
        if (rows == null) {
            return 0L;
        }
        long sum = 0L;
        for (RawEconRow row : rows) {
            if (row.kind() == kindId) {
                sum += row.totalAmount();
            }
        }
        return sum;
    }

    private static String formatRelDelta(long cur, long prev) {
        if (prev <= 0) {
            return cur > 0 ? "+100%" : "0%";
        }
        double pct = ((cur - prev) * 100.0) / prev;
        return (pct >= 0 ? "+" : "") + String.format(Locale.ROOT, "%.1f%%", pct);
    }

    private static String formatPointDelta(double cur, double prev) {
        double diff = cur - prev;
        return (diff >= 0 ? "+" : "") + String.format(Locale.ROOT, "%.1fpp", diff);
    }

    private ChurnReport buildChurnReport(int rangeDays, PlayerSegment segment, ChurnQueryResult res, int minSample) {
        long early = DurationBucket.sumEarlyQuits(res.byBucket());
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
