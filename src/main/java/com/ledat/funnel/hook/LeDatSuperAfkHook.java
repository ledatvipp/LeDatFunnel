package com.ledat.funnel.hook;

import com.ledat.funnel.model.FeatureKind;
import com.ledat.funnel.model.HookStatus;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.lang.invoke.MethodHandle;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Hooks {@code LeDatSuperAFK} ({@code SuperAfkApi.ownsNativeZone}) or {@code LeDatAFKZone}
 * for AFK engagement adoption and PlayerPoints AFK context attribution.
 */
public final class LeDatSuperAfkHook implements PluginHook {

    private static final Set<String> AFK_CMDS = Set.of("afk", "afkupgrade", "afktop");

    private final AtomicLong triggers = new AtomicLong();

    private Class<?> apiClass;
    private volatile Object cachedApi;
    private MethodHandle ownsNativeZoneMethod;

    @Override
    public String id() {
        return "ledat-superafk";
    }

    @Override
    public String pluginName() {
        return "LeDatSuperAFK";
    }

    @Override
    public HookStatus install(HookContext ctx) {
        Plugin target = Bukkit.getPluginManager().getPlugin("LeDatSuperAFK");
        boolean isSuperAfk = target != null && target.isEnabled();
        if (!isSuperAfk) {
            target = Bukkit.getPluginManager().getPlugin("LeDatAFKZone");
        }
        if (target == null || !target.isEnabled()) {
            return new HookStatus(id(), pluginName(), HookStatus.State.NOT_INSTALLED, "not enabled", 0L);
        }

        if (isSuperAfk) {
            ClassLoader cl = target.getClass().getClassLoader();
            apiClass = DynamicEventBridge.loadClass(cl, "vn.ledat.superafk.api.SuperAfkApi");
            ownsNativeZoneMethod = DynamicEventBridge.findVirtual(
                    apiClass, "ownsNativeZone", boolean.class, String.class, int.class, int.class, int.class);
        }

        ctx.tracking().registerCommandObserver((player, label) -> {
            if (AFK_CMDS.contains(label)) {
                ctx.tracking().setPlayerContext(player, "afk");
                ctx.tracking().recordFeature(player, "afk_zone", FeatureKind.ADOPTION, "Khu AFK (SuperAFK/AFKZone)");
                triggers.incrementAndGet();
            }
        });

        String detail = isSuperAfk && ownsNativeZoneMethod != null
                ? "SuperAfkApi.ownsNativeZone + commands"
                : target.getName() + " commands";
        return new HookStatus(id(), target.getName(), HookStatus.State.ACTIVE, detail, 0L);
    }

    @Override
    public void pollOnline(Player player, HookContext ctx) {
        if (apiClass == null || ownsNativeZoneMethod == null) {
            return;
        }
        Object api = cachedApi;
        if (api == null) {
            api = Bukkit.getServicesManager().load(apiClass);
            if (api == null) {
                return;
            }
            cachedApi = api;
        }
        Location loc = player.getLocation();
        if (loc.getWorld() == null) {
            return;
        }
        try {
            boolean inside = (boolean) ownsNativeZoneMethod.invoke(
                    api, loc.getWorld().getName(), loc.getBlockX(), loc.getBlockY(), loc.getBlockZ());
            if (inside) {
                ctx.tracking().setPlayerContext(player, "afk");
                ctx.tracking().recordFeature(player, "afk_zone", FeatureKind.ADOPTION, "Khu AFK (SuperAFK/AFKZone)");
                triggers.incrementAndGet();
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
