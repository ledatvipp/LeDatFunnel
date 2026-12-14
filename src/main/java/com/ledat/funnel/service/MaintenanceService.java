package com.ledat.funnel.service;

import com.ledat.funnel.core.FunnelConfig.CompiledConfig;
import com.ledat.funnel.core.RetentionMath;
import com.ledat.funnel.storage.FunnelRepository;
import org.bukkit.plugin.Plugin;
import vn.ledat.platform.api.LeDatPlatformApi;

import java.time.Instant;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Periodic leader-safe chunked cleanup service for retaining bounded historical data
 * across all aggregate tables, stale player snapshots, and orphaned dictionary keys.
 */
public final class MaintenanceService {

    private static final int CHUNK_LIMIT = 5_000;
    private static final long CHUNK_DELAY_TICKS = 4L; // 200ms

    public record MaintenanceSummary(
            boolean lockAcquired,
            long rowsDeleted,
            long snapshotsDeleted,
            long dictDeleted,
            boolean compacted
    ) {
    }

    private final Plugin plugin;
    private final LeDatPlatformApi platform;
    private final TrackingService tracking;
    private final FunnelRepository repository;
    private final FlushService flush;
    private final AtomicBoolean running = new AtomicBoolean(false);

    public MaintenanceService(Plugin plugin, LeDatPlatformApi platform, TrackingService tracking, FunnelRepository repository) {
        this(plugin, platform, tracking, repository, null);
    }

    public MaintenanceService(
            Plugin plugin,
            LeDatPlatformApi platform,
            TrackingService tracking,
            FunnelRepository repository,
            FlushService flush
    ) {
        this.plugin = plugin;
        this.platform = platform;
        this.tracking = tracking;
        this.repository = repository;
        this.flush = flush;
    }

    public void runCleanup() {
        CompiledConfig cfg = tracking.config();
        if (!cfg.maintenanceEnabled()) {
            return;
        }
        runCleanupNow(false);
    }

    public CompletableFuture<MaintenanceSummary> runCleanupNow(boolean aggressiveCompact) {
        if (!running.compareAndSet(false, true)) {
            return CompletableFuture.completedFuture(new MaintenanceSummary(false, 0L, 0L, 0L, false));
        }
        CompletableFuture<MaintenanceSummary> result = new CompletableFuture<>();
        CompiledConfig cfg = tracking.config();
        long nowSec = Instant.now().getEpochSecond();
        int today = RetentionMath.day(nowSec, cfg.timezone());
        int heatCutoff = today - cfg.keepHeatDays();
        int funnelCutoff = today - cfg.keepFunnelDays();
        int quitCutoff = today - cfg.keepQuitDays();
        int cohortCutoff = today - cfg.keepCohortDays();
        int featureCutoff = today - cfg.keepFeatureDays();
        int econCutoff = today - cfg.keepEconDays();
        int segmentCutoff = today - cfg.keepSegmentDays();
        long snapshotCutoffEpoch = nowSec - (cfg.keepSnapshotDays() * 86_400L);

        AtomicLong deletedRows = new AtomicLong();
        AtomicLong deletedSnaps = new AtomicLong();
        AtomicLong deletedDict = new AtomicLong();

        repository.tryAcquireMaintenanceLock().whenComplete((acquired, lockErr) -> {
            if (lockErr != null || !Boolean.TRUE.equals(acquired)) {
                running.set(false);
                if (lockErr != null) {
                    plugin.getLogger().warning("Maintenance lock failed: " + lockErr.getMessage());
                }
                result.complete(new MaintenanceSummary(false, 0L, 0L, 0L, false));
                return;
            }
            pruneLoop(repository.tableHeat(), heatCutoff, deletedRows, result, () ->
                    pruneLoop(repository.tableFunnelDay(), funnelCutoff, deletedRows, result, () ->
                            pruneLoop(repository.tableQuitDay(), quitCutoff, deletedRows, result, () ->
                                    pruneLoop(repository.tableCohortDay(), cohortCutoff, deletedRows, result, () ->
                                            pruneLoop(repository.tableFeatureDay(), featureCutoff, deletedRows, result, () ->
                                                    pruneLoop(repository.tableEconDay(), econCutoff, deletedRows, result, () ->
                                                            pruneLoop(repository.tableSegmentDay(), segmentCutoff, deletedRows, result, () ->
                                                                    pruneSnapshotsLoop(snapshotCutoffEpoch, deletedSnaps, result, () ->
                                                                            finishCleanup(cfg, aggressiveCompact, deletedRows, deletedSnaps, deletedDict, result)))))))));
        });
        return result;
    }

    private void finishCleanup(
            CompiledConfig cfg,
            boolean aggressiveCompact,
            AtomicLong deletedRows,
            AtomicLong deletedSnaps,
            AtomicLong deletedDict,
            CompletableFuture<MaintenanceSummary> result
    ) {
        CompletableFuture<Integer> dictFuture = cfg.pruneOrphanDict()
                ? repository.pruneOrphanDictEntries(CHUNK_LIMIT)
                : CompletableFuture.completedFuture(0);

        dictFuture.thenCompose(dCount -> {
            int removed = dCount != null ? dCount : 0;
            deletedDict.addAndGet(removed);
            if (removed > 0 && flush != null) {
                flush.invalidateDictCache();
            }
            return repository.reclaimStorageSpace(aggressiveCompact);
        }).whenComplete((ignored, err) -> {
            repository.releaseMaintenanceLock().whenComplete((ignored2, ignoredErr) -> {
                running.set(false);
                if (err != null) {
                    plugin.getLogger().warning("Maintenance cleanup failed: " + err.getMessage());
                    result.completeExceptionally(err);
                } else {
                    result.complete(new MaintenanceSummary(
                            true,
                            deletedRows.get(),
                            deletedSnaps.get(),
                            deletedDict.get(),
                            aggressiveCompact
                    ));
                }
            });
        });
    }

    private void pruneLoop(
            String table,
            int cutoffDay,
            AtomicLong deletedRows,
            CompletableFuture<MaintenanceSummary> result,
            Runnable onDone
    ) {
        repository.pruneChunk(table, cutoffDay, CHUNK_LIMIT)
                .whenComplete((deleted, error) -> {
                    if (error != null) {
                        abortWithUnlock("Maintenance prune failed on " + table + ": " + error.getMessage(), error, result);
                        return;
                    }
                    int count = deleted != null ? deleted : 0;
                    deletedRows.addAndGet(count);
                    if (count >= CHUNK_LIMIT) {
                        platform.scheduler().scoped(plugin).runAsyncLater(
                                "funnel-prune-" + table,
                                () -> pruneLoop(table, cutoffDay, deletedRows, result, onDone),
                                CHUNK_DELAY_TICKS
                        );
                    } else {
                        onDone.run();
                    }
                });
    }

    private void pruneSnapshotsLoop(
            long cutoffEpochSec,
            AtomicLong deletedSnaps,
            CompletableFuture<MaintenanceSummary> result,
            Runnable onDone
    ) {
        repository.pruneSnapshotsChunk(cutoffEpochSec, CHUNK_LIMIT)
                .whenComplete((deleted, error) -> {
                    if (error != null) {
                        abortWithUnlock("Maintenance prune failed on snapshot table: " + error.getMessage(), error, result);
                        return;
                    }
                    int count = deleted != null ? deleted : 0;
                    deletedSnaps.addAndGet(count);
                    if (count >= CHUNK_LIMIT) {
                        platform.scheduler().scoped(plugin).runAsyncLater(
                                "funnel-prune-snapshots",
                                () -> pruneSnapshotsLoop(cutoffEpochSec, deletedSnaps, result, onDone),
                                CHUNK_DELAY_TICKS
                        );
                    } else {
                        onDone.run();
                    }
                });
    }

    private void abortWithUnlock(String warning, Throwable error, CompletableFuture<MaintenanceSummary> result) {
        plugin.getLogger().warning(warning);
        repository.releaseMaintenanceLock().whenComplete((ignored, ignoredErr) -> {
            running.set(false);
            result.completeExceptionally(error);
        });
    }
}
