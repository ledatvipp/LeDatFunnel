package com.ledat.funnel.hook;

import com.ledat.funnel.core.PlayerPdcCodec;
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
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Hooks the Turtle progression suite ({@code TurtleBattlePass}, {@code TurtlePass}, {@code TurtleMilestone})
 * into canonical BattlePass progression, payer segmentation, and unclaimed-reward friction.
 */
public final class TurtlePassSuiteHook implements PluginHook {

    public static final String FUNNEL_KEY = "turtle_pass_funnel";
    private static final Set<String> PASS_CMDS = Set.of("battlepass", "bp", "pass", "turtlemilestone", "moc", "nhiemvu");

    private final AtomicLong triggers = new AtomicLong();
    private final ConcurrentHashMap<UUID, Integer> lastReadyClaims = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, Integer> lastHash = new ConcurrentHashMap<>();

    private Plugin tbpPlugin;
    private MethodHandle tbpProfile;
    private MethodHandle tbpCountReady;
    private MethodHandle profGetXp;
    private MethodHandle profGetClaims;
    private MethodHandle profGetPremium;

    private Plugin tpPlugin;
    private MethodHandle tpHasPremium;

    private Object milestoneService;
    private MethodHandle msState;
    private MethodHandle msMilestones;

    private FunnelDef funnelDef;

    @Override
    public String id() {
        return "turtle-pass";
    }

    @Override
    public String pluginName() {
        return "TurtlePass/Milestone";
    }

    @Override
    public HookStatus install(HookContext ctx) {
        Plugin pTbp = Bukkit.getPluginManager().getPlugin("TurtleBattlePass");
        Plugin pTp = Bukkit.getPluginManager().getPlugin("TurtlePass");
        Plugin pTm = Bukkit.getPluginManager().getPlugin("TurtleMilestone");

        int wired = 0;
        if (isEnabled(pTbp)) {
            ClassLoader cl = pTbp.getClass().getClassLoader();
            Class<?> plClass = DynamicEventBridge.loadClass(cl, "com.turtle.battlepass.TurtleBattlePassPlugin");
            Class<?> profClass = DynamicEventBridge.loadClass(cl, "com.turtle.battlepass.PassProfile");
            tbpProfile = DynamicEventBridge.findVirtual(plClass, "profile", profClass, Player.class);
            tbpCountReady = DynamicEventBridge.findVirtual(plClass, "countReadyClaims", int.class, Player.class, profClass);
            profGetXp = DynamicEventBridge.findVirtual(profClass, "getXp", BigDecimal.class);
            profGetClaims = DynamicEventBridge.findVirtual(profClass, "getClaims", Map.class);
            profGetPremium = DynamicEventBridge.findVirtual(profClass, "getPremium", boolean.class);
            if (tbpProfile != null && profGetXp != null) {
                tbpPlugin = pTbp;
                wired++;
            }
        }

        if (isEnabled(pTp)) {
            ClassLoader cl = pTp.getClass().getClassLoader();
            Class<?> plClass = DynamicEventBridge.loadClass(cl, "vn.turtleearth.turtlepass.TurtlePass");
            tpHasPremium = DynamicEventBridge.findVirtual(plClass, "hasPremium", boolean.class, UUID.class);
            if (tpHasPremium != null) {
                tpPlugin = pTp;
                wired++;
            }
        }

        if (isEnabled(pTm)) {
            ClassLoader cl = pTm.getClass().getClassLoader();
            Class<?> plClass = DynamicEventBridge.loadClass(cl, "com.turtle.turtlemilestone.TurtleMilestonePlugin");
            Class<?> svcClass = DynamicEventBridge.loadClass(cl, "com.turtle.turtlemilestone.core.MilestoneService");
            Class<?> stateClass = DynamicEventBridge.loadClass(cl, "com.turtle.turtlemilestone.api.PlayerState");
            Field svcField = DynamicEventBridge.findField(plClass, "service");
            msState = DynamicEventBridge.findVirtual(svcClass, "state", stateClass, UUID.class);
            msMilestones = DynamicEventBridge.findVirtual(stateClass, "milestones", Map.class);
            if (svcField != null && msState != null && msMilestones != null) {
                try {
                    milestoneService = svcField.get(pTm);
                    if (milestoneService != null) {
                        wired++;
                    }
                } catch (Throwable ignored) {
                }
            }
        }

        if (wired == 0) {
            return new HookStatus(id(), pluginName(), HookStatus.State.NOT_INSTALLED, "not enabled", 0L);
        }

        funnelDef = new FunnelDef(
                FUNNEL_KEY,
                "Tiến Trình Pass & Mốc",
                FunnelMode.ONBOARDING,
                Material.BOOK,
                List.of(
                        new StepDef(1, "Mở BattlePass / Milestone", TriggerType.EXTERNAL, "", List.of(), 0),
                        new StepDef(2, "Có tiến độ XP / Mốc", TriggerType.EXTERNAL, "", List.of(), 0),
                        new StepDef(3, "Nhận thưởng đầu tiên", TriggerType.EXTERNAL, "", List.of(), 0),
                        new StepDef(4, "Sở hữu Premium Pass", TriggerType.EXTERNAL, "", List.of(), 0)
                )
        );
        ctx.tracking().registerDynamicFunnel(funnelDef);
        ctx.tracking().registerCommandObserver((player, label) -> {
            if (PASS_CMDS.contains(label)) {
                ctx.tracking().setPlayerContext(player, "battlepass");
                ctx.tracking().recordFeature(player, "battlepass", FeatureKind.ADOPTION, "BattlePass");
                ctx.tracking().recordStep(player, FUNNEL_KEY, 1, funnelDef);
                ctx.tracking().markUsedMenuOrCmd(player);
                triggers.incrementAndGet();
            }
        });

        return new HookStatus(id(), pluginName(), HookStatus.State.ACTIVE, wired + " Turtle modules", 0L);
    }

    @Override
    public void pollOnline(Player player, HookContext ctx) {
        UUID uuid = player.getUniqueId();
        boolean hasProgress = false;
        boolean hasClaimed = false;
        boolean hasPremium = false;
        int readyCount = 0;

        try {
            if (tbpPlugin != null && tbpProfile != null) {
                Object prof = tbpProfile.invoke(tbpPlugin, player);
                if (prof != null) {
                    BigDecimal xp = profGetXp != null ? (BigDecimal) profGetXp.invoke(prof) : BigDecimal.ZERO;
                    Map<?, ?> claims = profGetClaims != null ? (Map<?, ?>) profGetClaims.invoke(prof) : Map.of();
                    boolean prem = profGetPremium != null && (boolean) profGetPremium.invoke(prof);
                    readyCount = tbpCountReady != null ? (int) tbpCountReady.invoke(tbpPlugin, player, prof) : 0;
                    if (xp != null && xp.compareTo(BigDecimal.ZERO) > 0) {
                        hasProgress = true;
                    }
                    if (claims != null && !claims.isEmpty()) {
                        hasClaimed = true;
                    }
                    if (prem) {
                        hasPremium = true;
                    }
                }
            }
            if (!hasPremium && tpPlugin != null && tpHasPremium != null) {
                hasPremium = (boolean) tpHasPremium.invoke(tpPlugin, uuid);
            }
            if (milestoneService != null && msState != null) {
                Object state = msState.invoke(milestoneService, uuid);
                if (state != null) {
                    Map<?, ?> ms = (Map<?, ?>) msMilestones.invoke(state);
                    if (ms != null && !ms.isEmpty()) {
                        hasProgress = true;
                    }
                }
            }
        } catch (Throwable t) {
            ctx.bridge().warnThrottled(id(), t);
            return;
        }

        if (lastReadyClaims.size() > 2048) {
            lastReadyClaims.clear();
        }
        lastReadyClaims.put(uuid, readyCount);

        int hash = (hasProgress ? 1 : 0) | (hasClaimed ? 2 : 0) | (hasPremium ? 4 : 0);
        if (lastHash.size() > 2048) {
            lastHash.clear();
        }
        Integer prev = lastHash.put(uuid, hash);
        if (prev != null && prev == hash) {
            return;
        }

        if (hash != 0) {
            ctx.tracking().recordFeature(player, "battlepass", FeatureKind.ADOPTION, "BattlePass");
            ctx.tracking().recordStep(player, FUNNEL_KEY, 1, funnelDef);
            if (hasProgress || hasClaimed) {
                ctx.tracking().recordStep(player, FUNNEL_KEY, 2, funnelDef);
            }
            if (hasClaimed) {
                ctx.tracking().recordStep(player, FUNNEL_KEY, 3, funnelDef);
            }
            if (hasPremium) {
                ctx.tracking().updatePlayerProfile(player, PlayerPdcCodec.BIT_PAYER, 0);
                ctx.tracking().recordStep(player, FUNNEL_KEY, 4, funnelDef);
            }
            triggers.incrementAndGet();
        }
    }

    @Override
    public void onPlayerQuit(Player player, HookContext ctx) {
        if (player == null) {
            return;
        }
        UUID uuid = player.getUniqueId();
        Integer ready = lastReadyClaims.get(uuid);
        if (ready != null && ready > 0) {
            ctx.tracking().recordFeature(player, "friction:pass_unclaimed_ready", FeatureKind.FRICTION,
                    "Pass còn quà đã mở chưa nhận");
            triggers.incrementAndGet();
        }
        onPlayerQuit(uuid);
    }

    @Override
    public void onPlayerQuit(UUID playerId) {
        lastReadyClaims.remove(playerId);
        lastHash.remove(playerId);
    }

    @Override
    public long triggerCount() {
        return triggers.get();
    }

    private static boolean isEnabled(Plugin p) {
        return p != null && p.isEnabled();
    }
}
