package com.ledat.funnel.hook;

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
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Hooks {@code LeDatTheForge} super-ore shattering and forge completion events
 * using verified 0..100 {@code QualityTier} thresholds (CRUDE &lt; 70, FINE+ &gt;= 70).
 */
public final class LeDatTheForgeHook implements PluginHook {

    public static final String FUNNEL_KEY = "theforge_session";
    private static final double FINE_QUALITY_MIN = 70.0;

    private final AtomicLong triggers = new AtomicLong();

    @Override
    public String id() {
        return "ledat-theforge";
    }

    @Override
    public String pluginName() {
        return "LeDatTheForge";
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
                "Phễu Rèn Đồ (TheForge)",
                FunnelMode.SESSION,
                Material.ANVIL,
                List.of(
                        new StepDef(1, "Đập Quặng Siêu Cấp", TriggerType.EXTERNAL, "", List.of(), 0),
                        new StepDef(2, "Hoàn thành Rèn", TriggerType.EXTERNAL, "", List.of(), 0),
                        new StepDef(3, "Rèn chất lượng cao (>=70%)", TriggerType.EXTERNAL, "", List.of(), 0)
                )
        );
        ctx.tracking().registerDynamicFunnel(def);

        int wired = 0;

        Class<?> shatterClass = DynamicEventBridge.loadClass(cl, "vn.ledat.theforge.api.event.SuperOreShatteredEvent");
        MethodHandle shatterPlayer = DynamicEventBridge.findVirtual(shatterClass, "getPlayerId", UUID.class);
        if (shatterPlayer != null && bridge.registerEvent(
                id(), cl, "vn.ledat.theforge.api.event.SuperOreShatteredEvent", false, ev -> {
                    try {
                        UUID uuid = (UUID) shatterPlayer.invoke(ev);
                        if (uuid != null) {
                            ctx.runOnPlayerMain(uuid, p -> {
                                ctx.tracking().setPlayerContext(p, "forge:shatter");
                                ctx.tracking().recordFeature(p, "theforge", FeatureKind.ADOPTION,
                                        "Rèn đồ (LeDatTheForge)");
                                ctx.tracking().recordStep(p, FUNNEL_KEY, 1, def);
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

        Class<?> completeClass = DynamicEventBridge.loadClass(cl, "vn.ledat.theforge.api.event.ForgeCompletedEvent");
        MethodHandle completePlayer = DynamicEventBridge.findVirtual(completeClass, "getPlayerId", UUID.class);
        MethodHandle completeQuality = DynamicEventBridge.findVirtual(completeClass, "getQuality", double.class);
        if (completePlayer != null && bridge.registerEvent(
                id(), cl, "vn.ledat.theforge.api.event.ForgeCompletedEvent", false, ev -> {
                    try {
                        UUID uuid = (UUID) completePlayer.invoke(ev);
                        double quality = completeQuality != null ? (double) completeQuality.invoke(ev) : FINE_QUALITY_MIN;
                        if (uuid != null) {
                            ctx.runOnPlayerMain(uuid, p -> {
                                ctx.tracking().recordFeature(p, "theforge", FeatureKind.ADOPTION,
                                        "Rèn đồ (LeDatTheForge)");
                                ctx.tracking().recordStep(p, FUNNEL_KEY, 1, def);
                                ctx.tracking().recordStep(p, FUNNEL_KEY, 2, def);
                                if (quality >= FINE_QUALITY_MIN) {
                                    ctx.tracking().setPlayerContext(p, "forge:done");
                                    ctx.tracking().recordStep(p, FUNNEL_KEY, 3, def);
                                } else {
                                    ctx.tracking().setPlayerContext(p, "forge:low_quality");
                                    ctx.tracking().recordFeature(p, "friction:forge_low_quality", FeatureKind.FRICTION,
                                            "Rèn thất bại / chất lượng thấp");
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

        return wired > 0
                ? new HookStatus(id(), pluginName(), HookStatus.State.ACTIVE, wired + " forge events", 0L)
                : new HookStatus(id(), pluginName(), HookStatus.State.FAILED, "no TheForge events wired", 0L);
    }

    @Override
    public long triggerCount() {
        return triggers.get();
    }
}
