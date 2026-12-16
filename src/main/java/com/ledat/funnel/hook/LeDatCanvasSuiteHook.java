package com.ledat.funnel.hook;

import com.ledat.funnel.core.FeatureRegistry;
import com.ledat.funnel.model.FeatureKind;
import com.ledat.funnel.model.FunnelDef;
import com.ledat.funnel.model.FunnelMode;
import com.ledat.funnel.model.HookStatus;
import com.ledat.funnel.model.StepDef;
import com.ledat.funnel.model.TriggerType;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.lang.invoke.MethodHandle;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Hooks the {@code LeDatCanvas} plugin suite ({@code ledat-series} & {@code legendary-series}):
 * native event bridges for {@code LeDatStrength}, {@code LeDatBetterRTP} / {@code BetterRTP},
 * {@code LeDatAxInventoryRestore}, plus an O(1) command observer for installed Canvas suite plugins.
 */
public final class LeDatCanvasSuiteHook implements PluginHook {

    private static final String RTP_FUNNEL_KEY = "betterrtp_flow";

    private final AtomicLong triggers = new AtomicLong();

    @Override
    public String id() {
        return "ledat-canvas-suite";
    }

    @Override
    public String pluginName() {
        return "LeDatCanvasSuite";
    }

    @Override
    public HookStatus install(HookContext ctx) {
        Plugin strengthPlugin = enabledPlugin("LeDatStrength");
        Plugin rtpPlugin = firstEnabledPlugin("LeDatBetterRTP", "BetterRTP");
        Plugin axirPlugin = firstEnabledPlugin("LeDatAxInventoryRestore", "AxInventoryRestore");

        Map<String, String> cmdFeatureMap = new HashMap<>();
        List<String> present = new ArrayList<>();

        if (strengthPlugin != null) present.add(strengthPlugin.getName());
        if (rtpPlugin != null) present.add(rtpPlugin.getName());
        if (axirPlugin != null) present.add(axirPlugin.getName());

        registerCmdPlugin(present, cmdFeatureMap, "LeDatTeams", "canvas_teams", "team", "teams");
        registerCmdPlugin(present, cmdFeatureMap, "LeDatBounty", "canvas_bounty", "bounty", "ledatbounty");
        registerCmdPlugin(present, cmdFeatureMap, "LeDatCountry", "canvas_country", "ledatcountry", "country");
        registerCmdPlugin(present, cmdFeatureMap, "LeDatAFKShards", "canvas_afkshards", "shards", "shardshop", "afk");
        registerCmdPlugin(present, cmdFeatureMap, "LeDatBillFord", "canvas_billford", "billford");
        registerCmdPlugin(present, cmdFeatureMap, "LeDatEloTier", "canvas_elotier", "elo");
        registerCmdPlugin(present, cmdFeatureMap, "LeDatKeyAll", "canvas_keyall", "keyall");
        registerCmdPlugin(present, cmdFeatureMap, "LeDatMythicTools", "canvas_mythictools", "mythictools");
        registerCmdPlugin(present, cmdFeatureMap, "LeDatRTPZone", "canvas_rtpzone", "ledatrtpzone", "rtpqueue");
        registerCmdPlugin(present, cmdFeatureMap, "LeDatSettings", "canvas_settings", "settings", "stats", "ledatsettings", "ledatsuite");
        registerCmdPlugin(present, cmdFeatureMap, "LeDatTP", "canvas_tp", "tpa", "tpahere", "tpaccept", "tpaaccept");
        registerCmdPlugin(present, cmdFeatureMap, "LeDatFindPlayers", "canvas_findplayers", "findplayer");
        registerCmdPlugin(present, cmdFeatureMap, "LeDatWorth", "canvas_worth", "worth", "ledworth");
        registerCmdPlugin(present, cmdFeatureMap, "LeDatLegendaryWeapons", "legendary_weapons", "legendary", "lw", "legendaryweapon");

        if (present.isEmpty()) {
            return new HookStatus(id(), pluginName(), HookStatus.State.NOT_INSTALLED, "not enabled", 0L);
        }

        DynamicEventBridge bridge = ctx.bridge();
        int wired = 0;

        if (strengthPlugin != null) {
            wired += wireStrengthEvents(ctx, bridge, strengthPlugin.getClass().getClassLoader());
        }
        if (rtpPlugin != null) {
            wired += wireBetterRtpEvents(ctx, bridge, rtpPlugin.getClass().getClassLoader());
        }
        if (axirPlugin != null) {
            wired += wireAxInventoryRestore(ctx, bridge, axirPlugin.getClass().getClassLoader());
        }

        if (!cmdFeatureMap.isEmpty()) {
            Map<String, String> immutableCmdMap = Map.copyOf(cmdFeatureMap);
            ctx.tracking().registerCommandObserver((player, label) -> {
                String featureKey = immutableCmdMap.get(label);
                if (featureKey != null) {
                    ctx.tracking().setPlayerContext(player, featureKey);
                    ctx.tracking().recordFeature(player, featureKey, FeatureKind.ADOPTION,
                            FeatureRegistry.defaultDisplayName(featureKey));
                    ctx.tracking().markEngaged(player);
                    triggers.incrementAndGet();
                }
            });
            wired++;
        }

        return wired > 0
                ? new HookStatus(id(), pluginName(), HookStatus.State.ACTIVE,
                        present.size() + " plugins (" + String.join(", ", present.subList(0, Math.min(5, present.size())))
                                + (present.size() > 5 ? ", ..." : "") + ")",
                        0L)
                : new HookStatus(id(), pluginName(), HookStatus.State.ACTIVE, String.join(", ", present), 0L);
    }

    private int wireStrengthEvents(HookContext ctx, DynamicEventBridge bridge, ClassLoader cl) {
        Class<?> evClass = DynamicEventBridge.loadClass(cl, "vn.ledat.strength.api.event.StrengthChangeEvent");
        Class<?> resClass = DynamicEventBridge.loadClass(cl, "vn.ledat.strength.api.StrengthMutationResult");
        MethodHandle getChange = DynamicEventBridge.findAnyVirtual(evClass, "change", resClass);
        MethodHandle isCommitted = DynamicEventBridge.findAnyVirtual(resClass, "committed", boolean.class);
        MethodHandle getPlayerId = DynamicEventBridge.findAnyVirtual(resClass, "playerId", UUID.class);
        MethodHandle getAmount = DynamicEventBridge.findAnyVirtual(resClass, "amount", int.class);
        if (getChange == null || isCommitted == null || getPlayerId == null) {
            return 0;
        }
        boolean ok = bridge.registerEvent(
                id(), cl, "vn.ledat.strength.api.event.StrengthChangeEvent", true, ev -> {
                    try {
                        Object res = getChange.invoke(ev);
                        if (res == null || !(boolean) isCommitted.invoke(res)) {
                            return;
                        }
                        UUID uuid = (UUID) getPlayerId.invoke(res);
                        int amount = getAmount != null ? (int) getAmount.invoke(res) : 0;
                        ctx.runOnPlayerMain(uuid, p -> {
                            ctx.tracking().recordFeature(p, "canvas_strength", FeatureKind.ADOPTION,
                                    FeatureRegistry.defaultDisplayName("canvas_strength"));
                            if (amount < 0) {
                                ctx.tracking().recordFeature(p, "friction:strength_loss", FeatureKind.FRICTION,
                                        FeatureRegistry.defaultDisplayName("friction:strength_loss"));
                                ctx.tracking().setPlayerContext(p, "strength_loss");
                            }
                            triggers.incrementAndGet();
                        });
                    } catch (Throwable t) {
                        bridge.warnThrottled(id(), t);
                    }
                });
        return ok ? 1 : 0;
    }

    private int wireBetterRtpEvents(HookContext ctx, DynamicEventBridge bridge, ClassLoader cl) {
        FunnelDef def = new FunnelDef(
                RTP_FUNNEL_KEY,
                "Dịch chuyển hoang dã (BetterRTP)",
                FunnelMode.SESSION,
                Material.ENDER_PEARL,
                List.of(
                        new StepDef(1, "Yêu cầu RTP", TriggerType.EXTERNAL, "", List.of(), 0),
                        new StepDef(2, "Bay RTP thành công", TriggerType.EXTERNAL, "", List.of(), 0)
                )
        );
        ctx.tracking().registerDynamicFunnel(def);

        int wired = 0;
        Class<?> cmdAfter = DynamicEventBridge.loadClass(cl,
                "me.SuperRonanCraft.BetterRTP.references.customEvents.RTP_CommandEvent_After");
        MethodHandle getSendi = DynamicEventBridge.findAnyVirtual(cmdAfter, "getSendi", CommandSender.class);
        if (getSendi != null && bridge.registerEvent(
                id(), cl, "me.SuperRonanCraft.BetterRTP.references.customEvents.RTP_CommandEvent_After", true, ev -> {
                    try {
                        Object sender = getSendi.invoke(ev);
                        if (sender instanceof Player player) {
                            ctx.runOnPlayerMain(player.getUniqueId(), p -> {
                                ctx.tracking().recordStep(p, RTP_FUNNEL_KEY, 1, def);
                                ctx.tracking().recordFeature(p, "canvas_rtp", FeatureKind.ADOPTION,
                                        FeatureRegistry.defaultDisplayName("canvas_rtp"));
                                ctx.tracking().markUsedMenuOrCmd(p);
                                triggers.incrementAndGet();
                            });
                        }
                    } catch (Throwable t) {
                        bridge.warnThrottled(id(), t);
                    }
                })) {
            wired++;
        }

        Class<?> postEv = DynamicEventBridge.loadClass(cl,
                "me.SuperRonanCraft.BetterRTP.references.customEvents.RTP_TeleportPostEvent");
        MethodHandle postPlayer = DynamicEventBridge.findAnyVirtual(postEv, "getPlayer", Player.class);
        if (postPlayer != null && bridge.registerEvent(
                id(), cl, "me.SuperRonanCraft.BetterRTP.references.customEvents.RTP_TeleportPostEvent", true, ev -> {
                    try {
                        Player pl = (Player) postPlayer.invoke(ev);
                        ctx.runOnPlayerMain(pl != null ? pl.getUniqueId() : null, p -> {
                            ctx.tracking().recordStep(p, RTP_FUNNEL_KEY, 2, def);
                            ctx.tracking().recordFeature(p, "canvas_rtp", FeatureKind.ADOPTION,
                                    FeatureRegistry.defaultDisplayName("canvas_rtp"));
                            ctx.tracking().markEngaged(p);
                            triggers.incrementAndGet();
                        });
                    } catch (Throwable t) {
                        bridge.warnThrottled(id(), t);
                    }
                })) {
            wired++;
        }

        Class<?> failEv = DynamicEventBridge.loadClass(cl,
                "me.SuperRonanCraft.BetterRTP.references.customEvents.RTP_FailedEvent");
        MethodHandle failPlayer = DynamicEventBridge.findAnyVirtual(failEv, "getP", Player.class);
        if (failPlayer != null && bridge.registerEvent(
                id(), cl, "me.SuperRonanCraft.BetterRTP.references.customEvents.RTP_FailedEvent", true, ev -> {
                    try {
                        Player pl = (Player) failPlayer.invoke(ev);
                        ctx.runOnPlayerMain(pl != null ? pl.getUniqueId() : null, p -> {
                            ctx.tracking().recordFeature(p, "friction:rtp_failed", FeatureKind.FRICTION,
                                    FeatureRegistry.defaultDisplayName("friction:rtp_failed"));
                            ctx.tracking().setPlayerContext(p, "rtp:failed");
                            triggers.incrementAndGet();
                        });
                    } catch (Throwable t) {
                        bridge.warnThrottled(id(), t);
                    }
                })) {
            wired++;
        }

        Class<?> cancelEv = DynamicEventBridge.loadClass(cl,
                "me.SuperRonanCraft.BetterRTP.references.customEvents.RTP_CancelledEvent");
        MethodHandle cancelPlayer = DynamicEventBridge.findAnyVirtual(cancelEv, "getPlayer", Player.class);
        if (cancelPlayer != null && bridge.registerEvent(
                id(), cl, "me.SuperRonanCraft.BetterRTP.references.customEvents.RTP_CancelledEvent", true, ev -> {
                    try {
                        Player pl = (Player) cancelPlayer.invoke(ev);
                        ctx.runOnPlayerMain(pl != null ? pl.getUniqueId() : null, p -> {
                            ctx.tracking().recordFeature(p, "friction:rtp_cancelled", FeatureKind.FRICTION,
                                    FeatureRegistry.defaultDisplayName("friction:rtp_cancelled"));
                            ctx.tracking().setPlayerContext(p, "rtp:cancelled");
                            triggers.incrementAndGet();
                        });
                    } catch (Throwable t) {
                        bridge.warnThrottled(id(), t);
                    }
                })) {
            wired++;
        }
        return wired;
    }

    private int wireAxInventoryRestore(HookContext ctx, DynamicEventBridge bridge, ClassLoader cl) {
        Class<?> restClass = DynamicEventBridge.loadClass(cl,
                "com.artillexstudios.axinventoryrestore.api.events.InventoryRestoreEvent");
        MethodHandle restPlayer = DynamicEventBridge.findAnyVirtual(restClass, "getRestorer", Player.class);
        if (restPlayer == null) {
            return 0;
        }
        boolean ok = bridge.registerEvent(
                id(), cl, "com.artillexstudios.axinventoryrestore.api.events.InventoryRestoreEvent", true, ev -> {
                    try {
                        Player pl = (Player) restPlayer.invoke(ev);
                        ctx.runOnPlayerMain(pl != null ? pl.getUniqueId() : null, p -> {
                            ctx.tracking().recordFeature(p, "friction:inv_restored", FeatureKind.FRICTION,
                                    FeatureRegistry.defaultDisplayName("friction:inv_restored"));
                            triggers.incrementAndGet();
                        });
                    } catch (Throwable t) {
                        bridge.warnThrottled(id(), t);
                    }
                });
        return ok ? 1 : 0;
    }

    private static Plugin enabledPlugin(String name) {
        Plugin pl = Bukkit.getPluginManager().getPlugin(name);
        return (pl != null && pl.isEnabled()) ? pl : null;
    }

    private static Plugin firstEnabledPlugin(String... names) {
        for (String name : names) {
            Plugin pl = enabledPlugin(name);
            if (pl != null) {
                return pl;
            }
        }
        return null;
    }

    private static void registerCmdPlugin(
            List<String> present,
            Map<String, String> cmdMap,
            String pluginName,
            String featureKey,
            String... commands
    ) {
        Plugin pl = enabledPlugin(pluginName);
        if (pl == null) {
            return;
        }
        present.add(pl.getName());
        for (String cmd : commands) {
            cmdMap.putIfAbsent(cmd.toLowerCase(Locale.ROOT), featureKey);
        }
    }

    @Override
    public long triggerCount() {
        return triggers.get();
    }
}
