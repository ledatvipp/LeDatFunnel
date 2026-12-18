package com.ledat.funnel.hook;

import com.ledat.funnel.core.FeatureRegistry;
import com.ledat.funnel.core.MenuEconCatalog;
import com.ledat.funnel.core.MenuEconCatalog.CatalogEntry;
import com.ledat.funnel.core.PlayerPdcCodec;
import com.ledat.funnel.core.RankAnalyticsClassifier;
import com.ledat.funnel.core.RankAnalyticsClassifier.GroupCandidate;
import com.ledat.funnel.core.RankAnalyticsClassifier.RankCategory;
import com.ledat.funnel.model.FeatureKind;
import com.ledat.funnel.model.HookStatus;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.server.ServerCommandEvent;
import org.bukkit.plugin.Plugin;

import java.lang.invoke.MethodHandle;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.OptionalInt;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Hooks {@code LuckPerms} (EventBus {@code NodeAddEvent}, O(1) RAM {@code UserManager} distribution scan in {@link #pollOnline},
 * and console {@code /lp user ... parent ...} commands) to track active Rank distribution, VIP rank conversions,
 * and Rank-menu abandonment frictions.
 */
public final class LuckPermsHook implements PluginHook {

    private static final Pattern LP_CMD = Pattern.compile(
            "^(?:luckperms:)?(?:lp|luckperms)\\s+(?:user|u)\\s+(\\S+)\\s+parent\\s+(?:add|addtemp|set)\\s+([a-zA-Z0-9_.-]{1,32})",
            Pattern.CASE_INSENSITIVE
    );

    private final AtomicLong triggers = new AtomicLong();
    private final ConcurrentHashMap<UUID, String> recordedSessionGroup = new ConcurrentHashMap<>();
    private Object subscription;

    private Object userManager;
    private Object groupManager;
    private MethodHandle getLoadedUser;
    private MethodHandle getLoadedGroup;
    private MethodHandle userGetPrimaryGroup;
    private MethodHandle userGetQueryOptions;
    private MethodHandle userGetInheritedGroups;
    private MethodHandle groupGetName;
    private MethodHandle groupGetDisplayName;
    private MethodHandle groupGetWeight;

    @Override
    public String id() {
        return "luckperms";
    }

    @Override
    public String pluginName() {
        return "LuckPerms";
    }

    @Override
    public HookStatus install(HookContext ctx) {
        Plugin target = Bukkit.getPluginManager().getPlugin(pluginName());
        if (target == null || !target.isEnabled()) {
            return new HookStatus(id(), pluginName(), HookStatus.State.NOT_INSTALLED, "not enabled", 0L);
        }

        // 1. Console command correlation (/lp user <player> parent add/set <group>)
        Bukkit.getPluginManager().registerEvent(
                ServerCommandEvent.class,
                new Listener() {
                },
                EventPriority.MONITOR,
                (listener, rawEvent) -> {
                    if (!(rawEvent instanceof ServerCommandEvent ev)) {
                        return;
                    }
                    Matcher m = LP_CMD.matcher(ev.getCommand().trim());
                    if (!m.find()) {
                        return;
                    }
                    String targetName = m.group(1);
                    String group = m.group(2).toLowerCase(Locale.ROOT);
                    if ("default".equals(group)) {
                        return;
                    }
                    Player player = Bukkit.getPlayerExact(targetName);
                    if (player != null && player.isOnline()) {
                        ctx.runOnPlayerMain(player, p -> recordGroupGrant(ctx, p, group));
                    }
                },
                ctx.plugin(),
                true
        );

        // 1b. Rank-menu command observer (/rank, /vip, /muarank, /nangrank...)
        ctx.tracking().registerCommandObserver((player, label) -> {
            if (RankAnalyticsClassifier.isRankCommand(label)) {
                ctx.tracking().recordRankMenuBrowse(player, "cmd:" + label);
            }
        });

        // 2. LuckPerms EventBus (NodeAddEvent) + RAM UserManager/GroupManager handles
        String detail = "Command bridge";
        try {
            ClassLoader cl = target.getClass().getClassLoader();
            Class<?> providerClass = DynamicEventBridge.loadClass(cl, "net.luckperms.api.LuckPermsProvider");
            Class<?> lpApiClass = DynamicEventBridge.loadClass(cl, "net.luckperms.api.LuckPerms");
            Class<?> eventBusClass = DynamicEventBridge.loadClass(cl, "net.luckperms.api.event.EventBus");
            Class<?> nodeAddClass = DynamicEventBridge.loadClass(cl, "net.luckperms.api.event.node.NodeAddEvent");
            Class<?> userClass = DynamicEventBridge.loadClass(cl, "net.luckperms.api.model.user.User");
            Class<?> inhNodeClass = DynamicEventBridge.loadClass(cl, "net.luckperms.api.node.types.InheritanceNode");

            if (providerClass != null && lpApiClass != null && eventBusClass != null && nodeAddClass != null && userClass != null) {
                Method getApi = providerClass.getMethod("get");
                Object api = getApi.invoke(null);
                wireDistributionHandles(api, lpApiClass, userClass, cl);

                Object bus = lpApiClass.getMethod("getEventBus").invoke(api);
                MethodHandle isUser = DynamicEventBridge.findVirtual(nodeAddClass, "isUser", boolean.class);
                MethodHandle getTarget = DynamicEventBridge.findVirtual(nodeAddClass, "getTarget", Object.class);
                MethodHandle getNode = DynamicEventBridge.findVirtual(nodeAddClass, "getNode",
                        DynamicEventBridge.loadClass(cl, "net.luckperms.api.node.Node"));
                MethodHandle getUniqueId = DynamicEventBridge.findVirtual(userClass, "getUniqueId", UUID.class);
                MethodHandle getGroupName = inhNodeClass != null
                        ? DynamicEventBridge.findVirtual(inhNodeClass, "getGroupName", String.class)
                        : null;

                if (bus != null && isUser != null && getTarget != null && getNode != null && getUniqueId != null && getGroupName != null) {
                    Consumer<Object> handler = ev -> {
                        try {
                            if (!((boolean) isUser.invoke(ev))) {
                                return;
                            }
                            Object node = getNode.invoke(ev);
                            if (!inhNodeClass.isInstance(node)) {
                                return;
                            }
                            String group = (String) getGroupName.invoke(node);
                            if (group == null || group.isBlank() || "default".equalsIgnoreCase(group)) {
                                return;
                            }
                            Object userTarget = getTarget.invoke(ev);
                            if (!userClass.isInstance(userTarget)) {
                                return;
                            }
                            UUID uuid = (UUID) getUniqueId.invoke(userTarget);
                            Player player = Bukkit.getPlayer(uuid);
                            if (player != null && player.isOnline()) {
                                String normalizedGroup = group.toLowerCase(Locale.ROOT);
                                ctx.runOnPlayerMain(player, p -> recordGroupGrant(ctx, p, normalizedGroup));
                            }
                        } catch (Throwable t) {
                            ctx.bridge().warnThrottled(id(), t);
                        }
                    };
                    Method subscribeMethod = eventBusClass.getMethod("subscribe", Plugin.class, Class.class, Consumer.class);
                    Object proxyConsumer = Proxy.newProxyInstance(
                            cl,
                            new Class<?>[]{Consumer.class},
                            (p, m, args) -> {
                                if ("accept".equals(m.getName()) && args != null && args.length == 1) {
                                    handler.accept(args[0]);
                                    return null;
                                }
                                return m.invoke(handler, args);
                            }
                    );
                    this.subscription = subscribeMethod.invoke(bus, ctx.plugin(), nodeAddClass, proxyConsumer);
                    detail = userManager != null ? "EventBus + RAM Ranks + Cmd" : "EventBus + Command bridge";
                }
            }
        } catch (Throwable t) {
            ctx.bridge().warnThrottled(id(), t);
        }

        return new HookStatus(id(), pluginName(), HookStatus.State.ACTIVE, detail, 0L);
    }

    private void wireDistributionHandles(Object api, Class<?> lpApiClass, Class<?> userClass, ClassLoader cl) {
        try {
            Class<?> umClass = DynamicEventBridge.loadClass(cl, "net.luckperms.api.model.user.UserManager");
            Class<?> gmClass = DynamicEventBridge.loadClass(cl, "net.luckperms.api.model.group.GroupManager");
            Class<?> groupClass = DynamicEventBridge.loadClass(cl, "net.luckperms.api.model.group.Group");
            Class<?> qoClass = DynamicEventBridge.loadClass(cl, "net.luckperms.api.query.QueryOptions");

            if (umClass == null || groupClass == null) {
                return;
            }
            userManager = lpApiClass.getMethod("getUserManager").invoke(api);
            groupManager = lpApiClass.getMethod("getGroupManager").invoke(api);
            getLoadedUser = DynamicEventBridge.findVirtual(umClass, "getUser", userClass, UUID.class);
            if (gmClass != null) {
                getLoadedGroup = DynamicEventBridge.findVirtual(gmClass, "getGroup", groupClass, String.class);
            }
            userGetPrimaryGroup = DynamicEventBridge.findVirtual(userClass, "getPrimaryGroup", String.class);
            if (qoClass != null) {
                userGetQueryOptions = DynamicEventBridge.findAnyVirtual(userClass, "getQueryOptions", qoClass);
                userGetInheritedGroups = DynamicEventBridge.findVirtual(userClass, "getInheritedGroups", Collection.class, qoClass);
            }
            groupGetName = DynamicEventBridge.findVirtual(groupClass, "getName", String.class);
            groupGetDisplayName = DynamicEventBridge.findAnyVirtual(groupClass, "getDisplayName", String.class);
            groupGetWeight = DynamicEventBridge.findVirtual(groupClass, "getWeight", OptionalInt.class);
        } catch (Throwable ignored) {
            userManager = null;
        }
    }

    @Override
    public void pollOnline(Player player, HookContext ctx) {
        if (player == null || userManager == null || getLoadedUser == null || userGetPrimaryGroup == null) {
            return;
        }
        try {
            Object user = getLoadedUser.invoke(userManager, player.getUniqueId());
            if (user == null) {
                return;
            }
            String primary = (String) userGetPrimaryGroup.invoke(user);
            List<GroupCandidate> candidates = new ArrayList<>();

            if (userGetQueryOptions != null && userGetInheritedGroups != null && groupGetName != null) {
                try {
                    Object qo = userGetQueryOptions.invoke(user);
                    Collection<?> inherited = qo != null ? (Collection<?>) userGetInheritedGroups.invoke(user, qo) : null;
                    if (inherited != null) {
                        for (Object grpObj : inherited) {
                            GroupCandidate c = extractGroupCandidate(grpObj);
                            if (c != null) {
                                candidates.add(c);
                            }
                        }
                    }
                } catch (Throwable ignored) {
                }
            }
            if (candidates.isEmpty() && primary != null && groupManager != null && getLoadedGroup != null) {
                try {
                    Object grpObj = getLoadedGroup.invoke(groupManager, primary);
                    GroupCandidate c = extractGroupCandidate(grpObj);
                    if (c != null) {
                        candidates.add(c);
                    }
                } catch (Throwable ignored) {
                }
            }

            GroupCandidate effective = RankAnalyticsClassifier.selectEffectiveGroup(primary, candidates);
            String cleanGroup = FeatureRegistry.sanitizeKey(effective.name());
            if (cleanGroup.isBlank()) {
                return;
            }
            String prev = recordedSessionGroup.get(player.getUniqueId());
            if (cleanGroup.equals(prev)) {
                return;
            }
            recordedSessionGroup.put(player.getUniqueId(), cleanGroup);
            ctx.tracking().updatePlayerRankGroup(player, cleanGroup);

            RankCategory cat = RankAnalyticsClassifier.classifyCategory(cleanGroup);
            CatalogEntry catalogEntry = ctx.tracking().menuCatalog().lookupByLpGroup(cleanGroup);
            long priceXu = (catalogEntry != null && !catalogEntry.isEarn()) ? catalogEntry.amount() : 0L;
            String metaJson = RankAnalyticsClassifier.buildRankDictMeta(
                    cleanGroup,
                    effective.displayName(),
                    effective.weight(),
                    cat,
                    priceXu
            );
            String featKey = FeatureRegistry.sanitizeKey("lp_group:" + cleanGroup);
            ctx.tracking().recordFeature(player, featKey, FeatureKind.ADOPTION, metaJson);
            if (cat == RankCategory.VIP) {
                ctx.tracking().updatePlayerProfile(player, PlayerPdcCodec.BIT_VIP_RANK, 0);
            }
        } catch (Throwable t) {
            ctx.bridge().warnThrottled(id(), t);
        }
    }

    private GroupCandidate extractGroupCandidate(Object grpObj) {
        if (grpObj == null || groupGetName == null) {
            return null;
        }
        try {
            String name = (String) groupGetName.invoke(grpObj);
            if (name == null || name.isBlank()) {
                return null;
            }
            String display = "";
            if (groupGetDisplayName != null) {
                String raw = (String) groupGetDisplayName.invoke(grpObj);
                if (raw != null) {
                    display = MenuEconCatalog.stripColors(raw);
                }
            }
            int weight = 0;
            if (groupGetWeight != null) {
                OptionalInt optW = (OptionalInt) groupGetWeight.invoke(grpObj);
                if (optW != null && optW.isPresent()) {
                    weight = optW.getAsInt();
                }
            }
            return new GroupCandidate(name.trim().toLowerCase(Locale.ROOT), display, weight);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private void recordGroupGrant(HookContext ctx, Player player, String group) {
        if (player == null || group == null || group.isBlank()) {
            return;
        }
        String cleanGroup = FeatureRegistry.sanitizeKey(group);
        recordedSessionGroup.put(player.getUniqueId(), cleanGroup);
        ctx.tracking().updatePlayerRankGroup(player, cleanGroup);
        ctx.tracking().markRankPurchased(player, cleanGroup);

        String featureKey = FeatureRegistry.sanitizeKey("lp_rank:" + cleanGroup);
        CatalogEntry entry = ctx.tracking().menuCatalog().lookupByLpGroup(cleanGroup);
        String label = entry != null
                ? "Nhận Rank " + cleanGroup + " (" + entry.menuType() + ":" + entry.menuName() + ")"
                : "Nhận Rank LuckPerms: " + cleanGroup;
        if (ctx.tracking().recordFeature(player, featureKey, FeatureKind.ADOPTION, label)) {
            triggers.incrementAndGet();
        }
        ctx.tracking().setPlayerContext(player, featureKey);
        int flags = PlayerPdcCodec.BIT_VIP_RANK;
        if (entry != null && !entry.isEarn() && entry.amount() > 0L) {
            flags |= PlayerPdcCodec.BIT_PAYER;
        }
        ctx.tracking().updatePlayerProfile(player, flags, 0);
    }

    @Override
    public void onPlayerQuit(UUID playerId) {
        if (playerId != null) {
            recordedSessionGroup.remove(playerId);
        }
    }

    @Override
    public void uninstall() {
        recordedSessionGroup.clear();
        Object sub = this.subscription;
        this.subscription = null;
        if (sub != null) {
            try {
                sub.getClass().getMethod("close").invoke(sub);
            } catch (Throwable ignored) {
            }
        }
    }

    @Override
    public long triggerCount() {
        return triggers.get();
    }
}
