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
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.lang.invoke.MethodHandle;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Hooks {@code SuperiorSkyblock2} island creation, upgrades, and mission completions.
 */
public final class SuperiorSkyblockHook implements PluginHook {

    public static final String FUNNEL_KEY = "ssb2_island";

    private final AtomicLong triggers = new AtomicLong();

    @Override
    public String id() {
        return "superior-skyblock";
    }

    @Override
    public String pluginName() {
        return "SuperiorSkyblock2";
    }

    @Override
    public HookStatus install(HookContext ctx) {
        Plugin target = Bukkit.getPluginManager().getPlugin(pluginName());
        if (target == null || !target.isEnabled()) {
            return new HookStatus(id(), pluginName(), HookStatus.State.NOT_INSTALLED, "not enabled", 0L);
        }
        ClassLoader cl = target.getClass().getClassLoader();
        DynamicEventBridge bridge = ctx.bridge();
        Class<?> superiorPlayerClass = DynamicEventBridge.loadClass(cl, "com.bgsoftware.superiorskyblock.api.wrappers.SuperiorPlayer");
        MethodHandle asPlayer = DynamicEventBridge.findVirtual(superiorPlayerClass, "asPlayer", Player.class);
        if (superiorPlayerClass == null || asPlayer == null) {
            return new HookStatus(id(), pluginName(), HookStatus.State.FAILED, "SuperiorPlayer missing", 0L);
        }

        FunnelDef def = new FunnelDef(
                FUNNEL_KEY,
                "Khởi Đầu Skyblock",
                FunnelMode.ONBOARDING,
                Material.GRASS_BLOCK,
                List.of(
                        new StepDef(1, "Vào server lần đầu", TriggerType.FIRST_JOIN, "", List.of(), 0),
                        new StepDef(2, "Tạo hoặc gia nhập đảo", TriggerType.EXTERNAL, "", List.of(), 0),
                        new StepDef(3, "Nâng cấp hoặc dùng ngân hàng đảo", TriggerType.EXTERNAL, "", List.of(), 0),
                        new StepDef(4, "Hoàn thành nhiệm vụ đảo", TriggerType.EXTERNAL, "", List.of(), 0)
                )
        );
        ctx.tracking().registerDynamicFunnel(def);

        int wired = 0;
        if (wireIslandEvent(ctx, bridge, cl, superiorPlayerClass, asPlayer,
                "com.bgsoftware.superiorskyblock.api.events.IslandCreateEvent", p -> {
                    ctx.tracking().recordStep(p, FUNNEL_KEY, 2, def);
                    ctx.tracking().recordFeature(p, "skyblock_island", FeatureKind.ADOPTION, "Tạo đảo Skyblock");
                    ctx.tracking().markEngaged(p);
                    triggers.incrementAndGet();
                })) {
            wired++;
        }
        if (wireIslandEvent(ctx, bridge, cl, superiorPlayerClass, asPlayer,
                "com.bgsoftware.superiorskyblock.api.events.IslandJoinEvent", p -> {
                    ctx.tracking().recordStep(p, FUNNEL_KEY, 2, def);
                    ctx.tracking().recordFeature(p, "skyblock_island", FeatureKind.ADOPTION, "Tạo / Gia nhập đảo");
                    ctx.tracking().markEngaged(p);
                    triggers.incrementAndGet();
                })) {
            wired++;
        }
        if (wireIslandEvent(ctx, bridge, cl, superiorPlayerClass, asPlayer,
                "com.bgsoftware.superiorskyblock.api.events.IslandUpgradeEvent", p -> {
                    ctx.tracking().recordStep(p, FUNNEL_KEY, 3, def);
                    ctx.tracking().recordFeature(p, "skyblock_upgrade", FeatureKind.ADOPTION, "Nâng cấp đảo Skyblock");
                    ctx.tracking().markEngaged(p);
                    triggers.incrementAndGet();
                })) {
            wired++;
        }
        if (wireIslandEvent(ctx, bridge, cl, superiorPlayerClass, asPlayer,
                "com.bgsoftware.superiorskyblock.api.events.IslandBankDepositEvent", p -> {
                    ctx.tracking().recordStep(p, FUNNEL_KEY, 3, def);
                    ctx.tracking().recordFeature(p, "skyblock_bank", FeatureKind.ADOPTION, "Ngân hàng đảo Skyblock");
                    ctx.tracking().markEngaged(p);
                    triggers.incrementAndGet();
                })) {
            wired++;
        }
        if (wireIslandEvent(ctx, bridge, cl, superiorPlayerClass, asPlayer,
                "com.bgsoftware.superiorskyblock.api.events.MissionCompleteEvent", p -> {
                    ctx.tracking().recordStep(p, FUNNEL_KEY, 4, def);
                    ctx.tracking().recordFeature(p, "skyblock_mission", FeatureKind.ADOPTION, "Nhiệm vụ đảo Skyblock");
                    ctx.tracking().markEngaged(p);
                    triggers.incrementAndGet();
                })) {
            wired++;
        }
        if (wireIslandEvent(ctx, bridge, cl, superiorPlayerClass, asPlayer,
                "com.bgsoftware.superiorskyblock.api.events.IslandDisbandEvent", p -> {
                    ctx.tracking().setPlayerContext(p, "ssb:disband");
                    ctx.tracking().recordFeature(p, "friction:ssb_island_disband", FeatureKind.FRICTION,
                            FeatureRegistry.defaultDisplayName("friction:ssb_island_disband"));
                    triggers.incrementAndGet();
                })) {
            wired++;
        }
        if (wireIslandEvent(ctx, bridge, cl, superiorPlayerClass, asPlayer,
                "com.bgsoftware.superiorskyblock.api.events.IslandWorldResetEvent", p -> {
                    ctx.tracking().setPlayerContext(p, "ssb:reset");
                    ctx.tracking().recordFeature(p, "friction:ssb_island_reset", FeatureKind.FRICTION,
                            FeatureRegistry.defaultDisplayName("friction:ssb_island_reset"));
                    triggers.incrementAndGet();
                })) {
            wired++;
        }

        return wired > 0
                ? new HookStatus(id(), pluginName(), HookStatus.State.ACTIVE, wired + " island events", 0L)
                : new HookStatus(id(), pluginName(), HookStatus.State.FAILED, "events missing", 0L);
    }

    @Override
    public long triggerCount() {
        return triggers.get();
    }

    private boolean wireIslandEvent(
            HookContext ctx,
            DynamicEventBridge bridge,
            ClassLoader cl,
            Class<?> superiorPlayerClass,
            MethodHandle asPlayer,
            String eventFqn,
            java.util.function.Consumer<Player> action
    ) {
        Class<?> evClass = DynamicEventBridge.loadClass(cl, eventFqn);
        MethodHandle getPlayer = DynamicEventBridge.findAnyVirtual(evClass, "getPlayer", superiorPlayerClass);
        if (getPlayer == null) {
            return false;
        }
        return bridge.registerEvent(id(), cl, eventFqn, true, ev -> {
            try {
                Object sp = getPlayer.invoke(ev);
                if (sp == null) return;
                Player p = (Player) asPlayer.invoke(sp);
                ctx.runOnPlayerMain(p, action);
            } catch (Throwable t) {
                bridge.warnThrottled(id(), t);
            }
        });
    }
}
