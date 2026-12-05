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
 * Hooks {@code LeDatBattlePass} quest completion, level-up, and reward claims (handles async events safely).
 */
public final class LeDatBattlePassHook implements PluginHook {

    private static final String FUNNEL_KEY = "battlepass";

    private final AtomicLong triggers = new AtomicLong();

    @Override
    public String id() {
        return "ledat-battlepass";
    }

    @Override
    public String pluginName() {
        return "LeDatBattlePass";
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
                "BattlePass",
                FunnelMode.SESSION,
                Material.EXPERIENCE_BOTTLE,
                List.of(
                        new StepDef(1, "Xong nhiệm vụ BP", TriggerType.EXTERNAL, "", List.of(), 0),
                        new StepDef(2, "Lên cấp BattlePass", TriggerType.EXTERNAL, "", List.of(), 0),
                        new StepDef(3, "Nhận thưởng BP", TriggerType.EXTERNAL, "", List.of(), 0)
                )
        );
        ctx.tracking().registerDynamicFunnel(def);

        int wired = 0;
        if (wireStepEvent(ctx, bridge, cl, "vn.ledat.battlepass.api.event.BattlePassQuestCompleteEvent", 1, def, false)) {
            wired++;
        }
        if (wireStepEvent(ctx, bridge, cl, "vn.ledat.battlepass.api.event.BattlePassLevelUpEvent", 2, def, false)) {
            wired++;
        }
        if (wireStepEvent(ctx, bridge, cl, "vn.ledat.battlepass.api.event.BattlePassRewardClaimEvent", 3, def, true)) {
            wired++;
        }

        return wired > 0
                ? new HookStatus(id(), pluginName(), HookStatus.State.ACTIVE, wired + " battlepass events", 0L)
                : new HookStatus(id(), pluginName(), HookStatus.State.FAILED, "events missing", 0L);
    }

    @Override
    public long triggerCount() {
        return triggers.get();
    }

    private boolean wireStepEvent(
            HookContext ctx,
            DynamicEventBridge bridge,
            ClassLoader cl,
            String eventFqn,
            int step,
            FunnelDef def,
            boolean markMenu
    ) {
        Class<?> evClass = DynamicEventBridge.loadClass(cl, eventFqn);
        MethodHandle getPlayerId = DynamicEventBridge.findVirtual(evClass, "getPlayerId", UUID.class);
        if (getPlayerId == null) {
            return false;
        }
        return bridge.registerEvent(id(), cl, eventFqn, true, ev -> {
            try {
                UUID uuid = (UUID) getPlayerId.invoke(ev);
                ctx.runOnPlayerMain(uuid, p -> {
                    ctx.tracking().recordStep(p, FUNNEL_KEY, step, def);
                    if (step == 1) {
                        ctx.tracking().recordFeature(p, "battlepass", FeatureKind.ADOPTION, "BattlePass");
                        ctx.tracking().markEngaged(p);
                    } else if (markMenu) {
                        ctx.tracking().markUsedMenuOrCmd(p);
                    }
                    triggers.incrementAndGet();
                });
            } catch (Throwable t) {
                bridge.warnThrottled(id(), t);
            }
        });
    }
}
