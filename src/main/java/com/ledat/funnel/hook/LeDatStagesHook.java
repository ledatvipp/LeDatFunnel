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
import org.bukkit.plugin.Plugin;

import java.lang.invoke.MethodHandle;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Hooks LeDatStages (SkyRNG, Skyblock, SkyFree, Survival, ChunkySMP) for automatic
 * stage-run SESSION funnel tracking, feature adoption, and stage failure friction.
 */
public final class LeDatStagesHook implements PluginHook {

    private static final String FUNNEL_KEY = "ledat_stages";

    private final AtomicLong triggers = new AtomicLong();

    @Override
    public String id() {
        return "ledat-stages";
    }

    @Override
    public String pluginName() {
        return "LeDatStages";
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
                "Vượt Ải (Stages)",
                FunnelMode.SESSION,
                Material.BLAZE_POWDER,
                List.of(
                        new StepDef(1, "Vào ải", TriggerType.EXTERNAL, "", List.of(), 0),
                        new StepDef(2, "Hoàn thành ải", TriggerType.EXTERNAL, "", List.of(), 0),
                        new StepDef(3, "Nhận thưởng", TriggerType.EXTERNAL, "", List.of(), 0)
                )
        );
        ctx.tracking().registerDynamicFunnel(def);

        Class<?> snapClass = DynamicEventBridge.loadClass(cl, "org.ledat.leDatStages.api.StageRunSnapshot");
        MethodHandle snapParticipants = DynamicEventBridge.findVirtual(snapClass, "participants", Set.class);

        int wired = 0;

        Class<?> joinEv = DynamicEventBridge.loadClass(cl, "org.ledat.leDatStages.events.StageParticipantJoinEvent");
        MethodHandle joinPlayerId = DynamicEventBridge.findVirtual(joinEv, "getPlayerId", UUID.class);
        if (joinPlayerId != null && bridge.registerEvent(
                id(), cl, "org.ledat.leDatStages.events.StageParticipantJoinEvent", true, ev -> {
                    try {
                        UUID uuid = (UUID) joinPlayerId.invoke(ev);
                        ctx.runOnPlayerMain(uuid, p -> {
                            ctx.tracking().recordStep(p, FUNNEL_KEY, 1, def);
                            ctx.tracking().recordFeature(p, "stages", FeatureKind.ADOPTION, "Vượt ải (Stages)");
                            ctx.tracking().markEngaged(p);
                            triggers.incrementAndGet();
                        });
                    } catch (Throwable t) {
                        bridge.warnThrottled(id(), t);
                    }
                })) {
            wired++;
        }

        Class<?> compEv = DynamicEventBridge.loadClass(cl, "org.ledat.leDatStages.events.StageRunCompleteEvent");
        MethodHandle compGetRun = DynamicEventBridge.findVirtual(compEv, "getRun", snapClass);
        if (compGetRun != null && snapParticipants != null && bridge.registerEvent(
                id(), cl, "org.ledat.leDatStages.events.StageRunCompleteEvent", true, ev -> {
                    try {
                        Object run = compGetRun.invoke(ev);
                        if (run == null) return;
                        Set<?> players = (Set<?>) snapParticipants.invoke(run);
                        if (players == null) return;
                        for (Object rawId : players) {
                            if (rawId instanceof UUID uuid) {
                                ctx.runOnPlayerMain(uuid, p -> {
                                    ctx.tracking().recordStep(p, FUNNEL_KEY, 2, def);
                                    triggers.incrementAndGet();
                                });
                            }
                        }
                    } catch (Throwable t) {
                        bridge.warnThrottled(id(), t);
                    }
                })) {
            wired++;
        }

        Class<?> failEv = DynamicEventBridge.loadClass(cl, "org.ledat.leDatStages.events.StageRunFailEvent");
        MethodHandle failGetRun = DynamicEventBridge.findVirtual(failEv, "getRun", snapClass);
        MethodHandle failGetReason = DynamicEventBridge.findVirtual(failEv, "getReason", String.class);
        if (failGetRun != null && snapParticipants != null && bridge.registerEvent(
                id(), cl, "org.ledat.leDatStages.events.StageRunFailEvent", true, ev -> {
                    try {
                        Object run = failGetRun.invoke(ev);
                        if (run == null) return;
                        String rawReason = failGetReason != null ? (String) failGetReason.invoke(ev) : "";
                        String cleanReason = sanitizeShortReason(rawReason);
                        String frictionKey = cleanReason.isEmpty()
                                ? "friction:stage_fail"
                                : "friction:stage_fail:" + cleanReason;
                        String label = cleanReason.isEmpty()
                                ? "Thất bại ải Stages"
                                : "Thất bại ải: " + cleanReason;
                        Set<?> players = (Set<?>) snapParticipants.invoke(run);
                        if (players == null) return;
                        for (Object rawId : players) {
                            if (rawId instanceof UUID uuid) {
                                ctx.runOnPlayerMain(uuid, p -> {
                                    ctx.tracking().recordFeature(p, frictionKey, FeatureKind.FRICTION, label);
                                    triggers.incrementAndGet();
                                });
                            }
                        }
                    } catch (Throwable t) {
                        bridge.warnThrottled(id(), t);
                    }
                })) {
            wired++;
        }

        Class<?> claimEv = DynamicEventBridge.loadClass(cl, "org.ledat.leDatStages.events.StageRewardClaimedEvent");
        MethodHandle claimPlayerId = DynamicEventBridge.findVirtual(claimEv, "getPlayerId", UUID.class);
        if (claimPlayerId != null && bridge.registerEvent(
                id(), cl, "org.ledat.leDatStages.events.StageRewardClaimedEvent", true, ev -> {
                    try {
                        UUID uuid = (UUID) claimPlayerId.invoke(ev);
                        ctx.runOnPlayerMain(uuid, p -> {
                            ctx.tracking().recordStep(p, FUNNEL_KEY, 3, def);
                            triggers.incrementAndGet();
                        });
                    } catch (Throwable t) {
                        bridge.warnThrottled(id(), t);
                    }
                })) {
            wired++;
        }

        return wired > 0
                ? new HookStatus(id(), pluginName(), HookStatus.State.ACTIVE, wired + " stage events", 0L)
                : new HookStatus(id(), pluginName(), HookStatus.State.FAILED, "events missing", 0L);
    }

    @Override
    public long triggerCount() {
        return triggers.get();
    }

    private static String sanitizeShortReason(String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        String clean = FeatureRegistry.sanitizeKey(raw);
        return clean.length() <= 20 ? clean : clean.substring(0, 20);
    }
}
