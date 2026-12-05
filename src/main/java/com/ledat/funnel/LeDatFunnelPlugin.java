package com.ledat.funnel;

import com.ledat.funnel.api.FunnelApi;
import com.ledat.funnel.command.FunnelCommand;
import com.ledat.funnel.core.Counters;
import com.ledat.funnel.core.FeatureRegistry;
import com.ledat.funnel.core.FunnelConfig;
import com.ledat.funnel.core.FunnelConfig.CompileResult;
import com.ledat.funnel.core.FunnelConfig.CompiledConfig;
import com.ledat.funnel.gui.FunnelMenus;
import com.ledat.funnel.hook.HookManager;
import com.ledat.funnel.listener.CommandTriggerListener;
import com.ledat.funnel.listener.GameplayTriggerListener;
import com.ledat.funnel.listener.SessionListener;
import com.ledat.funnel.model.FeatureKind;
import com.ledat.funnel.service.FlushService;
import com.ledat.funnel.service.GrafanaExporter;
import com.ledat.funnel.service.MaintenanceService;
import com.ledat.funnel.service.ReportService;
import com.ledat.funnel.service.TrackingService;
import com.ledat.funnel.storage.FunnelRepository;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.java.JavaPlugin;
import vn.ledat.platform.api.LeDatPlatformApi;
import vn.ledat.platform.api.LeDatPlatformProvider;
import vn.ledat.platform.api.scheduler.LeDatScheduler;

import java.util.concurrent.TimeUnit;

/**
 * Bootstrap and lifecycle coordinator for LeDatFunnel.
 */
public final class LeDatFunnelPlugin extends JavaPlugin implements FunnelApi {

    private static final int CONFIG_VERSION = 2;

    private LeDatPlatformApi platform;
    private TrackingService trackingService;
    private FlushService flushService;
    private MaintenanceService maintenanceService;
    private FunnelMenus funnelMenus;

    @Override
    public void onEnable() {
        platform = LeDatPlatformProvider.get();
        platform.configs().ensureMainConfig(this, CONFIG_VERSION);
        platform.languages().registerPlugin(this);
        platform.languages().reload(this);

        CompileResult compiled = FunnelConfig.compile(getConfig());
        for (String warning : compiled.warnings()) {
            getLogger().warning("[config] " + warning);
        }
        if (!compiled.isValid()) {
            for (String error : compiled.errors()) {
                getLogger().severe("[config] " + error);
            }
            getLogger().severe("Invalid LeDatFunnel configuration; disabling plugin.");
            getServer().getPluginManager().disablePlugin(this);
            return;
        }

        if (!platform.database().mode().sql()) {
            getLogger().severe("LeDatFunnel requires SQL storage mode (MYSQL, SHARED_MYSQL, or SQLITE), found "
                    + platform.database().mode() + "; disabling plugin.");
            getServer().getPluginManager().disablePlugin(this);
            return;
        }

        CompiledConfig cfg = compiled.config();
        Counters counters = new Counters(cfg.maxCellsPerWorldPerDay(), cfg.maxFeaturesPerDay(), cfg.maxUnknownCommandsPerDay());
        FunnelRepository repository = new FunnelRepository(platform.database());
        trackingService = new TrackingService(this, cfg, counters);
        flushService = new FlushService(this, trackingService, repository);
        maintenanceService = new MaintenanceService(this, platform, trackingService, repository);
        ReportService reportService = new ReportService(trackingService, repository);
        funnelMenus = new FunnelMenus(this, platform, trackingService, reportService);
        GrafanaExporter grafanaExporter = new GrafanaExporter(this, platform, trackingService, repository);

        HookManager hookManager = new HookManager(this, platform, trackingService);
        trackingService.setHookManager(hookManager);
        hookManager.installAll();

        repository.migrate()
                .thenCompose(ignored -> flushService.initDictionary())
                .exceptionally(error -> {
                    getLogger().severe("Failed to migrate/initialize LeDatFunnel SQL schema: " + error.getMessage());
                    return null;
                });

        if (cfg.grafanaExportOnEnable()) {
            grafanaExporter.exportAll().exceptionally(error -> {
                getLogger().warning("Could not export Grafana pack on enable: " + error.getMessage());
                return 0;
            });
        }

        PluginManager pm = getServer().getPluginManager();
        pm.registerEvents(new SessionListener(trackingService, reportService), this);
        pm.registerEvents(new GameplayTriggerListener(trackingService), this);
        pm.registerEvents(new CommandTriggerListener(trackingService), this);

        new FunnelCommand(this, platform, trackingService, flushService, repository, reportService, funnelMenus, grafanaExporter, hookManager).register();
        Bukkit.getServicesManager().register(FunnelApi.class, this, this, ServicePriority.Normal);

        LeDatScheduler.ScopedScheduler scheduler = platform.scheduler().scoped(this);
        long sampleTicks = cfg.heatmapSampleSeconds() * 20L;
        scheduler.runGlobalRepeating(trackingService::tickSampler, sampleTicks, sampleTicks);

        long flushTicks = cfg.flushSeconds() * 20L;
        scheduler.runAsyncRepeating("funnel-flush", () -> flushService.flushNow(), flushTicks, flushTicks);

        long maintenanceTicks = 24L * 60L * 60L * 20L;
        scheduler.runAsyncRepeating("funnel-maintenance", maintenanceService::runCleanup, 1200L, maintenanceTicks);

        for (Player online : Bukkit.getOnlinePlayers()) {
            trackingService.handleJoin(online, true);
        }
    }

    @Override
    public void onDisable() {
        if (platform == null) {
            return;
        }
        try {
            if (trackingService != null) {
                trackingService.shutdownOnlineSessions();
            }
            if (flushService != null) {
                flushService.flushNow().get(5, TimeUnit.SECONDS);
            }
            platform.database().flush(this).get(5, TimeUnit.SECONDS);
        } catch (Exception error) {
            getLogger().warning("Could not complete shutdown flush cleanly: " + error.getMessage());
        }
        if (funnelMenus != null) {
            funnelMenus.shutdown();
        }
        Bukkit.getServicesManager().unregisterAll(this);
        platform.commands().unregisterPlugin(this);
        platform.hooks().unregisterPlugin(this);
        platform.guis().cleanup(this);
        platform.dialogs().cleanup(this);
        platform.forms().cleanup(this);
        platform.languages().unregisterPlugin(this);
        platform.executors().shutdown(this);
        platform.scheduler().cancelAll(this);
        platform.database().closePlugin(getName());
    }

    @Override
    public boolean step(Player player, String funnelKey, int step) {
        if (trackingService == null || player == null || funnelKey == null) {
            return false;
        }
        return trackingService.recordStep(player, funnelKey, step, null);
    }

    @Override
    public boolean isTracked(String funnelKey) {
        return trackingService != null && funnelKey != null && trackingService.isTrackedFunnel(funnelKey);
    }

    @Override
    public boolean feature(Player player, String featureKey) {
        if (trackingService == null || player == null || featureKey == null) {
            return false;
        }
        return trackingService.recordFeature(
                player, featureKey, FeatureKind.ADOPTION, FeatureRegistry.defaultDisplayName(featureKey));
    }

    @Override
    public boolean friction(Player player, String frictionKey) {
        if (trackingService == null || player == null || frictionKey == null) {
            return false;
        }
        String normalized = frictionKey.startsWith("friction:") ? frictionKey : "friction:" + frictionKey;
        return trackingService.recordFeature(
                player, normalized, FeatureKind.FRICTION, FeatureRegistry.defaultDisplayName(normalized));
    }
}
