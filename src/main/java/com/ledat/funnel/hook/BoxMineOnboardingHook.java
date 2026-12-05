package com.ledat.funnel.hook;

import com.ledat.funnel.listener.TutorialHook;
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
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Zero-dependency RAM hook for BM-Onboarding (MineRua BoxMine) reading {@code QuestEngine}
 * and {@code QuestCatalog} without database queries.
 */
public final class BoxMineOnboardingHook implements PluginHook {

    private static final String FUNNEL_KEY = "bm_onboarding";

    private final AtomicLong triggers = new AtomicLong();
    private final ConcurrentHashMap<UUID, Integer> lastRecoverCount = new ConcurrentHashMap<>();

    private FunnelDef funnelDef;
    private int questCount;
    private Object questEngine;
    private MethodHandle getLoadedMethod;
    private MethodHandle introCompletedMethod;
    private MethodHandle activeQuestIndexMethod;
    private MethodHandle darkwaterUnlockedMethod;
    private MethodHandle recoverCountMethod;

    @Override
    public String id() {
        return "bm-onboarding";
    }

    @Override
    public String pluginName() {
        return "BM-Onboarding";
    }

    @Override
    public HookStatus install(HookContext ctx) {
        Plugin target = Bukkit.getPluginManager().getPlugin(pluginName());
        if (target == null || !target.isEnabled()) {
            return new HookStatus(id(), pluginName(), HookStatus.State.NOT_INSTALLED, "not enabled", 0L);
        }
        ClassLoader cl = target.getClass().getClassLoader();
        Field catalogField = DynamicEventBridge.findField(target.getClass(), "questCatalog");
        Field engineField = DynamicEventBridge.findField(target.getClass(), "questEngine");
        if (catalogField == null || engineField == null) {
            return new HookStatus(id(), pluginName(), HookStatus.State.FAILED, "fields missing", 0L);
        }
        try {
            Object catalog = catalogField.get(target);
            questEngine = engineField.get(target);
            if (catalog == null || questEngine == null) {
                return new HookStatus(id(), pluginName(), HookStatus.State.FAILED, "engine not initialized", 0L);
            }
            MethodHandle questsMethod = DynamicEventBridge.findVirtual(catalog.getClass(), "quests", List.class);
            Class<?> specClass = DynamicEventBridge.loadClass(cl, "dev.boxmine.onboarding.config.QuestCatalog$QuestSpec");
            MethodHandle titleMethod = DynamicEventBridge.findVirtual(specClass, "title", String.class);
            if (questsMethod == null || titleMethod == null) {
                return new HookStatus(id(), pluginName(), HookStatus.State.FAILED, "catalog methods missing", 0L);
            }
            List<?> quests = (List<?>) questsMethod.invoke(catalog);
            questCount = quests == null ? 0 : Math.min(240, quests.size());

            List<StepDef> steps = new ArrayList<>(questCount + 3);
            steps.add(new StepDef(1, "Vào Intro", TriggerType.EXTERNAL, "", List.of(), 0));
            steps.add(new StepDef(2, "Hoàn thành Intro", TriggerType.EXTERNAL, "", List.of(), 0));
            for (int i = 0; i < questCount; i++) {
                String title = TutorialHook.stripColors((String) titleMethod.invoke(quests.get(i)));
                if (title.isBlank()) {
                    title = "Quest " + (i + 1);
                }
                steps.add(new StepDef(i + 3, title, TriggerType.EXTERNAL, "", List.of(), 0));
            }
            steps.add(new StepDef(questCount + 3, "Mở khóa Darkwater", TriggerType.EXTERNAL, "", List.of(), 0));
            funnelDef = new FunnelDef(FUNNEL_KEY, "BoxMine Onboarding", FunnelMode.ONBOARDING, Material.WRITABLE_BOOK, steps);
            ctx.tracking().registerDynamicFunnel(funnelDef);

            Class<?> stateClass = DynamicEventBridge.loadClass(cl, "dev.boxmine.onboarding.storage.PlayerOnboardingState");
            getLoadedMethod = DynamicEventBridge.findVirtual(questEngine.getClass(), "getLoaded", stateClass, UUID.class);
            introCompletedMethod = DynamicEventBridge.findVirtual(stateClass, "introCompleted", boolean.class);
            activeQuestIndexMethod = DynamicEventBridge.findVirtual(stateClass, "activeQuestIndex", int.class);
            darkwaterUnlockedMethod = DynamicEventBridge.findVirtual(stateClass, "darkwaterUnlocked", boolean.class);
            recoverCountMethod = DynamicEventBridge.findVirtual(stateClass, "recoverCount", int.class);
            if (getLoadedMethod == null || introCompletedMethod == null || activeQuestIndexMethod == null) {
                return new HookStatus(id(), pluginName(), HookStatus.State.FAILED, "state getters missing", 0L);
            }
            return new HookStatus(id(), pluginName(), HookStatus.State.ACTIVE,
                    steps.size() + " steps (" + questCount + " quests)", 0L);
        } catch (Throwable t) {
            return new HookStatus(id(), pluginName(), HookStatus.State.FAILED, t.getClass().getSimpleName(), 0L);
        }
    }

    @Override
    public void pollOnline(Player player, HookContext ctx) {
        if (questEngine == null || getLoadedMethod == null || funnelDef == null) {
            return;
        }
        try {
            Object state = getLoadedMethod.invoke(questEngine, player.getUniqueId());
            if (state == null) {
                return;
            }
            boolean introDone = (boolean) introCompletedMethod.invoke(state);
            int questIdx = Math.max(0, (int) activeQuestIndexMethod.invoke(state));
            boolean darkwater = darkwaterUnlockedMethod != null && (boolean) darkwaterUnlockedMethod.invoke(state);

            int step = 1;
            if (introDone) {
                step = Math.min(funnelDef.stepCount(), 2 + Math.min(questCount, questIdx));
            }
            if (darkwater) {
                step = funnelDef.stepCount();
            }
            if (ctx.tracking().recordStep(player, FUNNEL_KEY, step, funnelDef)) {
                triggers.incrementAndGet();
            }
            if (step > 1) {
                ctx.tracking().markEngaged(player);
            }

            if (recoverCountMethod != null) {
                int recover = (int) recoverCountMethod.invoke(state);
                Integer prev = lastRecoverCount.put(player.getUniqueId(), recover);
                if (prev != null && recover > prev) {
                    ctx.tracking().recordFeature(
                            player,
                            "friction:bm_recover",
                            FeatureKind.FRICTION,
                            "Kẹt quest BoxMine (Recover)"
                    );
                    triggers.incrementAndGet();
                }
            }
        } catch (Throwable t) {
            ctx.bridge().warnThrottled(id(), t);
        }
    }

    @Override
    public void onPlayerQuit(UUID playerId) {
        lastRecoverCount.remove(playerId);
    }

    @Override
    public long triggerCount() {
        return triggers.get();
    }
}
