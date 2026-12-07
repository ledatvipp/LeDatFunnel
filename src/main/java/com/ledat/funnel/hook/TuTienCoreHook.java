package com.ledat.funnel.hook;

import com.ledat.funnel.core.FeatureRegistry;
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
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Zero-dependency hook for TuTienCore (IS7-TuTien & MR-SkyTuTien):
 * auto-tracks the 25-step Journey onboarding funnel, realm progression, rebirths, class skills,
 * spirit-root tempering, and fortuitous encounters purely from RAM snapshots and events.
 */
public final class TuTienCoreHook implements PluginHook {

    private static final String FUNNEL_JOURNEY = "ttcore_journey";
    private static final String FUNNEL_REALMS = "ttcore_realms";
    private static final int MAX_REALM_STEPS = 10;

    private final AtomicLong triggers = new AtomicLong();

    private Plugin targetPlugin;
    private FunnelDef journeyDef;
    private FunnelDef realmsDef;

    private Field appField;
    private MethodHandle appContextMethod;
    private MethodHandle ctxFindMethod;
    private Class<?> publisherClass;
    private MethodHandle publisherSnapshotMethod;
    private MethodHandle snapshotLessonsMethod;
    private MethodHandle snapshotArchivedMethod;
    private MethodHandle snapshotRealmMethod;
    private MethodHandle lessonResolvedMethod;
    private MethodHandle lessonStepMethod;
    private volatile Object cachedPublisher;

    @Override
    public String id() {
        return "tutien-core";
    }

    @Override
    public String pluginName() {
        return "TuTienCore";
    }

    @Override
    public HookStatus install(HookContext ctx) {
        targetPlugin = Bukkit.getPluginManager().getPlugin(pluginName());
        if (targetPlugin == null || !targetPlugin.isEnabled()) {
            return new HookStatus(id(), pluginName(), HookStatus.State.NOT_INSTALLED, "not enabled", 0L);
        }
        ClassLoader cl = targetPlugin.getClass().getClassLoader();

        journeyDef = buildJourneyDef(cl);
        if (journeyDef != null) {
            ctx.tracking().registerDynamicFunnel(journeyDef);
        }
        realmsDef = buildRealmsDef();
        ctx.tracking().registerDynamicFunnel(realmsDef);

        appField = DynamicEventBridge.findField(targetPlugin.getClass(), "application");
        Class<?> appClass = DynamicEventBridge.loadClass(cl, "org.tutien.SimulatorPluginApplication");
        Class<?> ctxClass = DynamicEventBridge.loadClass(cl, "org.tutien.simulator.runtime.SimulatorApplicationContext");
        publisherClass = DynamicEventBridge.loadClass(cl, "org.tutien.simulator.journey.JourneySnapshotPublisher");
        Class<?> snapshotClass = DynamicEventBridge.loadClass(cl, "org.tutien.simulator.journey.JourneySnapshot");
        Class<?> lessonClass = DynamicEventBridge.loadClass(cl, "org.tutien.simulator.journey.JourneySnapshot$Lesson");

        appContextMethod = DynamicEventBridge.findVirtual(appClass, "context", Optional.class);
        ctxFindMethod = DynamicEventBridge.findVirtual(ctxClass, "find", Optional.class, Class.class);
        publisherSnapshotMethod = DynamicEventBridge.findVirtual(publisherClass, "snapshot", Optional.class, UUID.class);
        snapshotLessonsMethod = DynamicEventBridge.findVirtual(snapshotClass, "lessons", List.class);
        snapshotArchivedMethod = DynamicEventBridge.findVirtual(snapshotClass, "archived", boolean.class);
        snapshotRealmMethod = DynamicEventBridge.findVirtual(snapshotClass, "realm", int.class);
        lessonResolvedMethod = DynamicEventBridge.findVirtual(lessonClass, "resolved", boolean.class);
        lessonStepMethod = DynamicEventBridge.findAnyVirtual(lessonClass, "step", Enum.class);

        int eventHooks = registerEvents(ctx, cl);
        String detail = (journeyDef != null ? journeyDef.stepCount() + " journey steps" : "events only")
                + ", " + eventHooks + " events";
        return new HookStatus(id(), pluginName(), HookStatus.State.ACTIVE, detail, 0L);
    }

    @Override
    public void pollOnline(Player player, HookContext ctx) {
        if (journeyDef == null || publisherSnapshotMethod == null || lessonResolvedMethod == null || lessonStepMethod == null) {
            return;
        }
        Object pub = resolvePublisher();
        if (pub == null) {
            return;
        }
        try {
            Optional<?> opt = (Optional<?>) publisherSnapshotMethod.invoke(pub, player.getUniqueId());
            if (opt == null || opt.isEmpty()) {
                return;
            }
            Object snap = opt.get();
            boolean archived = snapshotArchivedMethod != null && (boolean) snapshotArchivedMethod.invoke(snap);
            int highest = archived ? journeyDef.stepCount() : 0;

            List<?> lessons = (List<?>) snapshotLessonsMethod.invoke(snap);
            if (lessons != null) {
                for (Object lesson : lessons) {
                    if ((boolean) lessonResolvedMethod.invoke(lesson)) {
                        Enum<?> step = (Enum<?>) lessonStepMethod.invoke(lesson);
                        if (step != null) {
                            highest = Math.max(highest, Math.min(journeyDef.stepCount(), step.ordinal() + 1));
                        }
                    }
                }
            }
            if (highest > 0) {
                if (ctx.tracking().recordStep(player, FUNNEL_JOURNEY, highest, journeyDef)) {
                    triggers.incrementAndGet();
                }
                if (highest > 1) {
                    ctx.tracking().markEngaged(player);
                }
            }
            if (snapshotRealmMethod != null) {
                int realm = (int) snapshotRealmMethod.invoke(snap);
                if (realm >= 0) {
                    int step = Math.max(1, Math.min(MAX_REALM_STEPS, realm + 1));
                    ctx.tracking().recordStep(player, FUNNEL_REALMS, step, realmsDef);
                }
            }
        } catch (Throwable t) {
            ctx.bridge().warnThrottled(id(), t);
        }
    }

    @Override
    public long triggerCount() {
        return triggers.get();
    }

    private int registerEvents(HookContext ctx, ClassLoader cl) {
        int count = 0;
        DynamicEventBridge bridge = ctx.bridge();

        Class<?> realmEvent = DynamicEventBridge.loadClass(cl, "org.tutien.api.simulator.v3.event.SimulatorRealmAdvancePostEvent");
        MethodHandle realmPlayer = DynamicEventBridge.findVirtual(realmEvent, "getPlayer", UUID.class);
        MethodHandle realmNewIdx = DynamicEventBridge.findVirtual(realmEvent, "getNewRealmIndex", int.class);
        if (realmPlayer != null && realmNewIdx != null && bridge.registerEvent(
                id(), cl, "org.tutien.api.simulator.v3.event.SimulatorRealmAdvancePostEvent", true, ev -> {
                    try {
                        UUID uuid = (UUID) realmPlayer.invoke(ev);
                        int nextRealm = (int) realmNewIdx.invoke(ev);
                        ctx.runOnPlayerMain(uuid, p -> {
                            ctx.tracking().recordFeature(p, "tutien_realm", FeatureKind.ADOPTION, "Đột phá cảnh giới");
                            ctx.tracking().markEngaged(p);
                            ctx.tracking().recordStep(p, FUNNEL_REALMS,
                                    Math.max(1, Math.min(MAX_REALM_STEPS, nextRealm + 1)), realmsDef);
                            triggers.incrementAndGet();
                        });
                    } catch (Throwable t) {
                        bridge.warnThrottled(id(), t);
                    }
                })) {
            count++;
        }

        Class<?> rebirthEvent = DynamicEventBridge.loadClass(cl, "org.tutien.api.simulator.v3.event.SimulatorRebirthPostEvent");
        MethodHandle rebirthPlayer = DynamicEventBridge.findVirtual(rebirthEvent, "getPlayer", UUID.class);
        if (rebirthPlayer != null && bridge.registerEvent(
                id(), cl, "org.tutien.api.simulator.v3.event.SimulatorRebirthPostEvent", true, ev -> {
                    try {
                        UUID uuid = (UUID) rebirthPlayer.invoke(ev);
                        ctx.runOnPlayerMain(uuid, p -> {
                            ctx.tracking().recordFeature(p, "tutien_rebirth", FeatureKind.ADOPTION, "Chuyển sinh Tu Tiên");
                            ctx.tracking().markEngaged(p);
                            triggers.incrementAndGet();
                        });
                    } catch (Throwable t) {
                        bridge.warnThrottled(id(), t);
                    }
                })) {
            count++;
        }

        Class<?> skillEvent = DynamicEventBridge.loadClass(cl, "org.tutien.simulator.api.event.TuTienClassSkillCastEvent");
        MethodHandle skillPlayer = DynamicEventBridge.findVirtual(skillEvent, "getPlayer", Player.class);
        if (skillPlayer != null && bridge.registerEvent(
                id(), cl, "org.tutien.simulator.api.event.TuTienClassSkillCastEvent", true, ev -> {
                    try {
                        Player p = (Player) skillPlayer.invoke(ev);
                        ctx.runOnPlayerMain(p, online -> {
                            ctx.tracking().recordFeature(online, "tutien_skill", FeatureKind.ADOPTION, "Kỹ năng môn phái");
                            ctx.tracking().markEngaged(online);
                            triggers.incrementAndGet();
                        });
                    } catch (Throwable t) {
                        bridge.warnThrottled(id(), t);
                    }
                })) {
            count++;
        }

        Class<?> temperEvent = DynamicEventBridge.loadClass(cl, "org.tutien.simulator.api.event.TuTienSpiritRootTemperEvent");
        MethodHandle temperPlayerId = DynamicEventBridge.findVirtual(temperEvent, "getPlayerId", UUID.class);
        if (temperPlayerId != null && bridge.registerEvent(
                id(), cl, "org.tutien.simulator.api.event.TuTienSpiritRootTemperEvent", true, ev -> {
                    try {
                        UUID uuid = (UUID) temperPlayerId.invoke(ev);
                        ctx.runOnPlayerMain(uuid, online -> {
                            ctx.tracking().recordFeature(online, "tutien_temper", FeatureKind.ADOPTION, "Tôi luyện linh căn");
                            ctx.tracking().markEngaged(online);
                            triggers.incrementAndGet();
                        });
                    } catch (Throwable t) {
                        bridge.warnThrottled(id(), t);
                    }
                })) {
            count++;
        }

        Class<?> encEvent = DynamicEventBridge.loadClass(cl, "org.tutien.simulator.api.event.TuTienFortuitousEncounterEvent");
        MethodHandle encPlayerId = DynamicEventBridge.findVirtual(encEvent, "getPlayerId", UUID.class);
        if (encPlayerId != null && bridge.registerEvent(
                id(), cl, "org.tutien.simulator.api.event.TuTienFortuitousEncounterEvent", true, ev -> {
                    try {
                        UUID uuid = (UUID) encPlayerId.invoke(ev);
                        ctx.runOnPlayerMain(uuid, online -> {
                            ctx.tracking().recordFeature(online, "tutien_encounter", FeatureKind.ADOPTION, "Kỳ ngộ Tu Tiên");
                            triggers.incrementAndGet();
                        });
                    } catch (Throwable t) {
                        bridge.warnThrottled(id(), t);
                    }
                })) {
            count++;
        }

        // Legacy / MineRua TuTienCore package (com.turtle.tutiencore.api.event.*)
        count += registerTurtleTuTienEvents(ctx, cl, bridge);

        return count;
    }

    private int registerTurtleTuTienEvents(HookContext ctx, ClassLoader cl, DynamicEventBridge bridge) {
        int count = 0;

        Class<?> btSuccessClass = DynamicEventBridge.loadClass(cl, "com.turtle.tutiencore.api.event.RealmBreakthroughSuccessEvent");
        MethodHandle btSuccessPlayer = DynamicEventBridge.findVirtual(btSuccessClass, "getPlayer", Player.class);
        if (btSuccessPlayer != null && bridge.registerEvent(
                id(), cl, "com.turtle.tutiencore.api.event.RealmBreakthroughSuccessEvent", true, ev -> {
                    try {
                        Player p = (Player) btSuccessPlayer.invoke(ev);
                        ctx.runOnPlayerMain(p, online -> {
                            ctx.tracking().setPlayerContext(online, "tutien:breakthrough_success");
                            ctx.tracking().recordFeature(online, "tutien_realm", FeatureKind.ADOPTION, "Đột phá cảnh giới");
                            ctx.tracking().markEngaged(online);
                            triggers.incrementAndGet();
                        });
                    } catch (Throwable t) {
                        bridge.warnThrottled(id(), t);
                    }
                })) {
            count++;
        }

        Class<?> btFailClass = DynamicEventBridge.loadClass(cl, "com.turtle.tutiencore.api.event.RealmBreakthroughFailEvent");
        MethodHandle btFailPlayer = DynamicEventBridge.findVirtual(btFailClass, "getPlayer", Player.class);
        if (btFailPlayer != null && bridge.registerEvent(
                id(), cl, "com.turtle.tutiencore.api.event.RealmBreakthroughFailEvent", true, ev -> {
                    try {
                        Player p = (Player) btFailPlayer.invoke(ev);
                        ctx.runOnPlayerMain(p, online -> {
                            ctx.tracking().setPlayerContext(online, "tutien_breakthrough_fail");
                            ctx.tracking().recordFeature(online, "friction:tutien_breakthrough_fail", FeatureKind.FRICTION,
                                    FeatureRegistry.defaultDisplayName("friction:tutien_breakthrough_fail"));
                            triggers.incrementAndGet();
                        });
                    } catch (Throwable t) {
                        bridge.warnThrottled(id(), t);
                    }
                })) {
            count++;
        }

        Class<?> subAdvClass = DynamicEventBridge.loadClass(cl, "com.turtle.tutiencore.api.event.SubRealmAdvanceEvent");
        MethodHandle subAdvPlayer = DynamicEventBridge.findVirtual(subAdvClass, "getPlayer", Player.class);
        if (subAdvPlayer != null && bridge.registerEvent(
                id(), cl, "com.turtle.tutiencore.api.event.SubRealmAdvanceEvent", true, ev -> {
                    try {
                        Player p = (Player) subAdvPlayer.invoke(ev);
                        ctx.runOnPlayerMain(p, online -> {
                            ctx.tracking().recordFeature(online, "tutien_realm", FeatureKind.ADOPTION, "Đột phá cảnh giới");
                            ctx.tracking().markEngaged(online);
                            triggers.incrementAndGet();
                        });
                    } catch (Throwable t) {
                        bridge.warnThrottled(id(), t);
                    }
                })) {
            count++;
        }

        Class<?> lcRollClass = DynamicEventBridge.loadClass(cl, "com.turtle.tutiencore.api.event.LinhCanRollEvent");
        MethodHandle lcRollPlayer = DynamicEventBridge.findVirtual(lcRollClass, "getPlayer", Player.class);
        if (lcRollPlayer != null && bridge.registerEvent(
                id(), cl, "com.turtle.tutiencore.api.event.LinhCanRollEvent", true, ev -> {
                    try {
                        Player p = (Player) lcRollPlayer.invoke(ev);
                        ctx.runOnPlayerMain(p, online -> {
                            ctx.tracking().recordFeature(online, "tutien_temper", FeatureKind.ADOPTION, "Tôi luyện linh căn");
                            ctx.tracking().markEngaged(online);
                            triggers.incrementAndGet();
                        });
                    } catch (Throwable t) {
                        bridge.warnThrottled(id(), t);
                    }
                })) {
            count++;
        }

        Class<?> phRollClass = DynamicEventBridge.loadClass(cl, "com.turtle.tutiencore.api.event.PhysiqueRollEvent");
        MethodHandle phRollPlayer = DynamicEventBridge.findVirtual(phRollClass, "getPlayer", Player.class);
        if (phRollPlayer != null && bridge.registerEvent(
                id(), cl, "com.turtle.tutiencore.api.event.PhysiqueRollEvent", true, ev -> {
                    try {
                        Player p = (Player) phRollPlayer.invoke(ev);
                        ctx.runOnPlayerMain(p, online -> {
                            ctx.tracking().recordFeature(online, "tutien_physique", FeatureKind.ADOPTION,
                                    FeatureRegistry.defaultDisplayName("tutien_physique"));
                            ctx.tracking().markEngaged(online);
                            triggers.incrementAndGet();
                        });
                    } catch (Throwable t) {
                        bridge.warnThrottled(id(), t);
                    }
                })) {
            count++;
        }

        return count;
    }

    private Object resolvePublisher() {
        Object pub = cachedPublisher;
        if (pub != null) {
            return pub;
        }
        if (appField == null || appContextMethod == null || ctxFindMethod == null || publisherClass == null) {
            return null;
        }
        try {
            Object ref = appField.get(targetPlugin);
            if (!(ref instanceof AtomicReference<?> atomic)) {
                return null;
            }
            Object app = atomic.get();
            if (app == null) {
                return null;
            }
            Optional<?> optCtx = (Optional<?>) appContextMethod.invoke(app);
            if (optCtx == null || optCtx.isEmpty()) {
                return null;
            }
            Optional<?> optPub = (Optional<?>) ctxFindMethod.invoke(optCtx.get(), publisherClass);
            if (optPub != null && optPub.isPresent()) {
                cachedPublisher = optPub.get();
                return cachedPublisher;
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static FunnelDef buildJourneyDef(ClassLoader cl) {
        Class<?> enumClass = DynamicEventBridge.loadClass(cl, "org.tutien.simulator.journey.JourneyStep");
        if (enumClass == null || !enumClass.isEnum()) {
            return null;
        }
        MethodHandle titleMethod = DynamicEventBridge.findVirtual(enumClass, "title", String.class);
        Object[] constants = enumClass.getEnumConstants();
        if (constants == null || constants.length == 0) {
            return null;
        }
        int limit = Math.min(250, constants.length);
        List<StepDef> steps = new ArrayList<>(limit);
        for (int i = 0; i < limit; i++) {
            String title = ((Enum<?>) constants[i]).name();
            if (titleMethod != null) {
                try {
                    String raw = (String) titleMethod.invoke(constants[i]);
                    String clean = TutorialHook.stripColors(raw);
                    if (!clean.isBlank()) {
                        title = clean;
                    }
                } catch (Throwable ignored) {
                }
            }
            steps.add(new StepDef(i + 1, title, TriggerType.EXTERNAL, "", List.of(), 0));
        }
        return new FunnelDef(FUNNEL_JOURNEY, "Hành Trình Tu Tiên", FunnelMode.ONBOARDING, Material.ENCHANTED_BOOK, steps);
    }

    private static FunnelDef buildRealmsDef() {
        List<StepDef> steps = new ArrayList<>(MAX_REALM_STEPS);
        for (int i = 1; i <= MAX_REALM_STEPS; i++) {
            steps.add(new StepDef(i, "Cảnh Giới " + i, TriggerType.EXTERNAL, "", List.of(), 0));
        }
        return new FunnelDef(FUNNEL_REALMS, "Cảnh Giới Tu Tiên", FunnelMode.ONBOARDING, Material.NETHER_STAR, steps);
    }
}
