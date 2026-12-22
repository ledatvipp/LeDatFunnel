package com.ledat.funnel.service;

import com.tcoded.folialib.FoliaLib;
import com.tcoded.folialib.enums.EntityTaskResult;
import com.tcoded.folialib.impl.PlatformScheduler;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import vn.ledat.platform.api.LeDatPlatformApi;

import java.util.concurrent.CompletableFuture;

/**
 * Unified Folia/Paper/Spigot scheduler adapter backed by {@link FoliaLib}
 * and {@link LeDatPlatformApi} ownership checks.
 */
public final class FoliaBridge {

    private final FoliaLib foliaLib;
    private final PlatformScheduler scheduler;
    private final LeDatPlatformApi platform;

    public FoliaBridge(Plugin plugin, LeDatPlatformApi platform) {
        this.platform = platform;
        this.foliaLib = plugin != null ? new FoliaLib(plugin) : null;
        this.scheduler = this.foliaLib != null ? this.foliaLib.getScheduler() : null;
    }

    public static FoliaBridge noop() {
        return new FoliaBridge(null, null);
    }

    public boolean isFolia() {
        if (foliaLib != null) {
            return foliaLib.isFolia();
        }
        return platform != null && platform.isFolia();
    }

    public String schedulerModeName() {
        if (foliaLib == null) {
            return "Direct";
        }
        if (foliaLib.isFolia()) {
            return "Folia (FoliaLib)";
        }
        if (foliaLib.isPaper()) {
            return "Paper (FoliaLib)";
        }
        if (foliaLib.isSpigot()) {
            return "Spigot (FoliaLib)";
        }
        return "FoliaLib";
    }

    public boolean isOwnedByCurrentRegion(Entity entity) {
        if (entity == null) {
            return false;
        }
        if (platform != null) {
            return platform.scheduler().isOwnedByCurrentRegion(entity);
        }
        return !isFolia() && Bukkit.isPrimaryThread();
    }

    public boolean isOwnedByCurrentRegion(Location location) {
        if (location == null) {
            return false;
        }
        if (platform != null) {
            return platform.scheduler().isOwnedByCurrentRegion(location);
        }
        return !isFolia() && Bukkit.isPrimaryThread();
    }

    public void runAtEntity(Entity entity, Runnable task) {
        if (entity == null || task == null) {
            return;
        }
        if (scheduler != null) {
            scheduler.runAtEntity(entity, ignored -> task.run());
        } else if (Bukkit.isPrimaryThread()) {
            task.run();
        }
    }

    /**
     * Runs {@code task} on the entity's owning thread, or {@code retired} if the entity is gone by then.
     */
    public void runAtEntityOrElse(Entity entity, Runnable task, Runnable retired) {
        if (scheduler == null) {
            retired.run();
            return;
        }
        scheduler.runAtEntityWithFallback(entity, ignored -> task.run(), retired)
                .thenAccept(result -> {
                    if (result != EntityTaskResult.SUCCESS) {
                        retired.run();
                    }
                });
    }

    public void runAtEntityLater(Entity entity, Runnable task, long delayTicks) {
        if (entity == null || task == null) {
            return;
        }
        long ticks = Math.max(1L, delayTicks);
        if (scheduler != null) {
            scheduler.runAtEntityLater(entity, ignored -> task.run(), ticks);
        } else if (Bukkit.isPrimaryThread()) {
            task.run();
        }
    }

    public void runAtLocation(Location location, Runnable task) {
        if (location == null || task == null) {
            return;
        }
        if (scheduler != null) {
            scheduler.runAtLocation(location, ignored -> task.run());
        } else if (Bukkit.isPrimaryThread()) {
            task.run();
        }
    }

    public void runNextTick(Runnable task) {
        if (task == null) {
            return;
        }
        if (scheduler != null) {
            scheduler.runNextTick(ignored -> task.run());
        } else if (Bukkit.isPrimaryThread()) {
            task.run();
        }
    }

    public void runLater(Runnable task, long delayTicks) {
        if (task == null) {
            return;
        }
        long ticks = Math.max(1L, delayTicks);
        if (scheduler != null) {
            scheduler.runLater(ignored -> task.run(), ticks);
        } else if (Bukkit.isPrimaryThread()) {
            task.run();
        }
    }

    public void runTimer(Runnable task, long delayTicks, long periodTicks) {
        if (task == null || scheduler == null) {
            return;
        }
        scheduler.runTimer(ignored -> task.run(), Math.max(1L, delayTicks), Math.max(1L, periodTicks));
    }

    public void runAsync(Runnable task) {
        if (task == null) {
            return;
        }
        if (scheduler != null) {
            scheduler.runAsync(ignored -> task.run());
        } else {
            task.run();
        }
    }

    public void runLaterAsync(Runnable task, long delayTicks) {
        if (task == null) {
            return;
        }
        long ticks = Math.max(1L, delayTicks);
        if (scheduler != null) {
            scheduler.runLaterAsync(ignored -> task.run(), ticks);
        }
    }

    public void runTimerAsync(Runnable task, long delayTicks, long periodTicks) {
        if (task == null || scheduler == null) {
            return;
        }
        scheduler.runTimerAsync(ignored -> task.run(), Math.max(1L, delayTicks), Math.max(1L, periodTicks));
    }

    public CompletableFuture<Boolean> teleportAsync(Player player, Location target) {
        if (player == null || target == null || scheduler == null) {
            return CompletableFuture.completedFuture(false);
        }
        return scheduler.teleportAsync(player, target);
    }

    public void cancelAll() {
        if (scheduler != null) {
            scheduler.cancelAllTasks();
        }
    }
}
