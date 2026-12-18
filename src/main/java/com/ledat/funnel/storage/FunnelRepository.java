package com.ledat.funnel.storage;

import com.ledat.funnel.core.Counters;
import com.ledat.funnel.core.FunnelRules;
import com.ledat.funnel.core.RetentionMath;
import com.ledat.funnel.model.CohortReport;
import com.ledat.funnel.model.DurationBucket;
import com.ledat.funnel.model.FeatureKind;
import com.ledat.funnel.model.HeatLayer;
import com.ledat.funnel.model.PlayerSegment;
import com.ledat.funnel.model.QuitReasonCode;
import vn.ledat.platform.api.database.DatabaseProvider;
import vn.ledat.platform.api.database.StorageMode;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

/**
 * Pure SQL storage layer supporting MySQL/Shared MySQL and SQLite via {@link DatabaseProvider}.
 * Contains zero Bukkit API calls.
 */
public final class FunnelRepository {

    public static final int KIND_SERVER = 1;
    public static final int KIND_FUNNEL = 2;
    public static final int KIND_WORLD = 3;
    public static final int KIND_FEATURE = 4;
    public static final int KIND_ECON = 5;
    public static final int KIND_LANDMARK = 6;
    public static final int KIND_TERRAIN = 7;

    public record DictEntry(int id, int kind, String name, int flags, String meta) {
    }

    public record FunnelBatchItem(int funnelId, int day, int step, Counters.FunnelDelta delta) {
    }

    public record CohortBatchItem(int serverId, int day, Counters.CohortDelta delta) {
    }

    public record QuitBatchItem(int serverId, int day, int segment, int bucket, int reason, long quits) {
    }

    public record HeatBatchItem(int worldId, int day, int kind, int cx, int cz, long hits) {
    }

    public record FeatureBatchItem(int serverId, int day, int featureId, int segment, Counters.FeatureDelta delta) {
    }

    public record EconBatchItem(int serverId, int day, int sourceId, int segment, Counters.EconDelta delta) {
    }

    public record SegmentBatchItem(int serverId, int day, int dim, int bucket, Counters.SegmentDelta delta) {
    }

    public record PlayerSnapBatchItem(int serverId, String playerUuid, Counters.PlayerSnapData data) {
    }

    public record PlayerSnapshotRow(
            String serverName,
            String playerUuid,
            String playerName,
            int firstDay,
            long lastJoinEpoch,
            long lastQuitEpoch,
            int lastSessionSecs,
            int totalSessions,
            int totalPlaytimeMins,
            int playStreak,
            int lastQuitReason,
            String lastQuitContext,
            String lastWorld,
            int lastPingMs,
            String clientBrand,
            int profileFlags,
            String activeFunnel,
            int activeStep,
            String recentQuits,
            int gearScore,
            int gearHighCount,
            String gearSummary
    ) {
        public PlayerSnapshotRow(
                String serverName,
                String playerUuid,
                String playerName,
                int firstDay,
                long lastJoinEpoch,
                long lastQuitEpoch,
                int lastSessionSecs,
                int totalSessions,
                int totalPlaytimeMins,
                int playStreak,
                int lastQuitReason,
                String lastQuitContext,
                String lastWorld,
                int lastPingMs,
                String clientBrand,
                int profileFlags,
                String activeFunnel,
                int activeStep,
                String recentQuits
        ) {
            this(serverName, playerUuid, playerName, firstDay, lastJoinEpoch, lastQuitEpoch,
                    lastSessionSecs, totalSessions, totalPlaytimeMins, playStreak, lastQuitReason,
                    lastQuitContext, lastWorld, lastPingMs, clientBrand, profileFlags,
                    activeFunnel, activeStep, recentQuits, 0, 0, "");
        }
    }

    public record ResolvedBatch(
            List<FunnelBatchItem> funnels,
            List<CohortBatchItem> cohorts,
            List<QuitBatchItem> quits,
            List<HeatBatchItem> heats,
            List<FeatureBatchItem> features,
            List<EconBatchItem> econs,
            List<SegmentBatchItem> segments,
            List<PlayerSnapBatchItem> playerSnaps
    ) {
        public ResolvedBatch(
                List<FunnelBatchItem> funnels,
                List<CohortBatchItem> cohorts,
                List<QuitBatchItem> quits,
                List<HeatBatchItem> heats
        ) {
            this(funnels, cohorts, quits, heats, List.of(), List.of(), List.of(), List.of());
        }

        public ResolvedBatch(
                List<FunnelBatchItem> funnels,
                List<CohortBatchItem> cohorts,
                List<QuitBatchItem> quits,
                List<HeatBatchItem> heats,
                List<FeatureBatchItem> features
        ) {
            this(funnels, cohorts, quits, heats, features, List.of(), List.of(), List.of());
        }

        public ResolvedBatch(
                List<FunnelBatchItem> funnels,
                List<CohortBatchItem> cohorts,
                List<QuitBatchItem> quits,
                List<HeatBatchItem> heats,
                List<FeatureBatchItem> features,
                List<EconBatchItem> econs
        ) {
            this(funnels, cohorts, quits, heats, features, econs, List.of(), List.of());
        }

        public ResolvedBatch(
                List<FunnelBatchItem> funnels,
                List<CohortBatchItem> cohorts,
                List<QuitBatchItem> quits,
                List<HeatBatchItem> heats,
                List<FeatureBatchItem> features,
                List<EconBatchItem> econs,
                List<SegmentBatchItem> segments
        ) {
            this(funnels, cohorts, quits, heats, features, econs, segments, List.of());
        }

        public boolean isEmpty() {
            return funnels.isEmpty() && cohorts.isEmpty() && quits.isEmpty()
                    && heats.isEmpty() && features.isEmpty() && econs.isEmpty()
                    && segments.isEmpty() && playerSnaps.isEmpty();
        }
    }

    public record RawSegmentRow(
            int bucket,
            long activeUsers,
            long newUsers,
            long d1Cohort,
            long d1Returned,
            long d7Cohort,
            long d7Returned,
            long sessions,
            long playtimeMinutes,
            long earlyQuits,
            long payers
    ) {
    }

    public record RawFeatureRow(
            int featureId,
            String featureFullName,
            int kind,
            String displayName,
            long uses,
            long uniqueUsers
    ) {
    }

    public record RawEconRow(
            int sourceId,
            String sourceFullName,
            int kind,
            String displayName,
            long txCount,
            long uniqueUsers,
            long totalAmount,
            long maxTx
    ) {
    }

    public record ChurnQueryResult(
            long totalQuits,
            Map<DurationBucket, Long> byBucket,
            Map<QuitReasonCode, Long> byReason,
            CohortReport cohort
    ) {
    }

    public record RawHotspot(int cx, int cz, long hits) {
    }

    public record TableStorageStat(String tableName, long rowCount, long sizeBytes) {
    }

    private final DatabaseProvider database;
    private final String tDict;
    private final String tFunnelDay;
    private final String tCohortDay;
    private final String tQuitDay;
    private final String tHeat;
    private final String tFeatureDay;
    private final String tEconDay;
    private final String tSegmentDay;
    private final String tPlayerSnap;

    public FunnelRepository(DatabaseProvider database) {
        this(database, "ledatfunnel");
    }

    public FunnelRepository(DatabaseProvider database, String pluginId) {
        this.database = database;
        this.tDict = database.tableName(pluginId, "fn_dict");
        this.tFunnelDay = database.tableName(pluginId, "fn_funnel_day");
        this.tCohortDay = database.tableName(pluginId, "fn_cohort_day");
        this.tQuitDay = database.tableName(pluginId, "fn_quit_day");
        this.tHeat = database.tableName(pluginId, "fn_heat");
        this.tFeatureDay = database.tableName(pluginId, "fn_feature_day");
        this.tEconDay = database.tableName(pluginId, "fn_econ_day");
        this.tSegmentDay = database.tableName(pluginId, "fn_segment_day");
        this.tPlayerSnap = database.tableName(pluginId, "fn_player_snapshot");
    }

    public String tableDict() {
        return tDict;
    }

    public String tableFunnelDay() {
        return tFunnelDay;
    }

    public String tableCohortDay() {
        return tCohortDay;
    }

    public String tableQuitDay() {
        return tQuitDay;
    }

    public String tableHeat() {
        return tHeat;
    }

    public String tableFeatureDay() {
        return tFeatureDay;
    }

    public String tableEconDay() {
        return tEconDay;
    }

    public String tableSegmentDay() {
        return tSegmentDay;
    }

    public String tablePlayerSnapshot() {
        return tPlayerSnap;
    }

    private boolean isSqlite() {
        return database.mode() == StorageMode.SQLITE;
    }

    public CompletableFuture<Void> migrate() {
        boolean sqlite = isSqlite();
        return database.execute("funnel-migrate", conn -> {
            try (Statement st = conn.createStatement()) {
                if (sqlite) {
                    st.execute("CREATE TABLE IF NOT EXISTS " + tDict + " ("
                            + "id INTEGER PRIMARY KEY AUTOINCREMENT,"
                            + "kind INTEGER NOT NULL,"
                            + "name TEXT NOT NULL,"
                            + "flags INTEGER NOT NULL DEFAULT 0,"
                            + "meta TEXT NOT NULL DEFAULT '',"
                            + "UNIQUE (kind, name))");
                    st.execute("CREATE TABLE IF NOT EXISTS " + tFunnelDay + " ("
                            + "funnel_id INTEGER NOT NULL,"
                            + "day INTEGER NOT NULL,"
                            + "step INTEGER NOT NULL,"
                            + "reached INTEGER NOT NULL DEFAULT 0,"
                            + "timed INTEGER NOT NULL DEFAULT 0,"
                            + "sum_secs INTEGER NOT NULL DEFAULT 0,"
                            + "quit_here INTEGER NOT NULL DEFAULT 0,"
                            + "fast_count INTEGER NOT NULL DEFAULT 0,"
                            + "med_count INTEGER NOT NULL DEFAULT 0,"
                            + "slow_count INTEGER NOT NULL DEFAULT 0,"
                            + "skipped_here INTEGER NOT NULL DEFAULT 0,"
                            + "PRIMARY KEY (funnel_id, day, step))");
                    st.execute("CREATE TABLE IF NOT EXISTS " + tCohortDay + " ("
                            + "server_id INTEGER NOT NULL,"
                            + "day INTEGER NOT NULL,"
                            + "new_players INTEGER NOT NULL DEFAULT 0,"
                            + "d1_returned INTEGER NOT NULL DEFAULT 0,"
                            + "d3_returned INTEGER NOT NULL DEFAULT 0,"
                            + "d7_returned INTEGER NOT NULL DEFAULT 0,"
                            + "d14_returned INTEGER NOT NULL DEFAULT 0,"
                            + "d30_returned INTEGER NOT NULL DEFAULT 0,"
                            + "m5_moved_spawn INTEGER NOT NULL DEFAULT 0,"
                            + "m5_engaged INTEGER NOT NULL DEFAULT 0,"
                            + "m5_used_cmd_gui INTEGER NOT NULL DEFAULT 0,"
                            + "m5_early_death INTEGER NOT NULL DEFAULT 0,"
                            + "PRIMARY KEY (server_id, day))");
                    st.execute("CREATE TABLE IF NOT EXISTS " + tQuitDay + " ("
                            + "server_id INTEGER NOT NULL,"
                            + "day INTEGER NOT NULL,"
                            + "segment INTEGER NOT NULL,"
                            + "dur_bucket INTEGER NOT NULL,"
                            + "reason INTEGER NOT NULL,"
                            + "quits INTEGER NOT NULL DEFAULT 0,"
                            + "PRIMARY KEY (server_id, day, segment, dur_bucket, reason))");
                    st.execute("CREATE TABLE IF NOT EXISTS " + tHeat + " ("
                            + "world_id INTEGER NOT NULL,"
                            + "day INTEGER NOT NULL,"
                            + "kind INTEGER NOT NULL,"
                            + "cx INTEGER NOT NULL,"
                            + "cz INTEGER NOT NULL,"
                            + "hits INTEGER NOT NULL DEFAULT 0,"
                            + "PRIMARY KEY (world_id, day, kind, cx, cz))");
                    st.execute("CREATE TABLE IF NOT EXISTS " + tFeatureDay + " ("
                            + "server_id INTEGER NOT NULL,"
                            + "day INTEGER NOT NULL,"
                            + "feature_id INTEGER NOT NULL,"
                            + "segment INTEGER NOT NULL,"
                            + "uses INTEGER NOT NULL DEFAULT 0,"
                            + "unique_users INTEGER NOT NULL DEFAULT 0,"
                            + "PRIMARY KEY (server_id, day, feature_id, segment))");
                    st.execute("CREATE TABLE IF NOT EXISTS " + tEconDay + " ("
                            + "server_id INTEGER NOT NULL,"
                            + "day INTEGER NOT NULL,"
                            + "source_id INTEGER NOT NULL,"
                            + "segment INTEGER NOT NULL,"
                            + "tx_count INTEGER NOT NULL DEFAULT 0,"
                            + "unique_users INTEGER NOT NULL DEFAULT 0,"
                            + "total_amount INTEGER NOT NULL DEFAULT 0,"
                            + "max_tx INTEGER NOT NULL DEFAULT 0,"
                            + "PRIMARY KEY (server_id, day, source_id, segment))");
                    st.execute("CREATE TABLE IF NOT EXISTS " + tSegmentDay + " ("
                            + "server_id INTEGER NOT NULL,"
                            + "day INTEGER NOT NULL,"
                            + "dim INTEGER NOT NULL,"
                            + "bucket INTEGER NOT NULL,"
                            + "active_users INTEGER NOT NULL DEFAULT 0,"
                            + "new_users INTEGER NOT NULL DEFAULT 0,"
                            + "d1_returned INTEGER NOT NULL DEFAULT 0,"
                            + "d7_returned INTEGER NOT NULL DEFAULT 0,"
                            + "sessions INTEGER NOT NULL DEFAULT 0,"
                            + "playtime_mins INTEGER NOT NULL DEFAULT 0,"
                            + "early_quits INTEGER NOT NULL DEFAULT 0,"
                            + "payers INTEGER NOT NULL DEFAULT 0,"
                            + "PRIMARY KEY (server_id, day, dim, bucket))");
                    st.execute("CREATE TABLE IF NOT EXISTS " + tPlayerSnap + " ("
                            + "server_id INTEGER NOT NULL,"
                            + "player_uuid TEXT NOT NULL,"
                            + "player_name TEXT NOT NULL,"
                            + "first_day INTEGER NOT NULL DEFAULT 0,"
                            + "last_join_epoch INTEGER NOT NULL DEFAULT 0,"
                            + "last_quit_epoch INTEGER NOT NULL DEFAULT 0,"
                            + "last_session_secs INTEGER NOT NULL DEFAULT 0,"
                            + "total_sessions INTEGER NOT NULL DEFAULT 0,"
                            + "total_playtime_mins INTEGER NOT NULL DEFAULT 0,"
                            + "play_streak INTEGER NOT NULL DEFAULT 0,"
                            + "last_quit_reason INTEGER NOT NULL DEFAULT 0,"
                            + "last_quit_context TEXT NOT NULL DEFAULT '',"
                            + "last_world TEXT NOT NULL DEFAULT '',"
                            + "last_ping_ms INTEGER NOT NULL DEFAULT 0,"
                            + "client_brand TEXT NOT NULL DEFAULT '',"
                            + "profile_flags INTEGER NOT NULL DEFAULT 0,"
                            + "active_funnel TEXT NOT NULL DEFAULT '',"
                            + "active_step INTEGER NOT NULL DEFAULT 0,"
                            + "recent_quits TEXT NOT NULL DEFAULT '',"
                            + "gear_score INTEGER NOT NULL DEFAULT 0,"
                            + "gear_high_count INTEGER NOT NULL DEFAULT 0,"
                            + "gear_summary TEXT NOT NULL DEFAULT '',"
                            + "PRIMARY KEY (server_id, player_uuid))");
                    st.execute("CREATE INDEX IF NOT EXISTS idx_" + tPlayerSnap + "_name ON " + tPlayerSnap + " (player_name)");
                    st.execute("CREATE INDEX IF NOT EXISTS idx_" + tPlayerSnap + "_gear ON " + tPlayerSnap + " (server_id, gear_score)");
                } else {
                    st.execute("CREATE TABLE IF NOT EXISTS " + tDict + " ("
                            + "id INT UNSIGNED NOT NULL AUTO_INCREMENT PRIMARY KEY,"
                            + "kind TINYINT UNSIGNED NOT NULL,"
                            + "name VARCHAR(96) NOT NULL,"
                            + "flags SMALLINT UNSIGNED NOT NULL DEFAULT 0,"
                            + "meta VARCHAR(2048) NOT NULL DEFAULT '',"
                            + "UNIQUE KEY uk_kind_name (kind, name))");
                    st.execute("CREATE TABLE IF NOT EXISTS " + tFunnelDay + " ("
                            + "funnel_id INT UNSIGNED NOT NULL,"
                            + "day MEDIUMINT UNSIGNED NOT NULL,"
                            + "step TINYINT UNSIGNED NOT NULL,"
                            + "reached INT UNSIGNED NOT NULL DEFAULT 0,"
                            + "timed INT UNSIGNED NOT NULL DEFAULT 0,"
                            + "sum_secs BIGINT UNSIGNED NOT NULL DEFAULT 0,"
                            + "quit_here INT UNSIGNED NOT NULL DEFAULT 0,"
                            + "fast_count INT UNSIGNED NOT NULL DEFAULT 0,"
                            + "med_count INT UNSIGNED NOT NULL DEFAULT 0,"
                            + "slow_count INT UNSIGNED NOT NULL DEFAULT 0,"
                            + "skipped_here INT UNSIGNED NOT NULL DEFAULT 0,"
                            + "PRIMARY KEY (funnel_id, day, step))");
                    st.execute("CREATE TABLE IF NOT EXISTS " + tCohortDay + " ("
                            + "server_id INT UNSIGNED NOT NULL,"
                            + "day MEDIUMINT UNSIGNED NOT NULL,"
                            + "new_players INT UNSIGNED NOT NULL DEFAULT 0,"
                            + "d1_returned INT UNSIGNED NOT NULL DEFAULT 0,"
                            + "d3_returned INT UNSIGNED NOT NULL DEFAULT 0,"
                            + "d7_returned INT UNSIGNED NOT NULL DEFAULT 0,"
                            + "d14_returned INT UNSIGNED NOT NULL DEFAULT 0,"
                            + "d30_returned INT UNSIGNED NOT NULL DEFAULT 0,"
                            + "m5_moved_spawn INT UNSIGNED NOT NULL DEFAULT 0,"
                            + "m5_engaged INT UNSIGNED NOT NULL DEFAULT 0,"
                            + "m5_used_cmd_gui INT UNSIGNED NOT NULL DEFAULT 0,"
                            + "m5_early_death INT UNSIGNED NOT NULL DEFAULT 0,"
                            + "PRIMARY KEY (server_id, day))");
                    st.execute("CREATE TABLE IF NOT EXISTS " + tQuitDay + " ("
                            + "server_id INT UNSIGNED NOT NULL,"
                            + "day MEDIUMINT UNSIGNED NOT NULL,"
                            + "segment TINYINT UNSIGNED NOT NULL,"
                            + "dur_bucket TINYINT UNSIGNED NOT NULL,"
                            + "reason TINYINT UNSIGNED NOT NULL,"
                            + "quits INT UNSIGNED NOT NULL DEFAULT 0,"
                            + "PRIMARY KEY (server_id, day, segment, dur_bucket, reason))");
                    st.execute("CREATE TABLE IF NOT EXISTS " + tHeat + " ("
                            + "world_id INT UNSIGNED NOT NULL,"
                            + "day MEDIUMINT UNSIGNED NOT NULL,"
                            + "kind TINYINT UNSIGNED NOT NULL,"
                            + "cx SMALLINT NOT NULL,"
                            + "cz SMALLINT NOT NULL,"
                            + "hits INT UNSIGNED NOT NULL DEFAULT 0,"
                            + "PRIMARY KEY (world_id, day, kind, cx, cz))");
                    st.execute("CREATE TABLE IF NOT EXISTS " + tFeatureDay + " ("
                            + "server_id INT UNSIGNED NOT NULL,"
                            + "day MEDIUMINT UNSIGNED NOT NULL,"
                            + "feature_id INT UNSIGNED NOT NULL,"
                            + "segment TINYINT UNSIGNED NOT NULL,"
                            + "uses INT UNSIGNED NOT NULL DEFAULT 0,"
                            + "unique_users INT UNSIGNED NOT NULL DEFAULT 0,"
                            + "PRIMARY KEY (server_id, day, feature_id, segment))");
                    st.execute("CREATE TABLE IF NOT EXISTS " + tEconDay + " ("
                            + "server_id INT UNSIGNED NOT NULL,"
                            + "day MEDIUMINT UNSIGNED NOT NULL,"
                            + "source_id INT UNSIGNED NOT NULL,"
                            + "segment TINYINT UNSIGNED NOT NULL,"
                            + "tx_count INT UNSIGNED NOT NULL DEFAULT 0,"
                            + "unique_users INT UNSIGNED NOT NULL DEFAULT 0,"
                            + "total_amount BIGINT UNSIGNED NOT NULL DEFAULT 0,"
                            + "max_tx INT UNSIGNED NOT NULL DEFAULT 0,"
                            + "PRIMARY KEY (server_id, day, source_id, segment))");
                    st.execute("CREATE TABLE IF NOT EXISTS " + tSegmentDay + " ("
                            + "server_id INT UNSIGNED NOT NULL,"
                            + "day MEDIUMINT UNSIGNED NOT NULL,"
                            + "dim TINYINT UNSIGNED NOT NULL,"
                            + "bucket TINYINT UNSIGNED NOT NULL,"
                            + "active_users INT UNSIGNED NOT NULL DEFAULT 0,"
                            + "new_users INT UNSIGNED NOT NULL DEFAULT 0,"
                            + "d1_returned INT UNSIGNED NOT NULL DEFAULT 0,"
                            + "d7_returned INT UNSIGNED NOT NULL DEFAULT 0,"
                            + "sessions INT UNSIGNED NOT NULL DEFAULT 0,"
                            + "playtime_mins INT UNSIGNED NOT NULL DEFAULT 0,"
                            + "early_quits INT UNSIGNED NOT NULL DEFAULT 0,"
                            + "payers INT UNSIGNED NOT NULL DEFAULT 0,"
                            + "PRIMARY KEY (server_id, day, dim, bucket))");
                    st.execute("CREATE TABLE IF NOT EXISTS " + tPlayerSnap + " ("
                            + "server_id INT UNSIGNED NOT NULL,"
                            + "player_uuid VARCHAR(36) NOT NULL,"
                            + "player_name VARCHAR(32) NOT NULL,"
                            + "first_day INT NOT NULL DEFAULT 0,"
                            + "last_join_epoch BIGINT UNSIGNED NOT NULL DEFAULT 0,"
                            + "last_quit_epoch BIGINT UNSIGNED NOT NULL DEFAULT 0,"
                            + "last_session_secs INT UNSIGNED NOT NULL DEFAULT 0,"
                            + "total_sessions INT UNSIGNED NOT NULL DEFAULT 0,"
                            + "total_playtime_mins INT UNSIGNED NOT NULL DEFAULT 0,"
                            + "play_streak SMALLINT UNSIGNED NOT NULL DEFAULT 0,"
                            + "last_quit_reason TINYINT UNSIGNED NOT NULL DEFAULT 0,"
                            + "last_quit_context VARCHAR(64) NOT NULL DEFAULT '',"
                            + "last_world VARCHAR(64) NOT NULL DEFAULT '',"
                            + "last_ping_ms SMALLINT UNSIGNED NOT NULL DEFAULT 0,"
                            + "client_brand VARCHAR(32) NOT NULL DEFAULT '',"
                            + "profile_flags INT NOT NULL DEFAULT 0,"
                            + "active_funnel VARCHAR(64) NOT NULL DEFAULT '',"
                            + "active_step TINYINT UNSIGNED NOT NULL DEFAULT 0,"
                            + "recent_quits VARCHAR(256) NOT NULL DEFAULT '',"
                            + "gear_score INT UNSIGNED NOT NULL DEFAULT 0,"
                            + "gear_high_count SMALLINT UNSIGNED NOT NULL DEFAULT 0,"
                            + "gear_summary VARCHAR(512) NOT NULL DEFAULT '',"
                            + "PRIMARY KEY (server_id, player_uuid),"
                            + "KEY idx_player_name (player_name),"
                            + "KEY idx_server_quit (server_id, last_quit_epoch),"
                            + "KEY idx_server_gear (server_id, gear_score))");
                }
                String intCol = sqlite ? "INTEGER NOT NULL DEFAULT 0" : "INT UNSIGNED NOT NULL DEFAULT 0";
                ensureColumn(conn, st, sqlite, tFunnelDay, "fast_count", intCol);
                ensureColumn(conn, st, sqlite, tFunnelDay, "med_count", intCol);
                ensureColumn(conn, st, sqlite, tFunnelDay, "slow_count", intCol);
                ensureColumn(conn, st, sqlite, tFunnelDay, "skipped_here", intCol);
                ensureColumn(conn, st, sqlite, tCohortDay, "d14_returned", intCol);
                ensureColumn(conn, st, sqlite, tCohortDay, "d30_returned", intCol);
                ensureColumn(conn, st, sqlite, tPlayerSnap, "gear_score", intCol);
                ensureColumn(conn, st, sqlite, tPlayerSnap, "gear_high_count",
                        sqlite ? "INTEGER NOT NULL DEFAULT 0" : "SMALLINT UNSIGNED NOT NULL DEFAULT 0");
                ensureColumn(conn, st, sqlite, tPlayerSnap, "gear_summary",
                        sqlite ? "TEXT NOT NULL DEFAULT ''" : "VARCHAR(512) NOT NULL DEFAULT ''");
                if (!sqlite) {
                    ensureIntUnsignedColumns(conn, st);
                    ensureMysqlIndex(conn, st, tPlayerSnap, "idx_server_gear", "(server_id, gear_score)");
                }
            }
        });
    }

    private void ensureIntUnsignedColumns(Connection conn, Statement st) throws SQLException {
        String[][] targets = {
                { tDict, "id", "INT UNSIGNED NOT NULL AUTO_INCREMENT" },
                { tFunnelDay, "funnel_id", "INT UNSIGNED NOT NULL" },
                { tCohortDay, "server_id", "INT UNSIGNED NOT NULL" },
                { tQuitDay, "server_id", "INT UNSIGNED NOT NULL" },
                { tHeat, "world_id", "INT UNSIGNED NOT NULL" },
                { tFeatureDay, "server_id", "INT UNSIGNED NOT NULL" },
                { tFeatureDay, "feature_id", "INT UNSIGNED NOT NULL" },
                { tEconDay, "server_id", "INT UNSIGNED NOT NULL" },
                { tEconDay, "source_id", "INT UNSIGNED NOT NULL" },
                { tSegmentDay, "server_id", "INT UNSIGNED NOT NULL" },
                { tPlayerSnap, "server_id", "INT UNSIGNED NOT NULL" }
        };
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT DATA_TYPE FROM information_schema.COLUMNS "
                        + "WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = ? AND COLUMN_NAME = ?")) {
            for (String[] target : targets) {
                ps.setString(1, target[0]);
                ps.setString(2, target[1]);
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next() && "smallint".equalsIgnoreCase(rs.getString(1))) {
                        st.execute("ALTER TABLE " + target[0] + " MODIFY COLUMN " + target[1] + " " + target[2]);
                    }
                }
            }
        }
    }

    private static void ensureColumn(
            Connection conn,
            Statement st,
            boolean sqlite,
            String table,
            String column,
            String columnDef
    ) throws SQLException {
        boolean exists = false;
        if (sqlite) {
            try (ResultSet rs = st.executeQuery("PRAGMA table_info(" + table + ")")) {
                while (rs.next()) {
                    if (column.equalsIgnoreCase(rs.getString("name"))) {
                        exists = true;
                        break;
                    }
                }
            }
        } else {
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT COUNT(*) FROM information_schema.COLUMNS "
                            + "WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = ? AND COLUMN_NAME = ?")) {
                ps.setString(1, table);
                ps.setString(2, column);
                try (ResultSet rs = ps.executeQuery()) {
                    exists = rs.next() && rs.getInt(1) > 0;
                }
            }
        }
        if (!exists) {
            st.execute("ALTER TABLE " + table + " ADD COLUMN " + column + " " + columnDef);
        }
    }

    private static void ensureMysqlIndex(
            Connection conn,
            Statement st,
            String table,
            String indexName,
            String columnsSql
    ) throws SQLException {
        boolean exists = false;
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT COUNT(*) FROM information_schema.STATISTICS "
                        + "WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = ? AND INDEX_NAME = ?")) {
            ps.setString(1, table);
            ps.setString(2, indexName);
            try (ResultSet rs = ps.executeQuery()) {
                exists = rs.next() && rs.getInt(1) > 0;
            }
        }
        if (!exists) {
            st.execute("ALTER TABLE " + table + " ADD INDEX " + indexName + " " + columnsSql);
        }
    }

    public CompletableFuture<DictEntry> upsertDict(int kind, String name, int flags, String meta) {
        boolean sqlite = isSqlite();
        String safeMeta = truncate(meta, 2048);
        String safeName = truncate(name, 96);
        return database.query("funnel-upsert-dict", conn -> {
            // Select first so existing unchanged entries burn zero writes and zero AUTO_INCREMENT IDs on MySQL/MariaDB.
            try (PreparedStatement sel = conn.prepareStatement(
                    "SELECT id, flags, meta FROM " + tDict + " WHERE kind = ? AND name = ?")) {
                sel.setInt(1, kind);
                sel.setString(2, safeName);
                try (ResultSet rs = sel.executeQuery()) {
                    if (rs.next()) {
                        int existingId = rs.getInt("id");
                        int existingFlags = rs.getInt("flags");
                        String existingMeta = rs.getString("meta");
                        if (existingFlags == flags && safeMeta.equals(existingMeta)) {
                            return new DictEntry(existingId, kind, safeName, existingFlags, existingMeta);
                        }
                        try (PreparedStatement upd = conn.prepareStatement(
                                "UPDATE " + tDict + " SET flags = ?, meta = ? WHERE id = ?")) {
                            upd.setInt(1, flags);
                            upd.setString(2, safeMeta);
                            upd.setInt(3, existingId);
                            upd.executeUpdate();
                        }
                        return new DictEntry(existingId, kind, safeName, flags, safeMeta);
                    }
                }
            }

            String upsertSql = sqlite
                    ? "INSERT INTO " + tDict + " (kind, name, flags, meta) VALUES (?, ?, ?, ?) "
                    + "ON CONFLICT(kind, name) DO UPDATE SET flags = excluded.flags, meta = excluded.meta"
                    : "INSERT INTO " + tDict + " (kind, name, flags, meta) VALUES (?, ?, ?, ?) "
                    + "ON DUPLICATE KEY UPDATE flags = VALUES(flags), meta = VALUES(meta)";
            try (PreparedStatement ps = conn.prepareStatement(upsertSql)) {
                ps.setInt(1, kind);
                ps.setString(2, safeName);
                ps.setInt(3, flags);
                ps.setString(4, safeMeta);
                ps.executeUpdate();
            }
            try (PreparedStatement sel = conn.prepareStatement(
                    "SELECT id, kind, name, flags, meta FROM " + tDict + " WHERE kind = ? AND name = ?")) {
                sel.setInt(1, kind);
                sel.setString(2, safeName);
                try (ResultSet rs = sel.executeQuery()) {
                    if (rs.next()) {
                        return new DictEntry(rs.getInt("id"), rs.getInt("kind"),
                                rs.getString("name"), rs.getInt("flags"), rs.getString("meta"));
                    }
                    throw new SQLException("Failed to read back dict entry for " + safeName);
                }
            }
        });
    }

    public CompletableFuture<List<DictEntry>> loadAllDict() {
        return database.query("funnel-load-dict", conn -> {
            List<DictEntry> list = new ArrayList<>();
            try (PreparedStatement ps = conn.prepareStatement("SELECT id, kind, name, flags, meta FROM " + tDict);
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    list.add(new DictEntry(
                            rs.getInt("id"),
                            rs.getInt("kind"),
                            rs.getString("name"),
                            rs.getInt("flags"),
                            rs.getString("meta")
                    ));
                }
            }
            return list;
        });
    }

    public CompletableFuture<Void> flushBatch(ResolvedBatch batch) {
        if (batch == null || batch.isEmpty()) {
            return CompletableFuture.completedFuture(null);
        }
        boolean sqlite = isSqlite();
        return database.transaction("funnel-flush", conn -> {
            if (!batch.funnels().isEmpty()) {
                flushFunnelSteps(conn, sqlite, batch.funnels());
            }
            if (!batch.cohorts().isEmpty()) {
                flushCohorts(conn, sqlite, batch.cohorts());
            }
            if (!batch.quits().isEmpty()) {
                flushQuits(conn, sqlite, batch.quits());
            }
            if (!batch.heats().isEmpty()) {
                flushHeats(conn, sqlite, batch.heats());
            }
            if (!batch.features().isEmpty()) {
                flushFeatures(conn, sqlite, batch.features());
            }
            if (!batch.econs().isEmpty()) {
                flushEcons(conn, sqlite, batch.econs());
            }
            if (!batch.segments().isEmpty()) {
                flushSegments(conn, sqlite, batch.segments());
            }
            if (!batch.playerSnaps().isEmpty()) {
                flushPlayerSnapshots(conn, sqlite, batch.playerSnaps());
            }
        });
    }

    private void flushFunnelSteps(Connection conn, boolean sqlite, List<FunnelBatchItem> items) throws SQLException {
        String sql = sqlite
                ? "INSERT INTO " + tFunnelDay + " (funnel_id, day, step, reached, timed, sum_secs, quit_here, fast_count, med_count, slow_count, skipped_here) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) "
                + "ON CONFLICT(funnel_id, day, step) DO UPDATE SET "
                + "reached = reached + excluded.reached, timed = timed + excluded.timed, "
                + "sum_secs = sum_secs + excluded.sum_secs, quit_here = quit_here + excluded.quit_here, "
                + "fast_count = fast_count + excluded.fast_count, med_count = med_count + excluded.med_count, slow_count = slow_count + excluded.slow_count, skipped_here = skipped_here + excluded.skipped_here"
                : "INSERT INTO " + tFunnelDay + " (funnel_id, day, step, reached, timed, sum_secs, quit_here, fast_count, med_count, slow_count, skipped_here) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) "
                + "ON DUPLICATE KEY UPDATE "
                + "reached = reached + VALUES(reached), timed = timed + VALUES(timed), "
                + "sum_secs = sum_secs + VALUES(sum_secs), quit_here = quit_here + VALUES(quit_here), "
                + "fast_count = fast_count + VALUES(fast_count), med_count = med_count + VALUES(med_count), slow_count = slow_count + VALUES(slow_count), skipped_here = skipped_here + VALUES(skipped_here)";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            for (FunnelBatchItem item : items) {
                ps.setInt(1, item.funnelId());
                ps.setInt(2, item.day());
                ps.setInt(3, item.step());
                ps.setLong(4, item.delta().reached());
                ps.setLong(5, item.delta().timed());
                ps.setLong(6, item.delta().sumSecs());
                ps.setLong(7, item.delta().quitHere());
                ps.setLong(8, item.delta().fastCount());
                ps.setLong(9, item.delta().medCount());
                ps.setLong(10, item.delta().slowCount());
                ps.setLong(11, item.delta().skippedHere());
                ps.addBatch();
            }
            ps.executeBatch();
        }
    }

    private void flushCohorts(Connection conn, boolean sqlite, List<CohortBatchItem> items) throws SQLException {
        String sql = sqlite
                ? "INSERT INTO " + tCohortDay + " (server_id, day, new_players, d1_returned, d3_returned, d7_returned, d14_returned, d30_returned, "
                + "m5_moved_spawn, m5_engaged, m5_used_cmd_gui, m5_early_death) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) "
                + "ON CONFLICT(server_id, day) DO UPDATE SET "
                + "new_players = new_players + excluded.new_players, d1_returned = d1_returned + excluded.d1_returned, "
                + "d3_returned = d3_returned + excluded.d3_returned, d7_returned = d7_returned + excluded.d7_returned, "
                + "d14_returned = d14_returned + excluded.d14_returned, d30_returned = d30_returned + excluded.d30_returned, "
                + "m5_moved_spawn = m5_moved_spawn + excluded.m5_moved_spawn, m5_engaged = m5_engaged + excluded.m5_engaged, "
                + "m5_used_cmd_gui = m5_used_cmd_gui + excluded.m5_used_cmd_gui, m5_early_death = m5_early_death + excluded.m5_early_death"
                : "INSERT INTO " + tCohortDay + " (server_id, day, new_players, d1_returned, d3_returned, d7_returned, d14_returned, d30_returned, "
                + "m5_moved_spawn, m5_engaged, m5_used_cmd_gui, m5_early_death) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) "
                + "ON DUPLICATE KEY UPDATE "
                + "new_players = new_players + VALUES(new_players), d1_returned = d1_returned + VALUES(d1_returned), "
                + "d3_returned = d3_returned + VALUES(d3_returned), d7_returned = d7_returned + VALUES(d7_returned), "
                + "d14_returned = d14_returned + VALUES(d14_returned), d30_returned = d30_returned + VALUES(d30_returned), "
                + "m5_moved_spawn = m5_moved_spawn + VALUES(m5_moved_spawn), m5_engaged = m5_engaged + VALUES(m5_engaged), "
                + "m5_used_cmd_gui = m5_used_cmd_gui + VALUES(m5_used_cmd_gui), m5_early_death = m5_early_death + VALUES(m5_early_death)";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            for (CohortBatchItem item : items) {
                Counters.CohortDelta d = item.delta();
                ps.setInt(1, item.serverId());
                ps.setInt(2, item.day());
                ps.setLong(3, d.newPlayers());
                ps.setLong(4, d.d1Returned());
                ps.setLong(5, d.d3Returned());
                ps.setLong(6, d.d7Returned());
                ps.setLong(7, d.d14Returned());
                ps.setLong(8, d.d30Returned());
                ps.setLong(9, d.m5MovedSpawn());
                ps.setLong(10, d.m5Engaged());
                ps.setLong(11, d.m5UsedCmdGui());
                ps.setLong(12, d.m5EarlyDeath());
                ps.addBatch();
            }
            ps.executeBatch();
        }
    }

    private void flushQuits(Connection conn, boolean sqlite, List<QuitBatchItem> items) throws SQLException {
        String sql = sqlite
                ? "INSERT INTO " + tQuitDay + " (server_id, day, segment, dur_bucket, reason, quits) VALUES (?, ?, ?, ?, ?, ?) "
                + "ON CONFLICT(server_id, day, segment, dur_bucket, reason) DO UPDATE SET quits = quits + excluded.quits"
                : "INSERT INTO " + tQuitDay + " (server_id, day, segment, dur_bucket, reason, quits) VALUES (?, ?, ?, ?, ?, ?) "
                + "ON DUPLICATE KEY UPDATE quits = quits + VALUES(quits)";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            for (QuitBatchItem item : items) {
                ps.setInt(1, item.serverId());
                ps.setInt(2, item.day());
                ps.setInt(3, item.segment());
                ps.setInt(4, item.bucket());
                ps.setInt(5, item.reason());
                ps.setLong(6, item.quits());
                ps.addBatch();
            }
            ps.executeBatch();
        }
    }

    private void flushHeats(Connection conn, boolean sqlite, List<HeatBatchItem> items) throws SQLException {
        String sql = sqlite
                ? "INSERT INTO " + tHeat + " (world_id, day, kind, cx, cz, hits) VALUES (?, ?, ?, ?, ?, ?) "
                + "ON CONFLICT(world_id, day, kind, cx, cz) DO UPDATE SET hits = hits + excluded.hits"
                : "INSERT INTO " + tHeat + " (world_id, day, kind, cx, cz, hits) VALUES (?, ?, ?, ?, ?, ?) "
                + "ON DUPLICATE KEY UPDATE hits = hits + VALUES(hits)";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            for (HeatBatchItem item : items) {
                ps.setInt(1, item.worldId());
                ps.setInt(2, item.day());
                ps.setInt(3, item.kind());
                ps.setInt(4, item.cx());
                ps.setInt(5, item.cz());
                ps.setLong(6, item.hits());
                ps.addBatch();
            }
            ps.executeBatch();
        }
    }

    private void flushFeatures(Connection conn, boolean sqlite, List<FeatureBatchItem> items) throws SQLException {
        String sql = sqlite
                ? "INSERT INTO " + tFeatureDay + " (server_id, day, feature_id, segment, uses, unique_users) VALUES (?, ?, ?, ?, ?, ?) "
                + "ON CONFLICT(server_id, day, feature_id, segment) DO UPDATE SET "
                + "uses = uses + excluded.uses, unique_users = unique_users + excluded.unique_users"
                : "INSERT INTO " + tFeatureDay + " (server_id, day, feature_id, segment, uses, unique_users) VALUES (?, ?, ?, ?, ?, ?) "
                + "ON DUPLICATE KEY UPDATE "
                + "uses = uses + VALUES(uses), unique_users = unique_users + VALUES(unique_users)";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            for (FeatureBatchItem item : items) {
                ps.setInt(1, item.serverId());
                ps.setInt(2, item.day());
                ps.setInt(3, item.featureId());
                ps.setInt(4, item.segment());
                ps.setLong(5, item.delta().uses());
                ps.setLong(6, item.delta().uniqueUsers());
                ps.addBatch();
            }
            ps.executeBatch();
        }
    }

    public CompletableFuture<List<RawFeatureRow>> queryFeatureSummary(
            Integer serverIdOrNull, int fromDay, int toDay, PlayerSegment segment, FeatureKind kind, int limit) {
        return database.query("funnel-query-features", conn -> {
            List<RawFeatureRow> out = new ArrayList<>();
            StringBuilder sql = new StringBuilder(
                    "SELECT f.feature_id, d.name, d.flags, d.meta, "
                    + "SUM(f.uses) AS uses, SUM(f.unique_users) AS uniq "
                    + "FROM " + tFeatureDay + " f "
                    + "JOIN " + tDict + " d ON d.id = f.feature_id AND d.kind = " + KIND_FEATURE + " "
                    + "WHERE f.day BETWEEN ? AND ? AND d.flags = ?");
            if (serverIdOrNull != null) {
                sql.append(" AND f.server_id = ?");
            }
            if (segment != PlayerSegment.ALL) {
                sql.append(" AND f.segment = ?");
            }
            sql.append(" GROUP BY f.feature_id, d.name, d.flags, d.meta ORDER BY uniq DESC, uses DESC LIMIT ?");
            try (PreparedStatement ps = conn.prepareStatement(sql.toString())) {
                int idx = 1;
                ps.setInt(idx++, fromDay);
                ps.setInt(idx++, toDay);
                ps.setInt(idx++, kind.id());
                if (serverIdOrNull != null) {
                    ps.setInt(idx++, serverIdOrNull);
                }
                if (segment != PlayerSegment.ALL) {
                    ps.setInt(idx++, segment.id());
                }
                ps.setInt(idx, Math.max(1, limit));
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        out.add(new RawFeatureRow(
                                rs.getInt("feature_id"),
                                rs.getString("name"),
                                rs.getInt("flags"),
                                rs.getString("meta"),
                                rs.getLong("uses"),
                                rs.getLong("uniq")
                        ));
                    }
                }
            }
            return out;
        });
    }

    private void flushEcons(Connection conn, boolean sqlite, List<EconBatchItem> items) throws SQLException {
        String sql = sqlite
                ? "INSERT INTO " + tEconDay + " (server_id, day, source_id, segment, tx_count, unique_users, total_amount, max_tx) VALUES (?, ?, ?, ?, ?, ?, ?, ?) "
                + "ON CONFLICT(server_id, day, source_id, segment) DO UPDATE SET "
                + "tx_count = tx_count + excluded.tx_count, unique_users = unique_users + excluded.unique_users, "
                + "total_amount = total_amount + excluded.total_amount, max_tx = MAX(max_tx, excluded.max_tx)"
                : "INSERT INTO " + tEconDay + " (server_id, day, source_id, segment, tx_count, unique_users, total_amount, max_tx) VALUES (?, ?, ?, ?, ?, ?, ?, ?) "
                + "ON DUPLICATE KEY UPDATE "
                + "tx_count = tx_count + VALUES(tx_count), unique_users = unique_users + VALUES(unique_users), "
                + "total_amount = total_amount + VALUES(total_amount), max_tx = GREATEST(max_tx, VALUES(max_tx))";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            for (EconBatchItem item : items) {
                Counters.EconDelta d = item.delta();
                ps.setInt(1, item.serverId());
                ps.setInt(2, item.day());
                ps.setInt(3, item.sourceId());
                ps.setInt(4, item.segment());
                ps.setLong(5, d.txCount());
                ps.setLong(6, d.uniqueUsers());
                ps.setLong(7, d.totalAmount());
                ps.setLong(8, d.maxTx());
                ps.addBatch();
            }
            ps.executeBatch();
        }
    }

    public CompletableFuture<List<RawEconRow>> queryEconSummary(
            Integer serverIdOrNull, int fromDay, int toDay, PlayerSegment segment) {
        return database.query("funnel-query-econs", conn -> {
            List<RawEconRow> out = new ArrayList<>();
            StringBuilder sql = new StringBuilder(
                    "SELECT e.source_id, d.name, d.flags, d.meta, "
                    + "SUM(e.tx_count) AS tx, SUM(e.unique_users) AS uniq, "
                    + "SUM(e.total_amount) AS amt, MAX(e.max_tx) AS mx "
                    + "FROM " + tEconDay + " e "
                    + "JOIN " + tDict + " d ON d.id = e.source_id AND d.kind = " + KIND_ECON + " "
                    + "WHERE e.day BETWEEN ? AND ?");
            if (serverIdOrNull != null) {
                sql.append(" AND e.server_id = ?");
            }
            if (segment != PlayerSegment.ALL) {
                sql.append(" AND e.segment = ?");
            }
            sql.append(" GROUP BY e.source_id, d.name, d.flags, d.meta ORDER BY amt DESC");
            try (PreparedStatement ps = conn.prepareStatement(sql.toString())) {
                int idx = 1;
                ps.setInt(idx++, fromDay);
                ps.setInt(idx++, toDay);
                if (serverIdOrNull != null) {
                    ps.setInt(idx++, serverIdOrNull);
                }
                if (segment != PlayerSegment.ALL) {
                    ps.setInt(idx++, segment.id());
                }
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        out.add(new RawEconRow(
                                rs.getInt("source_id"),
                                rs.getString("name"),
                                rs.getInt("flags"),
                                rs.getString("meta"),
                                rs.getLong("tx"),
                                rs.getLong("uniq"),
                                rs.getLong("amt"),
                                rs.getLong("mx")
                        ));
                    }
                }
            }
            return out;
        });
    }

    private void flushSegments(Connection conn, boolean sqlite, List<SegmentBatchItem> items) throws SQLException {
        String sql = sqlite
                ? "INSERT INTO " + tSegmentDay + " (server_id, day, dim, bucket, active_users, new_users, d1_returned, d7_returned, sessions, playtime_mins, early_quits, payers) "
                + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) "
                + "ON CONFLICT(server_id, day, dim, bucket) DO UPDATE SET "
                + "active_users = active_users + excluded.active_users, new_users = new_users + excluded.new_users, "
                + "d1_returned = d1_returned + excluded.d1_returned, d7_returned = d7_returned + excluded.d7_returned, "
                + "sessions = sessions + excluded.sessions, playtime_mins = playtime_mins + excluded.playtime_mins, "
                + "early_quits = early_quits + excluded.early_quits, payers = payers + excluded.payers"
                : "INSERT INTO " + tSegmentDay + " (server_id, day, dim, bucket, active_users, new_users, d1_returned, d7_returned, sessions, playtime_mins, early_quits, payers) "
                + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) "
                + "ON DUPLICATE KEY UPDATE "
                + "active_users = active_users + VALUES(active_users), new_users = new_users + VALUES(new_users), "
                + "d1_returned = d1_returned + VALUES(d1_returned), d7_returned = d7_returned + VALUES(d7_returned), "
                + "sessions = sessions + VALUES(sessions), playtime_mins = playtime_mins + VALUES(playtime_mins), "
                + "early_quits = early_quits + VALUES(early_quits), payers = payers + VALUES(payers)";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            for (SegmentBatchItem item : items) {
                Counters.SegmentDelta d = item.delta();
                ps.setInt(1, item.serverId());
                ps.setInt(2, item.day());
                ps.setInt(3, item.dim());
                ps.setInt(4, item.bucket());
                ps.setLong(5, d.activeUsers());
                ps.setLong(6, d.newUsers());
                ps.setLong(7, d.d1Returned());
                ps.setLong(8, d.d7Returned());
                ps.setLong(9, d.sessions());
                ps.setLong(10, d.playtimeMinutes());
                ps.setLong(11, d.earlyQuits());
                ps.setLong(12, d.payers());
                ps.addBatch();
            }
            ps.executeBatch();
        }
    }

    public CompletableFuture<List<RawSegmentRow>> querySegmentSummary(
            Integer serverIdOrNull, int fromDay, int toDay, int dim, int today) {
        return database.query("funnel-query-segments", conn -> {
            StringBuilder sql = new StringBuilder(
                    "SELECT day, bucket, active_users, new_users, d1_returned, d7_returned, "
                    + "sessions, playtime_mins, early_quits, payers FROM " + tSegmentDay
                    + " WHERE day BETWEEN ? AND ? AND dim = ?");
            if (serverIdOrNull != null) {
                sql.append(" AND server_id = ?");
            }
            Map<Integer, long[]> accByBucket = new HashMap<>();
            try (PreparedStatement ps = conn.prepareStatement(sql.toString())) {
                int idx = 1;
                ps.setInt(idx++, fromDay);
                ps.setInt(idx++, toDay);
                ps.setInt(idx++, dim);
                if (serverIdOrNull != null) {
                    ps.setInt(idx, serverIdOrNull);
                }
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        int day = rs.getInt("day");
                        int bucket = rs.getInt("bucket");
                        long[] a = accByBucket.computeIfAbsent(bucket, ignored -> new long[10]);
                        long np = rs.getLong("new_users");
                        a[0] += rs.getLong("active_users");
                        a[1] += np;
                        if (RetentionMath.isCohortMature(day, 1, today)) {
                            a[2] += np;
                            a[3] += rs.getLong("d1_returned");
                        }
                        if (RetentionMath.isCohortMature(day, 7, today)) {
                            a[4] += np;
                            a[5] += rs.getLong("d7_returned");
                        }
                        a[6] += rs.getLong("sessions");
                        a[7] += rs.getLong("playtime_mins");
                        a[8] += rs.getLong("early_quits");
                        a[9] += rs.getLong("payers");
                    }
                }
            }
            List<RawSegmentRow> out = new ArrayList<>(accByBucket.size());
            accByBucket.entrySet().stream()
                    .sorted(Map.Entry.comparingByKey())
                    .forEach(e -> {
                        long[] a = e.getValue();
                        out.add(new RawSegmentRow(e.getKey(), a[0], a[1], a[2], a[3], a[4], a[5], a[6], a[7], a[8], a[9]));
                    });
            return out;
        });
    }

    public CompletableFuture<Map<Integer, FunnelRules.StepAggregate>> queryFunnelAggregates(
            int funnelId, int fromDay, int toDay) {
        return database.query("funnel-query-steps", conn -> {
            Map<Integer, FunnelRules.StepAggregate> out = new HashMap<>();
            String sql = "SELECT step, SUM(reached) AS reached, SUM(timed) AS timed, "
                    + "SUM(sum_secs) AS sum_secs, SUM(quit_here) AS quit_here, "
                    + "SUM(fast_count) AS fast_count, SUM(med_count) AS med_count, "
                    + "SUM(slow_count) AS slow_count, SUM(skipped_here) AS skipped_here "
                    + "FROM " + tFunnelDay + " WHERE funnel_id = ? AND day BETWEEN ? AND ? GROUP BY step";
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setInt(1, funnelId);
                ps.setInt(2, fromDay);
                ps.setInt(3, toDay);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        out.put(rs.getInt("step"), new FunnelRules.StepAggregate(
                                rs.getLong("reached"),
                                rs.getLong("timed"),
                                rs.getLong("sum_secs"),
                                rs.getLong("quit_here"),
                                rs.getLong("fast_count"),
                                rs.getLong("med_count"),
                                rs.getLong("slow_count"),
                                rs.getLong("skipped_here")
                        ));
                    }
                }
            }
            return out;
        });
    }

    public CompletableFuture<ChurnQueryResult> queryChurnSummary(
            Integer serverIdOrNull, int fromDay, int toDay, PlayerSegment segment, int today) {
        return database.query("funnel-query-churn", conn -> {
            Map<DurationBucket, Long> byBucket = new EnumMap<>(DurationBucket.class);
            Map<QuitReasonCode, Long> byReason = new EnumMap<>(QuitReasonCode.class);
            long totalQuits = 0L;

            StringBuilder quitSql = new StringBuilder(
                    "SELECT dur_bucket, reason, SUM(quits) AS q FROM " + tQuitDay + " WHERE day BETWEEN ? AND ?");
            if (serverIdOrNull != null) {
                quitSql.append(" AND server_id = ?");
            }
            if (segment != PlayerSegment.ALL) {
                quitSql.append(" AND segment = ?");
            }
            quitSql.append(" GROUP BY dur_bucket, reason");

            try (PreparedStatement ps = conn.prepareStatement(quitSql.toString())) {
                int idx = 1;
                ps.setInt(idx++, fromDay);
                ps.setInt(idx++, toDay);
                if (serverIdOrNull != null) {
                    ps.setInt(idx++, serverIdOrNull);
                }
                if (segment != PlayerSegment.ALL) {
                    ps.setInt(idx, segment.id());
                }
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        DurationBucket bucket = DurationBucket.fromId(rs.getInt("dur_bucket"));
                        QuitReasonCode reason = QuitReasonCode.fromId(rs.getInt("reason"));
                        long q = rs.getLong("q");
                        totalQuits += q;
                        byBucket.merge(bucket, q, Long::sum);
                        byReason.merge(reason, q, Long::sum);
                    }
                }
            }

            StringBuilder cohortSql = new StringBuilder(
                    "SELECT day, SUM(new_players) AS np, SUM(d1_returned) AS d1, SUM(d3_returned) AS d3, "
                    + "SUM(d7_returned) AS d7, SUM(d14_returned) AS d14, SUM(d30_returned) AS d30, "
                    + "SUM(m5_moved_spawn) AS m5m, SUM(m5_engaged) AS m5e, "
                    + "SUM(m5_used_cmd_gui) AS m5c, SUM(m5_early_death) AS m5d FROM " + tCohortDay
                    + " WHERE day BETWEEN ? AND ?");
            if (serverIdOrNull != null) {
                cohortSql.append(" AND server_id = ?");
            }
            cohortSql.append(" GROUP BY day");

            long newPlayers = 0L;
            long d1Cohort = 0L, d1Ret = 0L;
            long d3Cohort = 0L, d3Ret = 0L;
            long d7Cohort = 0L, d7Ret = 0L;
            long d14Cohort = 0L, d14Ret = 0L;
            long d30Cohort = 0L, d30Ret = 0L;
            long m5Moved = 0L, m5Engaged = 0L, m5CmdGui = 0L, m5Death = 0L;

            try (PreparedStatement ps = conn.prepareStatement(cohortSql.toString())) {
                ps.setInt(1, fromDay);
                ps.setInt(2, toDay);
                if (serverIdOrNull != null) {
                    ps.setInt(3, serverIdOrNull);
                }
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        int day = rs.getInt("day");
                        long np = rs.getLong("np");
                        newPlayers += np;
                        m5Moved += rs.getLong("m5m");
                        m5Engaged += rs.getLong("m5e");
                        m5CmdGui += rs.getLong("m5c");
                        m5Death += rs.getLong("m5d");
                        if (RetentionMath.isCohortMature(day, 1, today)) {
                            d1Cohort += np;
                            d1Ret += rs.getLong("d1");
                        }
                        if (RetentionMath.isCohortMature(day, 3, today)) {
                            d3Cohort += np;
                            d3Ret += rs.getLong("d3");
                        }
                        if (RetentionMath.isCohortMature(day, 7, today)) {
                            d7Cohort += np;
                            d7Ret += rs.getLong("d7");
                        }
                        if (RetentionMath.isCohortMature(day, 14, today)) {
                            d14Cohort += np;
                            d14Ret += rs.getLong("d14");
                        }
                        if (RetentionMath.isCohortMature(day, 30, today)) {
                            d30Cohort += np;
                            d30Ret += rs.getLong("d30");
                        }
                    }
                }
            }

            CohortReport cohort = new CohortReport(
                    newPlayers,
                    RetentionMath.percentage(d1Ret, d1Cohort),
                    d1Cohort,
                    RetentionMath.percentage(d3Ret, d3Cohort),
                    d3Cohort,
                    RetentionMath.percentage(d7Ret, d7Cohort),
                    d7Cohort,
                    RetentionMath.percentage(d14Ret, d14Cohort),
                    d14Cohort,
                    RetentionMath.percentage(d30Ret, d30Cohort),
                    d30Cohort,
                    RetentionMath.percentage(m5Moved, newPlayers),
                    RetentionMath.percentage(m5Engaged, newPlayers),
                    RetentionMath.percentage(m5CmdGui, newPlayers),
                    RetentionMath.percentage(m5Death, newPlayers)
            );
            return new ChurnQueryResult(totalQuits, byBucket, byReason, cohort);
        });
    }

    public CompletableFuture<List<RawHotspot>> queryHotspots(
            int worldId, HeatLayer layer, int fromDay, int toDay, int limit) {
        return database.query("funnel-query-hotspots", conn -> {
            List<RawHotspot> out = new ArrayList<>();
            String sql = "SELECT cx, cz, SUM(hits) AS total_hits FROM " + tHeat
                    + " WHERE world_id = ? AND kind = ? AND day BETWEEN ? AND ? "
                    + "GROUP BY cx, cz ORDER BY total_hits DESC LIMIT ?";
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setInt(1, worldId);
                ps.setInt(2, layer.id());
                ps.setInt(3, fromDay);
                ps.setInt(4, toDay);
                ps.setInt(5, Math.max(1, limit));
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        out.add(new RawHotspot(rs.getInt("cx"), rs.getInt("cz"), rs.getLong("total_hits")));
                    }
                }
            }
            return out;
        });
    }

    public CompletableFuture<Long> queryHeatTotal(int worldId, HeatLayer layer, int fromDay, int toDay) {
        return database.query("funnel-query-heat-total", conn -> {
            String sql = "SELECT COALESCE(SUM(hits), 0) AS total_hits FROM " + tHeat
                    + " WHERE world_id = ? AND kind = ? AND day BETWEEN ? AND ?";
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setInt(1, worldId);
                ps.setInt(2, layer.id());
                ps.setInt(3, fromDay);
                ps.setInt(4, toDay);
                try (ResultSet rs = ps.executeQuery()) {
                    return rs.next() ? rs.getLong("total_hits") : 0L;
                }
            }
        });
    }

    public CompletableFuture<Integer> pruneChunk(String tableName, int cutoffDay, int limit) {
        boolean sqlite = isSqlite();
        return database.query("funnel-prune", conn -> {
            String sql = sqlite
                    ? "DELETE FROM " + tableName + " WHERE rowid IN (SELECT rowid FROM " + tableName + " WHERE day < ? LIMIT ?)"
                    : "DELETE FROM " + tableName + " WHERE day < ? LIMIT ?";
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setInt(1, cutoffDay);
                ps.setInt(2, Math.max(1, limit));
                return ps.executeUpdate();
            }
        });
    }

    public CompletableFuture<Integer> pruneSnapshotsChunk(long cutoffEpochSec, int limit) {
        boolean sqlite = isSqlite();
        return database.query("funnel-prune-snaps", conn -> {
            String sql = sqlite
                    ? "DELETE FROM " + tPlayerSnap + " WHERE rowid IN (SELECT rowid FROM " + tPlayerSnap
                    + " WHERE (CASE WHEN last_join_epoch >= last_quit_epoch THEN last_join_epoch ELSE last_quit_epoch END) < ? LIMIT ?)"
                    : "DELETE FROM " + tPlayerSnap
                    + " WHERE GREATEST(last_join_epoch, last_quit_epoch) < ? LIMIT ?";
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setLong(1, cutoffEpochSec);
                ps.setInt(2, Math.max(1, limit));
                return ps.executeUpdate();
            }
        });
    }

    public CompletableFuture<Integer> pruneOrphanDictEntries(int limit) {
        boolean sqlite = isSqlite();
        int safeLimit = Math.max(1, limit);
        return database.query("funnel-prune-dict", conn -> {
            int deleted = 0;
            String featSql = sqlite
                    ? "DELETE FROM " + tDict + " WHERE id IN (SELECT d.id FROM " + tDict + " d WHERE d.kind = " + KIND_FEATURE
                    + " AND NOT EXISTS (SELECT 1 FROM " + tFeatureDay + " f WHERE f.feature_id = d.id) LIMIT ?)"
                    : "DELETE d FROM " + tDict + " d LEFT JOIN " + tFeatureDay + " f ON f.feature_id = d.id "
                    + "WHERE d.kind = " + KIND_FEATURE + " AND f.feature_id IS NULL LIMIT ?";
            if (!sqlite) {
                // MySQL single-table DELETE with LIMIT does not support JOIN + LIMIT in all versions, so subquery with derived table
                featSql = "DELETE FROM " + tDict + " WHERE kind = " + KIND_FEATURE + " AND id IN (SELECT id FROM ("
                        + "SELECT d.id FROM " + tDict + " d LEFT JOIN " + tFeatureDay + " f ON f.feature_id = d.id "
                        + "WHERE d.kind = " + KIND_FEATURE + " AND f.feature_id IS NULL LIMIT ?"
                        + ") sub)";
            }
            try (PreparedStatement ps = conn.prepareStatement(featSql)) {
                ps.setInt(1, safeLimit);
                deleted += ps.executeUpdate();
            }

            String econSql = sqlite
                    ? "DELETE FROM " + tDict + " WHERE id IN (SELECT d.id FROM " + tDict + " d WHERE d.kind = " + KIND_ECON
                    + " AND NOT EXISTS (SELECT 1 FROM " + tEconDay + " e WHERE e.source_id = d.id) LIMIT ?)"
                    : "DELETE FROM " + tDict + " WHERE kind = " + KIND_ECON + " AND id IN (SELECT id FROM ("
                    + "SELECT d.id FROM " + tDict + " d LEFT JOIN " + tEconDay + " e ON e.source_id = d.id "
                    + "WHERE d.kind = " + KIND_ECON + " AND e.source_id IS NULL LIMIT ?"
                    + ") sub)";
            try (PreparedStatement ps = conn.prepareStatement(econSql)) {
                ps.setInt(1, safeLimit);
                deleted += ps.executeUpdate();
            }
            return deleted;
        });
    }

    public CompletableFuture<Boolean> tryAcquireMaintenanceLock() {
        if (isSqlite()) {
            return CompletableFuture.completedFuture(true);
        }
        return database.query("funnel-maint-lock", conn -> {
            try (PreparedStatement ps = conn.prepareStatement("SELECT GET_LOCK('ledatfunnel_maint', 0)");
                 ResultSet rs = ps.executeQuery()) {
                return rs.next() && rs.getInt(1) == 1;
            }
        });
    }

    public CompletableFuture<Void> releaseMaintenanceLock() {
        if (isSqlite()) {
            return CompletableFuture.completedFuture(null);
        }
        return database.query("funnel-maint-unlock", conn -> {
            try (PreparedStatement ps = conn.prepareStatement("SELECT RELEASE_LOCK('ledatfunnel_maint')")) {
                ps.executeQuery();
            }
            return null;
        });
    }

    public CompletableFuture<Void> reclaimStorageSpace(boolean aggressiveCompact) {
        boolean sqlite = isSqlite();
        return database.query("funnel-reclaim-storage", conn -> {
            List<String> allTables = List.of(
                    tDict, tFunnelDay, tCohortDay, tQuitDay, tHeat,
                    tFeatureDay, tEconDay, tSegmentDay, tPlayerSnap
            );
            try (Statement st = conn.createStatement()) {
                if (sqlite) {
                    st.execute("PRAGMA optimize");
                    if (aggressiveCompact) {
                        st.execute("VACUUM");
                    } else {
                        st.execute("PRAGMA incremental_vacuum(200)");
                    }
                } else {
                    String joined = String.join(", ", allTables);
                    st.execute((aggressiveCompact ? "OPTIMIZE TABLE " : "ANALYZE TABLE ") + joined);
                }
            }
            return null;
        });
    }

    public CompletableFuture<List<TableStorageStat>> queryStorageStats() {
        boolean sqlite = isSqlite();
        return database.query("funnel-storage-stats", conn -> {
            List<String> allTables = List.of(
                    tDict, tFunnelDay, tCohortDay, tQuitDay, tHeat,
                    tFeatureDay, tEconDay, tSegmentDay, tPlayerSnap
            );
            List<TableStorageStat> out = new ArrayList<>(allTables.size());
            if (sqlite) {
                long totalFileBytes = 0L;
                try (Statement st = conn.createStatement()) {
                    try (ResultSet rs = st.executeQuery("PRAGMA page_count")) {
                        long pages = rs.next() ? rs.getLong(1) : 0L;
                        try (ResultSet prs = st.executeQuery("PRAGMA page_size")) {
                            long pageSize = prs.next() ? prs.getLong(1) : 4096L;
                            totalFileBytes = pages * pageSize;
                        }
                    }
                }
                long totalRows = 0L;
                List<long[]> counts = new ArrayList<>(allTables.size());
                try (Statement st = conn.createStatement()) {
                    for (String t : allTables) {
                        long cnt = 0L;
                        try (ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM " + t)) {
                            if (rs.next()) {
                                cnt = rs.getLong(1);
                            }
                        }
                        totalRows += cnt;
                        counts.add(new long[]{cnt});
                    }
                }
                for (int i = 0; i < allTables.size(); i++) {
                    long cnt = counts.get(i)[0];
                    long estBytes = totalRows > 0 ? Math.round((cnt * (double) totalFileBytes) / totalRows) : 0L;
                    out.add(new TableStorageStat(allTables.get(i), cnt, estBytes));
                }
            } else {
                Map<String, TableStorageStat> byName = new HashMap<>();
                String placeholders = String.join(",", java.util.Collections.nCopies(allTables.size(), "?"));
                String sql = "SELECT TABLE_NAME, TABLE_ROWS, COALESCE(DATA_LENGTH, 0) + COALESCE(INDEX_LENGTH, 0) AS total_bytes "
                        + "FROM information_schema.TABLES WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME IN (" + placeholders + ")";
                try (PreparedStatement ps = conn.prepareStatement(sql)) {
                    for (int i = 0; i < allTables.size(); i++) {
                        ps.setString(i + 1, allTables.get(i));
                    }
                    try (ResultSet rs = ps.executeQuery()) {
                        while (rs.next()) {
                            String tbl = rs.getString("TABLE_NAME");
                            byName.put(tbl, new TableStorageStat(
                                    tbl,
                                    Math.max(0L, rs.getLong("TABLE_ROWS")),
                                    Math.max(0L, rs.getLong("total_bytes"))
                            ));
                        }
                    }
                }
                for (String t : allTables) {
                    out.add(byName.getOrDefault(t, new TableStorageStat(t, 0L, 0L)));
                }
            }
            return out;
        });
    }

    private void flushPlayerSnapshots(Connection conn, boolean sqlite, List<PlayerSnapBatchItem> items) throws SQLException {
        String sql = sqlite
                ? "INSERT INTO " + tPlayerSnap + " (server_id, player_uuid, player_name, first_day, last_join_epoch, last_quit_epoch, "
                + "last_session_secs, total_sessions, total_playtime_mins, play_streak, last_quit_reason, last_quit_context, "
                + "last_world, last_ping_ms, client_brand, profile_flags, active_funnel, active_step, recent_quits, "
                + "gear_score, gear_high_count, gear_summary) "
                + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) "
                + "ON CONFLICT(server_id, player_uuid) DO UPDATE SET "
                + "player_name = CASE WHEN excluded.player_name <> '' THEN excluded.player_name ELSE player_name END, "
                + "first_day = CASE WHEN excluded.first_day <> 0 THEN excluded.first_day ELSE first_day END, "
                + "last_join_epoch = MAX(last_join_epoch, excluded.last_join_epoch), "
                + "last_quit_epoch = CASE WHEN excluded.last_quit_epoch > 0 THEN excluded.last_quit_epoch ELSE last_quit_epoch END, "
                + "last_session_secs = CASE WHEN excluded.last_quit_epoch > 0 THEN excluded.last_session_secs ELSE last_session_secs END, "
                + "total_sessions = MAX(total_sessions, excluded.total_sessions), "
                + "total_playtime_mins = MAX(total_playtime_mins, excluded.total_playtime_mins), "
                + "play_streak = MAX(1, excluded.play_streak), "
                + "last_quit_reason = CASE WHEN excluded.last_quit_epoch > 0 THEN excluded.last_quit_reason ELSE last_quit_reason END, "
                + "last_quit_context = CASE WHEN excluded.last_quit_epoch > 0 THEN excluded.last_quit_context ELSE last_quit_context END, "
                + "last_world = CASE WHEN excluded.last_world <> '' THEN excluded.last_world ELSE last_world END, "
                + "last_ping_ms = CASE WHEN excluded.last_quit_epoch > 0 THEN excluded.last_ping_ms ELSE last_ping_ms END, "
                + "client_brand = CASE WHEN excluded.client_brand <> '' THEN excluded.client_brand ELSE client_brand END, "
                + "profile_flags = (profile_flags | excluded.profile_flags), "
                + "active_funnel = excluded.active_funnel, "
                + "active_step = excluded.active_step, "
                + "recent_quits = CASE "
                + "  WHEN excluded.last_quit_epoch <= 0 OR excluded.recent_quits = '' THEN recent_quits "
                + "  WHEN recent_quits = '' THEN excluded.recent_quits "
                + "  WHEN INSTR(recent_quits, CAST(excluded.last_quit_epoch AS TEXT) || '|') = 1 THEN recent_quits "
                + "  ELSE SUBSTR(excluded.recent_quits || ';' || recent_quits, 1, 256) END, "
                + "gear_score = CASE WHEN excluded.gear_score > 0 OR excluded.gear_summary <> '' THEN excluded.gear_score ELSE gear_score END, "
                + "gear_high_count = CASE WHEN excluded.gear_score > 0 OR excluded.gear_summary <> '' THEN excluded.gear_high_count ELSE gear_high_count END, "
                + "gear_summary = CASE WHEN excluded.gear_summary <> '' OR excluded.gear_score > 0 THEN excluded.gear_summary ELSE gear_summary END"
                : "INSERT INTO " + tPlayerSnap + " (server_id, player_uuid, player_name, first_day, last_join_epoch, last_quit_epoch, "
                + "last_session_secs, total_sessions, total_playtime_mins, play_streak, last_quit_reason, last_quit_context, "
                + "last_world, last_ping_ms, client_brand, profile_flags, active_funnel, active_step, recent_quits, "
                + "gear_score, gear_high_count, gear_summary) "
                + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) "
                + "ON DUPLICATE KEY UPDATE "
                + "player_name = IF(VALUES(player_name) <> '', VALUES(player_name), player_name), "
                + "first_day = IF(VALUES(first_day) <> 0, VALUES(first_day), first_day), "
                + "last_join_epoch = GREATEST(last_join_epoch, VALUES(last_join_epoch)), "
                + "last_quit_epoch = IF(VALUES(last_quit_epoch) > 0, VALUES(last_quit_epoch), last_quit_epoch), "
                + "last_session_secs = IF(VALUES(last_quit_epoch) > 0, VALUES(last_session_secs), last_session_secs), "
                + "total_sessions = GREATEST(total_sessions, VALUES(total_sessions)), "
                + "total_playtime_mins = GREATEST(total_playtime_mins, VALUES(total_playtime_mins)), "
                + "play_streak = GREATEST(1, VALUES(play_streak)), "
                + "last_quit_reason = IF(VALUES(last_quit_epoch) > 0, VALUES(last_quit_reason), last_quit_reason), "
                + "last_quit_context = IF(VALUES(last_quit_epoch) > 0, VALUES(last_quit_context), last_quit_context), "
                + "last_world = IF(VALUES(last_world) <> '', VALUES(last_world), last_world), "
                + "last_ping_ms = IF(VALUES(last_quit_epoch) > 0, VALUES(last_ping_ms), last_ping_ms), "
                + "client_brand = IF(VALUES(client_brand) <> '', VALUES(client_brand), client_brand), "
                + "profile_flags = (profile_flags | VALUES(profile_flags)), "
                + "active_funnel = VALUES(active_funnel), "
                + "active_step = VALUES(active_step), "
                + "recent_quits = CASE "
                + "  WHEN VALUES(last_quit_epoch) <= 0 OR VALUES(recent_quits) = '' THEN recent_quits "
                + "  WHEN recent_quits = '' THEN VALUES(recent_quits) "
                + "  WHEN LOCATE(CONCAT(VALUES(last_quit_epoch), '|'), recent_quits) = 1 THEN recent_quits "
                + "  ELSE LEFT(CONCAT(VALUES(recent_quits), ';', recent_quits), 256) END, "
                + "gear_score = IF(VALUES(gear_score) > 0 OR VALUES(gear_summary) <> '', VALUES(gear_score), gear_score), "
                + "gear_high_count = IF(VALUES(gear_score) > 0 OR VALUES(gear_summary) <> '', VALUES(gear_high_count), gear_high_count), "
                + "gear_summary = IF(VALUES(gear_summary) <> '' OR VALUES(gear_score) > 0, VALUES(gear_summary), gear_summary)";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            for (PlayerSnapBatchItem item : items) {
                Counters.PlayerSnapData d = item.data();
                ps.setInt(1, item.serverId());
                ps.setString(2, truncate(item.playerUuid(), 36));
                ps.setString(3, truncate(d.playerName(), 32));
                ps.setInt(4, d.firstDay());
                ps.setLong(5, Math.max(0L, d.lastJoinEpoch()));
                ps.setLong(6, Math.max(0L, d.lastQuitEpoch()));
                ps.setInt(7, Math.max(0, d.lastSessionSecs()));
                ps.setInt(8, Math.max(0, d.totalSessions()));
                ps.setInt(9, Math.max(0, d.totalPlaytimeMins()));
                ps.setInt(10, Math.max(0, Math.min(65535, d.playStreak())));
                ps.setInt(11, Math.max(0, Math.min(255, d.lastQuitReason())));
                ps.setString(12, truncate(d.lastQuitContext(), 64));
                ps.setString(13, truncate(d.lastWorld(), 64));
                ps.setInt(14, Math.max(0, Math.min(65535, d.lastPingMs())));
                ps.setString(15, truncate(d.clientBrand(), 32));
                ps.setInt(16, d.profileFlags());
                ps.setString(17, truncate(d.activeFunnel(), 64));
                ps.setInt(18, Math.max(0, Math.min(255, d.activeStep())));
                ps.setString(19, truncate(d.recentQuits(), 256));
                ps.setInt(20, Math.max(0, Math.min(99_999, d.gearScore())));
                ps.setInt(21, Math.max(0, Math.min(65535, d.gearHighCount())));
                ps.setString(22, truncate(d.gearSummary(), 512));
                ps.addBatch();
            }
            ps.executeBatch();
        }
    }

    public CompletableFuture<List<PlayerSnapshotRow>> queryPlayerSnapshots(
            String playerNameOrUuid,
            Integer serverIdOrNull
    ) {
        String raw = playerNameOrUuid == null ? "" : playerNameOrUuid.trim();
        if (raw.isEmpty()) {
            return CompletableFuture.completedFuture(List.of());
        }
        String lower = raw.toLowerCase();
        return database.query("funnel-query-player-snap", conn -> {
            List<PlayerSnapshotRow> out = new ArrayList<>();
            StringBuilder sql = new StringBuilder(
                    "SELECT sd.name AS server_name, p.player_uuid, p.player_name, p.first_day, p.last_join_epoch, "
                    + "p.last_quit_epoch, p.last_session_secs, p.total_sessions, p.total_playtime_mins, "
                    + "p.play_streak, p.last_quit_reason, p.last_quit_context, p.last_world, p.last_ping_ms, "
                    + "p.client_brand, p.profile_flags, p.active_funnel, p.active_step, p.recent_quits, "
                    + "p.gear_score, p.gear_high_count, p.gear_summary "
                    + "FROM " + tPlayerSnap + " p "
                    + "JOIN " + tDict + " sd ON sd.id = p.server_id AND sd.kind = " + KIND_SERVER + " "
                    + "WHERE (LOWER(p.player_name) = ? OR p.player_uuid = ?)");
            if (serverIdOrNull != null) {
                sql.append(" AND p.server_id = ?");
            }
            sql.append(" ORDER BY CASE WHEN p.last_join_epoch >= p.last_quit_epoch "
                    + "THEN p.last_join_epoch ELSE p.last_quit_epoch END DESC LIMIT 12");
            try (PreparedStatement ps = conn.prepareStatement(sql.toString())) {
                ps.setString(1, lower);
                ps.setString(2, raw);
                if (serverIdOrNull != null) {
                    ps.setInt(3, serverIdOrNull);
                }
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        out.add(new PlayerSnapshotRow(
                                rs.getString("server_name"),
                                rs.getString("player_uuid"),
                                rs.getString("player_name"),
                                rs.getInt("first_day"),
                                rs.getLong("last_join_epoch"),
                                rs.getLong("last_quit_epoch"),
                                rs.getInt("last_session_secs"),
                                rs.getInt("total_sessions"),
                                rs.getInt("total_playtime_mins"),
                                rs.getInt("play_streak"),
                                rs.getInt("last_quit_reason"),
                                rs.getString("last_quit_context"),
                                rs.getString("last_world"),
                                rs.getInt("last_ping_ms"),
                                rs.getString("client_brand"),
                                rs.getInt("profile_flags"),
                                rs.getString("active_funnel"),
                                rs.getInt("active_step"),
                                rs.getString("recent_quits"),
                                rs.getInt("gear_score"),
                                rs.getInt("gear_high_count"),
                                rs.getString("gear_summary")
                        ));
                    }
                }
            }
            return out;
        });
    }

    private static String truncate(String s, int maxLen) {
        if (s == null) {
            return "";
        }
        return s.length() <= maxLen ? s : s.substring(0, maxLen);
    }
}
