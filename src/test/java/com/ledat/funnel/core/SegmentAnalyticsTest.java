package com.ledat.funnel.core;

import com.ledat.funnel.core.PlayerPdcCodec.DecodeResult;
import com.ledat.funnel.core.PlayerPdcCodec.FunnelProgress;
import com.ledat.funnel.core.PlayerPdcCodec.PdcState;
import com.ledat.funnel.model.Insight;
import com.ledat.funnel.model.SegmentDimension;
import com.ledat.funnel.model.SegmentEntry;
import com.ledat.funnel.model.StepReport;
import com.ledat.funnel.storage.FunnelRepository;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import vn.ledat.platform.api.database.DatabaseProvider;
import vn.ledat.platform.api.database.StorageMode;

import java.io.File;
import java.nio.ByteBuffer;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SegmentAnalyticsTest {

    @Test
    void pdcV4RoundTripsAndDecodesLegacyV3Cleanly() {
        Map<String, FunnelProgress> funnels = new LinkedHashMap<>();
        funnels.put("topup_funnel", new FunnelProgress(20800, 3, 1_796_100_000L, false));
        int flags = PlayerPdcCodec.BIT_BEDROCK | PlayerPdcCodec.BIT_PAYER | PlayerPdcCodec.BIT_DISCORD_LINKED;

        PdcState input = new PdcState(20795, 0b11111, funnels, 20800, 0xABCDEFL, 0x1234L, 0b101010, flags);
        byte[] encoded = PlayerPdcCodec.encode(input);
        assertEquals(49 + 4 + 1 + "topup_funnel".length() + 10, encoded.length);

        DecodeResult decoded = PlayerPdcCodec.decode(encoded);
        assertFalse(decoded.corrupted());
        assertEquals(20795, decoded.state().firstDay());
        assertEquals(0b11111, decoded.state().retentionMask());
        assertEquals(0xABCDEFL, decoded.state().featureMask());
        assertEquals(0x1234L, decoded.state().econMask());
        assertEquals(0b101010, decoded.state().segmentDayMask());
        assertEquals(flags, decoded.state().profileFlags());

        // Legacy v3 28-byte header
        ByteBuffer v3 = ByteBuffer.allocate(28);
        v3.put(PlayerPdcCodec.VERSION_3);
        v3.putInt(20790);
        v3.put((byte) 0b111);
        v3.putShort((short) 0);
        v3.putInt(20799);
        v3.putLong(0x0FL);
        v3.putLong(0xF0L);
        DecodeResult v3Res = PlayerPdcCodec.decode(v3.array());
        assertFalse(v3Res.corrupted());
        assertEquals(0x0FL, v3Res.state().featureMask());
        assertEquals(0xF0L, v3Res.state().econMask());
        assertEquals(0, v3Res.state().segmentDayMask());
        assertEquals(0, v3Res.state().profileFlags());
    }

    @Test
    void detectsSegmentGapsLiftsAndSlowStepDistributions() {
        SegmentEntry java = new SegmentEntry(SegmentDimension.PLATFORM, 0, 500, 100, 40, 20, 600, 18_000, 60, 50,
                30.0, 10.0, 40.0, 20.0, 10.0);
        SegmentEntry bedrock = new SegmentEntry(SegmentDimension.PLATFORM, 1, 200, 80, 12, 4, 240, 2_400, 84, 5,
                10.0, 35.0, 15.0, 5.0, 2.5);
        Insight platformInsight = InsightRules.forSegments(SegmentDimension.PLATFORM, List.of(java, bedrock), 30);
        assertEquals("insight.segment-bedrock-gap", platformInsight.messageKey());

        SegmentEntry unlinked = new SegmentEntry(SegmentDimension.DISCORD, 0, 300, 120, 24, 6, 320, 4_800, 80, 3,
                15.0, 25.0, 20.0, 5.0, 1.0);
        SegmentEntry linked = new SegmentEntry(SegmentDimension.DISCORD, 1, 250, 80, 44, 20, 400, 16_000, 20, 40,
                40.0, 5.0, 55.0, 25.0, 16.0);
        Insight discordInsight = InsightRules.forSegments(SegmentDimension.DISCORD, List.of(unlinked, linked), 30);
        assertEquals("insight.segment-discord-lift", discordInsight.messageKey());

        StepReport s1 = new StepReport(1, "Join", 100, 100.0, 100.0, 0.0, 0, 0, 0.0, false, 0, 0, 0);
        StepReport s2 = new StepReport(2, "Quest", 85, 85.0, 85.0, 15.0, 15, 5, 220.0, false, 15, 25, 45);
        Insight slowDist = InsightRules.forFunnel(List.of(s1, s2), 100, 2, 30);
        assertEquals("insight.step-slow-distribution", slowDist.messageKey());
    }

    @Test
    void migratesLegacySqliteTablesAddingV6ColumnsSafely(@TempDir Path tempDir) throws Exception {
        Path dbPath = tempDir.resolve("legacy-v5.db");
        String url = "jdbc:sqlite:" + dbPath.toAbsolutePath();
        try (Connection c = DriverManager.getConnection(url); Statement st = c.createStatement()) {
            st.execute("CREATE TABLE ledat_ledatfunnel_fn_funnel_day ("
                    + "funnel_id INTEGER NOT NULL, day INTEGER NOT NULL, step INTEGER NOT NULL, "
                    + "reached INTEGER NOT NULL DEFAULT 0, timed INTEGER NOT NULL DEFAULT 0, "
                    + "sum_secs INTEGER NOT NULL DEFAULT 0, quit_here INTEGER NOT NULL DEFAULT 0, "
                    + "PRIMARY KEY (funnel_id, day, step))");
            st.execute("CREATE TABLE ledat_ledatfunnel_fn_cohort_day ("
                    + "server_id INTEGER NOT NULL, day INTEGER NOT NULL, new_players INTEGER NOT NULL DEFAULT 0, "
                    + "d1_returned INTEGER NOT NULL DEFAULT 0, d3_returned INTEGER NOT NULL DEFAULT 0, "
                    + "d7_returned INTEGER NOT NULL DEFAULT 0, m5_moved_spawn INTEGER NOT NULL DEFAULT 0, "
                    + "m5_engaged INTEGER NOT NULL DEFAULT 0, m5_used_cmd_gui INTEGER NOT NULL DEFAULT 0, "
                    + "m5_early_death INTEGER NOT NULL DEFAULT 0, PRIMARY KEY (server_id, day))");
            st.execute("INSERT INTO ledat_ledatfunnel_fn_cohort_day (server_id, day, new_players, d1_returned) VALUES (1, 20700, 50, 20)");
        }

        FunnelRepository repo = new FunnelRepository(new LegacySqliteProvider(url));
        repo.migrate().get();

        try (Connection c = DriverManager.getConnection(url); Statement st = c.createStatement()) {
            try (ResultSet rs = st.executeQuery("SELECT new_players, d14_returned, d30_returned FROM ledat_ledatfunnel_fn_cohort_day")) {
                assertTrue(rs.next());
                assertEquals(50L, rs.getLong("new_players"));
                assertEquals(0L, rs.getLong("d14_returned"));
                assertEquals(0L, rs.getLong("d30_returned"));
            }
            try (ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM ledat_ledatfunnel_fn_segment_day")) {
                assertTrue(rs.next());
            }
        }
    }

    private static final class LegacySqliteProvider implements DatabaseProvider {
        private final String jdbcUrl;

        private LegacySqliteProvider(String jdbcUrl) {
            this.jdbcUrl = jdbcUrl;
        }

        @Override public StorageMode mode() { return StorageMode.SQLITE; }
        @Override public boolean enabled() { return true; }
        @Override public boolean healthy() { return true; }
        @Override public String status() { return "OK"; }
        @Override public String lastError() { return ""; }
        @Override public String tableName(String pluginId, String localName) { return "ledat_" + pluginId + "_" + localName; }
        @Override public Connection borrowConnection(String requester) throws SQLException { return DriverManager.getConnection(jdbcUrl); }
        @Override public <T> CompletableFuture<T> query(String requester, SqlFunction<T> function) {
            try (Connection c = borrowConnection(requester)) { return CompletableFuture.completedFuture(function.apply(c)); }
            catch (Exception e) { return CompletableFuture.failedFuture(e); }
        }
        @Override public CompletableFuture<Void> execute(String requester, SqlConsumer consumer) {
            return query(requester, c -> { consumer.accept(c); return null; });
        }
        @Override public CompletableFuture<Void> transaction(String requester, SqlConsumer consumer) {
            return execute(requester, consumer);
        }
        @Override public Optional<YamlStore> yamlStore(String pluginId) { return Optional.empty(); }
        @Override public File storageFolder(Plugin owner) { return new File("."); }
        @Override public Optional<YamlStore> yamlStore(Plugin owner, String storeName) { return Optional.empty(); }
        @Override public Optional<SqliteStore> sqliteStore(Plugin owner, String databaseName) { return Optional.empty(); }
        @Override public Map<String, StorageUnit> storageUnits() { return Map.of(); }
        @Override public CompletableFuture<Void> flush(Plugin owner) { return CompletableFuture.completedFuture(null); }
        @Override public CompletableFuture<Void> flushAll() { return CompletableFuture.completedFuture(null); }
        @Override public void closePlugin(String pluginId) { }
        @Override public DatabaseStats stats() { return new DatabaseStats(StorageMode.SQLITE, true, true, 0, 0, 0, 0, 1, 0, 0, 0, 0, 0, ""); }
        @Override public void reload() { }
        @Override public void healthCheck() { }
        @Override public void close() { }
    }
}
