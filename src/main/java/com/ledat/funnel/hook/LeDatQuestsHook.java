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
import java.util.concurrent.atomic.AtomicLong;

/**
 * Hooks {@code LeDatQuests} completion and reward-claim events for quest SESSION funnel and adoption.
 */
public final class LeDatQuestsHook implements PluginHook {

    private static final String FUNNEL_KEY = "ledat_quests";

    private final AtomicLong triggers = new AtomicLong();

    @Override
    public String id() {
        return "ledat-quests";
    }

    @Override
    public String pluginName() {
        return "LeDatQuests";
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
                "Nhiệm Vụ (Quests)",
                FunnelMode.SESSION,
                Material.BOOK,
                List.of(
                        new StepDef(1, "Hoàn thành nhiệm vụ", TriggerType.EXTERNAL, "", List.of(), 0),
                        new StepDef(2, "Nhận thưởng nhiệm vụ", TriggerType.EXTERNAL, "", List.of(), 0)
                )
        );
        ctx.tracking().registerDynamicFunnel(def);

        int wired = 0;

        Class<?> compEv = DynamicEventBridge.loadClass(cl, "vn.ledat.quests.api.event.LeDatQuestCompleteEvent");
        MethodHandle compPlayer = DynamicEventBridge.findVirtual(compEv, "player", Player.class);
        if (compPlayer != null && bridge.registerEvent(
                id(), cl, "vn.ledat.quests.api.event.LeDatQuestCompleteEvent", true, ev -> {
                    try {
                        Player player = (Player) compPlayer.invoke(ev);
                        ctx.runOnPlayerMain(player, p -> {
                            ctx.tracking().recordStep(p, FUNNEL_KEY, 1, def);
                            ctx.tracking().recordFeature(p, "quests", FeatureKind.ADOPTION, "Nhiệm vụ");
                            ctx.tracking().markEngaged(p);
                            triggers.incrementAndGet();
                        });
                    } catch (Throwable t) {
                        bridge.warnThrottled(id(), t);
                    }
                })) {
            wired++;
        }

        Class<?> claimEv = DynamicEventBridge.loadClass(cl, "vn.ledat.quests.api.event.LeDatQuestClaimEvent");
        MethodHandle claimPlayer = DynamicEventBridge.findVirtual(claimEv, "player", Player.class);
        if (claimPlayer != null && bridge.registerEvent(
                id(), cl, "vn.ledat.quests.api.event.LeDatQuestClaimEvent", true, ev -> {
                    try {
                        Player player = (Player) claimPlayer.invoke(ev);
                        ctx.runOnPlayerMain(player, p -> {
                            ctx.tracking().recordStep(p, FUNNEL_KEY, 2, def);
                            ctx.tracking().markUsedMenuOrCmd(p);
                            triggers.incrementAndGet();
                        });
                    } catch (Throwable t) {
                        bridge.warnThrottled(id(), t);
                    }
                })) {
            wired++;
        }

        return wired > 0
                ? new HookStatus(id(), pluginName(), HookStatus.State.ACTIVE, wired + " quest events", 0L)
                : new HookStatus(id(), pluginName(), HookStatus.State.FAILED, "events missing", 0L);
    }

    @Override
    public long triggerCount() {
        return triggers.get();
    }
}
