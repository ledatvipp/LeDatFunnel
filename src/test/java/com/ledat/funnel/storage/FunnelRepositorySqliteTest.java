package com.ledat.funnel.storage;

import com.ledat.funnel.core.Counters;
import com.ledat.funnel.core.FunnelRules;
import com.ledat.funnel.model.DurationBucket;
import com.ledat.funnel.model.EconFlowKind;
import com.ledat.funnel.model.FeatureKind;
import com.ledat.funnel.model.HeatLayer;
import com.ledat.funnel.model.PlayerSegment;
import com.ledat.funnel.model.QuitReasonCode;
import com.ledat.funnel.model.SegmentDimension;
import com.ledat.funnel.storage.FunnelRepository.ChurnQueryResult;
import com.ledat.funnel.storage.FunnelRepository.CohortBatchItem;
import com.ledat.funnel.storage.FunnelRepository.DictEntry;
import com.ledat.funnel.storage.FunnelRepository.EconBatchItem;
import com.ledat.funnel.storage.FunnelRepository.FeatureBatchItem;
import com.ledat.funnel.storage.FunnelRepository.FunnelBatchItem;
import com.ledat.funnel.storage.FunnelRepository.HeatBatchItem;
import com.ledat.funnel.storage.FunnelRepository.PlayerSnapBatchItem;
import com.ledat.funnel.storage.FunnelRepository.PlayerSnapshotRow;
import com.ledat.funnel.storage.FunnelRepository.QuitBatchItem;
import com.ledat.funnel.storage.FunnelRepository.RawEconRow;
import com.ledat.funnel.storage.FunnelRepository.RawFeatureRow;
import com.ledat.funnel.storage.FunnelRepository.RawHotspot;
import com.ledat.funnel.storage.FunnelRepository.RawSegmentRow;
import com.ledat.funnel.storage.FunnelRepository.ResolvedBatch;
import com.ledat.funnel.storage.FunnelRepository.SegmentBatchItem;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import vn.ledat.platform.api.database.DatabaseProvider;
import vn.ledat.platform.api.database.StorageMode;

import java.io.File;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FunnelRepositorySqliteTest {

    @Test
    void migratesUpsertsQueriesAndPrunesInSqlite(@TempDir Path tempDir) throws Exception {
        String dbPath = tempDir.resolve("funnel-test.db").toAbsolutePath().toString();
        DatabaseProvider sqliteProvider = new TestSqliteDatabaseProvider(dbPath);
        FunnelRepository repo = new FunnelRepository(sqliteProvider);

        repo.migrate().get();

        DictEntry server = repo.upsertDict(FunnelRepository.KIND_SERVER, "survival", 0, "").get();
        DictEntry funnel = repo.upsertDict(FunnelRepository.KIND_FUNNEL, "survival:onboard", 0, "Join|Mine").get();
        DictEntry world = repo.upsertDict(FunnelRepository.KIND_WORLD, "survival:spawn", 8, "").get();
        assertEquals(server.id(), repo.upsertDict(FunnelRepository.KIND_SERVER, "survival", 0, "").get().id());
        // Calling upsertDict repeatedly with the same values must reuse id cleanly without burning AUTO_INCREMENT
        DictEntry first = repo.upsertDict(FunnelRepository.KIND_FEATURE, "survival:repeated_key", 0, "Label A").get();
        DictEntry second = repo.upsertDict(FunnelRepository.KIND_FEATURE, "survival:repeated_key", 0, "Label A").get();
        DictEntry updated = repo.upsertDict(FunnelRepository.KIND_FEATURE, "survival:repeated_key", 0, "Label B").get();
        DictEntry after = repo.upsertDict(FunnelRepository.KIND_FEATURE, "survival:next_key", 0, "Next").get();
        assertEquals(first.id(), second.id());
        assertEquals(first.id(), updated.id());
        assertEquals("Label B", updated.meta());
        assertEquals(first.id() + 1, after.id());
        assertEquals(5, repo.loadAllDict().get().size());

        ResolvedBatch batch = new ResolvedBatch(
                List.of(
                        new FunnelBatchItem(funnel.id(), 20_790, 1, new Counters.FunnelDelta(10, 0, 0, 2)),
                        new FunnelBatchItem(funnel.id(), 20_790, 2, new Counters.FunnelDelta(7, 7, 210, 1))
                ),
                List.of(
                        new CohortBatchItem(server.id(), 20_788, new Counters.CohortDelta(20, 10, 0, 0, 15, 12, 10, 2)),
                        new CohortBatchItem(server.id(), 20_790, new Counters.CohortDelta(5, 0, 0, 0, 4, 3, 2, 0))
                ),
                List.of(
                        new QuitBatchItem(server.id(), 20_790, PlayerSegment.NEW.id(),
                                DurationBucket.UNDER_1M.id(), QuitReasonCode.RESOURCE_PACK_FAIL.id(), 3),
                        new QuitBatchItem(server.id(), 20_790, PlayerSegment.RETURNING.id(),
                                DurationBucket.OVER_60M.id(), QuitReasonCode.NORMAL.id(), 7)
                ),
                List.of(
                        new HeatBatchItem(world.id(), 20_770, HeatLayer.QUIT_NEWBIE.id(), 1, -2, 5),
                        new HeatBatchItem(world.id(), 20_790, HeatLayer.QUIT_NEWBIE.id(), 3, 4, 12)
                )
        );
        repo.flushBatch(batch).get();
        // Second flush accumulates monotonically
        repo.flushBatch(new ResolvedBatch(
                List.of(new FunnelBatchItem(funnel.id(), 20_790, 1, new Counters.FunnelDelta(5, 0, 0, 0))),
                List.of(), List.of(), List.of()
        )).get();

        Map<Integer, FunnelRules.StepAggregate> steps = repo.queryFunnelAggregates(funnel.id(), 20_785, 20_790).get();
        assertEquals(15L, steps.get(1).reached());
        assertEquals(7L, steps.get(2).reached());
        assertEquals(210L, steps.get(2).sumSecs());

        ChurnQueryResult newChurn = repo.queryChurnSummary(server.id(), 20_785, 20_790, PlayerSegment.NEW, 20_790).get();
        assertEquals(3L, newChurn.totalQuits());
        assertEquals(25L, newChurn.cohort().newPlayers());
        assertEquals(50.0, newChurn.cohort().d1Pct(), 0.01); // only day 20_788 is mature for D1 on 20_790

        List<RawHotspot> hotspots = repo.queryHotspots(world.id(), HeatLayer.QUIT_NEWBIE, 20_760, 20_790, 10).get();
        assertEquals(2, hotspots.size());
        assertEquals(12L, hotspots.get(0).hits());

        int pruned = repo.pruneChunk(repo.tableHeat(), 20_780, 5000).get();
        assertEquals(1, pruned);
        assertEquals(12L, repo.queryHeatTotal(world.id(), HeatLayer.QUIT_NEWBIE, 20_760, 20_790).get());

        DictEntry featCrates = repo.upsertDict(FunnelRepository.KIND_FEATURE, "survival:crates", FeatureKind.ADOPTION.id(), "Mở hòm Crates").get();
        DictEntry featCmd = repo.upsertDict(FunnelRepository.KIND_FEATURE, "survival:friction:unknown_cmd:warp", FeatureKind.FRICTION.id(), "Lệnh lỗi: /warp").get();
        repo.flushBatch(new ResolvedBatch(
                List.of(), List.of(), List.of(), List.of(),
                List.of(
                        new FeatureBatchItem(server.id(), 20_770, featCrates.id(), PlayerSegment.NEW.id(), new Counters.FeatureDelta(5, 3)),
                        new FeatureBatchItem(server.id(), 20_790, featCrates.id(), PlayerSegment.NEW.id(), new Counters.FeatureDelta(10, 6)),
                        new FeatureBatchItem(server.id(), 20_790, featCmd.id(), PlayerSegment.NEW.id(), new Counters.FeatureDelta(4, 2))
                )
        )).get();

        List<RawFeatureRow> adopted = repo.queryFeatureSummary(server.id(), 20_760, 20_790, PlayerSegment.NEW, FeatureKind.ADOPTION, 10).get();
        assertEquals(1, adopted.size());
        assertEquals(15L, adopted.get(0).uses());
        assertEquals(9L, adopted.get(0).uniqueUsers());

        List<RawFeatureRow> frictions = repo.queryFeatureSummary(server.id(), 20_760, 20_790, PlayerSegment.NEW, FeatureKind.FRICTION, 10).get();
        assertEquals(1, frictions.size());
        assertEquals(4L, frictions.get(0).uses());

        assertEquals(1, repo.pruneChunk(repo.tableFeatureDay(), 20_780, 5000).get());

        DictEntry econCrates = repo.upsertDict(FunnelRepository.KIND_ECON, "survival:crates", EconFlowKind.EARN_FREE.id(), "Mở hòm Crates").get();
        DictEntry econShop = repo.upsertDict(FunnelRepository.KIND_ECON, "survival:zmenu:shop", EconFlowKind.SPEND.id(), "zMenu: shop").get();
        repo.flushBatch(new ResolvedBatch(
                List.of(), List.of(), List.of(), List.of(), List.of(),
                List.of(
                        new EconBatchItem(server.id(), 20_770, econCrates.id(), PlayerSegment.NEW.id(), new Counters.EconDelta(3, 2, 150, 50)),
                        new EconBatchItem(server.id(), 20_790, econCrates.id(), PlayerSegment.NEW.id(), new Counters.EconDelta(5, 4, 300, 100)),
                        new EconBatchItem(server.id(), 20_790, econShop.id(), PlayerSegment.NEW.id(), new Counters.EconDelta(2, 2, 200, 150))
                )
        )).get();
        List<RawEconRow> econs = repo.queryEconSummary(server.id(), 20_760, 20_790, PlayerSegment.NEW).get();
        assertEquals(2, econs.size());
        assertEquals(450L, econs.get(0).totalAmount());
        assertEquals(1, repo.pruneChunk(repo.tableEconDay(), 20_780, 5000).get());

        repo.flushBatch(new ResolvedBatch(
                List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
                List.of(
                        new SegmentBatchItem(server.id(), 20_788, SegmentDimension.PLATFORM.id(), 0,
                                new Counters.SegmentDelta(100, 20, 10, 0, 120, 2400, 12, 8)),
                        new SegmentBatchItem(server.id(), 20_788, SegmentDimension.PLATFORM.id(), 1,
                                new Counters.SegmentDelta(40, 15, 3, 0, 50, 400, 18, 1)),
                        new SegmentBatchItem(server.id(), 20_770, SegmentDimension.PLATFORM.id(), 0,
                                new Counters.SegmentDelta(10, 2, 1, 0, 10, 100, 1, 0))
                )
        )).get();
        List<RawSegmentRow> segs = repo.querySegmentSummary(server.id(), 20_760, 20_790, SegmentDimension.PLATFORM.id(), 20_790).get();
        assertEquals(2, segs.size());
        assertEquals(110L, segs.get(0).activeUsers());
        assertEquals(1, repo.pruneChunk(repo.tableSegmentDay(), 20_780, 5000).get());

        // Verify fn_player_snapshot UPSERT (quit -> rejoin preserves last quit & updates last_join > last_quit)
        String zoneUuid = "11111111-2222-3333-4444-555555555555";
        repo.flushBatch(new ResolvedBatch(
                List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
                List.of(new PlayerSnapBatchItem(server.id(), zoneUuid, new Counters.PlayerSnapData(
                        "zonecluck", 20_785, 1_796_000_000L, 1_796_000_250L, 250, 4, 140, 2,
                        QuitReasonCode.QUIT_AFTER_PVE_DEATH.id(), "death_loop_pve", "world_1", 68,
                        "client:lunar", 0b101, "survival:skyrng_onboard", 3,
                        "1796000250|250|4|world_1|death_loop_pve",
                        285, 3, "{\"v\":1,\"rk\":\"default\",\"cx\":0,\"ic\":3,\"leg\":2,\"it\":[{\"k\":\"equip:legendary:blood_dragon\",\"s\":110,\"r\":4}]}"
                )))
        )).get();

        // Rejoin: lastQuitEpoch = 0 & gearScore = 0 -> must preserve lastQuitReason=4, recentQuits, and gearScore=285
        repo.flushBatch(new ResolvedBatch(
                List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
                List.of(new PlayerSnapBatchItem(server.id(), zoneUuid, new Counters.PlayerSnapData(
                        "zonecluck", 20_785, 1_796_001_500L, 0L, 0, 5, 140, 2,
                        0, "", "spawn", 0,
                        "", 0b101, "survival:skyrng_onboard", 4,
                        ""
                )))
        )).get();

        List<PlayerSnapshotRow> byName = repo.queryPlayerSnapshots("ZoneCluck", null).get();
        assertEquals(1, byName.size());
        PlayerSnapshotRow row = byName.get(0);
        assertEquals(1_796_001_500L, row.lastJoinEpoch());
        assertEquals(1_796_000_250L, row.lastQuitEpoch());
        assertEquals(QuitReasonCode.QUIT_AFTER_PVE_DEATH.id(), row.lastQuitReason());
        assertEquals("death_loop_pve", row.lastQuitContext());
        assertEquals(5, row.totalSessions());
        assertEquals(4, row.activeStep());
        assertEquals("1796000250|250|4|world_1|death_loop_pve", row.recentQuits());
        assertEquals(285, row.gearScore());
        assertEquals(3, row.gearHighCount());
        assertTrue(row.gearSummary().contains("equip:legendary:blood_dragon"));

        assertEquals(1, repo.queryPlayerSnapshots(zoneUuid, server.id()).get().size());

        // Orphan dict key + old snapshot pruning + storage stats & SQLite vacuum
        DictEntry orphanFeature = repo.upsertDict(FunnelRepository.KIND_FEATURE, "survival:unused_old_key", 0, "Unused").get();
        assertTrue(orphanFeature.id() > 0);
        int dictPruned = repo.pruneOrphanDictEntries(100).get();
        assertTrue(dictPruned >= 1);

        int snapPruned = repo.pruneSnapshotsChunk(1_800_000_000L, 100).get();
        assertEquals(1, snapPruned);
        assertTrue(repo.queryPlayerSnapshots(zoneUuid, server.id()).get().isEmpty());

        repo.reclaimStorageSpace(true).get();
        List<FunnelRepository.TableStorageStat> stats = repo.queryStorageStats().get();
        assertEquals(9, stats.size());
        assertTrue(stats.stream().anyMatch(s -> s.tableName().equals(repo.tableDict()) && s.rowCount() > 0));
    }

    private static final class TestSqliteDatabaseProvider implements DatabaseProvider {
        private final String jdbcUrl;

        private TestSqliteDatabaseProvider(String dbPath) {
            this.jdbcUrl = "jdbc:sqlite:" + dbPath;
        }

        @Override public StorageMode mode() { return StorageMode.SQLITE; }
        @Override public boolean enabled() { return true; }
        @Override public boolean healthy() { return true; }
        @Override public String status() { return "SQLITE test"; }
        @Override public String lastError() { return ""; }
        @Override public String tableName(String pluginId, String localName) { return "ledat_" + pluginId + "_" + localName; }

        @Override
        public Connection borrowConnection(String requester) throws SQLException {
            return DriverManager.getConnection(jdbcUrl);
        }

        @Override
        public <T> CompletableFuture<T> query(String requester, SqlFunction<T> function) {
            try (Connection conn = borrowConnection(requester)) {
                return CompletableFuture.completedFuture(function.apply(conn));
            } catch (Exception e) {
                return CompletableFuture.failedFuture(e);
            }
        }

        @Override
        public CompletableFuture<Void> execute(String requester, SqlConsumer consumer) {
            return query(requester, conn -> {
                consumer.accept(conn);
                return null;
            });
        }

        @Override
        public CompletableFuture<Void> transaction(String requester, SqlConsumer consumer) {
            try (Connection conn = borrowConnection(requester)) {
                conn.setAutoCommit(false);
                try {
                    consumer.accept(conn);
                    conn.commit();
                    return CompletableFuture.completedFuture(null);
                } catch (Exception e) {
                    conn.rollback();
                    return CompletableFuture.failedFuture(e);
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
        @Override public void close() { }
    }
}
