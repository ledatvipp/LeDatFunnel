package com.ledat.funnel.service;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.ledat.funnel.core.FunnelConfig;
import com.ledat.funnel.core.FunnelConfig.CompiledConfig;
import com.ledat.funnel.storage.FunnelRepository;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import vn.ledat.platform.api.database.DatabaseProvider;
import vn.ledat.platform.api.database.StorageMode;
import vn.ledat.platform.api.executor.ManagedExecutorService.ExecutorHandle;
import vn.ledat.platform.api.executor.ManagedExecutorService.ExecutorStats;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GrafanaExporterTest {

    @Test
    void exportsValidTemplatesAtomicallyWithoutSecrets(@TempDir Path tempDir) throws Exception {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.set("server-id", "boxpvp");
        yaml.set("timezone", "Asia/Ho_Chi_Minh");
        yaml.set("grafana.mysql-host", "10.0.0.5");
        yaml.set("grafana.grafana-host", "10.0.0.6");
        CompiledConfig cfg = FunnelConfig.compile(yaml).config();

        FunnelRepository repo = new FunnelRepository(new StubDatabaseProvider());
        GrafanaExporter exporter = new GrafanaExporter(null, new DirectExecutorHandle(), () -> cfg, repo);

        int count = exporter.exportTo(tempDir);
        assertEquals(3, count);

        String sql = Files.readString(tempDir.resolve("readonly-user.sql"));
        String ds = Files.readString(tempDir.resolve("datasource.yml"));
        String json = Files.readString(tempDir.resolve("ledatfunnel-dashboard.json"));

        assertTrue(sql.contains("'funnel_ro'@'10.0.0.6'"));
        assertTrue(sql.contains("GRANT SELECT ON ledat_ledatfunnel_fn_funnel_day"));
        assertTrue(sql.contains("GRANT SELECT ON ledat_ledatfunnel_fn_feature_day"));
        assertTrue(sql.contains("GRANT SELECT ON ledat_ledatfunnel_fn_econ_day"));
        assertTrue(sql.contains("GRANT SELECT ON ledat_ledatfunnel_fn_segment_day"));
        assertFalse(sql.contains("{t_"));
        assertFalse(sql.contains("{grafana_host}"));

        assertTrue(ds.contains("url: 10.0.0.5:3306"));
        assertTrue(ds.contains("password: \"\""));
        assertFalse(ds.contains("{mysql_host}"));

        JsonObject parsed = JsonParser.parseString(json).getAsJsonObject();
        assertEquals("ledatfunnel-v6", parsed.get("uid").getAsString());
        assertTrue(json.contains("ledat_ledatfunnel_fn_feature_day"));
        assertTrue(json.contains("ledat_ledatfunnel_fn_econ_day"));
        assertTrue(json.contains("ledat_ledatfunnel_fn_segment_day"));
        assertFalse(json.contains("{t_"));
        assertFalse(json.contains("{tz}"));
        assertTrue(json.contains("+ 25200"));
    }

    private static final class DirectExecutorHandle implements ExecutorHandle {
        @Override public String key() { return "test"; }
        @Override public String pluginName() { return "LeDatFunnel"; }
        @Override public String name() { return "test"; }
        @Override public ExecutorService executor() { return null; }
        @Override public <T> CompletableFuture<T> supplyAsync(String operation, Supplier<T> supplier) {
            return CompletableFuture.completedFuture(supplier.get());
        }
        @Override public ExecutorStats stats() {
            return new ExecutorStats("test", "LeDatFunnel", "test", false, 1, 0, 0, 0, 0, 0, 0, false, null);
        }
        @Override public void shutdown() { }
    }

    private static final class StubDatabaseProvider implements DatabaseProvider {
        @Override public StorageMode mode() { return StorageMode.MYSQL; }
        @Override public boolean enabled() { return true; }
        @Override public boolean healthy() { return true; }
        @Override public String status() { return "OK"; }
        @Override public String lastError() { return ""; }
        @Override public String tableName(String pluginId, String localName) { return "ledat_" + pluginId + "_" + localName; }
        @Override public Connection borrowConnection(String requester) { throw new UnsupportedOperationException(); }
        @Override public <T> CompletableFuture<T> query(String requester, SqlFunction<T> function) { throw new UnsupportedOperationException(); }
        @Override public CompletableFuture<Void> execute(String requester, SqlConsumer consumer) { throw new UnsupportedOperationException(); }
        @Override public CompletableFuture<Void> transaction(String requester, SqlConsumer consumer) { throw new UnsupportedOperationException(); }
        @Override public Optional<YamlStore> yamlStore(String pluginId) { return Optional.empty(); }
        @Override public File storageFolder(Plugin owner) { return new File("."); }
        @Override public Optional<YamlStore> yamlStore(Plugin owner, String storeName) { return Optional.empty(); }
        @Override public Optional<SqliteStore> sqliteStore(Plugin owner, String databaseName) { return Optional.empty(); }
        @Override public Map<String, StorageUnit> storageUnits() { return Map.of(); }
        @Override public CompletableFuture<Void> flush(Plugin owner) { return CompletableFuture.completedFuture(null); }
        @Override public CompletableFuture<Void> flushAll() { return CompletableFuture.completedFuture(null); }
        @Override public void closePlugin(String pluginId) { }
        @Override public DatabaseStats stats() {
            return new DatabaseStats(StorageMode.MYSQL, true, true, 0, 0, 0, 0, 1, 0, 0, 0, 0, 0, "");
        }
        @Override public void reload() { }
        @Override public void healthCheck() { }
        @Override public void close() { }
    }
}
