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
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Hooks {@code LeDatGarden} passive/harvest loop events for automatic garden harvest funnel tracking.
 */
public final class LeDatGardenHook implements PluginHook {

    private static final String FUNNEL_KEY = "garden_harvest";

    private final AtomicLong triggers = new AtomicLong();

    @Override
    public String id() {
        return "ledat-garden";
    }

    @Override
    public String pluginName() {
        return "LeDatGarden";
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
                "Thu hoạch Vườn (LeDatGarden)",
                FunnelMode.SESSION,
                Material.WHEAT,
                List.of(
                        new StepDef(1, "Sinh sản lượng", TriggerType.EXTERNAL, "", List.of(), 0),
                        new StepDef(2, "Thu hoạch vào kho", TriggerType.EXTERNAL, "", List.of(), 0),
                        new StepDef(3, "Rút / bán sản phẩm", TriggerType.EXTERNAL, "", List.of(), 0)
                )
        );
        ctx.tracking().registerDynamicFunnel(def);

        int wired = 0;
        String[] eventNames = {
                "vn.ledat.garden.event.ProductGeneratedEvent",
                "vn.ledat.garden.event.ProductClaimedEvent",
                "vn.ledat.garden.event.ProductWithdrawnEvent"
        };
        for (int i = 0; i < eventNames.length; i++) {
            int step = i + 1;
            String className = eventNames[i];
            Class<?> evClass = DynamicEventBridge.loadClass(cl, className);
            MethodHandle getPlayerUuid = DynamicEventBridge.findAnyVirtual(evClass, "getPlayerUuid", UUID.class);
            if (getPlayerUuid != null && bridge.registerEvent(
                    id(), cl, className, true, ev -> {
                        try {
                            UUID uuid = (UUID) getPlayerUuid.invoke(ev);
                            ctx.runOnPlayerMain(uuid, p -> {
                                ctx.tracking().recordStep(p, FUNNEL_KEY, step, def);
                                if (step >= 2) {
                                    ctx.tracking().recordFeature(p, "ledat_garden", FeatureKind.ADOPTION,
                                            FeatureRegistry.defaultDisplayName("ledat_garden"));
                                    ctx.tracking().markEngaged(p);
                                }
                                triggers.incrementAndGet();
                            });
                        } catch (Throwable t) {
                            bridge.warnThrottled(id(), t);
                        }
                    })) {
                wired++;
            }
        }

        return wired > 0
                ? new HookStatus(id(), pluginName(), HookStatus.State.ACTIVE, wired + " garden events", 0L)
                : new HookStatus(id(), pluginName(), HookStatus.State.FAILED, "no LeDatGarden events wired", 0L);
    }

    @Override
    public long triggerCount() {
        return triggers.get();
    }
}
