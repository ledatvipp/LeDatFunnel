package com.ledat.funnel.service;

import com.ledat.funnel.core.FunnelConfig.CompiledConfig;
import com.ledat.funnel.storage.FunnelRepository;
import org.bukkit.plugin.Plugin;
import vn.ledat.platform.api.LeDatPlatformApi;
import vn.ledat.platform.api.executor.ManagedExecutorService.ExecutorHandle;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;

/**
 * Generates the Grafana provisioning pack ({@code readonly-user.sql}, {@code datasource.yml},
 * {@code ledatfunnel-dashboard.json}) off the main thread using atomic file replacement.
 * Never reads or writes database passwords.
 */
public final class GrafanaExporter {

    private static final List<TemplateSpec> TEMPLATES = List.of(
            new TemplateSpec("grafana/readonly-user.sql.tmpl", "readonly-user.sql"),
            new TemplateSpec("grafana/datasource.yml.tmpl", "datasource.yml"),
            new TemplateSpec("grafana/ledatfunnel-dashboard.json.tmpl", "ledatfunnel-dashboard.json")
    );

    private record TemplateSpec(String resourcePath, String outputFileName) {
    }

    private final Plugin plugin;
    private final ExecutorHandle executor;
    private final Supplier<CompiledConfig> configSupplier;
    private final FunnelRepository repository;

    public GrafanaExporter(
            Plugin plugin,
            LeDatPlatformApi platform,
            TrackingService tracking,
            FunnelRepository repository
    ) {
        this(plugin, platform.executors().single(plugin, "grafana-export"), tracking::config, repository);
    }

    public GrafanaExporter(
            Plugin plugin,
            ExecutorHandle executor,
            Supplier<CompiledConfig> configSupplier,
            FunnelRepository repository
    ) {
        this.plugin = plugin;
        this.executor = executor;
        this.configSupplier = configSupplier;
        this.repository = repository;
    }

    public CompletableFuture<Integer> exportAll() {
        Path outDir = plugin.getDataFolder().toPath().resolve("grafana");
        return executor.supplyAsync("export-grafana-pack", () -> exportTo(outDir));
    }

    public int exportTo(Path outDir) {
        try {
            Files.createDirectories(outDir);
            Map<String, String> vars = buildVariables();
            int written = 0;
            for (TemplateSpec spec : TEMPLATES) {
                String template = loadResource(spec.resourcePath());
                String rendered = renderTemplate(template, vars);
                writeAtomic(outDir.resolve(spec.outputFileName()), rendered);
                written++;
            }
            return written;
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to export Grafana pack: " + ex.getMessage(), ex);
        }
    }

    public Map<String, String> buildVariables() {
        CompiledConfig cfg = configSupplier.get();
        int tzOffsetSec = cfg.timezone().getRules().getOffset(Instant.now()).getTotalSeconds();
        return Map.ofEntries(
                Map.entry("t_dict", repository.tableDict()),
                Map.entry("t_funnel_day", repository.tableFunnelDay()),
                Map.entry("t_cohort_day", repository.tableCohortDay()),
                Map.entry("t_quit_day", repository.tableQuitDay()),
                Map.entry("t_heat", repository.tableHeat()),
                Map.entry("t_feature_day", repository.tableFeatureDay()),
                Map.entry("t_econ_day", repository.tableEconDay()),
                Map.entry("t_segment_day", repository.tableSegmentDay()),
                Map.entry("tz", String.valueOf(tzOffsetSec)),
                Map.entry("mysql_host", sanitizeHost(cfg.grafanaMysqlHost())),
                Map.entry("grafana_host", sanitizeHost(cfg.grafanaHost()))
        );
    }

    public static String renderTemplate(String template, Map<String, String> vars) {
        String result = template;
        for (Map.Entry<String, String> entry : vars.entrySet()) {
            result = result.replace("{" + entry.getKey() + "}", entry.getValue());
        }
        return result;
    }

    private String loadResource(String path) throws IOException {
        try (InputStream in = GrafanaExporter.class.getClassLoader().getResourceAsStream(path)) {
            if (in == null) {
                throw new IOException("Missing bundled template resource: " + path);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static void writeAtomic(Path target, String content) throws IOException {
        Path tmp = target.resolveSibling(target.getFileName() + ".tmp");
        Files.writeString(tmp, content, StandardCharsets.UTF_8);
        try {
            Files.move(tmp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException ignored) {
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static String sanitizeHost(String raw) {
        if (raw == null || raw.isBlank()) {
            return "127.0.0.1";
        }
        return raw.trim().replaceAll("[^a-zA-Z0-9._:-]", "");
    }
}
