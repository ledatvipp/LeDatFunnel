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
import com.ledat.funnel.service.FoliaBridge;
import com.ledat.funnel.service.GrafanaExporter;
import com.ledat.funnel.service.MaintenanceService;
import com.ledat.funnel.service.ReportService;
import com.ledat.funnel.service.TrackingService;
import com.ledat.funnel.service.WorldMapScanner;
import com.ledat.funnel.storage.DedicatedMysqlDatabaseProvider;
import com.ledat.funnel.storage.FunnelRepository;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.world.WorldLoadEvent;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.java.JavaPlugin;
import vn.ledat.platform.api.LeDatPlatformApi;
import vn.ledat.platform.api.LeDatPlatformProvider;
import vn.ledat.platform.api.database.DatabaseProvider;

import java.io.File;
import java.util.concurrent.TimeUnit;

/**
 * Bootstrap and lifecycle coordinator for LeDatFunnel.
 */
public final class LeDatFunnelPlugin extends JavaPlugin implements FunnelApi {

    private static final int CONFIG_VERSION = 7;

    private HookManager hookManager;
    private LeDatPlatformApi platform;
    private FoliaBridge foliaBridge;
    private DatabaseProvider activeDatabase;
    private boolean ownsDedicatedDatabase;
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

        CompiledConfig cfg = compiled.config();
        if (cfg.database().enabled()) {
            try {
                activeDatabase = new DedicatedMysqlDatabaseProvider(this, platform, cfg.database());
                ownsDedicatedDatabase = true;
                getLogger().info("Using dedicated Shared MySQL database: " + cfg.database().host()
                        + ":" + cfg.database().port() + "/" + cfg.database().database());
            } catch (Throwable ex) {
                getLogger().severe("Failed to connect dedicated Shared MySQL database: " + ex.getMessage());
                getServer().getPluginManager().disablePlugin(this);
                return;
            }
        } else {
            activeDatabase = platform.database();
            ownsDedicatedDatabase = false;
            if (!activeDatabase.mode().sql()) {
                getLogger().severe("LeDatFunnel requires SQL storage mode (MYSQL, SHARED_MYSQL, or SQLITE), found "
                        + activeDatabase.mode() + "; disabling plugin.");
                getServer().getPluginManager().disablePlugin(this);
                return;
            }
        }

        Counters counters = new Counters(
                cfg.maxCellsPerWorldPerDay(),
                cfg.maxFeaturesPerDay(),
                cfg.maxUnknownCommandsPerDay(),
                cfg.maxEconSourcesPerDay()
        );
        FunnelRepository repository = new FunnelRepository(activeDatabase);
        foliaBridge = new FoliaBridge(this, platform);
        trackingService = new TrackingService(this, cfg, counters);
        trackingService.setFoliaBridge(foliaBridge);
        flushService = new FlushService(this, trackingService, repository);
        maintenanceService = new MaintenanceService(this, platform, trackingService, repository, flushService);
        ReportService reportService = new ReportService(trackingService, repository);
        funnelMenus = new FunnelMenus(this, platform, trackingService, reportService);
        GrafanaExporter grafanaExporter = new GrafanaExporter(this, platform, trackingService, repository);

        HookManager hookManager = new HookManager(this, platform, trackingService);
        this.hookManager = hookManager;
        trackingService.setHookManager(hookManager);
        trackingService.setBedrockPredicate(p -> platform.forms().canOpen(p));
        hookManager.installAll();

        File pluginsDir = getDataFolder().getParentFile();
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

        new FunnelCommand(this, platform, trackingService, flushService, repository, maintenanceService, reportService, funnelMenus, grafanaExporter, hookManager).register();
        Bukkit.getServicesManager().register(FunnelApi.class, this, this, ServicePriority.Normal);

        // Staggered 2-second sampler slices distribute heatmap/hook CPU evenly across entity threads on Folia & Paper.
        foliaBridge.runTimer(trackingService::tickSamplerSlice, 40L, 40L);

        long flushTicks = cfg.flushSeconds() * 20L;
        foliaBridge.runTimerAsync(() -> flushService.flushNow(), flushTicks, flushTicks);

        long maintenanceTicks = 24L * 60L * 60L * 20L;
        foliaBridge.runTimerAsync(maintenanceService::runCleanup, 1200L, maintenanceTicks);

        // Load DeluxeMenus/zMenu YAML catalog and Essentials warps asynchronously before focal world scans.
        foliaBridge.runLaterAsync(() -> {
            trackingService.reloadMenuCatalog(pluginsDir);
            WorldMapScanner.refreshWarpsAsync(pluginsDir, trackingService.config());
        }, 40L);
        foliaBridge.runLater(() -> WorldMapScanner.scanLoadedWorldsAsync(this, foliaBridge, trackingService, flushService), 200L);
        pm.registerEvents(new Listener() {
            @EventHandler
            public void onWorldLoad(WorldLoadEvent event) {
                World loaded = event.getWorld();
                if (trackingService.config().blacklistWorlds().contains(loaded.getName())) {
                    return;
                }
                foliaBridge.runLater(
                        () -> WorldMapScanner.scanSingleWorldAsync(LeDatFunnelPlugin.this, foliaBridge, trackingService, flushService, loaded),
                        60L
                );
            }
        }, this);
        foliaBridge.runTimerAsync(
                () -> WorldMapScanner.refreshWarpsAsync(pluginsDir, trackingService.config()), 11800L, 12000L);
        foliaBridge.runTimer(
                () -> WorldMapScanner.scanActiveWorldsAsync(this, foliaBridge, trackingService, flushService), 12000L, 12000L);

        for (Player online : Bukkit.getOnlinePlayers()) {
            foliaBridge.runAtEntity(online, () -> {
                if (online.isOnline()) {
                    trackingService.handleJoin(online, true);
                }
            });
        }
    }

    @Override
    public void onDisable() {
        if (platform == null) {
            return;
        }
        try {
            if (flushService != null) {
                flushService.markShuttingDown();
            }
            if (trackingService != null) {
                trackingService.shutdownOnlineSessions();
            }
            if (flushService != null) {
                flushService.flushNow().get(5, TimeUnit.SECONDS);
            }
            if (ownsDedicatedDatabase && activeDatabase != null) {
                activeDatabase.close();
            } else {
                platform.database().flush(this).get(5, TimeUnit.SECONDS);
            }
        } catch (Exception error) {
            getLogger().warning("Could not complete shutdown flush cleanly: " + error.getMessage());
        }
        if (hookManager != null) {
            hookManager.uninstallAll();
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
        if (foliaBridge != null) {
            foliaBridge.cancelAll();
        }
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
