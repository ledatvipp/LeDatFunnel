package com.ledat.funnel;

import com.ledat.funnel.core.Counters;
import com.ledat.funnel.core.Counters.Snapshot;
import com.ledat.funnel.core.EconAttribution;
import com.ledat.funnel.core.PlayerPdcCodec;
import com.ledat.funnel.core.PlayerPdcCodec.FunnelProgress;
import com.ledat.funnel.core.PlayerPdcCodec.PdcState;
import com.ledat.funnel.model.DurationBucket;
import com.ledat.funnel.model.EconFlowKind;
import com.ledat.funnel.model.FeatureKind;
import com.ledat.funnel.model.HeatLayer;
import com.ledat.funnel.model.PlayerSegment;
import com.ledat.funnel.model.QuitReasonCode;
import com.ledat.funnel.model.SegmentDimension;
import com.ledat.funnel.storage.FunnelRepository;
import com.ledat.funnel.storage.FunnelRepository.CohortBatchItem;
import com.ledat.funnel.storage.FunnelRepository.DictEntry;
import com.ledat.funnel.storage.FunnelRepository.EconBatchItem;
import com.ledat.funnel.storage.FunnelRepository.FeatureBatchItem;
import com.ledat.funnel.storage.FunnelRepository.FunnelBatchItem;
import com.ledat.funnel.storage.FunnelRepository.HeatBatchItem;
import com.ledat.funnel.storage.FunnelRepository.QuitBatchItem;
import com.ledat.funnel.storage.FunnelRepository.ResolvedBatch;
import com.ledat.funnel.storage.FunnelRepository.SegmentBatchItem;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import vn.ledat.platform.api.database.DatabaseProvider;
import vn.ledat.platform.api.database.StorageMode;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * End-to-end scale benchmark simulating 500-700 DAU/day on real SQLite storage + v3 PDC serialization.
 */
class ScaleDiskBenchmarkTest {

    private static final int START_DAY = 20_500;
    private static final int FUNNELS_COUNT = 3;
    private static final int STEPS_PER_FUNNEL = 6;
    private static final int FEATURES_ADOPTION = 24;
    private static final int FEATURES_FRICTION = 12;
    private static final int ECON_FREE_SOURCES = 12;
    private static final int ECON_PAID_SOURCES = 3;
    private static final int ECON_SPEND_SINKS = 14;
    private static final List<String> WORLDS = List.of("world", "spawn", "dungeon");

    @Test
    void simulates600DauAcross1d30d365dWithTinyDiskFootprint(@TempDir Path tempDir) throws Exception {
        Path dbPath = tempDir.resolve("funnel-scale-600dau.db");
        BenchSqliteProvider provider = new BenchSqliteProvider(dbPath);
        try {
            FunnelRepository repo = new FunnelRepository(provider);
            repo.migrate().get();

            String server = "skyblock";
            int serverId = repo.upsertDict(FunnelRepository.KIND_SERVER, server, 0, "").get().id();

            List<Integer> funnelIds = new ArrayList<>();
            for (int f = 0; f < FUNNELS_COUNT; f++) {
                funnelIds.add(repo.upsertDict(
                        FunnelRepository.KIND_FUNNEL,
                        server + ":funnel_" + f,
                        0,
                        "Join|Walk|Menu|Action|Goal|Complete"
                ).get().id());
            }

            List<Integer> worldIds = new ArrayList<>();
            for (String w : WORLDS) {
                worldIds.add(repo.upsertDict(FunnelRepository.KIND_WORLD, server + ":" + w, 8, "").get().id());
            }

            List<Integer> adoptFeatIds = new ArrayList<>();
            for (int i = 0; i < FEATURES_ADOPTION; i++) {
                adoptFeatIds.add(repo.upsertDict(
                        FunnelRepository.KIND_FEATURE, server + ":feat_" + i, FeatureKind.ADOPTION.id(), "Tính năng " + i
                ).get().id());
            }
            List<Integer> frictionFeatIds = new ArrayList<>();
            for (int i = 0; i < FEATURES_FRICTION; i++) {
                frictionFeatIds.add(repo.upsertDict(
                        FunnelRepository.KIND_FEATURE, server + ":friction:sig_" + i, FeatureKind.FRICTION.id(), "Rào cản " + i
                ).get().id());
            }

            List<Integer> freeEconIds = new ArrayList<>();
            for (int i = 0; i < ECON_FREE_SOURCES; i++) {
                freeEconIds.add(repo.upsertDict(
                        FunnelRepository.KIND_ECON, server + ":free_src_" + i, EconFlowKind.EARN_FREE.id(), "Free Source " + i
                ).get().id());
            }
            List<Integer> paidEconIds = new ArrayList<>();
            for (int i = 0; i < ECON_PAID_SOURCES; i++) {
                paidEconIds.add(repo.upsertDict(
                        FunnelRepository.KIND_ECON, server + ":topup_" + i, EconFlowKind.EARN_PAID.id(), "Topup " + i
                ).get().id());
            }
            List<Integer> spendEconIds = new ArrayList<>();
            for (int i = 0; i < ECON_SPEND_SINKS; i++) {
                spendEconIds.add(repo.upsertDict(
                        FunnelRepository.KIND_ECON, server + ":sink_" + i, EconFlowKind.SPEND.id(), "Sink " + i
                ).get().id());
            }
            int p2pId = repo.upsertDict(
                    FunnelRepository.KIND_ECON, server + ":p2p:send", EconFlowKind.P2P_TRANSFER.id(), "P2P Pay"
            ).get().id();
            int activeMinsId = repo.upsertDict(
                    FunnelRepository.KIND_ECON, server + ":" + EconAttribution.ACTIVE_MINUTES_KEY,
                    EconFlowKind.ACTIVE_MINUTES.id(), "Active Minutes"
            ).get().id();

            Random rng = new Random(20261206L);
            Counters counters = new Counters(500, 64, 32, 64);

            long day1Bytes = 0;
            long day30Bytes = 0;
            long totalFlushNanos = 0L;
            int totalFlushes = 0;
            long totalDauSimulated = 0L;

            for (int dayOffset = 0; dayOffset < 365; dayOffset++) {
                int day = START_DAY + dayOffset;
                int dau = 500 + rng.nextInt(201); // 500..700 DAU
                int newPlayers = Math.max(80, Math.round(dau * 0.20f));
                totalDauSimulated += dau;

                // Funnel & cohort traffic
                for (int fId : funnelIds) {
                    int remaining = dau / FUNNELS_COUNT;
                    for (int step = 1; step <= STEPS_PER_FUNNEL; step++) {
                        int quitHere = step < STEPS_PER_FUNNEL ? Math.max(1, remaining / 8) : 0;
                        int timed = step > 1 ? remaining : 0;
                        counters.recordFunnelStep(
                                "f_" + fId, day, step, remaining,
                                timed, step > 1 ? (long) remaining * (25 + step * 15) : 0L, quitHere,
                                timed / 2, timed / 3, Math.max(0, timed - timed / 2 - timed / 3)
                        );
                        remaining = Math.max(1, (int) (remaining * 0.80));
                    }
                }
                counters.recordCohort(server, day, newPlayers, newPlayers / 3, newPlayers / 5, newPlayers / 8,
                        newPlayers / 12, newPlayers / 18,
                        (long) (newPlayers * 0.85), (long) (newPlayers * 0.72), (long) (newPlayers * 0.65), (long) (newPlayers * 0.14));

                // Segments (5 dimensions x 2..3 buckets = 12 compact rows/day)
                for (SegmentDimension dim : SegmentDimension.values()) {
                    for (int b : dim.buckets()) {
                        long active = Math.max(20, dau / dim.buckets().size());
                        long segNew = Math.max(4, newPlayers / dim.buckets().size());
                        counters.recordSegment(server, day, dim.id(), b, active, segNew,
                                segNew / 3, segNew / 8, active + 25, active * 32, active / 8, active / 10);
                    }
                }

                // Quits across 2 segments x 5 duration buckets x 7 quit reasons (~12-18 non-empty buckets/day)
                for (int seg = 0; seg <= 1; seg++) {
                    int segQuits = seg == 0 ? newPlayers : (dau - newPlayers);
                    for (int b = 0; b < 5; b++) {
                        QuitReasonCode reason = QuitReasonCode.values()[(b + seg) % QuitReasonCode.values().length];
                        counters.recordQuit(server, day, seg, b, reason.id(), Math.max(1, segQuits / 5));
                    }
                }

                // Features & frictions (up to ~60 cells across NEW/RETURNING)
                for (int fId : adoptFeatIds) {
                    counters.recordFeature(server, day, "fa_" + fId, FeatureKind.ADOPTION.id(), PlayerSegment.NEW.id(),
                            5 + rng.nextInt(90), 3 + rng.nextInt(60));
                    counters.recordFeature(server, day, "fa_" + fId, FeatureKind.ADOPTION.id(), PlayerSegment.RETURNING.id(),
                            20 + rng.nextInt(250), 10 + rng.nextInt(180));
                }
                for (int fId : frictionFeatIds) {
                    counters.recordFeature(server, day, "ff_" + fId, FeatureKind.FRICTION.id(), PlayerSegment.NEW.id(),
                            2 + rng.nextInt(30), 1 + rng.nextInt(20));
                }

                // PlayerPoints Economy sources/sinks + active minutes
                for (int eId : freeEconIds) {
                    counters.recordEcon(server, day, "ef_" + eId, EconFlowKind.EARN_FREE.id(), PlayerSegment.NEW.id(),
                            10 + rng.nextInt(120), 5 + rng.nextInt(80), 500 + rng.nextInt(4000), 100);
                    counters.recordEcon(server, day, "ef_" + eId, EconFlowKind.EARN_FREE.id(), PlayerSegment.RETURNING.id(),
                            30 + rng.nextInt(250), 20 + rng.nextInt(180), 1500 + rng.nextInt(9000), 250);
                }
                for (int eId : paidEconIds) {
                    counters.recordEcon(server, day, "ep_" + eId, EconFlowKind.EARN_PAID.id(), PlayerSegment.RETURNING.id(),
                            3 + rng.nextInt(20), 2 + rng.nextInt(15), 2000 + rng.nextInt(15000), 1000);
                }
                for (int eId : spendEconIds) {
                    counters.recordEcon(server, day, "es_" + eId, EconFlowKind.SPEND.id(), PlayerSegment.RETURNING.id(),
                            20 + rng.nextInt(200), 10 + rng.nextInt(140), 1000 + rng.nextInt(12000), 500);
                }
                counters.recordEcon(server, day, "ep2p_" + p2pId, EconFlowKind.P2P_TRANSFER.id(), PlayerSegment.RETURNING.id(),
                        10 + rng.nextInt(40), 8 + rng.nextInt(30), 800 + rng.nextInt(4000), 500);
                counters.recordEcon(server, day, "eact_" + activeMinsId, EconFlowKind.ACTIVE_MINUTES.id(), PlayerSegment.NEW.id(),
                        0, newPlayers, (long) newPlayers * 35, 0);
                counters.recordEcon(server, day, "eact_" + activeMinsId, EconFlowKind.ACTIVE_MINUTES.id(), PlayerSegment.RETURNING.id(),
                        0, dau - newPlayers, (long) (dau - newPlayers) * 55, 0);

                // Heatmap (~120 active grid cells/world/day across 3 layers)
                for (int wId : worldIds) {
                    for (int cell = 0; cell < 120; cell++) {
                        int cx = (cell % 15) - 7;
                        int cz = (cell / 15) - 4;
                        HeatLayer layer = switch (cell % 3) {
                            case 0 -> HeatLayer.PRESENCE;
                            case 1 -> HeatLayer.QUIT_NEWBIE;
                            default -> HeatLayer.DEATH;
                        };
                        counters.recordHeat("w_" + wId, day, layer.id(), cx, cz, 1 + rng.nextInt(40));
                    }
                }

                // Resolve batch directly to real integer IDs and flush to SQLite
                ResolvedBatch batch = resolveToBatch(counters.drain(), serverId, funnelIds, worldIds,
                        adoptFeatIds, frictionFeatIds, freeEconIds, paidEconIds, spendEconIds, p2pId, activeMinsId);
                long t0 = System.nanoTime();
                repo.flushBatch(batch).get();
                totalFlushNanos += (System.nanoTime() - t0);
                totalFlushes++;

                if (dayOffset == 0) {
                    provider.vacuum();
                    day1Bytes = measureSqliteBytes(dbPath);
                } else if (dayOffset == 29) {
                    provider.vacuum();
                    day30Bytes = measureSqliteBytes(dbPath);
                }
            }

            provider.vacuum();
            long day365UnprunedBytes = measureSqliteBytes(dbPath);
            Map<String, Long> unprunedRows = queryRowCounts(provider, repo);

            // Now apply config.yml default retention pruning on day 365
            int lastDay = START_DAY + 364;
            repo.pruneChunk(repo.tableHeat(), lastDay - 30, 500_000).get();
            repo.pruneChunk(repo.tableEconDay(), lastDay - 180, 500_000).get();
            repo.pruneChunk(repo.tableSegmentDay(), lastDay - 180, 500_000).get();
            repo.pruneChunk(repo.tableFeatureDay(), lastDay - 180, 500_000).get();
            repo.pruneChunk(repo.tableQuitDay(), lastDay - 180, 500_000).get();
            repo.pruneChunk(repo.tableFunnelDay(), lastDay - 365, 500_000).get();
            repo.pruneChunk(repo.tableCohortDay(), lastDay - 365, 500_000).get();
            provider.vacuum();

            long day365RetainedBytes = measureSqliteBytes(dbPath);
            Map<String, Long> retainedRows = queryRowCounts(provider, repo);

            // Measure PDC v3 per-player bytes across 0, 1, 3, and 6 funnels
            int pdc0 = encodeSamplePdc(0);
            int pdc1 = encodeSamplePdc(1);
            int pdc3 = encodeSamplePdc(3);
            int pdc6 = encodeSamplePdc(6);

            double avgFlushMs = (totalFlushNanos / 1_000_000.0) / totalFlushes;
            System.out.println("=== LEDATFUNNEL 500-700 DAU SCALE BENCHMARK ===");
            System.out.printf(Locale.ROOT, "Avg DAU simulated: %.1f players/day (%d days)%n",
                    totalDauSimulated / 365.0, 365);
            System.out.printf(Locale.ROOT, "Day   1 SQLite DB : %.2f KB%n", day1Bytes / 1024.0);
            System.out.printf(Locale.ROOT, "Day  30 SQLite DB : %.2f KB (%.3f MB)%n", day30Bytes / 1024.0, day30Bytes / (1024.0 * 1024.0));
            System.out.printf(Locale.ROOT, "Day 365 Retained  : %.2f KB (%.3f MB) [heat=30d, econ/feat/quit=180d]%n",
                    day365RetainedBytes / 1024.0, day365RetainedBytes / (1024.0 * 1024.0));
            System.out.printf(Locale.ROOT, "Day 365 Unpruned  : %.2f KB (%.3f MB) [zero pruning all tables]%n",
                    day365UnprunedBytes / 1024.0, day365UnprunedBytes / (1024.0 * 1024.0));
            System.out.printf(Locale.ROOT, "Avg Flush Latency : %.2f ms/day-batch%n", avgFlushMs);
            System.out.printf(Locale.ROOT, "PDC v4 per player : 0f=%dB, 1f=%dB, 3f=%dB, 6f=%dB%n",
                    pdc0, pdc1, pdc3, pdc6);
            System.out.println("Row counts (retained): " + retainedRows);
            System.out.println("Row counts (unpruned): " + unprunedRows);

            assertTrue(day1Bytes < 1024L * 1024L, "Day 1 DB must stay under 1 MB");
            assertTrue(day30Bytes < 3L * 1024L * 1024L, "Day 30 DB must stay under 3 MB");
            assertTrue(day365RetainedBytes < 15L * 1024L * 1024L, "Day 365 retained DB must stay under 15 MB");
            assertTrue(pdc6 <= 250, "PDC v3 even with 6 funnels must stay <= 250 bytes");
            assertTrue(pdc1 <= 120, "Typical PDC v3 with 1 funnel must stay <= 120 bytes");
        } finally {
            provider.close();
        }
    }

    private static int encodeSamplePdc(int funnelCount) {
        Map<String, FunnelProgress> funnels = new LinkedHashMap<>();
        for (int i = 0; i < funnelCount; i++) {
            funnels.put("funnel_onboard_" + i, new FunnelProgress(20_790, 4, 1_796_000_000L + i, i % 2 == 0));
        }
        PdcState state = new PdcState(
                20_790, 0b11111, funnels, 20_791, 0x1234_5678_9ABCL, 0x0F0F_0F0F_0F0FL, 0b1010101, 0b1101);
        return PlayerPdcCodec.encode(state).length;
    }

    private static ResolvedBatch resolveToBatch(
            Snapshot snap,
            int serverId,
            List<Integer> funnelIds,
            List<Integer> worldIds,
            List<Integer> adoptFeatIds,
            List<Integer> frictionFeatIds,
            List<Integer> freeEconIds,
            List<Integer> paidEconIds,
            List<Integer> spendEconIds,
            int p2pId,
            int activeMinsId
    ) {
        Map<String, Integer> funnelMap = new HashMap<>();
        for (int fId : funnelIds) funnelMap.put("f_" + fId, fId);
        Map<String, Integer> worldMap = new HashMap<>();
        for (int wId : worldIds) worldMap.put("w_" + wId, wId);
        Map<String, Integer> featMap = new HashMap<>();
        for (int fId : adoptFeatIds) featMap.put("fa_" + fId, fId);
        for (int fId : frictionFeatIds) featMap.put("ff_" + fId, fId);
        Map<String, Integer> econMap = new HashMap<>();
        for (int eId : freeEconIds) econMap.put("ef_" + eId, eId);
        for (int eId : paidEconIds) econMap.put("ep_" + eId, eId);
        for (int eId : spendEconIds) econMap.put("es_" + eId, eId);
        econMap.put("ep2p_" + p2pId, p2pId);
        econMap.put("eact_" + activeMinsId, activeMinsId);

        List<FunnelBatchItem> funnels = new ArrayList<>();
        snap.funnelSteps().forEach((k, v) -> funnels.add(new FunnelBatchItem(funnelMap.get(k.funnelFullName()), k.day(), k.step(), v)));
        List<CohortBatchItem> cohorts = new ArrayList<>();
        snap.cohorts().forEach((k, v) -> cohorts.add(new CohortBatchItem(serverId, k.day(), v)));
        List<QuitBatchItem> quits = new ArrayList<>();
        snap.quits().forEach((k, v) -> quits.add(new QuitBatchItem(serverId, k.day(), k.segment(), k.bucket(), k.reason(), v)));
        List<HeatBatchItem> heats = new ArrayList<>();
        snap.heatCells().forEach((k, v) -> heats.add(new HeatBatchItem(worldMap.get(k.worldFullName()), k.day(), k.kind(), k.cx(), k.cz(), v)));
        List<FeatureBatchItem> features = new ArrayList<>();
        snap.features().forEach((k, v) -> features.add(new FeatureBatchItem(serverId, k.day(), featMap.get(k.featureFullName()), k.segment(), v)));
        List<EconBatchItem> econs = new ArrayList<>();
        snap.econs().forEach((k, v) -> econs.add(new EconBatchItem(serverId, k.day(), econMap.get(k.sourceFullName()), k.segment(), v)));
        List<SegmentBatchItem> segments = new ArrayList<>();
        snap.segments().forEach((k, v) -> segments.add(new SegmentBatchItem(serverId, k.day(), k.dim(), k.bucket(), v)));

        return new ResolvedBatch(funnels, cohorts, quits, heats, features, econs, segments);
    }

    private static long measureSqliteBytes(Path dbPath) throws Exception {
        long total = Files.size(dbPath);
        Path wal = dbPath.resolveSibling(dbPath.getFileName() + "-wal");
        if (Files.exists(wal)) {
            total += Files.size(wal);
        }
        return total;
    }

    private static Map<String, Long> queryRowCounts(BenchSqliteProvider provider, FunnelRepository repo) throws SQLException {
        Map<String, Long> counts = new LinkedHashMap<>();
        List<String> tables = List.of(
                repo.tableDict(),
                repo.tableFunnelDay(),
                repo.tableCohortDay(),
                repo.tableQuitDay(),
                repo.tableHeat(),
                repo.tableFeatureDay(),
                repo.tableEconDay(),
                repo.tableSegmentDay()
        );
        try (Statement st = provider.conn.createStatement()) {
            for (String table : tables) {
                try (ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM " + table)) {
                    counts.put(table.replace("ledat_ledatfunnel_", ""), rs.next() ? rs.getLong(1) : 0L);
                }
            }
        }
        return counts;
    }

    private static final class BenchSqliteProvider implements DatabaseProvider {
        private final Connection conn;

        private BenchSqliteProvider(Path dbPath) throws SQLException {
            this.conn = DriverManager.getConnection("jdbc:sqlite:" + dbPath.toAbsolutePath());
        }

        private void vacuum() throws SQLException {
            try (Statement st = conn.createStatement()) {
                st.execute("VACUUM");
            }
        }

        @Override public StorageMode mode() { return StorageMode.SQLITE; }
        @Override public boolean enabled() { return true; }
        @Override public boolean healthy() { return true; }
        @Override public String status() { return "SQLITE bench"; }
        @Override public String lastError() { return ""; }
        @Override public String tableName(String pluginId, String localName) { return "ledat_" + pluginId + "_" + localName; }
        @Override public Connection borrowConnection(String requester) { return conn; }

        @Override
        public <T> CompletableFuture<T> query(String requester, SqlFunction<T> function) {
            try {
                return CompletableFuture.completedFuture(function.apply(conn));
            } catch (Exception e) {
                return CompletableFuture.failedFuture(e);
            }
        }

        @Override
        public CompletableFuture<Void> execute(String requester, SqlConsumer consumer) {
            return query(requester, c -> {
                consumer.accept(c);
                return null;
            });
        }

        @Override
        public CompletableFuture<Void> transaction(String requester, SqlConsumer consumer) {
            try {
                conn.setAutoCommit(false);
                try {
                    consumer.accept(conn);
                    conn.commit();
                    return CompletableFuture.completedFuture(null);
                } catch (Exception e) {
                    conn.rollback();
                    return CompletableFuture.failedFuture(e);
                } finally {
                    conn.setAutoCommit(true);
                }
            } catch (Exception e) {
                return CompletableFuture.failedFuture(e);
            }
        }

        @Override public Optional<YamlStore> yamlStore(String pluginId) { return Optional.empty(); }
        @Override public File storageFolder(Plugin owner) { return new File("."); }
        @Override public Optional<YamlStore> yamlStore(Plugin owner, String storeName) { return Optional.empty(); }
        @Override public Optional<SqliteStore> sqliteStore(Plugin owner, String databaseName) { return Optional.empty(); }
        @Override public Map<String, StorageUnit> storageUnits() { return Map.of(); }
        @Override public CompletableFuture<Void> flush(Plugin owner) { return CompletableFuture.completedFuture(null); }
        @Override public CompletableFuture<Void> flushAll() { return CompletableFuture.completedFuture(null); }
        @Override public void closePlugin(String pluginId) { }
        @Override public DatabaseStats stats() {
            return new DatabaseStats(StorageMode.SQLITE, true, true, 0, 0, 0, 0, 1, 0, 0, 0, 0, 0, "");
        }
        @Override public void reload() { }
        @Override public void healthCheck() { }

        @Override
        public void close() {
            try {
                conn.close();
            } catch (SQLException ignored) {
            }
        }
    }
}
