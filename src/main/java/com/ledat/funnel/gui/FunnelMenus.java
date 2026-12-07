package com.ledat.funnel.gui;

import com.ledat.funnel.core.InsightRules;
import com.ledat.funnel.core.RetentionMath;
import com.ledat.funnel.model.ChurnReport;
import com.ledat.funnel.model.CohortReport;
import com.ledat.funnel.model.DurationBucket;
import com.ledat.funnel.model.EconEntry;
import com.ledat.funnel.model.EconReport;
import com.ledat.funnel.model.FeatureEntry;
import com.ledat.funnel.model.FeatureKind;
import com.ledat.funnel.model.FeatureReport;
import com.ledat.funnel.model.Filter;
import com.ledat.funnel.model.FunnelMode;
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
import com.ledat.funnel.template.gui.MenuItems;
import com.ledat.funnel.template.gui.MenuLayouts;
import com.ledat.funnel.template.gui.MenuNavigator;
import com.ledat.funnel.template.gui.MenuView;
import com.ledat.funnel.template.sound.SoundPalette;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;
import vn.ledat.platform.api.LeDatPlatformApi;
import vn.ledat.platform.api.gui.GuiService;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * In-game Inventory GUI dashboard following the {@code ledat-plugin} HUB -> LIST -> DETAIL pattern.
 */
public final class FunnelMenus {

    public static final String HUB = "funnel:hub";
    public static final String LIST = "funnel:list";
    public static final String DETAIL = "funnel:detail";
    public static final String CHURN = "funnel:churn";
    public static final String FEATURES = "funnel:features";
    public static final String ECONOMY = "funnel:economy";
    public static final String SEGMENTS = "funnel:segments";
    public static final String HEATMAP = "funnel:heatmap";
    public static final String HOTSPOTS = "funnel:hotspots";

    private static final int STEPS_PER_PAGE = 4;
    private static final List<HeatLayer> HOTSPOT_LAYERS = List.of(
            HeatLayer.QUIT_NEWBIE,
            HeatLayer.QUIT_ALL,
            HeatLayer.DEATH,
            HeatLayer.PRESENCE
    );

    private final Plugin plugin;
    private final LeDatPlatformApi platform;
    private final TrackingService tracking;
    private final ReportService reports;
    private final MenuNavigator navigator;
    private final MenuItems items;
    private final FilterDialog filterDialog;
    private final HelpDialog helpDialog;
    private final BedrockMenus bedrockMenus;

    public FunnelMenus(Plugin plugin, LeDatPlatformApi platform, TrackingService tracking, ReportService reports) {
        this.plugin = plugin;
        this.platform = platform;
        this.tracking = tracking;
        this.reports = reports;
        this.navigator = new MenuNavigator(platform, plugin)
                .register(HUB, this::buildHub)
                .register(LIST, this::buildList)
                .register(DETAIL, this::buildDetail)
                .register(CHURN, this::buildChurn)
                .register(FEATURES, this::buildFeatures)
                .register(ECONOMY, this::buildEconomy)
                .register(SEGMENTS, this::buildSegments)
                .register(HEATMAP, this::buildHeatmapWorlds)
                .register(HOTSPOTS, this::buildHotspots);
        this.items = navigator.items();
        this.filterDialog = new FilterDialog(plugin, platform, reports);
        this.helpDialog = new HelpDialog(plugin, platform);
        this.bedrockMenus = new BedrockMenus(plugin, platform, tracking, reports, filterDialog, helpDialog);
    }

    public void shutdown() {
        navigator.shutdown();
    }

    public void openHub(Player player) {
        if (platform.forms().canOpen(player)) {
            bedrockMenus.openHub(player);
            return;
        }
        Filter filter = reports.getFilter(player.getUniqueId());
        String cacheKey = "hub:" + filter.rangeDays() + ":" + filter.serverId() + ":" + filter.segment().id();
        loadAsyncAndOpen(player, cacheKey, () -> reports.loadHubSummary(filter), summary ->
                navigator.openRoot(player, MenuView.of(HUB, Map.of("summary", summary))));
    }

    private void reopenHub(Player player) {
        Filter filter = reports.getFilter(player.getUniqueId());
        String cacheKey = "hub:" + filter.rangeDays() + ":" + filter.serverId() + ":" + filter.segment().id();
        loadAsyncAndOpen(player, cacheKey, () -> reports.loadHubSummary(filter), summary ->
                navigator.openRoot(player, MenuView.of(HUB, Map.of("summary", summary))));
    }

    private void openFunnelList(Player player, boolean refreshRoot) {
        Filter filter = reports.getFilter(player.getUniqueId());
        String cacheKey = "funnels:" + filter.rangeDays() + ":" + filter.serverId();
        loadAsyncAndOpen(player, cacheKey, () -> reports.loadFunnelList(filter), list -> {
            MenuView listView = MenuView.of(LIST, Map.of("funnels", list));
            if (refreshRoot) {
                reports.loadHubSummary(filter).whenComplete((summary, ignored) ->
                        platform.scheduler().scoped(plugin).runOnlinePlayer(player.getUniqueId(), online -> {
                            navigator.openRoot(online, MenuView.of(HUB, summary == null ? Map.of() : Map.of("summary", summary)));
                            navigator.open(online, listView);
                        }));
            } else {
                navigator.open(player, listView);
            }
        });
    }

    private void openFunnelDetail(Player player, String fullFunnelName) {
        Filter filter = reports.getFilter(player.getUniqueId());
        String cacheKey = "detail:" + fullFunnelName + ":" + filter.rangeDays();
        loadAsyncAndOpen(player, cacheKey, () -> reports.loadFunnelDetail(fullFunnelName, filter), report ->
                navigator.open(player, MenuView.of(DETAIL, Map.of("report", report))));
    }

    private void openChurn(Player player, boolean asSubScreen) {
        Filter filter = reports.getFilter(player.getUniqueId());
        String cacheKey = "churn:" + filter.rangeDays() + ":" + filter.serverId() + ":" + filter.segment().id();
        loadAsyncAndOpen(player, cacheKey, () -> reports.loadChurn(filter), report -> {
            MenuView view = MenuView.of(CHURN, Map.of("churn", report));
            if (asSubScreen) {
                navigator.open(player, view);
            } else {
                // Refresh current screen after inline segment toggle without pushing duplicate stack frame
                navigator.back(player);
                navigator.open(player, view);
            }
        });
    }

    private void openFeatures(Player player, FeatureKind kind, boolean push) {
        Filter filter = reports.getFilter(player.getUniqueId());
        String cacheKey = "features:" + filter.rangeDays() + ":" + filter.serverId()
                + ":" + filter.segment().id() + ":" + kind.id() + ":28";
        loadAsyncAndOpen(player, cacheKey, () -> reports.loadFeatures(filter, kind, 28), report -> {
            MenuView view = MenuView.of(FEATURES, Map.of("kind", kind, "report", report));
            if (push) {
                navigator.open(player, view);
            } else {
                navigator.back(player);
                navigator.open(player, view);
            }
        });
    }

    private void openEconomy(Player player, int tab, boolean push) {
        Filter filter = reports.getFilter(player.getUniqueId());
        String cacheKey = "econ:" + filter.rangeDays() + ":" + filter.serverId() + ":" + filter.segment().id();
        loadAsyncAndOpen(player, cacheKey, () -> reports.loadEconomy(filter), report -> {
            MenuView view = MenuView.of(ECONOMY, Map.of("tab", tab, "report", report));
            if (push) {
                navigator.open(player, view);
            } else {
                navigator.back(player);
                navigator.open(player, view);
            }
        });
    }

    private void openSegments(Player player, SegmentDimension dim, boolean push) {
        Filter filter = reports.getFilter(player.getUniqueId());
        String cacheKey = "seg:" + filter.rangeDays() + ":" + filter.serverId() + ":" + dim.id();
        loadAsyncAndOpen(player, cacheKey, () -> reports.loadSegments(filter, dim), report -> {
            MenuView view = MenuView.of(SEGMENTS, Map.of("dim", dim, "report", report));
            if (push) {
                navigator.open(player, view);
            } else {
                navigator.back(player);
                navigator.open(player, view);
            }
        });
    }

    private void openHeatmapWorlds(Player player) {
        Filter filter = reports.getFilter(player.getUniqueId());
        String cacheKey = "heatworlds:" + filter.serverId();
        loadAsyncAndOpen(player, cacheKey, () -> reports.loadHeatmapWorlds(filter), worlds ->
                navigator.open(player, MenuView.of(HEATMAP, Map.of("worlds", worlds))));
    }

    private void openHotspots(Player player, String fullWorldName, HeatLayer layer, boolean push) {
        Filter filter = reports.getFilter(player.getUniqueId());
        String cacheKey = "hotspots:" + fullWorldName + ":" + layer.id() + ":" + filter.rangeDays() + ":28";
        loadAsyncAndOpen(player, cacheKey, () -> reports.loadHotspots(fullWorldName, layer, filter.rangeDays(), 28), entries -> {
            MenuView view = MenuView.of(HOTSPOTS, Map.of(
                    "world", fullWorldName,
                    "layer", layer,
                    "entries", entries
            ));
            if (push) {
                navigator.open(player, view);
            } else {
                navigator.back(player);
                navigator.open(player, view);
            }
        });
    }

    private <T> void loadAsyncAndOpen(
            Player player,
            String cacheKey,
            Supplier<CompletableFuture<T>> loader,
            Consumer<T> onReady
    ) {
        if (!reports.hasWarmCache(cacheKey)) {
            platform.languages().actionBar(player, plugin, "report.loading", Map.of());
        }
        loader.get().whenComplete((result, error) ->
                platform.scheduler().scoped(plugin).runOnlinePlayer(player.getUniqueId(), online -> {
                    if (error != null || result == null) {
                        platform.languages().send(online, plugin, "report.failed", Map.of());
                        SoundPalette.ERROR.play(platform, plugin, online);
                        return;
                    }
                    onReady.accept(result);
                }));
    }

    private GuiService.PlatformGui buildHub(Player player, MenuView view, MenuNavigator nav) {
        String locale = platform.languages().resolveLocale(player);
        Filter filter = reports.getFilter(player.getUniqueId());
        HubSummary summary = view.get("summary", HubSummary.class, null);
        ChurnReport churn = summary != null ? summary.churn() : null;
        int funnelCount = summary != null ? summary.funnelCount() : tracking.allKnownFunnels().size();
        int worldCount = summary != null ? summary.worldCount() : 0;
        int featureCount = summary != null ? summary.activeFeatureCount() : 0;
        int econCount = summary != null ? summary.econSourceCount() : 0;

        String insightText = churn != null
                ? resolveInsightPlain(locale, churn.insight())
                : platform.languages().plain(plugin, locale, "report.na", Map.of());
        String earlyPct = churn != null ? InsightRules.formatPct(churn.earlyQuitPct()) : "0.0";
        String d1Pct = churn != null ? InsightRules.formatPct(churn.cohort().d1Pct()) : "0.0";
        String totalQuits = churn != null ? String.valueOf(churn.totalQuits()) : "0";
        String movedPct = churn != null ? InsightRules.formatPct(churn.cohort().m5MovedPct()) : "0.0";
        String serverLabel = serverLabel(locale, filter.serverId());
        String rangeLabel = filter.rangeDays() + "d";

        GuiService.PlatformGui.Builder gui = platform.guis().gui(plugin, HUB)
                .title(text(locale, "gui.hub.title", Map.of()))
                .size(27)
                .cancelBottomClicks(true);

        gui.staticItem(4, items.fromLang(Material.KNOWLEDGE_BOOK, locale, "gui.hub.insight", Map.of(
                "insight", insightText,
                "early_pct", earlyPct,
                "d1", d1Pct
        )));

        int[] slots = MenuLayouts.hubSlots(7); // 10, 11, 12, 13, 14, 15, 16
        gui.button(slots[0], items.fromLang(Material.LADDER, locale, "gui.hub.funnels", Map.of(
                "count", String.valueOf(funnelCount),
                "range", rangeLabel,
                "server", serverLabel
        )), click -> openFunnelList(click.player(), false));

        gui.button(slots[1], items.fromLang(Material.IRON_DOOR, locale, "gui.hub.churn", Map.of(
                "total", totalQuits,
                "early_pct", earlyPct,
                "moved", movedPct
        )), click -> openChurn(click.player(), true));

        gui.button(slots[2], items.fromLang(Material.COMPARATOR, locale, "gui.hub.features", Map.of(
                "count", String.valueOf(featureCount),
                "hooks", String.valueOf(tracking.activeHookCount())
        )), click -> openFeatures(click.player(), FeatureKind.ADOPTION, true));

        gui.button(slots[3], items.fromLang(Material.SUNFLOWER, locale, "gui.hub.economy", Map.of(
                "sources", String.valueOf(econCount),
                "range", rangeLabel,
                "server", serverLabel
        )), click -> openEconomy(click.player(), 0, true));

        gui.button(slots[4], items.fromLang(Material.COMPASS, locale, "gui.hub.segments", Map.of(
                "range", rangeLabel,
                "server", serverLabel
        )), click -> openSegments(click.player(), SegmentDimension.PLATFORM, true));

        gui.button(slots[5], items.fromLang(Material.FILLED_MAP, locale, "gui.hub.heatmap", Map.of(
                "worlds", String.valueOf(worldCount)
        )), click -> openHeatmapWorlds(click.player()));

        gui.button(slots[6], items.fromLang(Material.HOPPER, locale, "gui.hub.filter", Map.of(
                "range", rangeLabel,
                "server", serverLabel,
                "segment", platform.languages().plain(plugin, locale, filter.segment().langKey(), Map.of())
        )), click -> filterDialog.open(click.player(), this::reopenHub));

        nav.navBar(gui, player, view, 3, 1, () -> helpDialog.open(player));
        return gui.build();
    }

    @SuppressWarnings("unchecked")
    private GuiService.PlatformGui buildList(Player player, MenuView view, MenuNavigator nav) {
        String locale = platform.languages().resolveLocale(player);
        Filter filter = reports.getFilter(player.getUniqueId());
        List<FunnelReport> funnels = view.get("funnels", List.class, List.of());
        MenuLayouts.Grid grid = MenuLayouts.grid(Math.max(1, funnels.size()));
        int totalPages = MenuNavigator.totalPages(funnels.size(), grid.pageSize());
        int page = Math.min(view.page(), totalPages - 1);

        GuiService.PlatformGui.Builder gui = platform.guis().gui(plugin, LIST)
                .title(text(locale, "gui.list.title", Map.of(
                        "page", String.valueOf(page + 1),
                        "pages", String.valueOf(totalPages)
                )))
                .size(grid.size())
                .cancelBottomClicks(true);

        if (funnels.isEmpty()) {
            gui.staticItem(grid.contentSlots()[3], items.fromLang(Material.BARRIER, locale, "gui.list.empty", Map.of()));
        } else {
            List<ItemStack> cards = new ArrayList<>(funnels.size());
            for (FunnelReport report : funnels) {
                String shortKey = ReportService.localName(report.funnelFullName());
                String server = ReportService.serverOf(report.funnelFullName());
                Material icon = tracking.findFunnel(shortKey) != null
                        ? tracking.findFunnel(shortKey).icon()
                        : (shortKey.startsWith("tt_") ? Material.WRITABLE_BOOK : Material.LADDER);
                String modeText = platform.languages().plain(plugin, locale,
                        report.mode() == FunnelMode.SESSION ? "gui.list.mode-session" : "gui.list.mode-onboarding",
                        Map.of());
                String bottleneck = report.bottleneckStep() > 0
                        ? String.valueOf(report.bottleneckStep())
                        : platform.languages().plain(plugin, locale, "stats.no-bottleneck", Map.of());
                cards.add(items.fromLang(icon, locale, "gui.list.item", Map.of(
                        "name", report.displayName(),
                        "server", server,
                        "mode", modeText,
                        "steps", String.valueOf(report.steps().size()),
                        "started", String.valueOf(report.started()),
                        "completion", InsightRules.formatPct(report.completionPct()),
                        "bottleneck", bottleneck
                )));
            }
            gui.page(page);
            gui.paginated(cards, grid.contentSlots(), click -> {
                int idx = MenuNavigator.contentIndex(grid.contentSlots(), click.rawSlot(), page);
                if (idx >= 0 && idx < funnels.size()) {
                    openFunnelDetail(click.player(), funnels.get(idx).funnelFullName());
                }
            });
        }

        addFilterButton(gui, locale, grid.guiRows(), filter, p -> openFunnelList(p, true));
        nav.navBar(gui, player, view, grid.guiRows(), totalPages, () -> helpDialog.open(player));
        return gui.build();
    }

    private GuiService.PlatformGui buildDetail(Player player, MenuView view, MenuNavigator nav) {
        String locale = platform.languages().resolveLocale(player);
        Filter filter = reports.getFilter(player.getUniqueId());
        FunnelReport report = view.get("report", FunnelReport.class, null);
        List<StepReport> steps = report != null ? report.steps() : List.of();
        int totalPages = MenuNavigator.totalPages(steps.size(), STEPS_PER_PAGE);
        int page = Math.min(view.page(), totalPages - 1);

        String titleFunnel = report != null ? report.displayName() : "-";
        GuiService.PlatformGui.Builder gui = platform.guis().gui(plugin, DETAIL)
                .title(text(locale, "gui.detail.title", Map.of(
                        "funnel", titleFunnel,
                        "page", String.valueOf(page + 1),
                        "pages", String.valueOf(totalPages)
                )))
                .size(54)
                .cancelBottomClicks(true);

        if (report != null) {
            String modeText = platform.languages().plain(plugin, locale,
                    report.mode() == FunnelMode.SESSION ? "gui.list.mode-session" : "gui.list.mode-onboarding",
                    Map.of());
            String bottleneck = report.bottleneckStep() > 0
                    ? String.valueOf(report.bottleneckStep())
                    : platform.languages().plain(plugin, locale, "stats.no-bottleneck", Map.of());
            gui.staticItem(3, items.fromLang(Material.LADDER, locale, "gui.detail.summary", Map.of(
                    "funnel", report.displayName(),
                    "mode", modeText,
                    "started", String.valueOf(report.started()),
                    "completion", InsightRules.formatPct(report.completionPct()),
                    "bottleneck", bottleneck
            )));
            gui.staticItem(5, items.fromLang(Material.KNOWLEDGE_BOOK, locale, "gui.detail.insight", Map.of(
                    "insight", resolveInsightPlain(locale, report.insight()),
                    "range", report.rangeDays() + "d"
            )));

            int startIdx = page * STEPS_PER_PAGE;
            int endIdx = Math.min(steps.size(), startIdx + STEPS_PER_PAGE);
            ItemStack emptyPane = items.of(Material.GRAY_STAINED_GLASS_PANE, Component.text(" "), List.of(), false);

            for (int row = 0; row < endIdx - startIdx; row++) {
                StepReport step = steps.get(startIdx + row);
                int rowBase = (row + 1) * 9;

                Map<String, String> ph = Map.ofEntries(
                        Map.entry("step", String.valueOf(step.step())),
                        Map.entry("name", step.name()),
                        Map.entry("reached", String.valueOf(step.reached())),
                        Map.entry("from_start", InsightRules.formatPct(step.fromStartPct())),
                        Map.entry("rate", InsightRules.formatPct(step.fromPrevPct())),
                        Map.entry("lost", String.valueOf(step.lost())),
                        Map.entry("drop", InsightRules.formatPct(step.dropPct())),
                        Map.entry("quit_here", String.valueOf(step.quitHere())),
                        Map.entry("avg_time", step.avgSeconds() > 0 ? InsightRules.formatDuration(step.avgSeconds()) : "-"),
                        Map.entry("fast_pct", InsightRules.formatPct(step.fastPct())),
                        Map.entry("med_pct", InsightRules.formatPct(step.medPct())),
                        Map.entry("slow_pct", InsightRules.formatPct(step.slowPct())),
                        Map.entry("range", report.rangeDays() + "d")
                );

                Component stepName = platform.languages().component(plugin, locale, "gui.detail.step.name", ph);
                List<Component> stepLore = new ArrayList<>();
                stepLore.addAll(platform.languages().componentList(plugin, locale, "gui.detail.step.lore-top", List.of(), ph));
                String rateKey = step.fromPrevPct() >= 70.0
                        ? "gui.detail.step.rate-good"
                        : (step.fromPrevPct() >= 40.0 ? "gui.detail.step.rate-warn" : "gui.detail.step.rate-bad");
                stepLore.add(platform.languages().component(plugin, locale, rateKey, ph));
                stepLore.addAll(platform.languages().componentList(plugin, locale, "gui.detail.step.lore-bottom", List.of(), ph));
                if (step.bottleneck()) {
                    stepLore.add(platform.languages().component(plugin, locale, "gui.detail.step.bottleneck-line", ph));
                }

                Material iconMat = (step.step() == steps.size()) ? Material.LIME_DYE : Material.PAPER;
                ItemStack iconItem = items.of(iconMat, stepName, stepLore, step.bottleneck());
                iconItem.setAmount(Math.max(1, Math.min(64, step.step())));
                gui.staticItem(rowBase, iconItem);

                Material barMat = step.fromPrevPct() >= 70.0
                        ? Material.LIME_STAINED_GLASS_PANE
                        : (step.fromPrevPct() >= 40.0 ? Material.YELLOW_STAINED_GLASS_PANE : Material.RED_STAINED_GLASS_PANE);
                int filled = Math.max(0, Math.min(7, (int) Math.round((step.fromStartPct() / 100.0) * 7.0)));
                ItemStack filledPane = items.of(barMat, stepName, stepLore, false);
                for (int col = 1; col <= 7; col++) {
                    gui.staticItem(rowBase + col, col <= filled ? filledPane.clone() : emptyPane.clone());
                }
            }
        }

        String fullFunnelName = report != null ? report.funnelFullName() : "";
        addFilterButton(gui, locale, 6, filter, p -> {
            if (!fullFunnelName.isBlank()) {
                openFunnelDetail(p, fullFunnelName);
            } else {
                reopenHub(p);
            }
        });
        nav.navBar(gui, player, view, 6, totalPages, () -> helpDialog.open(player));
        return gui.build();
    }

    private GuiService.PlatformGui buildChurn(Player player, MenuView view, MenuNavigator nav) {
        String locale = platform.languages().resolveLocale(player);
        Filter filter = reports.getFilter(player.getUniqueId());
        ChurnReport churn = view.get("churn", ChurnReport.class, null);

        String segLabel = platform.languages().plain(plugin, locale, filter.segment().langKey(), Map.of());
        GuiService.PlatformGui.Builder gui = platform.guis().gui(plugin, CHURN)
                .title(text(locale, "gui.churn.title", Map.of(
                        "segment", segLabel,
                        "range", filter.rangeDays() + "d"
                )))
                .size(36)
                .cancelBottomClicks(true);

        if (churn != null) {
            long total = churn.totalQuits();
            CohortReport c = churn.cohort();
            gui.staticItem(4, items.fromLang(Material.KNOWLEDGE_BOOK, locale, "gui.churn.insight", Map.of(
                    "insight", resolveInsightPlain(locale, churn.insight()),
                    "total", String.valueOf(total),
                    "early_pct", InsightRules.formatPct(churn.earlyQuitPct())
            )));

            long b0 = churn.byBucket().getOrDefault(DurationBucket.UNDER_1M, 0L);
            long b1 = churn.byBucket().getOrDefault(DurationBucket.M1_5, 0L);
            long b2 = churn.byBucket().getOrDefault(DurationBucket.M5_15, 0L);
            long b3 = churn.byBucket().getOrDefault(DurationBucket.M15_60, 0L);
            long b4 = churn.byBucket().getOrDefault(DurationBucket.OVER_60M, 0L);
            gui.staticItem(10, items.fromLang(Material.CLOCK, locale, "gui.churn.duration-summary", Map.ofEntries(
                    Map.entry("b0", String.valueOf(b0)), Map.entry("p0", pctStr(b0, total)),
                    Map.entry("b1", String.valueOf(b1)), Map.entry("p1", pctStr(b1, total)),
                    Map.entry("b2", String.valueOf(b2)), Map.entry("p2", pctStr(b2, total)),
                    Map.entry("b3", String.valueOf(b3)), Map.entry("p3", pctStr(b3, total)),
                    Map.entry("b4", String.valueOf(b4)), Map.entry("p4", pctStr(b4, total))
            )));

            gui.staticItem(11, items.fromLang(Material.COMPASS, locale, "gui.churn.first-five", Map.of(
                    "moved", InsightRules.formatPct(c.m5MovedPct()),
                    "engaged", InsightRules.formatPct(c.m5EngagedPct()),
                    "cmd_gui", InsightRules.formatPct(c.m5CmdGuiPct()),
                    "death", InsightRules.formatPct(c.m5DeathPct())
            )));

            gui.staticItem(12, items.fromLang(Material.RECOVERY_COMPASS, locale, "gui.churn.retention", Map.ofEntries(
                    Map.entry("new_players", String.valueOf(c.newPlayers())),
                    Map.entry("d1", InsightRules.formatPct(c.d1Pct())),
                    Map.entry("d1_cohort", String.valueOf(c.d1Cohort())),
                    Map.entry("d3", InsightRules.formatPct(c.d3Pct())),
                    Map.entry("d3_cohort", String.valueOf(c.d3Cohort())),
                    Map.entry("d7", InsightRules.formatPct(c.d7Pct())),
                    Map.entry("d7_cohort", String.valueOf(c.d7Cohort())),
                    Map.entry("d14", InsightRules.formatPct(c.d14Pct())),
                    Map.entry("d14_cohort", String.valueOf(c.d14Cohort())),
                    Map.entry("d30", InsightRules.formatPct(c.d30Pct())),
                    Map.entry("d30_cohort", String.valueOf(c.d30Cohort()))
            )));

            long rp = churn.byReason().getOrDefault(QuitReasonCode.RESOURCE_PACK_FAIL, 0L);
            long kick = churn.byReason().getOrDefault(QuitReasonCode.KICKED_OR_TIMEOUT, 0L);
            gui.staticItem(14, items.fromLang(Material.BOOKSHELF, locale, "gui.churn.rp-kick", Map.of(
                    "rp", String.valueOf(rp), "rp_pct", pctStr(rp, total),
                    "kick", String.valueOf(kick), "kick_pct", pctStr(kick, total)
            )));

            long pvp = churn.byReason().getOrDefault(QuitReasonCode.QUIT_AFTER_PVP_DEATH, 0L);
            long pve = churn.byReason().getOrDefault(QuitReasonCode.QUIT_AFTER_PVE_DEATH, 0L);
            gui.staticItem(15, items.fromLang(Material.IRON_SWORD, locale, "gui.churn.death-quits", Map.of(
                    "pvp", String.valueOf(pvp), "pvp_pct", pctStr(pvp, total),
                    "pve", String.valueOf(pve), "pve_pct", pctStr(pve, total)
            )));

            long idle = churn.byReason().getOrDefault(QuitReasonCode.ZERO_PROGRESS_IDLE, 0L);
            long stuck = churn.byReason().getOrDefault(QuitReasonCode.STUCK_IN_FUNNEL, 0L);
            long normal = churn.byReason().getOrDefault(QuitReasonCode.NORMAL, 0L);
            gui.staticItem(16, items.fromLang(Material.COBWEB, locale, "gui.churn.idle-stuck", Map.of(
                    "idle", String.valueOf(idle), "idle_pct", pctStr(idle, total),
                    "stuck", String.valueOf(stuck), "stuck_pct", pctStr(stuck, total),
                    "normal", String.valueOf(normal), "normal_pct", pctStr(normal, total)
            )));

            DurationBucket[] buckets = DurationBucket.values();
            Material[] paneMats = {
                    Material.RED_STAINED_GLASS_PANE,
                    Material.ORANGE_STAINED_GLASS_PANE,
                    Material.YELLOW_STAINED_GLASS_PANE,
                    Material.LIGHT_BLUE_STAINED_GLASS_PANE,
                    Material.LIME_STAINED_GLASS_PANE
            };
            for (int i = 0; i < buckets.length; i++) {
                DurationBucket b = buckets[i];
                long count = churn.byBucket().getOrDefault(b, 0L);
                double pct = RetentionMath.percentage(count, total);
                ItemStack bar = items.fromLang(paneMats[i], locale, "gui.churn.bucket-bar", Map.of(
                        "bucket", platform.languages().plain(plugin, locale, b.langKey(), Map.of()),
                        "count", String.valueOf(count),
                        "pct", InsightRules.formatPct(pct)
                ));
                bar.setAmount(Math.max(1, Math.min(64, (int) Math.round((pct / 100.0) * 64.0))));
                gui.staticItem(19 + i, bar);
            }
        }

        gui.button(25, items.fromLang(Material.NAME_TAG, locale, "gui.churn.segment-toggle", Map.of(
                "segment", segLabel
        )), click -> {
            PlayerSegment nextSeg = switch (filter.segment()) {
                case ALL -> PlayerSegment.NEW;
                case NEW -> PlayerSegment.RETURNING;
                case RETURNING -> PlayerSegment.ALL;
            };
            reports.setFilter(click.player().getUniqueId(), new Filter(filter.rangeDays(), filter.serverId(), nextSeg));
            SoundPalette.CLICK.play(platform, plugin, click.player());
            openChurn(click.player(), false);
        });

        addFilterButton(gui, locale, 4, filter, p -> openChurn(p, false));
        nav.navBar(gui, player, view, 4, 1, () -> helpDialog.open(player));
        return gui.build();
    }

    private GuiService.PlatformGui buildFeatures(Player player, MenuView view, MenuNavigator nav) {
        String locale = platform.languages().resolveLocale(player);
        Filter filter = reports.getFilter(player.getUniqueId());
        FeatureKind activeKind = view.get("kind", FeatureKind.class, FeatureKind.ADOPTION);
        FeatureReport report = view.get("report", FeatureReport.class, null);
        List<FeatureEntry> entries = report != null ? report.entries() : List.of();

        MenuLayouts.Grid grid = MenuLayouts.grid(28);
        int totalPages = MenuNavigator.totalPages(entries.size(), grid.pageSize());
        int page = Math.min(view.page(), totalPages - 1);

        GuiService.PlatformGui.Builder gui = platform.guis().gui(plugin, FEATURES)
                .title(text(locale, "gui.features.title", Map.of(
                        "kind", platform.languages().plain(plugin, locale, activeKind.langKey(), Map.of()),
                        "page", String.valueOf(page + 1),
                        "pages", String.valueOf(totalPages)
                )))
                .size(54)
                .cancelBottomClicks(true);

        boolean adoptionActive = activeKind == FeatureKind.ADOPTION;
        ItemStack adoptTab = items.fromLang(Material.EMERALD, locale,
                adoptionActive ? "gui.features.tab-adoption-active" : "gui.features.tab-adoption", Map.of());
        if (adoptionActive) {
            adoptTab.editMeta(meta -> meta.setEnchantmentGlintOverride(true));
        }
        gui.button(3, adoptTab, click -> {
            if (!adoptionActive) {
                SoundPalette.CLICK.play(platform, plugin, click.player());
                openFeatures(click.player(), FeatureKind.ADOPTION, false);
            }
        });

        boolean frictionActive = activeKind == FeatureKind.FRICTION;
        ItemStack frictionTab = items.fromLang(Material.REDSTONE, locale,
                frictionActive ? "gui.features.tab-friction-active" : "gui.features.tab-friction", Map.of());
        if (frictionActive) {
            frictionTab.editMeta(meta -> meta.setEnchantmentGlintOverride(true));
        }
        gui.button(5, frictionTab, click -> {
            if (!frictionActive) {
                SoundPalette.CLICK.play(platform, plugin, click.player());
                openFeatures(click.player(), FeatureKind.FRICTION, false);
            }
        });

        if (entries.isEmpty()) {
            gui.staticItem(22, items.fromLang(Material.BARRIER, locale, "gui.features.empty", Map.of()));
        } else {
            List<ItemStack> cards = new ArrayList<>(entries.size());
            for (int i = 0; i < entries.size(); i++) {
                FeatureEntry entry = entries.get(i);
                Material mat = frictionActive
                        ? (i < 3 ? Material.REDSTONE_TORCH : Material.PAPER)
                        : (i == 0 ? Material.NETHER_STAR : (i < 3 ? Material.EMERALD : Material.BOOK));
                cards.add(items.fromLang(mat, locale, "gui.features.item", Map.of(
                        "rank", String.valueOf(i + 1),
                        "name", entry.displayName(),
                        "key", entry.featureKey(),
                        "server", ReportService.serverOf(entry.featureFullName()),
                        "unique", String.valueOf(entry.uniqueUsers()),
                        "uses", String.valueOf(entry.uses()),
                        "pct", InsightRules.formatPct(entry.sharePct())
                )));
            }
            gui.page(page);
            gui.paginated(cards, grid.contentSlots(), click -> {
                // Read-only analytics item
            });
        }

        addFilterButton(gui, locale, 6, filter, p -> openFeatures(p, activeKind, false));
        nav.navBar(gui, player, view, 6, totalPages, () -> helpDialog.open(player));
        return gui.build();
    }

    private GuiService.PlatformGui buildEconomy(Player player, MenuView view, MenuNavigator nav) {
        String locale = platform.languages().resolveLocale(player);
        Filter filter = reports.getFilter(player.getUniqueId());
        int activeTab = Math.max(0, Math.min(2, view.get("tab", Integer.class, 0)));
        EconReport report = view.get("report", EconReport.class, EconReport.empty(filter.rangeDays(), filter.segment()));

        List<EconEntry> entries = switch (activeTab) {
            case 1 -> report.topPaidSources();
            case 2 -> report.topSinks();
            default -> report.topFreeSources();
        };

        MenuLayouts.Grid grid = MenuLayouts.grid(28);
        int totalPages = MenuNavigator.totalPages(entries.size(), grid.pageSize());
        int page = Math.min(view.page(), totalPages - 1);

        String tabKey = switch (activeTab) {
            case 1 -> "gui.economy.tab-name-paid";
            case 2 -> "gui.economy.tab-name-spend";
            default -> "gui.economy.tab-name-free";
        };
        GuiService.PlatformGui.Builder gui = platform.guis().gui(plugin, ECONOMY)
                .title(text(locale, "gui.economy.title", Map.of(
                        "tab", platform.languages().plain(plugin, locale, tabKey, Map.of()),
                        "page", String.valueOf(page + 1),
                        "pages", String.valueOf(totalPages)
                )))
                .size(54)
                .cancelBottomClicks(true);

        boolean freeActive = activeTab == 0;
        ItemStack freeBtn = items.fromLang(Material.EMERALD, locale,
                freeActive ? "gui.economy.tab-free-active" : "gui.economy.tab-free", Map.of());
        if (freeActive) {
            freeBtn.editMeta(meta -> meta.setEnchantmentGlintOverride(true));
        }
        gui.button(2, freeBtn, click -> {
            if (!freeActive) {
                SoundPalette.CLICK.play(platform, plugin, click.player());
                openEconomy(click.player(), 0, false);
            }
        });

        boolean paidActive = activeTab == 1;
        ItemStack paidBtn = items.fromLang(Material.DIAMOND, locale,
                paidActive ? "gui.economy.tab-paid-active" : "gui.economy.tab-paid", Map.of());
        if (paidActive) {
            paidBtn.editMeta(meta -> meta.setEnchantmentGlintOverride(true));
        }
        gui.button(3, paidBtn, click -> {
            if (!paidActive) {
                SoundPalette.CLICK.play(platform, plugin, click.player());
                openEconomy(click.player(), 1, false);
            }
        });

        gui.staticItem(4, items.fromLang(Material.GOLD_INGOT, locale, "gui.economy.summary", Map.of(
                "free_total", String.valueOf(report.totalFreeEarned()),
                "paid_total", String.valueOf(report.totalPaidEarned()),
                "spend_total", String.valueOf(report.totalSpent()),
                "p2p_total", String.valueOf(report.totalP2p()),
                "free_rate", String.format(Locale.ROOT, "%.1f", report.freeEarnPerHour()),
                "paid_rate", String.format(Locale.ROOT, "%.1f", report.paidEarnPerHour()),
                "spend_rate", String.format(Locale.ROOT, "%.1f", report.spendPerHour()),
                "sink_pct", InsightRules.formatPct(report.sinkRatioPct()),
                "hours", String.format(Locale.ROOT, "%.1f", report.activePlayerMinutes() / 60.0)
        )));

        boolean spendActive = activeTab == 2;
        ItemStack spendBtn = items.fromLang(Material.BLAZE_POWDER, locale,
                spendActive ? "gui.economy.tab-spend-active" : "gui.economy.tab-spend", Map.of());
        if (spendActive) {
            spendBtn.editMeta(meta -> meta.setEnchantmentGlintOverride(true));
        }
        gui.button(6, spendBtn, click -> {
            if (!spendActive) {
                SoundPalette.CLICK.play(platform, plugin, click.player());
                openEconomy(click.player(), 2, false);
            }
        });

        if (entries.isEmpty()) {
            gui.staticItem(22, items.fromLang(Material.BARRIER, locale, "gui.economy.empty", Map.of()));
        } else {
            List<ItemStack> cards = new ArrayList<>(entries.size());
            for (int i = 0; i < entries.size(); i++) {
                EconEntry entry = entries.get(i);
                Material mat = i == 0 ? Material.NETHER_STAR
                        : (activeTab == 2 ? Material.BLAZE_POWDER : Material.SUNFLOWER);
                cards.add(items.fromLang(mat, locale, "gui.economy.item", Map.ofEntries(
                        Map.entry("rank", String.valueOf(i + 1)),
                        Map.entry("name", entry.displayName()),
                        Map.entry("key", entry.sourceKey()),
                        Map.entry("server", ReportService.serverOf(entry.sourceFullName())),
                        Map.entry("amount", String.valueOf(entry.totalAmount())),
                        Map.entry("tx", String.valueOf(entry.txCount())),
                        Map.entry("unique", String.valueOf(entry.uniqueUsers())),
                        Map.entry("avg", String.format(Locale.ROOT, "%.1f", entry.avgPerTx())),
                        Map.entry("max", String.valueOf(entry.maxTx())),
                        Map.entry("pct", InsightRules.formatPct(entry.sharePct()))
                )));
            }
            gui.page(page);
            gui.paginated(cards, grid.contentSlots(), click -> {
                // Read-only analytics card
            });
        }

        addFilterButton(gui, locale, 6, filter, p -> openEconomy(p, activeTab, false));
        nav.navBar(gui, player, view, 6, totalPages, () -> helpDialog.open(player));
        return gui.build();
    }

    private GuiService.PlatformGui buildSegments(Player player, MenuView view, MenuNavigator nav) {
        String locale = platform.languages().resolveLocale(player);
        Filter filter = reports.getFilter(player.getUniqueId());
        SegmentDimension activeDim = view.get("dim", SegmentDimension.class, SegmentDimension.PLATFORM);
        SegmentReport report = view.get("report", SegmentReport.class, null);
        List<SegmentEntry> entries = report != null ? report.entries() : List.of();

        String dimLabel = platform.languages().plain(plugin, locale, activeDim.langKey(), Map.of());
        GuiService.PlatformGui.Builder gui = platform.guis().gui(plugin, SEGMENTS)
                .title(text(locale, "gui.segments.title", Map.of(
                        "dim", dimLabel,
                        "range", filter.rangeDays() + "d"
                )))
                .size(36)
                .cancelBottomClicks(true);

        int[] tabSlots = {1, 2, 3, 5, 6};
        Material[] tabMats = {
                Material.BEDROCK, Material.EMERALD, Material.PLAYER_HEAD, Material.AMETHYST_SHARD, Material.CLOCK
        };
        SegmentDimension[] dims = SegmentDimension.values();
        for (int i = 0; i < dims.length; i++) {
            SegmentDimension d = dims[i];
            boolean selected = d == activeDim;
            String dName = platform.languages().plain(plugin, locale, d.langKey(), Map.of());
            ItemStack tabItem = items.fromLang(tabMats[i], locale,
                    selected ? "gui.segments.tab-active" : "gui.segments.tab",
                    Map.of("dim", dName));
            if (selected) {
                tabItem.editMeta(meta -> meta.setEnchantmentGlintOverride(true));
            }
            gui.button(tabSlots[i], tabItem, click -> {
                if (!selected) {
                    SoundPalette.CLICK.play(platform, plugin, click.player());
                    openSegments(click.player(), d, false);
                }
            });
        }

        String insightText = report != null
                ? resolveInsightPlain(locale, report.insight())
                : platform.languages().plain(plugin, locale, "report.na", Map.of());
        gui.staticItem(4, items.fromLang(Material.KNOWLEDGE_BOOK, locale, "gui.segments.insight", Map.of(
                "insight", insightText,
                "range", filter.rangeDays() + "d"
        )));

        if (entries.isEmpty()) {
            gui.staticItem(22, items.fromLang(Material.BARRIER, locale, "gui.segments.empty", Map.of()));
        } else {
            int[] cardSlots = switch (entries.size()) {
                case 2 -> new int[]{20, 24};
                case 3 -> new int[]{20, 22, 24};
                default -> new int[]{19, 21, 23, 25};
            };
            for (int i = 0; i < Math.min(entries.size(), cardSlots.length); i++) {
                SegmentEntry e = entries.get(i);
                String bucketName = platform.languages().plain(plugin, locale, activeDim.bucketLangKey(e.bucket()), Map.of());
                Material cardMat = e.bucket() == 0 ? Material.PAPER : (e.bucket() == 1 ? Material.LIME_DYE : Material.NETHER_STAR);
                gui.staticItem(cardSlots[i], items.fromLang(cardMat, locale, "gui.segments.card", Map.ofEntries(
                        Map.entry("bucket", bucketName),
                        Map.entry("active", String.valueOf(e.activeUsers())),
                        Map.entry("new_users", String.valueOf(e.newUsers())),
                        Map.entry("sessions", String.valueOf(e.sessions())),
                        Map.entry("avg_mins", String.format(Locale.ROOT, "%.1f", e.avgSessionMinutes())),
                        Map.entry("early_pct", InsightRules.formatPct(e.earlyQuitPct())),
                        Map.entry("d1", InsightRules.formatPct(e.d1Pct())),
                        Map.entry("d7", InsightRules.formatPct(e.d7Pct())),
                        Map.entry("payers", String.valueOf(e.payers())),
                        Map.entry("payer_pct", InsightRules.formatPct(e.payerConversionPct()))
                )));
            }
        }

        addFilterButton(gui, locale, 4, filter, p -> openSegments(p, activeDim, false));
        nav.navBar(gui, player, view, 4, 1, () -> helpDialog.open(player));
        return gui.build();
    }

    @SuppressWarnings("unchecked")
    private GuiService.PlatformGui buildHeatmapWorlds(Player player, MenuView view, MenuNavigator nav) {
        String locale = platform.languages().resolveLocale(player);
        Filter filter = reports.getFilter(player.getUniqueId());
        List<DictEntry> worlds = view.get("worlds", List.class, List.of());
        MenuLayouts.Grid grid = MenuLayouts.grid(Math.max(1, worlds.size()));
        int totalPages = MenuNavigator.totalPages(worlds.size(), grid.pageSize());
        int page = Math.min(view.page(), totalPages - 1);

        GuiService.PlatformGui.Builder gui = platform.guis().gui(plugin, HEATMAP)
                .title(text(locale, "gui.heatmap.title", Map.of(
                        "page", String.valueOf(page + 1),
                        "pages", String.valueOf(totalPages)
                )))
                .size(grid.size())
                .cancelBottomClicks(true);

        if (worlds.isEmpty()) {
            gui.staticItem(grid.contentSlots()[3], items.fromLang(Material.BARRIER, locale, "gui.heatmap.empty", Map.of()));
        } else {
            List<ItemStack> cards = new ArrayList<>(worlds.size());
            for (DictEntry entry : worlds) {
                int cellSize = entry.flags() > 0 ? entry.flags() : tracking.config().defaultCellSize();
                cards.add(items.fromLang(Material.FILLED_MAP, locale, "gui.heatmap.world-item", Map.of(
                        "world", ReportService.localName(entry.name()),
                        "server", ReportService.serverOf(entry.name()),
                        "cell_size", String.valueOf(cellSize)
                )));
            }
            gui.page(page);
            gui.paginated(cards, grid.contentSlots(), click -> {
                int idx = MenuNavigator.contentIndex(grid.contentSlots(), click.rawSlot(), page);
                if (idx >= 0 && idx < worlds.size()) {
                    openHotspots(click.player(), worlds.get(idx).name(), HeatLayer.QUIT_NEWBIE, true);
                }
            });
        }

        addFilterButton(gui, locale, grid.guiRows(), filter, this::openHeatmapWorlds);
        nav.navBar(gui, player, view, grid.guiRows(), totalPages, () -> helpDialog.open(player));
        return gui.build();
    }

    @SuppressWarnings("unchecked")
    private GuiService.PlatformGui buildHotspots(Player player, MenuView view, MenuNavigator nav) {
        String locale = platform.languages().resolveLocale(player);
        Filter filter = reports.getFilter(player.getUniqueId());
        String fullWorldName = view.get("world", String.class, "");
        HeatLayer activeLayer = view.get("layer", HeatLayer.class, HeatLayer.QUIT_NEWBIE);
        List<HotspotEntry> entries = view.get("entries", List.class, List.of());

        MenuLayouts.Grid grid = MenuLayouts.grid(28);
        int totalPages = MenuNavigator.totalPages(entries.size(), grid.pageSize());
        int page = Math.min(view.page(), totalPages - 1);

        GuiService.PlatformGui.Builder gui = platform.guis().gui(plugin, HOTSPOTS)
                .title(text(locale, "gui.heatmap.hotspots-title", Map.of(
                        "world", ReportService.localName(fullWorldName),
                        "page", String.valueOf(page + 1),
                        "pages", String.valueOf(totalPages)
                )))
                .size(54)
                .cancelBottomClicks(true);

        Material[] layerMats = {Material.RED_DYE, Material.ORANGE_DYE, Material.BONE, Material.COMPASS};
        for (int i = 0; i < HOTSPOT_LAYERS.size(); i++) {
            HeatLayer l = HOTSPOT_LAYERS.get(i);
            boolean active = (l == activeLayer);
            String key = active ? "gui.heatmap.layer-btn-active" : "gui.heatmap.layer-btn";
            ItemStack btn = items.fromLang(layerMats[i], locale, key, Map.of(
                    "layer", platform.languages().plain(plugin, locale, l.langKey(), Map.of())
            ));
            if (active) {
                btn.editMeta(meta -> meta.setEnchantmentGlintOverride(true));
            }
            gui.button(2 + i, btn, click -> {
                if (l != activeLayer) {
                    SoundPalette.CLICK.play(platform, plugin, click.player());
                    openHotspots(click.player(), fullWorldName, l, false);
                }
            });
        }

        if (entries.isEmpty()) {
            gui.staticItem(22, items.fromLang(Material.BARRIER, locale, "gui.heatmap.hotspots-empty", Map.of()));
        } else {
            String localServerId = tracking.config().serverId();
            List<ItemStack> cards = new ArrayList<>(entries.size());
            for (int i = 0; i < entries.size(); i++) {
                HotspotEntry hs = entries.get(i);
                String server = ReportService.serverOf(hs.worldFullName());
                String world = ReportService.localName(hs.worldFullName());
                boolean sameServer = server.equalsIgnoreCase(localServerId);
                Material mat = sameServer
                        ? (hs.sharePct() >= 20.0 ? Material.MAGMA_CREAM : (hs.sharePct() >= 8.0 ? Material.BLAZE_POWDER : Material.GOLD_NUGGET))
                        : Material.COAL;
                String itemKey = sameServer ? "gui.heatmap.hotspot-item" : "gui.heatmap.hotspot-item-other-server";
                cards.add(items.fromLang(mat, locale, itemKey, Map.of(
                        "rank", String.valueOf(i + 1),
                        "world", world,
                        "server", server,
                        "x", String.valueOf(hs.centerX()),
                        "z", String.valueOf(hs.centerZ()),
                        "half", String.valueOf(Math.max(1, hs.cellSize() / 2)),
                        "hits", String.valueOf(hs.hits()),
                        "pct", InsightRules.formatPct(hs.sharePct())
                )));
            }
            gui.page(page);
            gui.paginated(cards, grid.contentSlots(), click -> {
                int idx = MenuNavigator.contentIndex(grid.contentSlots(), click.rawSlot(), page);
                if (idx >= 0 && idx < entries.size()) {
                    teleportToHotspot(plugin, platform, tracking, click.player(), entries.get(idx));
                }
            });
        }

        addFilterButton(gui, locale, 6, filter, p -> openHotspots(p, fullWorldName, activeLayer, false));
        nav.navBar(gui, player, view, 6, totalPages, () -> helpDialog.open(player));
        return gui.build();
    }

    /**
     * Teleports an admin safely to a local heatmap hotspot cell center.
     *
     * @return {@code true} if teleport started (and inventory should close), {@code false} if denied/rejected
     */
    public static boolean teleportToHotspot(
            Plugin plugin,
            LeDatPlatformApi platform,
            TrackingService tracking,
            Player player,
            HotspotEntry entry
    ) {
        if (!player.hasPermission("ledatfunnel.teleport")) {
            SoundPalette.DENIED.play(platform, plugin, player);
            platform.languages().actionBar(player, plugin, "heatmap.tp-denied", Map.of());
            return false;
        }
        String server = ReportService.serverOf(entry.worldFullName());
        String worldName = ReportService.localName(entry.worldFullName());
        if (!server.equalsIgnoreCase(tracking.config().serverId())) {
            SoundPalette.DENIED.play(platform, plugin, player);
            platform.languages().actionBar(player, plugin, "heatmap.tp-other-server", Map.of("server", server));
            return false;
        }
        World world = Bukkit.getWorld(worldName);
        if (world == null) {
            SoundPalette.ERROR.play(platform, plugin, player);
            platform.languages().actionBar(player, plugin, "heatmap.tp-world-missing", Map.of("world", worldName));
            return false;
        }

        int x = entry.centerX();
        int z = entry.centerZ();

        tracking.foliaBridge().runAtEntityLater(player, player::closeInventory, 1L);
        Location probe = new Location(world, x + 0.5, Math.max(world.getMinHeight() + 1, 64), z + 0.5);
        tracking.foliaBridge().runAtLocation(probe, () -> {
            Location safeLoc = computeSafeLocation(world, x, z);
            tracking.foliaBridge().teleportAsync(player, safeLoc).thenAccept(ok -> {
                if (Boolean.TRUE.equals(ok)) {
                    tracking.foliaBridge().runAtEntity(player, () -> {
                        if (!player.isOnline()) {
                            return;
                        }
                        SoundPalette.TELEPORT.play(platform, plugin, player);
                        platform.languages().send(player, plugin, "heatmap.teleported", Map.of(
                                "world", worldName,
                                "x", String.valueOf(x),
                                "z", String.valueOf(z)
                        ));
                    });
                }
            });
        });
        return true;
    }

    private static Location computeSafeLocation(World world, int x, int z) {
        if (world.getEnvironment() == World.Environment.NETHER) {
            int maxY = Math.min(120, world.getMaxHeight() - 3);
            int minY = world.getMinHeight() + 1;
            for (int y = maxY; y >= minY; y--) {
                Block feet = world.getBlockAt(x, y, z);
                Block head = world.getBlockAt(x, y + 1, z);
                Block floor = world.getBlockAt(x, y - 1, z);
                if (feet.isPassable() && head.isPassable() && floor.getType().isSolid()) {
                    return new Location(world, x + 0.5, y, z + 0.5);
                }
            }
        }
        int y = world.getHighestBlockYAt(x, z) + 1;
        return new Location(world, x + 0.5, y, z + 0.5);
    }

    private void addFilterButton(
            GuiService.PlatformGui.Builder gui,
            String locale,
            int rows,
            Filter filter,
            Consumer<Player> onApplied
    ) {
        int slot = (rows - 1) * 9 + MenuNavigator.COL_FILTER;
        gui.button(slot, items.fromLang(Material.HOPPER, locale, "gui.nav.filter", Map.of(
                "range", filter.rangeDays() + "d",
                "server", serverLabel(locale, filter.serverId()),
                "segment", platform.languages().plain(plugin, locale, filter.segment().langKey(), Map.of())
        )), click -> filterDialog.open(click.player(), onApplied));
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

    private static String pctStr(long part, long total) {
        return InsightRules.formatPct(RetentionMath.percentage(part, total));
    }

    private Component text(String locale, String key, Map<String, String> placeholders) {
        return platform.languages().component(plugin, locale, key, placeholders);
    }
}
