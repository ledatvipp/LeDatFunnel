package com.ledat.funnel.hook;

import com.ledat.funnel.model.FeatureKind;
import com.ledat.funnel.model.HookStatus;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.lang.invoke.MethodHandle;
import java.lang.reflect.Field;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Hooks {@code AxAFKZone} ({@code Zones#getZones}) using zero-dependency O(1) presence lookup
 * mapped into the canonical {@code afk_zone} feature slot.
 */
public final class AxAfkZoneHook implements PluginHook {

    private final AtomicLong triggers = new AtomicLong();

    private MethodHandle getZones;
    private Field zonePlayersField;

    @Override
    public String id() {
        return "ax-afkzone";
    }

    @Override
    public String pluginName() {
        return "AxAFKZone";
    }

    @Override
    public HookStatus install(HookContext ctx) {
        Plugin target = Bukkit.getPluginManager().getPlugin(pluginName());
        if (target == null || !target.isEnabled()) {
            return new HookStatus(id(), pluginName(), HookStatus.State.NOT_INSTALLED, "not enabled", 0L);
        }
        ClassLoader cl = target.getClass().getClassLoader();
        Class<?> zonesClass = DynamicEventBridge.loadClass(cl, "com.artillexstudios.axafkzone.zones.Zones");
        Class<?> zoneClass = DynamicEventBridge.loadClass(cl, "com.artillexstudios.axafkzone.zones.Zone");

        getZones = DynamicEventBridge.findStatic(zonesClass, "getZones", ConcurrentHashMap.class);
        if (getZones == null) {
            getZones = DynamicEventBridge.findStatic(zonesClass, "getZones", Map.class);
        }
        zonePlayersField = DynamicEventBridge.findField(zoneClass, "zonePlayers");

        if (getZones == null || zonePlayersField == null) {
            return new HookStatus(id(), pluginName(), HookStatus.State.FAILED, "Zones/zonePlayers mismatch", 0L);
        }

        return new HookStatus(id(), pluginName(), HookStatus.State.ACTIVE, "Zones presence check", 0L);
    }

    @Override
    public void pollOnline(Player player, HookContext ctx) {
        if (getZones == null || zonePlayersField == null) {
            return;
        }
        try {
            Object raw = getZones.invoke();
            if (!(raw instanceof Map<?, ?> zones) || zones.isEmpty()) {
                return;
            }
            for (Object zone : zones.values()) {
                if (zone == null) {
                    continue;
                }
                Object zp = zonePlayersField.get(zone);
                if (zp instanceof Map<?, ?> players && players.containsKey(player)) {
                    ctx.tracking().setPlayerContext(player, "afk:zone");
                    ctx.tracking().recordFeature(player, "afk_zone", FeatureKind.ADOPTION, "Khu AFK (SuperAFK/AFKZone)");
                    triggers.incrementAndGet();
                    break;
                }
            }
        } catch (Throwable t) {
            ctx.bridge().warnThrottled(id(), t);
        }
    }

    @Override
    public long triggerCount() {
        return triggers.get();
    }
}
