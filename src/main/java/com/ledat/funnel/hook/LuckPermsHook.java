package com.ledat.funnel.hook;

import com.ledat.funnel.core.FeatureRegistry;
import com.ledat.funnel.core.MenuEconCatalog.CatalogEntry;
import com.ledat.funnel.core.PlayerPdcCodec;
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
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Hooks {@code LuckPerms} (EventBus {@code NodeAddEvent} + console {@code /lp user ... parent ...} commands)
 * to correlate rank promotions with {@code DeluxeMenus}/{@code zMenu} purchases, PlayerPoints spend, and Payer segments.
 */
public final class LuckPermsHook implements PluginHook {

    private static final Pattern LP_CMD = Pattern.compile(
            "^(?:luckperms:)?(?:lp|luckperms)\\s+(?:user|u)\\s+(\\S+)\\s+parent\\s+(?:add|addtemp|set)\\s+([a-zA-Z0-9_.-]{1,32})",
            Pattern.CASE_INSENSITIVE
    );

    private final AtomicLong triggers = new AtomicLong();
    private Object subscription;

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

        // 2. LuckPerms EventBus (NodeAddEvent)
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
                    detail = "EventBus + Command bridge";
                }
            }
        } catch (Throwable t) {
            ctx.bridge().warnThrottled(id(), t);
        }

        return new HookStatus(id(), pluginName(), HookStatus.State.ACTIVE, detail, 0L);
    }

    private void recordGroupGrant(HookContext ctx, Player player, String group) {
        if (player == null || group == null || group.isBlank()) {
            return;
        }
        String featureKey = FeatureRegistry.sanitizeKey("lp_rank:" + group);
        CatalogEntry entry = ctx.tracking().menuCatalog().lookupByLpGroup(group);
        String label = entry != null
                ? "Nhận Rank " + group + " (" + entry.menuType() + ":" + entry.menuName() + ")"
                : "Nhận Rank LuckPerms: " + group;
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
    public void uninstall() {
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
