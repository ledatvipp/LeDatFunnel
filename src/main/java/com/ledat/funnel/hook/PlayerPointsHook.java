package com.ledat.funnel.hook;

import com.ledat.funnel.core.EconAttribution;
import com.ledat.funnel.core.EconAttribution.ResolvedEcon;
import com.ledat.funnel.core.MenuEconCatalog.CatalogEntry;
import com.ledat.funnel.core.PlayerPdcCodec;
import com.ledat.funnel.model.EconFlowKind;
import com.ledat.funnel.model.FeatureKind;
import com.ledat.funnel.model.HookStatus;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.server.ServerCommandEvent;
import org.bukkit.plugin.Plugin;

import java.lang.invoke.MethodHandle;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Hooks {@code PlayerPoints} via {@code PlayerPointsChangeEvent} and console {@code ServerCommandEvent}
 * to quantify free earn sources, paid topup sources, spending sinks, and PP/hour velocity.
 */
public final class PlayerPointsHook implements PluginHook {

    private static final StackWalker STACK_WALKER = StackWalker.getInstance();

    private final AtomicLong triggers = new AtomicLong();
    private final EconAttribution attribution = new EconAttribution();

    @Override
    public String id() {
        return "player-points";
    }

    @Override
    public String pluginName() {
        return "PlayerPoints";
    }

    @Override
    public HookStatus install(HookContext ctx) {
        Plugin target = Bukkit.getPluginManager().getPlugin(pluginName());
        if (target == null || !target.isEnabled()) {
            return new HookStatus(id(), pluginName(), HookStatus.State.NOT_INSTALLED, "not enabled", 0L);
        }
        ClassLoader cl = target.getClass().getClassLoader();
        DynamicEventBridge bridge = ctx.bridge();

        Class<?> changeClass = DynamicEventBridge.loadClass(cl, "org.black_ixx.playerpoints.event.PlayerPointsChangeEvent");
        Class<?> txTypeClass = DynamicEventBridge.loadClass(cl, "org.black_ixx.playerpoints.models.TransactionType");
        MethodHandle getPlayerId = DynamicEventBridge.findAnyVirtual(changeClass, "getPlayerId", UUID.class);
        MethodHandle getChange = DynamicEventBridge.findAnyVirtual(changeClass, "getChange", int.class);
        MethodHandle getTxType = DynamicEventBridge.findVirtual(changeClass, "getTransactionType", txTypeClass);

        if (getPlayerId == null || getChange == null) {
            return new HookStatus(id(), pluginName(), HookStatus.State.FAILED, "PlayerPointsChangeEvent mismatch", 0L);
        }

        // Capture console /p give|take|set hints cleanly before PlayerPoints processes the command
        Bukkit.getPluginManager().registerEvent(
                ServerCommandEvent.class,
                new Listener() {
                },
                EventPriority.MONITOR,
                (listener, rawEvent) -> {
                    if (!(rawEvent instanceof ServerCommandEvent ev)) {
                        return;
                    }
                    String cmd = ev.getCommand();
                    if (!looksLikePointsCommand(cmd)) {
                        return;
                    }
                    String stackTag = detectCallerPluginTag();
                    attribution.recordCommandHint(
                            cmd,
                            stackTag,
                            targetLower -> ctx.tracking().recentContextByName(targetLower, 30),
                            System.currentTimeMillis()
                    );
                },
                ctx.plugin(),
                true
        );

        boolean ok = bridge.registerEvent(
                id(), cl, "org.black_ixx.playerpoints.event.PlayerPointsChangeEvent", true, ev -> {
                    try {
                        UUID uuid = (UUID) getPlayerId.invoke(ev);
                        int change = (int) getChange.invoke(ev);
                        if (uuid == null || change == 0) {
                            return;
                        }
                        Player player = Bukkit.getPlayer(uuid);
                        if (player == null || !player.isOnline()) {
                            return;
                        }
                        Enum<?> txType = getTxType != null ? (Enum<?>) getTxType.invoke(ev) : null;
                        String txName = txType != null ? txType.name() : "OFFSET";
                        String stackTag = detectCallerPluginTag();
                        String recentCtx = ctx.tracking().recentContext(uuid, 120);
                        Set<String> paidSources = ctx.tracking().config().paidEconSources();
                        ResolvedEcon resolved = attribution.resolve(
                                player.getName().toLowerCase(Locale.ROOT),
                                change,
                                txName,
                                stackTag,
                                recentCtx,
                                paidSources,
                                System.currentTimeMillis()
                        );
                        long amount = Math.abs((long) change);
                        CatalogEntry menuMatch = ctx.tracking().resolveRecentMenuEcon(
                                uuid, amount, change >= 0);
                        String finalKey = menuMatch != null ? menuMatch.econKey() : resolved.sourceKey();
                        String finalLabel = menuMatch != null ? menuMatch.formattedLabel() : resolved.displayName();
                        EconFlowKind finalKind = resolved.kind();
                        boolean isPayer = (menuMatch != null && menuMatch.lpGroup() != null && !menuMatch.isEarn())
                                || finalKind == EconFlowKind.EARN_PAID;
                        boolean isChuyenXu = "topup:chuyenxu".equals(finalKey);
                        ctx.runOnPlayerMain(player, p -> {
                            if (ctx.tracking().recordEcon(p, finalKey, finalKind, finalLabel, amount)) {
                                triggers.incrementAndGet();
                            }
                            if (isPayer) {
                                ctx.tracking().updatePlayerProfile(p, PlayerPdcCodec.BIT_PAYER, 0);
                            }
                            if (isChuyenXu) {
                                ctx.tracking().recordFeature(
                                        p,
                                        "chuyenxu_received",
                                        FeatureKind.ADOPTION,
                                        "Nhận Chuyển Xu vào cụm"
                                );
                                if (ctx.tracking().isTrackedFunnel(LeDatTopupHook.FUNNEL_KEY)) {
                                    ctx.tracking().recordStep(p, LeDatTopupHook.FUNNEL_KEY, 5, null);
                                }
                            }
                        });
                    } catch (Throwable t) {
                        bridge.warnThrottled(id(), t);
                    }
                }
        );

        return ok
                ? new HookStatus(id(), pluginName(), HookStatus.State.ACTIVE, "PlayerPointsChangeEvent + console hints", 0L)
                : new HookStatus(id(), pluginName(), HookStatus.State.FAILED, "register failed", 0L);
    }

    @Override
    public long triggerCount() {
        return triggers.get();
    }

    private static boolean looksLikePointsCommand(String cmd) {
        if (cmd == null || cmd.isBlank()) {
            return false;
        }
        String c = cmd.trim().toLowerCase(Locale.ROOT);
        if (c.startsWith("/")) {
            c = c.substring(1);
        }
        int colon = c.indexOf(':');
        if (colon > 0 && colon < 20 && c.startsWith("playerpoints:")) {
            c = c.substring(colon + 1);
        }
        return c.startsWith("p ") || c.startsWith("points ") || c.startsWith("playerpoints ");
    }

    private static String detectCallerPluginTag() {
        return STACK_WALKER.walk(frames -> frames
                .limit(28)
                .map(StackWalker.StackFrame::getClassName)
                .filter(cls -> !cls.startsWith("com.ledat.funnel.")
                        && !cls.startsWith("org.black_ixx.playerpoints."))
                .map(EconAttribution::classifyStackClass)
                .filter(tag -> tag != null && !tag.isBlank())
                .findFirst()
                .orElse(null));
    }
}
