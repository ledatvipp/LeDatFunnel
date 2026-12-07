package com.ledat.funnel.service;

import com.ledat.funnel.core.FunnelConfig.CompiledConfig;
import com.ledat.funnel.core.RetentionMath;
import com.ledat.funnel.storage.FunnelRepository;
import org.bukkit.plugin.Plugin;
import vn.ledat.platform.api.LeDatPlatformApi;

import java.time.Instant;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Periodic chunked cleanup service for retaining bounded historical data.
 * Should only be enabled on a single server sharing the MySQL database.
 */
public final class MaintenanceService {

    private static final int CHUNK_LIMIT = 5_000;
    private static final long CHUNK_DELAY_TICKS = 4L; // 200ms

    private final Plugin plugin;
    private final LeDatPlatformApi platform;
    private final TrackingService tracking;
    private final FunnelRepository repository;
    private final AtomicBoolean running = new AtomicBoolean(false);

    public MaintenanceService(Plugin plugin, LeDatPlatformApi platform, TrackingService tracking, FunnelRepository repository) {
        this.plugin = plugin;
        this.platform = platform;
        this.tracking = tracking;
        this.repository = repository;
    }

    public void runCleanup() {
        CompiledConfig cfg = tracking.config();
        if (!cfg.maintenanceEnabled()) {
            return;
        }
        if (!running.compareAndSet(false, true)) {
            return;
        }
        int today = RetentionMath.day(Instant.now().getEpochSecond(), cfg.timezone());
        int heatCutoff = today - cfg.keepHeatDays();
        int funnelCutoff = today - cfg.keepFunnelDays();
        int quitCutoff = today - cfg.keepQuitDays();
        int featureCutoff = today - cfg.keepFeatureDays();
        int econCutoff = today - cfg.keepEconDays();
        int segmentCutoff = today - cfg.keepSegmentDays();

        pruneLoop(repository.tableHeat(), heatCutoff, () ->
                pruneLoop(repository.tableFunnelDay(), funnelCutoff, () ->
                        pruneLoop(repository.tableQuitDay(), quitCutoff, () ->
                                pruneLoop(repository.tableFeatureDay(), featureCutoff, () ->
                                        pruneLoop(repository.tableEconDay(), econCutoff, () ->
                                                pruneLoop(repository.tableSegmentDay(), segmentCutoff, () -> running.set(false)))))));
    }

    private void pruneLoop(String table, int cutoffDay, Runnable onDone) {
        repository.pruneChunk(table, cutoffDay, CHUNK_LIMIT)
                .whenComplete((deleted, error) -> {
                    if (error != null) {
                        plugin.getLogger().warning("Maintenance prune failed on " + table + ": " + error.getMessage());
                        running.set(false);
                        return;
                    }
                    if (deleted != null && deleted >= CHUNK_LIMIT) {
                        platform.scheduler().scoped(plugin).runAsyncLater(
                                "funnel-prune-" + table,
                                () -> pruneLoop(table, cutoffDay, onDone),
                                CHUNK_DELAY_TICKS
                        );
                    } else {
                        onDone.run();
                    }
                });
    }
}
