package com.ledat.funnel.hook;

import com.ledat.funnel.listener.TutorialHook;
import com.ledat.funnel.model.FunnelDef;
import com.ledat.funnel.model.FunnelMode;
import com.ledat.funnel.model.HookStatus;
import com.ledat.funnel.model.StepDef;
import com.ledat.funnel.model.TriggerType;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Zero-dependency RAM hook for MAT-Tutorial (MineRua Mai An Tiêm) reading active sessions directly.
 */
public final class MatTutorialHook implements PluginHook {

    private static final String FUNNEL_KEY = "mat_tutorial";

    private final AtomicLong triggers = new AtomicLong();

    private FunnelDef funnelDef;
    private Map<?, ?> sessionsMap;
    private Field stageField;
    private Field completedField;

    @Override
    public String id() {
        return "mat-tutorial";
    }

    @Override
    public String pluginName() {
        return "MAT-Tutorial";
    }

    @Override
    public HookStatus install(HookContext ctx) {
        Plugin target = Bukkit.getPluginManager().getPlugin(pluginName());
        if (target == null || !target.isEnabled()) {
            return new HookStatus(id(), pluginName(), HookStatus.State.NOT_INSTALLED, "not enabled", 0L);
        }
        ClassLoader cl = target.getClass().getClassLoader();
        Class<?> stageEnum = DynamicEventBridge.loadClass(cl, "com.turtle.tutorial.TutorialStage");
        Class<?> progressClass = DynamicEventBridge.loadClass(cl, "com.turtle.tutorial.ProgressStore$Progress");
        Field sessionsField = DynamicEventBridge.findField(target.getClass(), "sessions");
        if (stageEnum == null || !stageEnum.isEnum() || progressClass == null || sessionsField == null) {
            return new HookStatus(id(), pluginName(), HookStatus.State.FAILED, "classes mismatch", 0L);
        }
        try {
            Object rawMap = sessionsField.get(target);
            if (!(rawMap instanceof Map<?, ?> map)) {
                return new HookStatus(id(), pluginName(), HookStatus.State.FAILED, "sessions map null", 0L);
            }
            sessionsMap = map;
            stageField = DynamicEventBridge.findField(progressClass, "stage");
            completedField = DynamicEventBridge.findField(progressClass, "completed");
            Field titleField = DynamicEventBridge.findField(stageEnum, "title");

            Object[] stages = stageEnum.getEnumConstants();
            if (stages == null || stages.length == 0 || stageField == null || completedField == null) {
                return new HookStatus(id(), pluginName(), HookStatus.State.FAILED, "stage fields missing", 0L);
            }
            int limit = Math.min(250, stages.length);
            List<StepDef> steps = new ArrayList<>(limit);
            for (int i = 0; i < limit; i++) {
                String label = ((Enum<?>) stages[i]).name();
                if (titleField != null) {
                    Object rawTitle = titleField.get(stages[i]);
                    if (rawTitle instanceof String s) {
                        String clean = TutorialHook.stripColors(s);
                        if (!clean.isBlank()) {
                            label = clean;
                        }
                    }
                }
                steps.add(new StepDef(i + 1, label, TriggerType.EXTERNAL, "", List.of(), 0));
            }
            funnelDef = new FunnelDef(FUNNEL_KEY, "Mai An Tiêm Tutorial", FunnelMode.ONBOARDING, Material.BAMBOO, steps);
            ctx.tracking().registerDynamicFunnel(funnelDef);
            return new HookStatus(id(), pluginName(), HookStatus.State.ACTIVE, limit + " stages", 0L);
        } catch (Throwable t) {
            return new HookStatus(id(), pluginName(), HookStatus.State.FAILED, t.getClass().getSimpleName(), 0L);
        }
    }

    @Override
    public void pollOnline(Player player, HookContext ctx) {
        if (sessionsMap == null || funnelDef == null) {
            return;
        }
        try {
            Object progress = sessionsMap.get(player.getUniqueId());
            if (progress == null) {
                return;
            }
            boolean completed = completedField.getBoolean(progress);
            Enum<?> stage = (Enum<?>) stageField.get(progress);
            int step = completed
                    ? funnelDef.stepCount()
                    : (stage != null ? Math.min(funnelDef.stepCount(), stage.ordinal() + 1) : 1);
            if (ctx.tracking().recordStep(player, FUNNEL_KEY, step, funnelDef)) {
                triggers.incrementAndGet();
            }
            if (step > 1) {
                ctx.tracking().markEngaged(player);
            }
        } catch (Throwable t) {
            ctx.bridge().warnThrottled(id(), t);
        }
    }

    @Override
    public long triggerCount() {
        return triggers.get();
    }
}
