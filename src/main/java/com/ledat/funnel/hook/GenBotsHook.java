package com.ledat.funnel.hook;

import com.ledat.funnel.model.HookStatus;
import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.RegisteredServiceProvider;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Hooks {@code GenBots} (and compatible fake-player plugins) on GenPvP using resilient
 * runtime reflection so fake bots are excluded from all funnels, cohorts, quits, economy,
 * equipment scans, and heatmaps with minimal overhead.
 */
public final class GenBotsHook implements PluginHook {

    private static final List<String> PLUGIN_CANDIDATES = List.of("GenBots", "GenBot", "FakePlayer", "FakePlayers");
    private static final List<String> BOT_METADATA_KEYS = List.of(
            "genbots", "genbot", "GenBots", "fakeplayer", "FakePlayer", "bot", "isBot", "NPC"
    );
    private static final Set<String> BOT_PDC_NAMESPACES = Set.of("genbots", "genbot", "fakeplayer", "fakeplayers");
    private static final List<String> BOOL_CHECK_METHODS = List.of(
            "isBot", "isFakePlayer", "isFake", "isSimulated", "isManagedBot", "contains"
    );
    private static final List<String> COLLECTION_GETTERS = List.of(
            "getBots", "bots", "getFakePlayers", "fakePlayers",
            "getActiveBots", "activeBots", "getOnlineBots", "onlineBots", "getAllBots"
    );

    private record ReflectedCheck(Object target, Method method, boolean takesPlayer) {
        boolean test(Player player, UUID uuid) {
            try {
                Object res = takesPlayer ? method.invoke(target, player) : method.invoke(target, uuid);
                return res instanceof Boolean b && b;
            } catch (Throwable ignored) {
                return false;
            }
        }
    }

    private record ReflectedContainer(Object target, Field field, Method getter) {
        boolean matches(Player player, UUID uuid, String lowerName) {
            try {
                Object raw = getter != null ? getter.invoke(target) : field.get(target);
                if (raw instanceof Map<?, ?> map) {
                    if (map.isEmpty()) {
                        return false;
                    }
                    if (map.containsKey(uuid) || map.containsKey(player) || map.containsKey(lowerName)) {
                        return true;
                    }
                    return map.containsKey(uuid.toString()) || map.containsKey(player.getName());
                }
                if (raw instanceof Collection<?> col) {
                    if (col.isEmpty()) {
                        return false;
                    }
                    if (col.contains(uuid) || col.contains(player) || col.contains(lowerName)
                            || col.contains(player.getName()) || col.contains(uuid.toString())) {
                        return true;
                    }
                    // Lightweight fallback for collections of Bot objects exposing UUID/Player/name accessors
                    int checked = 0;
                    for (Object elem : col) {
                        if (elem == null || ++checked > 256) {
                            break;
                        }
                        if (elemMatches(elem, uuid, lowerName)) {
                            return true;
                        }
                    }
                }
            } catch (Throwable ignored) {
            }
            return false;
        }
    }

    private final AtomicLong triggers = new AtomicLong();
    private final Set<UUID> seenBotUuids = ConcurrentHashMap.newKeySet();

    private volatile boolean active;
    private volatile List<ReflectedCheck> boolChecks = List.of();
    private volatile List<ReflectedContainer> containerChecks = List.of();

    @Override
    public String id() {
        return "gen-bots";
    }

    @Override
    public String pluginName() {
        return "GenBots";
    }

    @Override
    public HookStatus install(HookContext ctx) {
        Plugin target = findTargetPlugin();
        if (target == null || !target.isEnabled()) {
            return new HookStatus(id(), pluginName(), HookStatus.State.NOT_INSTALLED, "not enabled", 0L);
        }

        ClassLoader cl = target.getClass().getClassLoader();
        List<ReflectedCheck> discoveredChecks = new ArrayList<>();
        List<ReflectedContainer> discoveredContainers = new ArrayList<>();
        Set<Object> visited = Collections.newSetFromMap(new IdentityHashMap<>());

        // 1. Inspect registered Bukkit services provided by the same ClassLoader
        try {
            for (Class<?> svcClass : Bukkit.getServicesManager().getKnownServices()) {
                if (svcClass.getClassLoader() != cl) {
                    continue;
                }
                RegisteredServiceProvider<?> rsp = Bukkit.getServicesManager().getRegistration(svcClass);
                if (rsp != null && rsp.getProvider() != null) {
                    inspectObject(rsp.getProvider(), discoveredChecks, discoveredContainers, visited, 0);
                }
            }
        } catch (Throwable ignored) {
        }

        // 2. Inspect plugin instance and its level-1 manager/store fields
        inspectObject(target, discoveredChecks, discoveredContainers, visited, 0);

        this.boolChecks = List.copyOf(discoveredChecks);
        this.containerChecks = List.copyOf(discoveredContainers);
        this.active = true;

        ctx.tracking().addFakePlayerPredicate(this::isGenBot);
        String detail = target.getName() + " (checks=" + discoveredChecks.size()
                + ", containers=" + discoveredContainers.size() + ", meta/pdc/null-addr)";
        return new HookStatus(id(), target.getName(), HookStatus.State.ACTIVE, detail, 0L);
    }

    /**
     * Package-private installer helper for unit tests without a running Bukkit server.
     */
    void installForTest(Object targetPluginInstance) {
        List<ReflectedCheck> discoveredChecks = new ArrayList<>();
        List<ReflectedContainer> discoveredContainers = new ArrayList<>();
        Set<Object> visited = Collections.newSetFromMap(new IdentityHashMap<>());
        inspectObject(targetPluginInstance, discoveredChecks, discoveredContainers, visited, 0);
        this.boolChecks = List.copyOf(discoveredChecks);
        this.containerChecks = List.copyOf(discoveredContainers);
        this.active = true;
    }

    public boolean isGenBot(Player player) {
        if (!active || player == null) {
            return false;
        }
        UUID uuid = player.getUniqueId();
        String name = player.getName();
        String lowerName = name != null ? name.toLowerCase(Locale.ROOT) : "";

        // 1. Direct metadata markers
        for (String key : BOT_METADATA_KEYS) {
            if (safeHasMetadata(player, key)) {
                recordDetected(uuid);
                return true;
            }
        }

        // 2. PDC namespace markers (e.g. genbots:*, fakeplayer:*)
        if (hasBotPdcNamespace(player)) {
            recordDetected(uuid);
            return true;
        }

        // 3. Reflected API boolean checks (isBot / isFakePlayer / isFake / contains)
        for (ReflectedCheck check : boolChecks) {
            if (check.test(player, uuid)) {
                recordDetected(uuid);
                return true;
            }
        }

        // 4. Reflected bot maps/collections on plugin or manager
        for (ReflectedContainer container : containerChecks) {
            if (container.matches(player, uuid, lowerName)) {
                recordDetected(uuid);
                return true;
            }
        }

        // 5. Fallback for NMS fake players without a real Netty client socket while GenBots is active
        try {
            if (player.getAddress() == null) {
                recordDetected(uuid);
                return true;
            }
        } catch (Throwable ignored) {
        }

        return false;
    }

    private void recordDetected(UUID uuid) {
        if (uuid != null && seenBotUuids.size() < 4096 && seenBotUuids.add(uuid)) {
            triggers.incrementAndGet();
        } else if (seenBotUuids.size() >= 4096) {
            seenBotUuids.clear();
            triggers.incrementAndGet();
        }
    }

    private static boolean safeHasMetadata(Player player, String key) {
        try {
            return player.hasMetadata(key);
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean hasBotPdcNamespace(Player player) {
        try {
            PersistentDataContainer pdc = player.getPersistentDataContainer();
            if (pdc == null) {
                return false;
            }
            for (NamespacedKey nk : pdc.getKeys()) {
                if (nk != null && BOT_PDC_NAMESPACES.contains(nk.getNamespace().toLowerCase(Locale.ROOT))) {
                    return true;
                }
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    private static Plugin findTargetPlugin() {
        var pm = Bukkit.getPluginManager();
        for (String name : PLUGIN_CANDIDATES) {
            Plugin p = pm.getPlugin(name);
            if (p != null && p.isEnabled()) {
                return p;
            }
        }
        for (Plugin p : pm.getPlugins()) {
            if (p == null || !p.isEnabled()) {
                continue;
            }
            String low = p.getName().toLowerCase(Locale.ROOT);
            if (low.equals("genbots") || low.equals("genbot") || low.contains("fakeplayer")) {
                return p;
            }
        }
        return null;
    }

    private static void inspectObject(
            Object obj,
            List<ReflectedCheck> checks,
            List<ReflectedContainer> containers,
            Set<Object> visited,
            int depth
    ) {
        if (obj == null || depth > 1 || !visited.add(obj)) {
            return;
        }
        Class<?> cls = obj.getClass();
        for (Method m : cls.getMethods()) {
            if (m.getDeclaringClass() == Object.class || Modifier.isStatic(m.getModifiers())) {
                continue;
            }
            String name = m.getName();
            if (BOOL_CHECK_METHODS.contains(name)
                    && (m.getReturnType() == boolean.class || m.getReturnType() == Boolean.class)
                    && m.getParameterCount() == 1) {
                Class<?> p0 = m.getParameterTypes()[0];
                if (p0 == UUID.class) {
                    checks.add(new ReflectedCheck(obj, m, false));
                } else if (Player.class.isAssignableFrom(p0)) {
                    checks.add(new ReflectedCheck(obj, m, true));
                }
            } else if (COLLECTION_GETTERS.contains(name)
                    && m.getParameterCount() == 0
                    && (Map.class.isAssignableFrom(m.getReturnType())
                    || Collection.class.isAssignableFrom(m.getReturnType()))) {
                containers.add(new ReflectedContainer(obj, null, m));
            }
        }

        // Also inspect declared non-static fields (including private fields) up to depth 1
        Class<?> cur = cls;
        while (cur != null && cur != Object.class && !cur.getName().startsWith("org.bukkit.")) {
            for (Field f : cur.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers())) {
                    continue;
                }
                String fn = f.getName().toLowerCase(Locale.ROOT);
                Class<?> ft = f.getType();
                try {
                    if (Map.class.isAssignableFrom(ft) || Collection.class.isAssignableFrom(ft)) {
                        if (isBotContainerFieldName(fn)) {
                            f.setAccessible(true);
                            containers.add(new ReflectedContainer(obj, f, null));
                        }
                    } else if (depth == 0 && isManagerFieldName(fn) && !ft.isPrimitive() && ft != String.class) {
                        f.setAccessible(true);
                        Object child = f.get(obj);
                        if (child != null) {
                            inspectObject(child, checks, containers, visited, depth + 1);
                        }
                    }
                } catch (Throwable ignored) {
                }
            }
            cur = cur.getSuperclass();
        }
    }

    private static boolean isBotContainerFieldName(String lowerName) {
        return lowerName.contains("bot")
                || lowerName.contains("fake")
                || lowerName.contains("npc")
                || lowerName.contains("active")
                || lowerName.contains("online")
                || lowerName.contains("session")
                || lowerName.contains("player");
    }

    private static boolean isManagerFieldName(String lowerName) {
        return lowerName.contains("bot")
                || lowerName.contains("fake")
                || lowerName.contains("manager")
                || lowerName.contains("registry")
                || lowerName.contains("service")
                || lowerName.contains("session")
                || lowerName.contains("store")
                || lowerName.contains("handler");
    }

    private static boolean elemMatches(Object elem, UUID targetUuid, String targetLowerName) {
        Class<?> ec = elem.getClass();
        for (String mName : List.of("getUniqueId", "uniqueId", "uuid", "getUuid")) {
            try {
                Method m = ec.getMethod(mName);
                Object v = m.invoke(elem);
                if (targetUuid.equals(v)) {
                    return true;
                }
            } catch (Throwable ignored) {
            }
        }
        for (String mName : List.of("getName", "name", "username")) {
            try {
                Method m = ec.getMethod(mName);
                Object v = m.invoke(elem);
                if (v instanceof String s && s.toLowerCase(Locale.ROOT).equals(targetLowerName)) {
                    return true;
                }
            } catch (Throwable ignored) {
            }
        }
        return false;
    }

    @Override
    public void uninstall() {
        active = false;
        boolChecks = List.of();
        containerChecks = List.of();
        seenBotUuids.clear();
    }

    @Override
    public void onPlayerQuit(UUID playerId) {
        seenBotUuids.remove(playerId);
    }

    @Override
    public long triggerCount() {
        return triggers.get();
    }
}
