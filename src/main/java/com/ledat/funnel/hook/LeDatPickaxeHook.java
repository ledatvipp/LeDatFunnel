package com.ledat.funnel.hook;

import com.ledat.funnel.model.FeatureKind;
import com.ledat.funnel.model.FunnelDef;
import com.ledat.funnel.model.FunnelMode;
import com.ledat.funnel.model.HookStatus;
import com.ledat.funnel.model.StepDef;
import com.ledat.funnel.model.TriggerType;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.lang.invoke.MethodHandle;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Hooks {@code LeDatPickaxe} upgrade readiness, level/enchant upgrades, and respec events
 * to spot players stalling even when upgrade requirements are met.
 */
public final class LeDatPickaxeHook implements PluginHook {

    public static final String FUNNEL_KEY = "pickaxe_progression";

    private final AtomicLong triggers = new AtomicLong();
    private final Set<UUID> readyNotUpgraded = ConcurrentHashMap.newKeySet();

    @Override
    public String id() {
        return "ledat-pickaxe";
    }

    @Override
    public String pluginName() {
        return "LeDatPickaxe";
    }

    @Override
    public HookStatus install(HookContext ctx) {
        Plugin target = Bukkit.getPluginManager().getPlugin(pluginName());
        if (target == null || !target.isEnabled()) {
            return new HookStatus(id(), pluginName(), HookStatus.State.NOT_INSTALLED, "not enabled", 0L);
        }
        ClassLoader cl = target.getClass().getClassLoader();
        DynamicEventBridge bridge = ctx.bridge();

        FunnelDef def = new FunnelDef(
                FUNNEL_KEY,
                "Tiến Trình Cúp (LeDatPickaxe)",
                FunnelMode.ONBOARDING,
                Material.NETHERITE_PICKAXE,
                List.of(
                        new StepDef(1, "Đủ điều kiện nâng Cúp", TriggerType.EXTERNAL, "", List.of(), 0),
                        new StepDef(2, "Nâng cấp Enchant Cúp", TriggerType.EXTERNAL, "", List.of(), 0),
                        new StepDef(3, "Nâng cấp Cúp lần đầu", TriggerType.EXTERNAL, "", List.of(), 0),
                        new StepDef(4, "Đạt Cúp cấp 5+", TriggerType.EXTERNAL, "", List.of(), 0)
                )
        );
        ctx.tracking().registerDynamicFunnel(def);

        int wired = 0;

        Class<?> readyEv = DynamicEventBridge.loadClass(cl, "vn.ledat.pickaxe.api.event.PickaxeUpgradeReadinessEvent");
        Class<?> readinessClass = DynamicEventBridge.loadClass(cl, "vn.ledat.pickaxe.api.progression.UpgradeReadiness");
        MethodHandle evCurrent = DynamicEventBridge.findVirtual(readyEv, "current", readinessClass);
        MethodHandle readyPlayerId = DynamicEventBridge.findVirtual(readinessClass, "playerId", UUID.class);
        MethodHandle readyState = DynamicEventBridge.findAnyVirtual(readinessClass, "state", Enum.class);
        if (evCurrent != null && readyPlayerId != null && readyState != null && bridge.registerEvent(
                id(), cl, "vn.ledat.pickaxe.api.event.PickaxeUpgradeReadinessEvent", false, ev -> {
                    try {
                        Object cur = evCurrent.invoke(ev);
                        if (cur == null) {
                            return;
                        }
                        Enum<?> state = (Enum<?>) readyState.invoke(cur);
                        if (state == null || !"REQUIREMENTS_MET".equals(state.name())) {
                            return;
                        }
                        UUID uuid = (UUID) readyPlayerId.invoke(cur);
                        if (uuid != null) {
                            if (readyNotUpgraded.size() > 2048) {
                                readyNotUpgraded.clear();
                            }
                            readyNotUpgraded.add(uuid);
                            ctx.runOnPlayerMain(uuid, p -> {
                                ctx.tracking().setPlayerContext(p, "pickaxe:ready");
                                ctx.tracking().recordStep(p, FUNNEL_KEY, 1, def);
                                triggers.incrementAndGet();
                            });
                        }
                    } catch (Throwable t) {
                        bridge.warnThrottled(id(), t);
                    }
                })) {
            wired++;
        }

        Class<?> enchEv = DynamicEventBridge.loadClass(cl, "vn.ledat.pickaxe.api.event.PickaxeEnchantUpgradeEvent");
        MethodHandle enchPlayer = DynamicEventBridge.findVirtual(enchEv, "playerId", UUID.class);
        if (enchPlayer != null && bridge.registerEvent(
                id(), cl, "vn.ledat.pickaxe.api.event.PickaxeEnchantUpgradeEvent", false, ev -> {
                    try {
                        UUID uuid = (UUID) enchPlayer.invoke(ev);
                        if (uuid != null) {
                            ctx.runOnPlayerMain(uuid, p -> {
                                ctx.tracking().setPlayerContext(p, "pickaxe:enchant");
                                ctx.tracking().recordFeature(p, "pickaxe_upgrade", FeatureKind.ADOPTION,
                                        "Nâng cấp Cúp (LeDatPickaxe)");
                                ctx.tracking().recordStep(p, FUNNEL_KEY, 1, def);
                                ctx.tracking().recordStep(p, FUNNEL_KEY, 2, def);
                                ctx.tracking().markEngaged(p);
                                triggers.incrementAndGet();
                            });
                        }
                    } catch (Throwable t) {
                        bridge.warnThrottled(id(), t);
                    }
                })) {
            wired++;
        }

        Class<?> lvlEv = DynamicEventBridge.loadClass(cl, "vn.ledat.pickaxe.api.event.PickaxeLevelUpgradeEvent");
        MethodHandle lvlPlayer = DynamicEventBridge.findVirtual(lvlEv, "playerId", UUID.class);
        MethodHandle lvlNew = DynamicEventBridge.findVirtual(lvlEv, "newLevel", int.class);
        if (lvlPlayer != null && bridge.registerEvent(
                id(), cl, "vn.ledat.pickaxe.api.event.PickaxeLevelUpgradeEvent", false, ev -> {
                    try {
                        UUID uuid = (UUID) lvlPlayer.invoke(ev);
                        int newLevel = lvlNew != null ? (int) lvlNew.invoke(ev) : 1;
                        if (uuid != null) {
                            readyNotUpgraded.remove(uuid);
                            ctx.runOnPlayerMain(uuid, p -> {
                                ctx.tracking().setPlayerContext(p, "pickaxe:upgrade");
                                ctx.tracking().recordFeature(p, "pickaxe_upgrade", FeatureKind.ADOPTION,
                                        "Nâng cấp Cúp (LeDatPickaxe)");
                                ctx.tracking().recordStep(p, FUNNEL_KEY, 1, def);
                                ctx.tracking().recordStep(p, FUNNEL_KEY, 3, def);
                                if (newLevel >= 5) {
                                    ctx.tracking().recordStep(p, FUNNEL_KEY, 4, def);
                                }
                                ctx.tracking().markEngaged(p);
                                triggers.incrementAndGet();
                            });
                        }
                    } catch (Throwable t) {
                        bridge.warnThrottled(id(), t);
                    }
                })) {
            wired++;
        }

        Class<?> respecEv = DynamicEventBridge.loadClass(cl, "vn.ledat.pickaxe.api.event.PickaxeRespecEvent");
        MethodHandle respecPlayer = DynamicEventBridge.findVirtual(respecEv, "playerId", UUID.class);
        if (respecPlayer != null && bridge.registerEvent(
                id(), cl, "vn.ledat.pickaxe.api.event.PickaxeRespecEvent", false, ev -> {
                    try {
                        UUID uuid = (UUID) respecPlayer.invoke(ev);
                        if (uuid != null) {
                            ctx.runOnPlayerMain(uuid, p -> {
                                ctx.tracking().setPlayerContext(p, "pickaxe:respec");
                                ctx.tracking().recordFeature(p, "pickaxe_respec", FeatureKind.ADOPTION,
                                        "Respec Cúp (LeDatPickaxe)");
                                triggers.incrementAndGet();
                            });
                        }
                    } catch (Throwable t) {
                        bridge.warnThrottled(id(), t);
                    }
                })) {
            wired++;
        }

        return wired > 0
                ? new HookStatus(id(), pluginName(), HookStatus.State.ACTIVE, wired + " pickaxe events", 0L)
                : new HookStatus(id(), pluginName(), HookStatus.State.FAILED, "no Pickaxe events wired", 0L);
    }

    @Override
    public void onPlayerQuit(Player player, HookContext ctx) {
        if (player == null) {
            return;
        }
        UUID uuid = player.getUniqueId();
        if (readyNotUpgraded.remove(uuid)) {
            ctx.tracking().recordFeature(player, "friction:pickaxe_ready_skip", FeatureKind.FRICTION,
                    "Đủ điều kiện nâng Cúp nhưng không nâng");
            triggers.incrementAndGet();
        }
    }

    @Override
    public void onPlayerQuit(UUID playerId) {
        readyNotUpgraded.remove(playerId);
    }

    @Override
    public long triggerCount() {
        return triggers.get();
    }
}
