package com.ledat.funnel.service;

import com.ledat.funnel.core.EconAttribution;
import com.ledat.funnel.core.FeatureRegistry;
import com.ledat.funnel.core.FunnelConfig.CompiledConfig;
import com.ledat.funnel.core.FunnelRules;
import com.ledat.funnel.core.HeatmapMath;
import com.ledat.funnel.core.InsightRules;
import com.ledat.funnel.core.RetentionMath;
import com.ledat.funnel.model.ChurnReport;
import com.ledat.funnel.model.DurationBucket;
import com.ledat.funnel.model.EconEntry;
import com.ledat.funnel.model.EconFlowKind;
import com.ledat.funnel.model.EconReport;
import com.ledat.funnel.model.FeatureEntry;
import com.ledat.funnel.model.FeatureKind;
import com.ledat.funnel.model.FeatureReport;
import com.ledat.funnel.model.Filter;
import com.ledat.funnel.model.FunnelDef;
import com.ledat.funnel.model.FunnelMode;
import com.ledat.funnel.model.FunnelReport;
import com.ledat.funnel.model.HeatLayer;
import com.ledat.funnel.model.HotspotEntry;
import com.ledat.funnel.model.Insight;
import com.ledat.funnel.model.PlayerSegment;
import com.ledat.funnel.model.SegmentDimension;
import com.ledat.funnel.model.SegmentEntry;
import com.ledat.funnel.model.SegmentReport;
import com.ledat.funnel.model.StepDef;
import com.ledat.funnel.model.TriggerType;
import com.ledat.funnel.storage.FunnelRepository;
import com.ledat.funnel.storage.FunnelRepository.ChurnQueryResult;
import com.ledat.funnel.storage.FunnelRepository.DictEntry;
import com.ledat.funnel.storage.FunnelRepository.RawEconRow;
import com.ledat.funnel.storage.FunnelRepository.RawFeatureRow;
import com.ledat.funnel.storage.FunnelRepository.RawHotspot;
import com.ledat.funnel.storage.FunnelRepository.RawSegmentRow;
import org.bukkit.Material;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * Async report query service with bounded 60-second TTL cache and per-admin filter state.
 */
public final class ReportService {

    private static final int MAX_CACHE_ENTRIES = 256;

    public record HubSummary(
            Filter filter,
            ChurnReport churn,
            int funnelCount,
            int worldCount,
            int activeFeatureCount,
            int econSourceCount
    ) {
        public HubSummary(
                Filter filter,
                ChurnReport churn,
                int funnelCount,
                int worldCount,
                int activeFeatureCount
        ) {
            this(filter, churn, funnelCount, worldCount, activeFeatureCount, 0);
        }
    }

    private record CachedEntry(Object value, long expiresAtEpochSec) {
        boolean isValid(long now) {
            return now < expiresAtEpochSec;
        }
    }

    private final Supplier<CompiledConfig> configSupplier;
    private final Supplier<Map<String, FunnelDef>> localFunnelsSupplier;
    private final FunnelRepository repository;

    private final ConcurrentHashMap<UUID, Filter> adminFilters = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, CachedEntry> cache = new ConcurrentHashMap<>();

    public ReportService(TrackingService tracking, FunnelRepository repository) {
        this(tracking::config, tracking::allKnownFunnels, repository);
    }

    public ReportService(
            Supplier<CompiledConfig> configSupplier,
            Supplier<Map<String, FunnelDef>> localFunnelsSupplier,
            FunnelRepository repository
    ) {
        this.configSupplier = configSupplier;
        this.localFunnelsSupplier = localFunnelsSupplier;
        this.repository = repository;
    }

    public Filter getFilter(UUID playerId) {
        String defaultServer = configSupplier.get().serverId();
        return adminFilters.computeIfAbsent(playerId, ignored -> Filter.defaults(defaultServer));
    }

    public void setFilter(UUID playerId, Filter filter) {
        if (playerId != null && filter != null) {
            adminFilters.put(playerId, filter);
        }
    }

    public void clearFilter(UUID playerId) {
        if (playerId != null) {
            adminFilters.remove(playerId);
        }
    }

    public void invalidateAll() {
        cache.clear();
    }

    public boolean hasWarmCache(String key) {
        CachedEntry entry = cache.get(key);
        return entry != null && entry.isValid(Instant.now().getEpochSecond());
    }

    public CompletableFuture<List<DictEntry>> loadDictionary() {
        return cached("dict:all", repository::loadAllDict);
    }

    public CompletableFuture<List<String>> listServers() {
        return loadDictionary().thenApply(entries -> {
            Set<String> names = new LinkedHashSet<>();
            names.add(configSupplier.get().serverId());
            for (DictEntry entry : entries) {
                if (entry.kind() == FunnelRepository.KIND_SERVER && !entry.name().isBlank()) {
                    names.add(entry.name());
                }
            }
            return List.copyOf(names);
        });
    }

    public CompletableFuture<HubSummary> loadHubSummary(Filter filter) {
        String key = "hub:" + filter.rangeDays() + ":" + filter.serverId() + ":" + filter.segment().id();
        return cached(key, () -> loadChurn(filter)
                .thenCombine(loadDictionary(), (churn, dict) -> {
                    int funnels = countKindForServer(dict, FunnelRepository.KIND_FUNNEL, filter.serverId());
                    int worlds = countKindForServer(dict, FunnelRepository.KIND_WORLD, filter.serverId());
                    int features = countKindForServer(dict, FunnelRepository.KIND_FEATURE, filter.serverId());
                    int econs = countKindForServer(dict, FunnelRepository.KIND_ECON, filter.serverId());
                    return new HubSummary(filter, churn, funnels, worlds, features, econs);
                }));
    }

    public CompletableFuture<ChurnReport> loadChurn(Filter filter) {
        String key = "churn:" + filter.rangeDays() + ":" + filter.serverId() + ":" + filter.segment().id();
        return cached(key, () -> loadDictionary().thenCompose(dict -> {
            CompiledConfig cfg = configSupplier.get();
            Integer serverId = resolveServerId(dict, filter.serverId());
            if (!"all".equalsIgnoreCase(filter.serverId()) && serverId == null) {
                return CompletableFuture.completedFuture(emptyChurn(filter, cfg.minSample()));
            }
            int today = RetentionMath.day(Instant.now().getEpochSecond(), cfg.timezone());
            int fromDay = today - filter.rangeDays() + 1;
            return repository.queryChurnSummary(serverId, fromDay, today, filter.segment(), today)
                    .thenApply(res -> toChurnReport(filter.rangeDays(), filter.segment(), res, cfg.minSample()));
        }));
    }

    public CompletableFuture<List<FunnelReport>> loadFunnelList(Filter filter) {
        String key = "funnels:" + filter.rangeDays() + ":" + filter.serverId();
        return cached(key, () -> loadDictionary().thenCompose(dict -> {
            CompiledConfig cfg = configSupplier.get();
            Map<String, FunnelDef> localFunnels = localFunnelsSupplier.get();
            List<DictEntry> matched = new ArrayList<>();
            for (DictEntry entry : dict) {
                if (entry.kind() != FunnelRepository.KIND_FUNNEL) {
                    continue;
                }
                if ("all".equalsIgnoreCase(filter.serverId())
                        || serverOf(entry.name()).equalsIgnoreCase(filter.serverId())) {
                    matched.add(entry);
                }
            }
            if (matched.isEmpty()) {
                return CompletableFuture.completedFuture(List.of());
            }
            int today = RetentionMath.day(Instant.now().getEpochSecond(), cfg.timezone());
            int fromDay = today - filter.rangeDays() + 1;

            List<CompletableFuture<FunnelReport>> futures = new ArrayList<>(matched.size());
            for (DictEntry entry : matched) {
                FunnelDef def = reconstructFunnelDef(entry.name(), entry, localFunnels, cfg.serverId());
                if (def.stepCount() == 0) {
                    continue;
                }
                futures.add(repository.queryFunnelAggregates(entry.id(), fromDay, today)
                        .thenApply(aggs -> FunnelRules.buildReport(entry.name(), def, filter.rangeDays(), aggs, cfg.minSample())));
            }
            return CompletableFuture.allOf(futures.toArray(CompletableFuture[]::new))
                    .thenApply(ignored -> futures.stream()
                            .map(CompletableFuture::join)
                            .sorted(Comparator.comparingLong(FunnelReport::started).reversed()
                                    .thenComparing(FunnelReport::funnelFullName))
                            .toList());
        }));
    }

    public CompletableFuture<FunnelReport> loadFunnelDetail(String fullFunnelName, Filter filter) {
        String key = "detail:" + fullFunnelName + ":" + filter.rangeDays();
        return cached(key, () -> loadDictionary().thenCompose(dict -> {
            CompiledConfig cfg = configSupplier.get();
            DictEntry entry = findDictEntry(dict, FunnelRepository.KIND_FUNNEL, fullFunnelName);
            FunnelDef def = reconstructFunnelDef(fullFunnelName, entry, localFunnelsSupplier.get(), cfg.serverId());
            if (entry == null || def.stepCount() == 0) {
                return CompletableFuture.completedFuture(FunnelRules.buildReport(
                        fullFunnelName, def, filter.rangeDays(), Map.of(), cfg.minSample()));
            }
            int today = RetentionMath.day(Instant.now().getEpochSecond(), cfg.timezone());
            int fromDay = today - filter.rangeDays() + 1;
            return repository.queryFunnelAggregates(entry.id(), fromDay, today)
                    .thenApply(aggs -> FunnelRules.buildReport(fullFunnelName, def, filter.rangeDays(), aggs, cfg.minSample()));
        }));
    }

    public CompletableFuture<List<DictEntry>> loadHeatmapWorlds(Filter filter) {
        String key = "heatworlds:" + filter.serverId();
        return cached(key, () -> loadDictionary().thenApply(dict -> {
            List<DictEntry> worlds = new ArrayList<>();
            for (DictEntry entry : dict) {
                if (entry.kind() != FunnelRepository.KIND_WORLD) {
                    continue;
                }
                if ("all".equalsIgnoreCase(filter.serverId())
                        || serverOf(entry.name()).equalsIgnoreCase(filter.serverId())) {
                    worlds.add(entry);
                }
            }
            worlds.sort(Comparator.comparing(DictEntry::name));
            return List.copyOf(worlds);
        }));
    }

    public CompletableFuture<List<HotspotEntry>> loadHotspots(
            String fullWorldName, HeatLayer layer, int rangeDays, int limit) {
        String key = "hotspots:" + fullWorldName + ":" + layer.id() + ":" + rangeDays + ":" + limit;
        return cached(key, () -> loadDictionary().thenCompose(dict -> {
            CompiledConfig cfg = configSupplier.get();
            DictEntry worldEntry = findDictEntry(dict, FunnelRepository.KIND_WORLD, fullWorldName);
            if (worldEntry == null) {
                return CompletableFuture.completedFuture(List.of());
            }
            int cellSize = worldEntry.flags() > 0 ? worldEntry.flags() : cfg.defaultCellSize();
            int today = RetentionMath.day(Instant.now().getEpochSecond(), cfg.timezone());
            int fromDay = today - rangeDays + 1;
            return repository.queryHeatTotal(worldEntry.id(), layer, fromDay, today)
                    .thenCombine(repository.queryHotspots(worldEntry.id(), layer, fromDay, today, limit),
                            (total, rawRows) -> mapHotspots(fullWorldName, cellSize, total, rawRows));
        }));
    }

    public CompletableFuture<FeatureReport> loadFeatures(Filter filter, FeatureKind kind, int limit) {
        String key = "features:" + filter.rangeDays() + ":" + filter.serverId() + ":" + filter.segment().id() + ":" + kind.id() + ":" + limit;
        return cached(key, () -> loadDictionary().thenCompose(dict -> {
            CompiledConfig cfg = configSupplier.get();
            Integer serverId = resolveServerId(dict, filter.serverId());
            if (!"all".equalsIgnoreCase(filter.serverId()) && serverId == null) {
                return CompletableFuture.completedFuture(new FeatureReport(
                        filter.rangeDays(), filter.segment(), kind, 0L, 0L, List.of()));
            }
            int today = RetentionMath.day(Instant.now().getEpochSecond(), cfg.timezone());
            int fromDay = today - filter.rangeDays() + 1;
            return repository.queryFeatureSummary(serverId, fromDay, today, filter.segment(), kind, limit)
                    .thenApply(rows -> toFeatureReport(filter, kind, rows));
        }));
    }

    private static FeatureReport toFeatureReport(Filter filter, FeatureKind kind, List<RawFeatureRow> rows) {
        long totalUses = 0L;
        long totalUnique = 0L;
        for (RawFeatureRow row : rows) {
            totalUses += row.uses();
            totalUnique += row.uniqueUsers();
        }
        List<FeatureEntry> entries = new ArrayList<>(rows.size());
        for (RawFeatureRow row : rows) {
            String shortKey = localName(row.featureFullName());
            String displayName = (row.displayName() != null && !row.displayName().isBlank())
                    ? row.displayName()
                    : FeatureRegistry.defaultDisplayName(shortKey);
            double sharePct = RetentionMath.percentage(row.uses(), totalUses);
            entries.add(new FeatureEntry(
                    row.featureFullName(),
                    shortKey,
                    displayName,
                    FeatureKind.fromId(row.kind()),
                    row.uses(),
                    row.uniqueUsers(),
                    sharePct
            ));
        }
        return new FeatureReport(filter.rangeDays(), filter.segment(), kind, totalUses, totalUnique, entries);
    }

    public CompletableFuture<EconReport> loadEconomy(Filter filter) {
        String key = "econ:" + filter.rangeDays() + ":" + filter.serverId() + ":" + filter.segment().id();
        return cached(key, () -> loadDictionary().thenCompose(dict -> {
            CompiledConfig cfg = configSupplier.get();
            Integer serverId = resolveServerId(dict, filter.serverId());
            if (!"all".equalsIgnoreCase(filter.serverId()) && serverId == null) {
                return CompletableFuture.completedFuture(EconReport.empty(filter.rangeDays(), filter.segment()));
            }
            int today = RetentionMath.day(Instant.now().getEpochSecond(), cfg.timezone());
            int fromDay = today - filter.rangeDays() + 1;
            return repository.queryEconSummary(serverId, fromDay, today, filter.segment())
                    .thenApply(rows -> toEconReport(filter, rows));
        }));
    }

    private static EconReport toEconReport(Filter filter, List<RawEconRow> rows) {
        long activeMinutes = 0L;
        long totalFree = 0L;
        long totalPaid = 0L;
        long totalSpent = 0L;
        long totalP2p = 0L;

        List<RawEconRow> freeRows = new ArrayList<>();
        List<RawEconRow> paidRows = new ArrayList<>();
        List<RawEconRow> spendRows = new ArrayList<>();

        for (RawEconRow row : rows) {
            EconFlowKind kind = EconFlowKind.fromId(row.kind());
            switch (kind) {
                case ACTIVE_MINUTES -> activeMinutes += row.totalAmount();
                case EARN_FREE -> {
                    totalFree += row.totalAmount();
                    freeRows.add(row);
                }
                case EARN_PAID -> {
                    totalPaid += row.totalAmount();
                    paidRows.add(row);
                }
                case SPEND -> {
                    totalSpent += row.totalAmount();
                    spendRows.add(row);
                }
                case P2P_TRANSFER -> totalP2p += row.totalAmount();
            }
        }

        double activeHours = activeMinutes / 60.0;
        double freePerHr = activeHours > 0.0 ? totalFree / activeHours : 0.0;
        double paidPerHr = activeHours > 0.0 ? totalPaid / activeHours : 0.0;
        double spendPerHr = activeHours > 0.0 ? totalSpent / activeHours : 0.0;
        double sinkRatioPct = RetentionMath.percentage(totalSpent, totalFree + totalPaid);

        return new EconReport(
                filter.rangeDays(),
                filter.segment(),
                activeMinutes,
                totalFree,
                totalPaid,
                totalSpent,
                totalP2p,
                freePerHr,
                paidPerHr,
                spendPerHr,
                sinkRatioPct,
                mapEconEntries(freeRows, EconFlowKind.EARN_FREE, totalFree),
                mapEconEntries(paidRows, EconFlowKind.EARN_PAID, totalPaid),
                mapEconEntries(spendRows, EconFlowKind.SPEND, totalSpent)
        );
    }

    public CompletableFuture<SegmentReport> loadSegments(Filter filter, SegmentDimension dim) {
        SegmentDimension targetDim = dim != null ? dim : SegmentDimension.PLATFORM;
        String key = "seg:" + filter.rangeDays() + ":" + filter.serverId() + ":" + targetDim.id();
        return cached(key, () -> loadDictionary().thenCompose(dict -> {
            CompiledConfig cfg = configSupplier.get();
            Integer serverId = resolveServerId(dict, filter.serverId());
            if (!"all".equalsIgnoreCase(filter.serverId()) && serverId == null) {
                Insight emptyInsight = InsightRules.forSegments(targetDim, List.of(), cfg.minSample());
                return CompletableFuture.completedFuture(SegmentReport.empty(filter.rangeDays(), targetDim, emptyInsight));
            }
            int today = RetentionMath.day(Instant.now().getEpochSecond(), cfg.timezone());
            int fromDay = today - filter.rangeDays() + 1;
            return repository.querySegmentSummary(serverId, fromDay, today, targetDim.id(), today)
                    .thenApply(rows -> toSegmentReport(filter.rangeDays(), targetDim, rows, cfg.minSample()));
        }));
    }

    private static SegmentReport toSegmentReport(
            int rangeDays,
            SegmentDimension dim,
            List<RawSegmentRow> rows,
            int minSample
    ) {
        Map<Integer, RawSegmentRow> byBucket = new LinkedHashMap<>();
        for (RawSegmentRow r : rows) {
            byBucket.put(r.bucket(), r);
        }
        List<SegmentEntry> entries = new ArrayList<>(dim.buckets().size());
        for (int b : dim.buckets()) {
            RawSegmentRow r = byBucket.get(b);
            long active = r != null ? r.activeUsers() : 0L;
            long newU = r != null ? r.newUsers() : 0L;
            long d1C = r != null ? r.d1Cohort() : 0L;
            long d1R = r != null ? r.d1Returned() : 0L;
            long d7C = r != null ? r.d7Cohort() : 0L;
            long d7R = r != null ? r.d7Returned() : 0L;
            long sessions = r != null ? r.sessions() : 0L;
            long playMins = r != null ? r.playtimeMinutes() : 0L;
            long earlyQuits = r != null ? r.earlyQuits() : 0L;
            long payers = r != null ? r.payers() : 0L;

            double avgSessionMins = sessions > 0 ? (double) playMins / sessions : 0.0;
            double earlyQuitPct = RetentionMath.percentage(earlyQuits, sessions);
            double d1Pct = RetentionMath.percentage(d1R, d1C);
            double d7Pct = RetentionMath.percentage(d7R, d7C);
            double payerConvPct = RetentionMath.percentage(payers, active);

            entries.add(new SegmentEntry(
                    dim, b, active, newU, d1R, d7R, sessions, playMins, earlyQuits, payers,
                    avgSessionMins, earlyQuitPct, d1Pct, d7Pct, payerConvPct
            ));
        }
        Insight insight = InsightRules.forSegments(dim, entries, minSample);
        return new SegmentReport(rangeDays, dim, entries, insight);
    }

    private static List<EconEntry> mapEconEntries(List<RawEconRow> rows, EconFlowKind kind, long groupTotal) {
        List<EconEntry> out = new ArrayList<>(rows.size());
        for (RawEconRow row : rows) {
            String shortKey = localName(row.sourceFullName());
            String displayName = (row.displayName() != null && !row.displayName().isBlank())
                    ? row.displayName()
                    : EconAttribution.defaultDisplayName(shortKey);
            double avg = row.txCount() > 0 ? (double) row.totalAmount() / row.txCount() : 0.0;
            double sharePct = RetentionMath.percentage(row.totalAmount(), groupTotal);
            out.add(new EconEntry(
                    row.sourceFullName(),
                    shortKey,
                    displayName,
                    kind,
                    row.txCount(),
                    row.uniqueUsers(),
                    row.totalAmount(),
                    row.maxTx(),
                    avg,
                    sharePct
            ));
        }
        return out;
    }

    public static List<HotspotEntry> mapHotspots(
            String fullWorldName, int cellSize, long total, List<RawHotspot> rawRows) {
        List<HotspotEntry> out = new ArrayList<>(rawRows.size());
        for (RawHotspot row : rawRows) {
            int centerX = HeatmapMath.cellCenter(row.cx(), cellSize);
            int centerZ = HeatmapMath.cellCenter(row.cz(), cellSize);
            double share = RetentionMath.percentage(row.hits(), total);
            out.add(new HotspotEntry(fullWorldName, cellSize, row.cx(), row.cz(), centerX, centerZ, row.hits(), share));
        }
        return List.copyOf(out);
    }

    public static FunnelDef reconstructFunnelDef(
            String fullFunnelName,
            DictEntry dictEntry,
            Map<String, FunnelDef> localFunnels,
            String localServerId
    ) {
        String shortKey = localName(fullFunnelName);
        if (serverOf(fullFunnelName).equalsIgnoreCase(localServerId) && localFunnels != null) {
            FunnelDef local = localFunnels.get(shortKey);
            if (local != null) {
                return local;
            }
        }
        FunnelMode mode = dictEntry != null ? FunnelMode.fromId(dictEntry.flags()) : FunnelMode.ONBOARDING;
        Material icon = shortKey.startsWith("tt_") ? Material.WRITABLE_BOOK : Material.LADDER;
        List<StepDef> steps = new ArrayList<>();
        String meta = dictEntry == null ? "" : dictEntry.meta();
        if (!meta.isBlank()) {
            String[] names = meta.split("\\|", -1);
            int count = Math.min(250, names.length);
            for (int i = 0; i < count; i++) {
                String stepName = names[i].isBlank() ? ("Step " + (i + 1)) : names[i];
                steps.add(new StepDef(i + 1, stepName, TriggerType.EXTERNAL, "", List.of(), 0));
            }
        }
        return new FunnelDef(shortKey, shortKey, mode, icon, steps);
    }

    public static String serverOf(String fullName) {
        if (fullName == null) {
            return "";
        }
        int colon = fullName.indexOf(':');
        return colon > 0 ? fullName.substring(0, colon) : fullName;
    }

    public static String localName(String fullName) {
        if (fullName == null) {
            return "";
        }
        int colon = fullName.indexOf(':');
        return colon >= 0 && colon + 1 < fullName.length() ? fullName.substring(colon + 1) : fullName;
    }

    private <T> CompletableFuture<T> cached(String key, Supplier<CompletableFuture<T>> loader) {
        long now = Instant.now().getEpochSecond();
        CachedEntry existing = cache.get(key);
        if (existing != null && existing.isValid(now)) {
            @SuppressWarnings("unchecked")
            T val = (T) existing.value();
            return CompletableFuture.completedFuture(val);
        }
        return loader.get().thenApply(result -> {
            long ttl = Math.max(5L, configSupplier.get().reportCacheSeconds());
            long expireAt = Instant.now().getEpochSecond() + ttl;
            if (cache.size() >= MAX_CACHE_ENTRIES) {
                long t = Instant.now().getEpochSecond();
                cache.entrySet().removeIf(e -> !e.getValue().isValid(t));
                if (cache.size() >= MAX_CACHE_ENTRIES) {
                    cache.clear();
                }
            }
            cache.put(key, new CachedEntry(result, expireAt));
            return result;
        });
    }

    private static int countKindForServer(List<DictEntry> dict, int kind, String serverFilter) {
        int count = 0;
        for (DictEntry entry : dict) {
            if (entry.kind() == kind
                    && ("all".equalsIgnoreCase(serverFilter) || serverOf(entry.name()).equalsIgnoreCase(serverFilter))) {
                count++;
            }
        }
        return count;
    }

    private static Integer resolveServerId(List<DictEntry> dict, String serverFilter) {
        if ("all".equalsIgnoreCase(serverFilter)) {
            return null;
        }
        for (DictEntry entry : dict) {
            if (entry.kind() == FunnelRepository.KIND_SERVER && entry.name().equalsIgnoreCase(serverFilter)) {
                return entry.id();
            }
        }
        return null;
    }

    private static DictEntry findDictEntry(List<DictEntry> dict, int kind, String name) {
        for (DictEntry entry : dict) {
            if (entry.kind() == kind && entry.name().equals(name)) {
                return entry;
            }
        }
        return null;
    }

    private static ChurnReport toChurnReport(int rangeDays, PlayerSegment segment, ChurnQueryResult res, int minSample) {
        long early = res.byBucket().getOrDefault(DurationBucket.UNDER_1M, 0L)
                + res.byBucket().getOrDefault(DurationBucket.M1_5, 0L);
        double earlyPct = RetentionMath.percentage(early, res.totalQuits());
        Insight insight = InsightRules.forChurn(segment, res.totalQuits(), res.byBucket(), res.byReason(), res.cohort(), minSample);
        return new ChurnReport(rangeDays, segment, res.totalQuits(), earlyPct, res.byBucket(), res.byReason(), res.cohort(), insight);
    }

    private static ChurnReport emptyChurn(Filter filter, int minSample) {
        return toChurnReport(filter.rangeDays(), filter.segment(),
                new ChurnQueryResult(0, new LinkedHashMap<>(), new LinkedHashMap<>(),
                        com.ledat.funnel.model.CohortReport.EMPTY),
                minSample);
    }
}
