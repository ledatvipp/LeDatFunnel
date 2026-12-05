package com.ledat.funnel.service;

import com.ledat.funnel.core.Counters;
import com.ledat.funnel.core.FunnelConfig.CompiledConfig;
import com.ledat.funnel.model.DebugSnapshot;
import com.ledat.funnel.model.FunnelDef;
import com.ledat.funnel.storage.FunnelRepository;
import com.ledat.funnel.storage.FunnelRepository.CohortBatchItem;
import com.ledat.funnel.storage.FunnelRepository.DictEntry;
import com.ledat.funnel.storage.FunnelRepository.FeatureBatchItem;
import com.ledat.funnel.storage.FunnelRepository.FunnelBatchItem;
import com.ledat.funnel.storage.FunnelRepository.HeatBatchItem;
import com.ledat.funnel.storage.FunnelRepository.QuitBatchItem;
import com.ledat.funnel.storage.FunnelRepository.ResolvedBatch;
import org.bukkit.plugin.Plugin;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Single-flight async flusher draining RAM {@link Counters} into {@link FunnelRepository}
 * with dictionary caching and bounded backpressure when the database is unavailable.
 */
public final class FlushService {

    private final Plugin plugin;
    private final TrackingService tracking;
    private final FunnelRepository repository;

    private final ConcurrentHashMap<String, Integer> serverIds = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Integer> funnelIds = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Integer> worldIds = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Integer> featureIds = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, DictEntry> dictCache = new ConcurrentHashMap<>();

    private final AtomicBoolean inFlight = new AtomicBoolean(false);
    private final AtomicBoolean dictReady = new AtomicBoolean(false);
    private final AtomicInteger consecutiveFailures = new AtomicInteger(0);
    private final AtomicLong firstFailureEpochSec = new AtomicLong(0L);
    private final AtomicLong lastFlushEpochSec = new AtomicLong(0L);
    private final AtomicLong lastFlushDurationMs = new AtomicLong(0L);
    private final AtomicLong lastErrorWarnEpochSec = new AtomicLong(0L);
    private volatile String lastError = "";

    public FlushService(Plugin plugin, TrackingService tracking, FunnelRepository repository) {
        this.plugin = plugin;
        this.tracking = tracking;
        this.repository = repository;
    }

    public CompletableFuture<Void> initDictionary() {
        return repository.loadAllDict()
                .thenCompose(entries -> {
                    for (DictEntry entry : entries) {
                        cacheDictEntry(entry);
                    }
                    return registerConfiguredEntries();
                })
                .thenRun(() -> dictReady.set(true))
                .exceptionally(ex -> {
                    recordFailure(ex);
                    return null;
                });
    }

    public CompletableFuture<Void> registerConfiguredEntries() {
        CompiledConfig cfg = tracking.config();
        List<CompletableFuture<?>> futures = new ArrayList<>();
        futures.add(ensureDict(FunnelRepository.KIND_SERVER, cfg.serverId(), 0, ""));
        for (FunnelDef def : tracking.allKnownFunnels().values()) {
            futures.add(ensureDict(
                    FunnelRepository.KIND_FUNNEL,
                    cfg.fullFunnelName(def.key()),
                    def.mode().id(),
                    def.stepsMeta()
            ));
        }
        return CompletableFuture.allOf(futures.toArray(CompletableFuture[]::new));
    }

    public CompletableFuture<Void> flushNow() {
        if (!dictReady.get()) {
            return CompletableFuture.completedFuture(null);
        }
        if (!inFlight.compareAndSet(false, true)) {
            return CompletableFuture.completedFuture(null);
        }
        Counters.Snapshot snapshot = tracking.counters().drain();
        if (snapshot.isEmpty()) {
            inFlight.set(false);
            lastFlushEpochSec.set(Instant.now().getEpochSecond());
            lastFlushDurationMs.set(0L);
            return CompletableFuture.completedFuture(null);
        }

        long startedMs = System.currentTimeMillis();
        return ensureMissingDictKeys(snapshot)
                .thenCompose(ignored -> {
                    ResolvedBatch batch = resolveBatch(snapshot);
                    return repository.flushBatch(batch);
                })
                .handle((ignored, error) -> {
                    if (error != null) {
                        handleFlushFailure(snapshot, error);
                    } else {
                        consecutiveFailures.set(0);
                        firstFailureEpochSec.set(0L);
                        lastError = "";
                        lastFlushEpochSec.set(Instant.now().getEpochSecond());
                        lastFlushDurationMs.set(System.currentTimeMillis() - startedMs);
                    }
                    inFlight.set(false);
                    return null;
                });
    }

    public Integer serverId(String name) {
        return serverIds.get(name);
    }

    public Integer funnelId(String fullName) {
        return funnelIds.get(fullName);
    }

    public Integer worldId(String fullName) {
        return worldIds.get(fullName);
    }

    public Integer featureId(String fullName) {
        return featureIds.get(fullName);
    }

    public List<DictEntry> cachedDictEntries(int kind) {
        List<DictEntry> out = new ArrayList<>();
        for (DictEntry entry : dictCache.values()) {
            if (entry.kind() == kind) {
                out.add(entry);
            }
        }
        return out;
    }

    public DebugSnapshot debugSnapshot() {
        Counters c = tracking.counters();
        return new DebugSnapshot(
                tracking.config().serverId(),
                tracking.activeSessionCount(),
                c.funnelKeyCount(),
                c.cohortKeyCount(),
                c.quitKeyCount(),
                c.heatKeyCount(),
                c.featureKeyCount(),
                tracking.activeHookCount(),
                lastFlushEpochSec.get(),
                lastFlushDurationMs.get(),
                dictCache.size(),
                consecutiveFailures.get(),
                c.droppedOnOverflow(),
                lastError.isBlank() ? "none" : lastError
        );
    }

    private CompletableFuture<Void> ensureMissingDictKeys(Counters.Snapshot snapshot) {
        CompiledConfig cfg = tracking.config();
        List<CompletableFuture<?>> pending = new ArrayList<>();
        for (Counters.CohortDayKey k : snapshot.cohorts().keySet()) {
            if (!serverIds.containsKey(k.serverId())) {
                pending.add(ensureDict(FunnelRepository.KIND_SERVER, k.serverId(), 0, ""));
            }
        }
        for (Counters.QuitDayKey k : snapshot.quits().keySet()) {
            if (!serverIds.containsKey(k.serverId())) {
                pending.add(ensureDict(FunnelRepository.KIND_SERVER, k.serverId(), 0, ""));
            }
        }
        for (Counters.FunnelStepKey k : snapshot.funnelSteps().keySet()) {
            if (!funnelIds.containsKey(k.funnelFullName())) {
                String shortKey = stripServerPrefix(k.funnelFullName(), cfg.serverId());
                FunnelDef def = tracking.findFunnel(shortKey);
                int flags = def != null ? def.mode().id() : 0;
                String meta = def != null ? def.stepsMeta() : "";
                pending.add(ensureDict(FunnelRepository.KIND_FUNNEL, k.funnelFullName(), flags, meta));
            }
        }
        for (Counters.HeatCellKey k : snapshot.heatCells().keySet()) {
            if (!worldIds.containsKey(k.worldFullName())) {
                String worldName = stripServerPrefix(k.worldFullName(), cfg.serverId());
                int cellSize = cfg.heatRuleFor(worldName).cellSize();
                pending.add(ensureDict(FunnelRepository.KIND_WORLD, k.worldFullName(), cellSize, ""));
            }
        }
        for (Counters.FeatureDayKey k : snapshot.features().keySet()) {
            if (!serverIds.containsKey(k.serverId())) {
                pending.add(ensureDict(FunnelRepository.KIND_SERVER, k.serverId(), 0, ""));
            }
            if (!featureIds.containsKey(k.featureFullName())) {
                String label = tracking.featureDisplayName(k.featureFullName());
                pending.add(ensureDict(FunnelRepository.KIND_FEATURE, k.featureFullName(), k.kind(), label));
            }
        }
        return pending.isEmpty()
                ? CompletableFuture.completedFuture(null)
                : CompletableFuture.allOf(pending.toArray(CompletableFuture[]::new));
    }

    private CompletableFuture<DictEntry> ensureDict(int kind, String name, int flags, String meta) {
        return repository.upsertDict(kind, name, flags, meta).thenApply(entry -> {
            cacheDictEntry(entry);
            return entry;
        });
    }

    private void cacheDictEntry(DictEntry entry) {
        dictCache.put(entry.kind() + ":" + entry.name(), entry);
        switch (entry.kind()) {
            case FunnelRepository.KIND_SERVER -> serverIds.put(entry.name(), entry.id());
            case FunnelRepository.KIND_FUNNEL -> funnelIds.put(entry.name(), entry.id());
            case FunnelRepository.KIND_WORLD -> worldIds.put(entry.name(), entry.id());
            case FunnelRepository.KIND_FEATURE -> featureIds.put(entry.name(), entry.id());
            default -> { }
        }
    }

    private ResolvedBatch resolveBatch(Counters.Snapshot snapshot) {
        List<FunnelBatchItem> funnels = new ArrayList<>(snapshot.funnelSteps().size());
        for (Map.Entry<Counters.FunnelStepKey, Counters.FunnelDelta> e : snapshot.funnelSteps().entrySet()) {
            Integer id = funnelIds.get(e.getKey().funnelFullName());
            if (id != null) {
                funnels.add(new FunnelBatchItem(id, e.getKey().day(), e.getKey().step(), e.getValue()));
            }
        }
        List<CohortBatchItem> cohorts = new ArrayList<>(snapshot.cohorts().size());
        for (Map.Entry<Counters.CohortDayKey, Counters.CohortDelta> e : snapshot.cohorts().entrySet()) {
            Integer id = serverIds.get(e.getKey().serverId());
            if (id != null) {
                cohorts.add(new CohortBatchItem(id, e.getKey().day(), e.getValue()));
            }
        }
        List<QuitBatchItem> quits = new ArrayList<>(snapshot.quits().size());
        for (Map.Entry<Counters.QuitDayKey, Long> e : snapshot.quits().entrySet()) {
            Counters.QuitDayKey k = e.getKey();
            Integer id = serverIds.get(k.serverId());
            if (id != null) {
                quits.add(new QuitBatchItem(id, k.day(), k.segment(), k.bucket(), k.reason(), e.getValue()));
            }
        }
        List<HeatBatchItem> heats = new ArrayList<>(snapshot.heatCells().size());
        for (Map.Entry<Counters.HeatCellKey, Long> e : snapshot.heatCells().entrySet()) {
            Counters.HeatCellKey k = e.getKey();
            Integer id = worldIds.get(k.worldFullName());
            if (id != null) {
                heats.add(new HeatBatchItem(id, k.day(), k.kind(), k.cx(), k.cz(), e.getValue()));
            }
        }
        List<FeatureBatchItem> features = new ArrayList<>(snapshot.features().size());
        for (Map.Entry<Counters.FeatureDayKey, Counters.FeatureDelta> e : snapshot.features().entrySet()) {
            Counters.FeatureDayKey k = e.getKey();
            Integer sid = serverIds.get(k.serverId());
            Integer fid = featureIds.get(k.featureFullName());
            if (sid != null && fid != null) {
                features.add(new FeatureBatchItem(sid, k.day(), fid, k.segment(), e.getValue()));
            }
        }
        return new ResolvedBatch(funnels, cohorts, quits, heats, features);
    }

    private void handleFlushFailure(Counters.Snapshot snapshot, Throwable error) {
        recordFailure(error);
        long now = Instant.now().getEpochSecond();
        firstFailureEpochSec.compareAndSet(0L, now);
        long outageSecs = now - firstFailureEpochSec.get();
        long maxBufferSecs = tracking.config().bufferMaxMinutes() * 60L;
        if (outageSecs > maxBufferSecs) {
            tracking.counters().clearOnOverflow(snapshot);
        } else {
            tracking.counters().mergeBack(snapshot);
        }
    }

    private void recordFailure(Throwable error) {
        consecutiveFailures.incrementAndGet();
        Throwable root = error.getCause() != null ? error.getCause() : error;
        String msg = root.getMessage() != null ? root.getMessage() : root.getClass().getSimpleName();
        lastError = msg;
        long now = Instant.now().getEpochSecond();
        long prev = lastErrorWarnEpochSec.get();
        if (now - prev >= 30L && lastErrorWarnEpochSec.compareAndSet(prev, now)) {
            plugin.getLogger().warning("Flush to database failed: " + msg);
        }
    }

    private static String stripServerPrefix(String fullName, String serverId) {
        String prefix = serverId + ":";
        return fullName.startsWith(prefix) ? fullName.substring(prefix.length()) : fullName;
    }
}
