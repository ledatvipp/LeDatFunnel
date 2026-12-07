package com.ledat.funnel.storage;

import com.ledat.funnel.core.FunnelConfig.DatabaseConfig;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import com.zaxxer.hikari.HikariPoolMXBean;
import org.bukkit.plugin.Plugin;
import vn.ledat.platform.api.LeDatPlatformApi;
import vn.ledat.platform.api.database.DatabaseProvider;
import vn.ledat.platform.api.database.StorageMode;
import vn.ledat.platform.api.executor.ManagedExecutorService.ExecutorHandle;

import java.io.File;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Dedicated Shared MySQL provider backed by a lightweight HikariCP pool configured in {@code config.yml},
 * allowing all cluster servers to stream analytics into one centralized MySQL database while keeping
 * LeDatPlatform's local SQLite untouched for other plugins.
 */
public final class DedicatedMysqlDatabaseProvider implements DatabaseProvider {

    private final DatabaseConfig cfg;
    private final Plugin plugin;
    private final HikariDataSource dataSource;
    private final ExecutorHandle executorHandle;

    private final AtomicLong submitted = new AtomicLong();
    private final AtomicLong completed = new AtomicLong();
    private final AtomicLong failed = new AtomicLong();
    private final AtomicLong slow = new AtomicLong();
    private volatile String lastError = "";
    private volatile boolean closed;

    public DedicatedMysqlDatabaseProvider(Plugin plugin, LeDatPlatformApi platform, DatabaseConfig cfg) {
        this.plugin = plugin;
        this.cfg = cfg;

        HikariConfig hc = new HikariConfig();
        hc.setPoolName("LeDatFunnel-MySQL");
        String jdbcUrl = "jdbc:mysql://" + cfg.host() + ":" + cfg.port() + "/" + cfg.database()
                + "?useSSL=false&allowPublicKeyRetrieval=true&characterEncoding=utf8&useUnicode=true"
                + "&rewriteBatchedStatements=true&serverTimezone=UTC";
        hc.setJdbcUrl(jdbcUrl);
        hc.setUsername(cfg.username());
        hc.setPassword(cfg.password());
        hc.setMaximumPoolSize(Math.max(1, cfg.poolSize()));
        hc.setMinimumIdle(1);
        hc.setConnectionTimeout(5_000L);
        hc.setIdleTimeout(300_000L);
        hc.setMaxLifetime(1_200_000L);
        hc.setKeepaliveTime(60_000L);
        hc.addDataSourceProperty("cachePrepStmts", "true");
        hc.addDataSourceProperty("prepStmtCacheSize", "128");
        hc.addDataSourceProperty("prepStmtCacheSqlLimit", "1024");

        this.dataSource = new HikariDataSource(hc);
        this.executorHandle = platform.executors().fixed(plugin, "funnel-sql", 2, 128);
    }

    @Override
    public StorageMode mode() {
        return StorageMode.SHARED_MYSQL;
    }

    @Override
    public boolean enabled() {
        return !closed && !dataSource.isClosed();
    }

    @Override
    public boolean healthy() {
        return enabled() && lastError.isEmpty();
    }

    @Override
    public String status() {
        return enabled() ? (healthy() ? "CONNECTED" : "DEGRADED") : "CLOSED";
    }

    @Override
    public String lastError() {
        return lastError;
    }

    @Override
    public String tableName(String pluginId, String baseName) {
        String prefix = cfg.tablePrefix() == null ? "" : cfg.tablePrefix();
        return prefix + baseName;
    }

    @Override
    public Connection borrowConnection(String owner) throws SQLException {
        return dataSource.getConnection();
    }

    @Override
    public <T> CompletableFuture<T> query(String taskName, SqlFunction<T> fn) {
        submitted.incrementAndGet();
        return CompletableFuture.supplyAsync(() -> {
            long start = System.currentTimeMillis();
            try (Connection conn = borrowConnection(taskName)) {
                T result = fn.apply(conn);
                lastError = "";
                completed.incrementAndGet();
                if (System.currentTimeMillis() - start > 500L) {
                    slow.incrementAndGet();
                }
                return result;
            } catch (Exception ex) {
                failed.incrementAndGet();
                lastError = ex.getMessage() != null ? ex.getMessage() : ex.getClass().getSimpleName();
                throw new CompletionException(ex);
            }
        }, executorHandle.executor());
    }

    @Override
    public CompletableFuture<Void> execute(String taskName, SqlConsumer consumer) {
        return query(taskName, conn -> {
            consumer.accept(conn);
            return null;
        });
    }

    @Override
    public CompletableFuture<Void> transaction(String taskName, SqlConsumer consumer) {
        submitted.incrementAndGet();
        return CompletableFuture.runAsync(() -> {
            long start = System.currentTimeMillis();
            try (Connection conn = borrowConnection(taskName)) {
                boolean prevAuto = conn.getAutoCommit();
                conn.setAutoCommit(false);
                try {
                    consumer.accept(conn);
                    conn.commit();
                    lastError = "";
                    completed.incrementAndGet();
                    if (System.currentTimeMillis() - start > 500L) {
                        slow.incrementAndGet();
                    }
                } catch (Exception txEx) {
                    try {
                        conn.rollback();
                    } catch (SQLException ignored) {
                    }
                    throw txEx;
                } finally {
                    try {
                        conn.setAutoCommit(prevAuto);
                    } catch (SQLException ignored) {
                    }
                }
            } catch (Exception ex) {
                failed.incrementAndGet();
                lastError = ex.getMessage() != null ? ex.getMessage() : ex.getClass().getSimpleName();
                throw new CompletionException(ex);
            }
        }, executorHandle.executor());
    }

    @Override
    public Optional<YamlStore> yamlStore(String name) {
        return Optional.empty();
    }

    @Override
    public File storageFolder(Plugin p) {
        return p != null ? p.getDataFolder() : plugin.getDataFolder();
    }

    @Override
    public Optional<YamlStore> yamlStore(Plugin p, String name) {
        return Optional.empty();
    }

    @Override
    public Optional<SqliteStore> sqliteStore(Plugin p, String name) {
        return Optional.empty();
    }

    @Override
    public Map<String, StorageUnit> storageUnits() {
        return Map.of();
    }

    @Override
    public CompletableFuture<Void> flush(Plugin p) {
        return CompletableFuture.completedFuture(null);
    }

    @Override
    public CompletableFuture<Void> flushAll() {
        return CompletableFuture.completedFuture(null);
    }

    @Override
    public void closePlugin(String pluginName) {
    }

    @Override
    public DatabaseStats stats() {
        HikariPoolMXBean mx = dataSource.getHikariPoolMXBean();
        int active = mx != null ? mx.getActiveConnections() : 0;
        int idle = mx != null ? mx.getIdleConnections() : 0;
        int waiting = mx != null ? mx.getThreadsAwaitingConnection() : 0;
        return new DatabaseStats(
                StorageMode.SHARED_MYSQL,
                enabled(),
                healthy(),
                active,
                idle,
                waiting,
                0,
                cfg.poolSize(),
                submitted.get(),
                completed.get(),
                failed.get(),
                0L,
                slow.get(),
                0,
                0,
                cfg.host() + ":" + cfg.port() + "/" + cfg.database(),
                lastError
        );
    }

    @Override
    public void reload() {
    }

    @Override
    public void healthCheck() {
    }

    @Override
    public void close() {
        closed = true;
        executorHandle.shutdown();
        dataSource.close();
    }
}
