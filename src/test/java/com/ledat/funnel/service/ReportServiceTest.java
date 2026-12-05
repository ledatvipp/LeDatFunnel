package com.ledat.funnel.service;

import com.ledat.funnel.core.Counters;
import com.ledat.funnel.core.FunnelConfig;
import com.ledat.funnel.core.FunnelConfig.CompiledConfig;
import com.ledat.funnel.core.RetentionMath;
import com.ledat.funnel.model.Filter;
import com.ledat.funnel.model.FunnelDef;
import com.ledat.funnel.model.FunnelMode;
import com.ledat.funnel.model.FunnelReport;
import com.ledat.funnel.model.HeatLayer;
import com.ledat.funnel.model.HotspotEntry;
import com.ledat.funnel.model.PlayerSegment;
import com.ledat.funnel.storage.FunnelRepository;
import com.ledat.funnel.storage.FunnelRepository.DictEntry;
import com.ledat.funnel.storage.FunnelRepository.FunnelBatchItem;
import com.ledat.funnel.storage.FunnelRepository.HeatBatchItem;
import com.ledat.funnel.storage.FunnelRepository.ResolvedBatch;
import org.bukkit.configuration.file.YamlConfiguration;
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
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ReportServiceTest {

    @Test
    void cachesReportsReconstructsRemoteFunnelAndManagesFilters(@TempDir Path tempDir) throws Exception {
        String dbPath = tempDir.resolve("report-test.db").toAbsolutePath().toString();
        CountingSqliteProvider provider = new CountingSqliteProvider(dbPath);
        FunnelRepository repo = new FunnelRepository(provider);
        repo.migrate().get();

        DictEntry srv = repo.upsertDict(FunnelRepository.KIND_SERVER, "boxpvp", 0, "").get();
        DictEntry remoteFunnel = repo.upsertDict(
                FunnelRepository.KIND_FUNNEL, "boxpvp:arena_flow", FunnelMode.SESSION.id(), "Enter|Fight|Win").get();
        DictEntry world = repo.upsertDict(FunnelRepository.KIND_WORLD, "boxpvp:arena", 8, "").get();

        YamlConfiguration yaml = new YamlConfiguration();
        yaml.set("server-id", "survival");
        yaml.set("report-cache-seconds", 60);
        CompiledConfig cfg = FunnelConfig.compile(yaml).config();

        int today = RetentionMath.day(Instant.now().getEpochSecond(), cfg.timezone());
        repo.flushBatch(new ResolvedBatch(
                List.of(
                        new FunnelBatchItem(remoteFunnel.id(), today, 1, new Counters.FunnelDelta(50, 0, 0, 5)),
                        new FunnelBatchItem(remoteFunnel.id(), today, 2, new Counters.FunnelDelta(30, 30, 900, 10)),
                        new FunnelBatchItem(remoteFunnel.id(), today, 3, new Counters.FunnelDelta(20, 20, 400, 0))
                ),
                List.of(),
                List.of(),
                List.of(
                        new HeatBatchItem(world.id(), today, HeatLayer.QUIT_NEWBIE.id(), 2, -1, 30),
                        new HeatBatchItem(world.id(), today, HeatLayer.QUIT_NEWBIE.id(), 0, 0, 10)
                )
        )).get();

        ReportService reports = new ReportService(() -> cfg, Map::of, repo);

        // Filter lifecycle
        UUID admin = UUID.randomUUID();
        assertEquals("survival", reports.getFilter(admin).serverId());
        reports.setFilter(admin, new Filter(30, "all", PlayerSegment.NEW));
        assertEquals(30, reports.getFilter(admin).rangeDays());
        reports.clearFilter(admin);
        assertEquals("survival", reports.getFilter(admin).serverId());

        // Remote funnel reconstruction & cache hit
        provider.resetQueries();
        Filter allFilter = new Filter(7, "all", PlayerSegment.ALL);
        List<FunnelReport> firstList = reports.loadFunnelList(allFilter).get();
        assertEquals(1, firstList.size());
        FunnelReport report = firstList.get(0);
        assertEquals(FunnelMode.SESSION, report.mode());
        assertEquals(3, report.steps().size());
        assertEquals("Fight", report.steps().get(1).name());
        assertEquals(50L, report.started());
        assertEquals(40.0, report.completionPct(), 0.01);
        int queriesAfterFirst = provider.queryCount();
        assertTrue(queriesAfterFirst > 0);
        assertTrue(reports.hasWarmCache("funnels:7:all"));

        reports.loadFunnelList(allFilter).get();
        assertEquals(queriesAfterFirst, provider.queryCount());

        reports.invalidateAll();
        assertFalse(reports.hasWarmCache("funnels:7:all"));
        reports.loadFunnelList(allFilter).get();
        assertTrue(provider.queryCount() > queriesAfterFirst);

        // Hotspot coordinate centering & share %
        List<HotspotEntry> hotspots = reports.loadHotspots("boxpvp:arena", HeatLayer.QUIT_NEWBIE, 7, 10).get();
        assertEquals(2, hotspots.size());
        assertEquals(20, hotspots.get(0).centerX()); // 2 * 8 + 4
        assertEquals(-4, hotspots.get(0).centerZ()); // -1 * 8 + 4
        assertEquals(75.0, hotspots.get(0).sharePct(), 0.01);
        assertTrue(srv.id() > 0);
    }

    @Test
    void reconstructsFallbackStepNamesForEmptyMeta() {
        FunnelDef def = ReportService.reconstructFunnelDef("other:tt_demo", null, Map.of(), "survival");
        assertEquals("tt_demo", def.key());
        assertEquals(0, def.stepCount());
    }

    private static final class CountingSqliteProvider implements DatabaseProvider {
        private final String jdbcUrl;
        private final AtomicInteger queries = new AtomicInteger();

        private CountingSqliteProvider(String dbPath) {
            this.jdbcUrl = "jdbc:sqlite:" + dbPath;
        }

        void resetQueries() { queries.set(0); }
        int queryCount() { return queries.get(); }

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
            queries.incrementAndGet();
            try (Connection conn = borrowConnection(requester)) {
                return CompletableFuture.completedFuture(function.apply(conn));
            } catch (Exception e) {
                return CompletableFuture.failedFuture(e);
            }
        }

        @Override
        public CompletableFuture<Void> execute(String requester, SqlConsumer consumer) {
            return query(requester, conn -> { consumer.accept(conn); return null; });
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
