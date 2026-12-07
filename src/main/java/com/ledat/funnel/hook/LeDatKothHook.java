package com.ledat.funnel.hook;

import com.ledat.funnel.model.FeatureKind;
import com.ledat.funnel.model.HookStatus;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.lang.invoke.MethodHandle;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Hooks {@code LeDatKoth} ({@code KothManager#getActiveMatches}) for PlotGen KOTH participation
 * using the canonical {@code axkoth} feature slot.
 */
public final class LeDatKothHook implements PluginHook {

    private final AtomicLong triggers = new AtomicLong();
    private final Set<UUID> currentlyLeading = ConcurrentHashMap.newKeySet();

    private Object kothManager;
    private MethodHandle getActiveMatches;
    private MethodHandle getLeaderName;
    private MethodHandle isFinished;

    @Override
    public String id() {
        return "ledat-koth";
    }

    @Override
    public String pluginName() {
        return "LeDatKoth";
    }

    @Override
    public HookStatus install(HookContext ctx) {
        Plugin target = Bukkit.getPluginManager().getPlugin(pluginName());
        if (target == null || !target.isEnabled()) {
            return new HookStatus(id(), pluginName(), HookStatus.State.NOT_INSTALLED, "not enabled", 0L);
        }
        ClassLoader cl = target.getClass().getClassLoader();
        Class<?> pluginClass = DynamicEventBridge.loadClass(cl, "org.ledat.plugin.LeDatKothPlugin");
        Class<?> mgrClass = DynamicEventBridge.loadClass(cl, "org.ledat.plugin.manager.KothManager");
        Class<?> matchClass = DynamicEventBridge.loadClass(cl, "org.ledat.plugin.manager.ActiveMatch");

        MethodHandle getMgr = DynamicEventBridge.findVirtual(pluginClass, "getKothManager", mgrClass);
        getActiveMatches = DynamicEventBridge.findVirtual(mgrClass, "getActiveMatches", Map.class);
        getLeaderName = DynamicEventBridge.findVirtual(matchClass, "getLeaderName", String.class);
        isFinished = DynamicEventBridge.findVirtual(matchClass, "isFinished", boolean.class);

        if (getMgr == null || getActiveMatches == null || getLeaderName == null) {
            return new HookStatus(id(), pluginName(), HookStatus.State.FAILED, "KothManager mismatch", 0L);
        }

        try {
            kothManager = getMgr.invoke(target);
        } catch (Throwable t) {
            return new HookStatus(id(), pluginName(), HookStatus.State.FAILED, "kothManager error", 0L);
        }
        if (kothManager == null) {
            return new HookStatus(id(), pluginName(), HookStatus.State.FAILED, "kothManager null", 0L);
        }

        ctx.tracking().registerCommandObserver((player, label) -> {
            if ("koth".equals(label)) {
                ctx.tracking().setPlayerContext(player, "koth:active");
                ctx.tracking().recordFeature(player, "axkoth", FeatureKind.ADOPTION, "Chiếm KOTH (LeDatAxKoth)");
                ctx.tracking().markUsedMenuOrCmd(player);
                triggers.incrementAndGet();
            }
        });

        return new HookStatus(id(), pluginName(), HookStatus.State.ACTIVE, "KothManager active match monitor", 0L);
    }

    @Override
    public void pollOnline(Player player, HookContext ctx) {
        if (kothManager == null || getActiveMatches == null || getLeaderName == null) {
            return;
        }
        UUID uuid = player.getUniqueId();
        try {
            Map<?, ?> matches = (Map<?, ?>) getActiveMatches.invoke(kothManager);
            if (matches == null || matches.isEmpty()) {
                currentlyLeading.remove(uuid);
                return;
            }
            String name = player.getName();
            boolean isLeader = false;
            for (Object match : matches.values()) {
                if (match == null) {
                    continue;
                }
                if (isFinished != null && (boolean) isFinished.invoke(match)) {
                    continue;
                }
                String leader = (String) getLeaderName.invoke(match);
                if (leader != null && leader.equalsIgnoreCase(name)) {
                    isLeader = true;
                    ctx.tracking().setPlayerContext(player, "koth:active");
                    ctx.tracking().recordFeature(player, "axkoth", FeatureKind.ADOPTION, "Chiếm KOTH (LeDatAxKoth)");
                    ctx.tracking().markEngaged(player);
                    if (currentlyLeading.size() > 2048) {
                        currentlyLeading.clear();
                    }
                    if (currentlyLeading.add(uuid)) {
                        triggers.incrementAndGet();
                    }
                    break;
                }
            }
            if (!isLeader) {
                currentlyLeading.remove(uuid);
            }
        } catch (Throwable t) {
            ctx.bridge().warnThrottled(id(), t);
        }
    }

    @Override
    public void onPlayerQuit(UUID playerId) {
        currentlyLeading.remove(playerId);
    }

    @Override
    public long triggerCount() {
        return triggers.get();
    }
}
