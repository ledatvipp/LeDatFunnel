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
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Hooks {@code LeDatIslandSSB} (IS7-Skyblock) via {@code IslandProgressionApi} snapshots
 * and index discovery/level-up/milestone events.
 */
public final class LeDatIslandSsbHook implements PluginHook {

    private static final String FUNNEL_KEY = "islandssb_progress";
    private static final int MAX_TIER_STEPS = 8;

    private final AtomicLong triggers = new AtomicLong();

    private FunnelDef funnelDef;
    private Class<?> apiClass;
    private volatile Object cachedApi;
    private MethodHandle snapshotMethod;
    private MethodHandle basicGuideCompleteMethod;
    private MethodHandle tierMethod;

    @Override
    public String id() {
        return "ledat-island-ssb";
    }

    @Override
    public String pluginName() {
        return "LeDatIslandSSB";
    }

    @Override
    public HookStatus install(HookContext ctx) {
        Plugin target = Bukkit.getPluginManager().getPlugin(pluginName());
        if (target == null || !target.isEnabled()) {
            return new HookStatus(id(), pluginName(), HookStatus.State.NOT_INSTALLED, "not enabled", 0L);
        }
        ClassLoader cl = target.getClass().getClassLoader();
        DynamicEventBridge bridge = ctx.bridge();

        apiClass = DynamicEventBridge.loadClass(cl, "vn.ledat.islandssb.api.IslandProgressionApi");
        Class<?> snapClass = DynamicEventBridge.loadClass(cl, "vn.ledat.islandssb.api.IslandProgressionApi$Snapshot");
        snapshotMethod = DynamicEventBridge.findVirtual(apiClass, "snapshot", Optional.class, UUID.class);
        basicGuideCompleteMethod = DynamicEventBridge.findVirtual(snapClass, "basicGuideComplete", boolean.class);
        tierMethod = DynamicEventBridge.findVirtual(snapClass, "tier", int.class);

        List<StepDef> steps = new ArrayList<>(MAX_TIER_STEPS + 2);
        steps.add(new StepDef(1, "Bắt đầu đảo IslandSSB", TriggerType.FIRST_JOIN, "", List.of(), 0));
        steps.add(new StepDef(2, "Hoàn thành Basic Guide", TriggerType.EXTERNAL, "", List.of(), 0));
        for (int t = 1; t <= MAX_TIER_STEPS; t++) {
            String label = t == MAX_TIER_STEPS ? "Đạt Tier " + t + "+" : "Đạt Tier " + t;
            steps.add(new StepDef(t + 2, label, TriggerType.EXTERNAL, "", List.of(), 0));
        }
        funnelDef = new FunnelDef(FUNNEL_KEY, "Tiến Trình IslandSSB", FunnelMode.ONBOARDING, Material.OAK_SAPLING, steps);
        ctx.tracking().registerDynamicFunnel(funnelDef);

        int wired = 0;
        if (wirePlayerEvent(ctx, bridge, cl, "vn.ledat.islandssb.index.event.IndexDiscoveryEvent",
                "islandssb_discovery", "Khám phá Index Đảo")) {
            wired++;
        }
        if (wirePlayerEvent(ctx, bridge, cl, "vn.ledat.islandssb.index.event.IndexLevelUpEvent",
                "islandssb_levelup", "Lên cấp Index Đảo")) {
            wired++;
        }
        if (wirePlayerEvent(ctx, bridge, cl, "vn.ledat.islandssb.index.event.IndexMilestoneCompleteEvent",
                "islandssb_milestone", "Mốc thưởng Index Đảo")) {
            wired++;
        }

        return new HookStatus(id(), pluginName(), HookStatus.State.ACTIVE,
                "10 tier steps + " + wired + " index events", 0L);
    }

    @Override
    public void pollOnline(Player player, HookContext ctx) {
        if (funnelDef == null || apiClass == null || snapshotMethod == null || tierMethod == null) {
            return;
        }
        Object api = cachedApi;
        if (api == null) {
            api = Bukkit.getServicesManager().load(apiClass);
            if (api == null) {
                return;
            }
            cachedApi = api;
        }
        try {
            Optional<?> opt = (Optional<?>) snapshotMethod.invoke(api, player.getUniqueId());
            if (opt == null || opt.isEmpty()) {
                return;
            }
            Object snap = opt.get();
            boolean basicDone = basicGuideCompleteMethod != null && (boolean) basicGuideCompleteMethod.invoke(snap);
            int tier = Math.max(0, (int) tierMethod.invoke(snap));

            int step = 1;
            if (basicDone) {
                step = 2;
            }
            if (tier >= 1) {
                step = Math.min(funnelDef.stepCount(), 2 + Math.min(MAX_TIER_STEPS, tier));
            }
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

    private boolean wirePlayerEvent(
            HookContext ctx,
            DynamicEventBridge bridge,
            ClassLoader cl,
            String eventFqn,
            String featureKey,
            String label
    ) {
        Class<?> evClass = DynamicEventBridge.loadClass(cl, eventFqn);
        MethodHandle getPlayer = DynamicEventBridge.findAnyVirtual(evClass, "getPlayer", Player.class);
        if (getPlayer == null) {
            return false;
        }
        return bridge.registerEvent(id(), cl, eventFqn, true, ev -> {
            try {
                Player player = (Player) getPlayer.invoke(ev);
                ctx.runOnPlayerMain(player, p -> {
                    ctx.tracking().recordFeature(p, featureKey, FeatureKind.ADOPTION, label);
                    ctx.tracking().markEngaged(p);
                    triggers.incrementAndGet();
                });
            } catch (Throwable t) {
                bridge.warnThrottled(id(), t);
            }
        });
    }
}
