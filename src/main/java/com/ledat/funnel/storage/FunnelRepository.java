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

    public record ResolvedBatch(
            List<FunnelBatchItem> funnels,
            List<CohortBatchItem> cohorts,
            List<QuitBatchItem> quits,
            List<HeatBatchItem> heats,
            List<FeatureBatchItem> features
    ) {
        public ResolvedBatch(
                List<FunnelBatchItem> funnels,
                List<CohortBatchItem> cohorts,
                List<QuitBatchItem> quits,
                List<HeatBatchItem> heats
        ) {
            this(funnels, cohorts, quits, heats, List.of());
        }

        public boolean isEmpty() {
            return funnels.isEmpty() && cohorts.isEmpty() && quits.isEmpty()
                    && heats.isEmpty() && features.isEmpty();
        }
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

    public record ChurnQueryResult(
            long totalQuits,
            Map<DurationBucket, Long> byBucket,
            Map<QuitReasonCode, Long> byReason,
            CohortReport cohort
    ) {
    }

    public record RawHotspot(int cx, int cz, long hits) {
    }

    private final DatabaseProvider database;
    private final String tDict;
    private final String tFunnelDay;
    private final String tCohortDay;
    private final String tQuitDay;
    private final String tHeat;
    private final String tFeatureDay;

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
                            + "PRIMARY KEY (funnel_id, day, step))");
                    st.execute("CREATE TABLE IF NOT EXISTS " + tCohortDay + " ("
                            + "server_id INTEGER NOT NULL,"
                            + "day INTEGER NOT NULL,"
                            + "new_players INTEGER NOT NULL DEFAULT 0,"
                            + "d1_returned INTEGER NOT NULL DEFAULT 0,"
                            + "d3_returned INTEGER NOT NULL DEFAULT 0,"
                            + "d7_returned INTEGER NOT NULL DEFAULT 0,"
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
                } else {
                    st.execute("CREATE TABLE IF NOT EXISTS " + tDict + " ("
                            + "id SMALLINT UNSIGNED NOT NULL AUTO_INCREMENT PRIMARY KEY,"
                            + "kind TINYINT UNSIGNED NOT NULL,"
                            + "name VARCHAR(96) NOT NULL,"
                            + "flags SMALLINT UNSIGNED NOT NULL DEFAULT 0,"
                            + "meta VARCHAR(2048) NOT NULL DEFAULT '',"
                            + "UNIQUE KEY uk_kind_name (kind, name))");
                    st.execute("CREATE TABLE IF NOT EXISTS " + tFunnelDay + " ("
                            + "funnel_id SMALLINT UNSIGNED NOT NULL,"
                            + "day MEDIUMINT UNSIGNED NOT NULL,"
                            + "step TINYINT UNSIGNED NOT NULL,"
                            + "reached INT UNSIGNED NOT NULL DEFAULT 0,"
                            + "timed INT UNSIGNED NOT NULL DEFAULT 0,"
                            + "sum_secs BIGINT UNSIGNED NOT NULL DEFAULT 0,"
                            + "quit_here INT UNSIGNED NOT NULL DEFAULT 0,"
                            + "PRIMARY KEY (funnel_id, day, step))");
                    st.execute("CREATE TABLE IF NOT EXISTS " + tCohortDay + " ("
                            + "server_id SMALLINT UNSIGNED NOT NULL,"
                            + "day MEDIUMINT UNSIGNED NOT NULL,"
                            + "new_players INT UNSIGNED NOT NULL DEFAULT 0,"
                            + "d1_returned INT UNSIGNED NOT NULL DEFAULT 0,"
                            + "d3_returned INT UNSIGNED NOT NULL DEFAULT 0,"
                            + "d7_returned INT UNSIGNED NOT NULL DEFAULT 0,"
                            + "m5_moved_spawn INT UNSIGNED NOT NULL DEFAULT 0,"
                            + "m5_engaged INT UNSIGNED NOT NULL DEFAULT 0,"
                            + "m5_used_cmd_gui INT UNSIGNED NOT NULL DEFAULT 0,"
                            + "m5_early_death INT UNSIGNED NOT NULL DEFAULT 0,"
                            + "PRIMARY KEY (server_id, day))");
                    st.execute("CREATE TABLE IF NOT EXISTS " + tQuitDay + " ("
                            + "server_id SMALLINT UNSIGNED NOT NULL,"
                            + "day MEDIUMINT UNSIGNED NOT NULL,"
                            + "segment TINYINT UNSIGNED NOT NULL,"
                            + "dur_bucket TINYINT UNSIGNED NOT NULL,"
                            + "reason TINYINT UNSIGNED NOT NULL,"
                            + "quits INT UNSIGNED NOT NULL DEFAULT 0,"
                            + "PRIMARY KEY (server_id, day, segment, dur_bucket, reason))");
                    st.execute("CREATE TABLE IF NOT EXISTS " + tHeat + " ("
                            + "world_id SMALLINT UNSIGNED NOT NULL,"
                            + "day MEDIUMINT UNSIGNED NOT NULL,"
                            + "kind TINYINT UNSIGNED NOT NULL,"
                            + "cx SMALLINT NOT NULL,"
                            + "cz SMALLINT NOT NULL,"
                            + "hits INT UNSIGNED NOT NULL DEFAULT 0,"
                            + "PRIMARY KEY (world_id, day, kind, cx, cz))");
                    st.execute("CREATE TABLE IF NOT EXISTS " + tFeatureDay + " ("
                            + "server_id SMALLINT UNSIGNED NOT NULL,"
                            + "day MEDIUMINT UNSIGNED NOT NULL,"
                            + "feature_id SMALLINT UNSIGNED NOT NULL,"
                            + "segment TINYINT UNSIGNED NOT NULL,"
                            + "uses INT UNSIGNED NOT NULL DEFAULT 0,"
                            + "unique_users INT UNSIGNED NOT NULL DEFAULT 0,"
                            + "PRIMARY KEY (server_id, day, feature_id, segment))");
                }
            }
        });
    }

    public CompletableFuture<DictEntry> upsertDict(int kind, String name, int flags, String meta) {
        boolean sqlite = isSqlite();
        String safeMeta = truncate(meta, 2048);
        String safeName = truncate(name, 96);
        return database.query("funnel-upsert-dict", conn -> {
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
        });
    }

    private void flushFunnelSteps(Connection conn, boolean sqlite, List<FunnelBatchItem> items) throws SQLException {
        String sql = sqlite
                ? "INSERT INTO " + tFunnelDay + " (funnel_id, day, step, reached, timed, sum_secs, quit_here) VALUES (?, ?, ?, ?, ?, ?, ?) "
                + "ON CONFLICT(funnel_id, day, step) DO UPDATE SET "
                + "reached = reached + excluded.reached, timed = timed + excluded.timed, "
                + "sum_secs = sum_secs + excluded.sum_secs, quit_here = quit_here + excluded.quit_here"
                : "INSERT INTO " + tFunnelDay + " (funnel_id, day, step, reached, timed, sum_secs, quit_here) VALUES (?, ?, ?, ?, ?, ?, ?) "
                + "ON DUPLICATE KEY UPDATE "
                + "reached = reached + VALUES(reached), timed = timed + VALUES(timed), "
                + "sum_secs = sum_secs + VALUES(sum_secs), quit_here = quit_here + VALUES(quit_here)";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            for (FunnelBatchItem item : items) {
                ps.setInt(1, item.funnelId());
                ps.setInt(2, item.day());
                ps.setInt(3, item.step());
                ps.setLong(4, item.delta().reached());
                ps.setLong(5, item.delta().timed());
                ps.setLong(6, item.delta().sumSecs());
                ps.setLong(7, item.delta().quitHere());
                ps.addBatch();
            }
            ps.executeBatch();
        }
    }

    private void flushCohorts(Connection conn, boolean sqlite, List<CohortBatchItem> items) throws SQLException {
        String sql = sqlite
                ? "INSERT INTO " + tCohortDay + " (server_id, day, new_players, d1_returned, d3_returned, d7_returned, "
                + "m5_moved_spawn, m5_engaged, m5_used_cmd_gui, m5_early_death) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?) "
                + "ON CONFLICT(server_id, day) DO UPDATE SET "
                + "new_players = new_players + excluded.new_players, d1_returned = d1_returned + excluded.d1_returned, "
                + "d3_returned = d3_returned + excluded.d3_returned, d7_returned = d7_returned + excluded.d7_returned, "
                + "m5_moved_spawn = m5_moved_spawn + excluded.m5_moved_spawn, m5_engaged = m5_engaged + excluded.m5_engaged, "
                + "m5_used_cmd_gui = m5_used_cmd_gui + excluded.m5_used_cmd_gui, m5_early_death = m5_early_death + excluded.m5_early_death"
                : "INSERT INTO " + tCohortDay + " (server_id, day, new_players, d1_returned, d3_returned, d7_returned, "
                + "m5_moved_spawn, m5_engaged, m5_used_cmd_gui, m5_early_death) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?) "
                + "ON DUPLICATE KEY UPDATE "
                + "new_players = new_players + VALUES(new_players), d1_returned = d1_returned + VALUES(d1_returned), "
                + "d3_returned = d3_returned + VALUES(d3_returned), d7_returned = d7_returned + VALUES(d7_returned), "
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
                ps.setLong(7, d.m5MovedSpawn());
                ps.setLong(8, d.m5Engaged());
                ps.setLong(9, d.m5UsedCmdGui());
                ps.setLong(10, d.m5EarlyDeath());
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

    public CompletableFuture<Map<Integer, FunnelRules.StepAggregate>> queryFunnelAggregates(
            int funnelId, int fromDay, int toDay) {
        return database.query("funnel-query-steps", conn -> {
            Map<Integer, FunnelRules.StepAggregate> out = new HashMap<>();
            String sql = "SELECT step, SUM(reached) AS reached, SUM(timed) AS timed, "
                    + "SUM(sum_secs) AS sum_secs, SUM(quit_here) AS quit_here "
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
                                rs.getLong("quit_here")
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
                    + "SUM(d7_returned) AS d7, SUM(m5_moved_spawn) AS m5m, SUM(m5_engaged) AS m5e, "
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

    private static String truncate(String s, int maxLen) {
        if (s == null) {
            return "";
        }
        return s.length() <= maxLen ? s : s.substring(0, maxLen);
    }
}
