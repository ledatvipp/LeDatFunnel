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
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Hooks {@code GenTutorial} internal session step indices, away detection, and tutorial skip actions
 * so GenPvP admins see exact step-level drop-offs in {@code gen_tutorial}.
 */
public final class GenTutorialHook implements PluginHook {

    public static final String FUNNEL_KEY = "gen_tutorial";

    private record GenTutTracker(int lastRawIndex, boolean skipped) {
    }

    private final AtomicLong triggers = new AtomicLong();
    private final ConcurrentHashMap<UUID, GenTutTracker> activeTrackers = new ConcurrentHashMap<>();

    private Map<?, ?> sessionsMap;
    private Field sessIndexField;
    private Field sessAwayField;
    private Field sessSkipAtField;
    private FunnelDef funnelDef;
    private boolean chapterGrouped;
    private int[] stepToChapterBucket = new int[0];

    @Override
    public String id() {
        return "gen-tutorial";
    }

    @Override
    public String pluginName() {
        return "GenTutorial";
    }

    @Override
    public HookStatus install(HookContext ctx) {
        Plugin target = Bukkit.getPluginManager().getPlugin(pluginName());
        if (target == null || !target.isEnabled()) {
            return new HookStatus(id(), pluginName(), HookStatus.State.NOT_INSTALLED, "not enabled", 0L);
        }
        ClassLoader cl = target.getClass().getClassLoader();
        Class<?> plClass = DynamicEventBridge.loadClass(cl, "com.dex.gentutorial.GenTutorialPlugin");
        Class<?> stepsClass = DynamicEventBridge.loadClass(cl, "com.dex.gentutorial.Steps");
        Class<?> stepClass = DynamicEventBridge.loadClass(cl, "com.dex.gentutorial.Steps$Step");
        Class<?> chapClass = DynamicEventBridge.loadClass(cl, "com.dex.gentutorial.Steps$Chapter");
        Class<?> sessClass = DynamicEventBridge.loadClass(cl, "com.dex.gentutorial.Session");

        Field sessionsField = DynamicEventBridge.findField(plClass, "sessions");
        Field stepsField = DynamicEventBridge.findField(plClass, "steps");
        Field allField = DynamicEventBridge.findField(stepsClass, "all");
        Field chaptersField = DynamicEventBridge.findField(stepsClass, "chapters");

        sessIndexField = DynamicEventBridge.findField(sessClass, "index");
        sessAwayField = DynamicEventBridge.findField(sessClass, "wasAway");
        sessSkipAtField = DynamicEventBridge.findField(sessClass, "skipConfirmAt");

        if (sessionsField == null || sessIndexField == null) {
            return new HookStatus(id(), pluginName(), HookStatus.State.FAILED, "Session/Steps mismatch", 0L);
        }

        List<StepDef> builtSteps = new ArrayList<>();
        try {
            Object rawSessions = sessionsField.get(target);
            if (!(rawSessions instanceof Map<?, ?> map)) {
                return new HookStatus(id(), pluginName(), HookStatus.State.FAILED, "sessions map null", 0L);
            }
            this.sessionsMap = map;

            Object stepsObj = stepsField != null ? stepsField.get(target) : null;
            List<?> all = stepsObj != null && allField != null && allField.get(stepsObj) instanceof List<?> l ? l : List.of();
            List<?> chapters = stepsObj != null && chaptersField != null && chaptersField.get(stepsObj) instanceof List<?> l ? l : List.of();

            MethodHandle stepId = DynamicEventBridge.findVirtual(stepClass, "id", String.class);
            MethodHandle stepChap = DynamicEventBridge.findVirtual(stepClass, "chapter", int.class);
            MethodHandle chapName = DynamicEventBridge.findVirtual(chapClass, "name", String.class);

            if (!all.isEmpty() && all.size() <= 32 && stepId != null) {
                chapterGrouped = false;
                for (int i = 0; i < all.size(); i++) {
                    String sid = (String) stepId.invoke(all.get(i));
                    builtSteps.add(new StepDef(i + 1, "Bước " + (i + 1) + ": " + sid, TriggerType.EXTERNAL, "", List.of(), 0));
                }
            } else if (!chapters.isEmpty() && chapName != null) {
                chapterGrouped = true;
                int limit = Math.min(chapters.size(), 10);
                for (int i = 0; i < limit; i++) {
                    String cname = (String) chapName.invoke(chapters.get(i));
                    String clean = cname != null && !cname.isBlank() ? cname.replaceAll("&[0-9a-fk-or]", "") : "Chương " + (i + 1);
                    builtSteps.add(new StepDef(i + 1, clean, TriggerType.EXTERNAL, "", List.of(), 0));
                }
                if (!all.isEmpty() && stepChap != null) {
                    stepToChapterBucket = new int[all.size()];
                    for (int i = 0; i < all.size(); i++) {
                        int ch = (int) stepChap.invoke(all.get(i));
                        stepToChapterBucket[i] = Math.max(1, Math.min(limit, ch + 1));
                    }
                }
            }
        } catch (Throwable t) {
            return new HookStatus(id(), pluginName(), HookStatus.State.FAILED, "GenTutorial inspect failed", 0L);
        }

        if (builtSteps.isEmpty()) {
            chapterGrouped = false;
            builtSteps.add(new StepDef(1, "Bắt đầu GenTutorial", TriggerType.EXTERNAL, "", List.of(), 0));
            builtSteps.add(new StepDef(2, "Giữa hướng dẫn GenTutorial", TriggerType.EXTERNAL, "", List.of(), 0));
        }
        builtSteps.add(new StepDef(builtSteps.size() + 1, "Hoàn thành GenTutorial", TriggerType.EXTERNAL, "", List.of(), 0));

        funnelDef = new FunnelDef(
                FUNNEL_KEY,
                "Hướng Dẫn GenTutorial",
                FunnelMode.ONBOARDING,
                Material.COMPASS,
                List.copyOf(builtSteps)
        );
        ctx.tracking().registerDynamicFunnel(funnelDef);
        ctx.tracking().registerCommandObserver((player, label) -> {
            if ("huongdan".equals(label) || "gentutorial".equals(label)) {
                ctx.tracking().setPlayerContext(player, "gentut:cmd");
                ctx.tracking().recordFeature(player, "gen_tutorial", FeatureKind.ADOPTION, "Hướng dẫn GenTutorial");
                ctx.tracking().markUsedMenuOrCmd(player);
                triggers.incrementAndGet();
            }
        });

        return new HookStatus(id(), pluginName(), HookStatus.State.ACTIVE,
                "GenTutorial (" + funnelDef.stepCount() + " steps)", 0L);
    }

    @Override
    public void pollOnline(Player player, HookContext ctx) {
        if (sessionsMap == null || sessIndexField == null) {
            return;
        }
        UUID uuid = player.getUniqueId();
        try {
            Object sess = sessionsMap.get(uuid);
            if (sess != null) {
                int rawIdx = sessIndexField.getInt(sess);
                boolean away = sessAwayField != null && sessAwayField.getBoolean(sess);
                long skipAt = sessSkipAtField != null ? sessSkipAtField.getLong(sess) : 0L;

                int clampedStep = resolveFunnelStep(rawIdx);
                ctx.tracking().recordFeature(player, "gen_tutorial", FeatureKind.ADOPTION, "Hướng dẫn GenTutorial");
                ctx.tracking().setPlayerContext(player, "gentut:step_" + Math.min(12, Math.max(1, rawIdx + 1)));
                ctx.tracking().recordStep(player, FUNNEL_KEY, 1, funnelDef);
                if (clampedStep > 1) {
                    ctx.tracking().recordStep(player, FUNNEL_KEY, clampedStep, funnelDef);
                }
                if (away) {
                    ctx.tracking().recordFeature(player, "friction:gentut_away", FeatureKind.FRICTION,
                            "Đi lạc khỏi vùng hướng dẫn GenTutorial");
                    ctx.tracking().recordTutorialStepFriction(player, FUNNEL_KEY, clampedStep, "away");
                }
                if (skipAt > 0L) {
                    ctx.tracking().recordFeature(player, "friction:gentut_skip", FeatureKind.FRICTION,
                            "Bỏ qua hướng dẫn GenTutorial");
                }
                if (activeTrackers.size() > 2048) {
                    activeTrackers.clear();
                }
                GenTutTracker prev = activeTrackers.put(uuid, new GenTutTracker(rawIdx, skipAt > 0L));
                if (prev == null || prev.lastRawIndex() != rawIdx || (!prev.skipped() && skipAt > 0L)) {
                    triggers.incrementAndGet();
                }
            } else {
                GenTutTracker prev = activeTrackers.remove(uuid);
                if (prev != null) {
                    ctx.tracking().recordStep(player, FUNNEL_KEY, 1, funnelDef);
                    if (prev.skipped()) {
                        ctx.tracking().recordFeature(player, "friction:gentut_skip", FeatureKind.FRICTION,
                                "Bỏ qua hướng dẫn GenTutorial");
                        ctx.tracking().recordFunnelSkip(
                                player,
                                FUNNEL_KEY,
                                resolveFunnelStep(prev.lastRawIndex()),
                                funnelDef,
                                "skip",
                                "GenTutorial"
                        );
                    } else {
                        ctx.tracking().setPlayerContext(player, "gentut:completed");
                        ctx.tracking().recordStep(player, FUNNEL_KEY, funnelDef.stepCount(), funnelDef);
                    }
                    triggers.incrementAndGet();
                }
            }
        } catch (Throwable t) {
            ctx.bridge().warnThrottled(id(), t);
        }
    }

    private int resolveFunnelStep(int rawIndex) {
        int maxNonFinal = Math.max(1, funnelDef.stepCount() - 1);
        if (chapterGrouped && stepToChapterBucket.length > 0 && rawIndex >= 0) {
            int clampedIdx = Math.min(rawIndex, stepToChapterBucket.length - 1);
            return Math.min(maxNonFinal, stepToChapterBucket[clampedIdx]);
        }
        return Math.min(maxNonFinal, Math.max(1, rawIndex + 1));
    }

    @Override
    public void onPlayerQuit(UUID playerId) {
        activeTrackers.remove(playerId);
    }

    @Override
    public long triggerCount() {
        return triggers.get();
    }
}
