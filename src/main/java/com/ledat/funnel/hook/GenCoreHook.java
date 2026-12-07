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
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Hooks the GenPvP core suite ({@code GenCore}, {@code GenLevel}, {@code GenShop}) to track
 * generator placement, shop/level progression, core breaks, generator caps, and unclaimed rewards.
 */
public final class GenCoreHook implements PluginHook {

    public static final String FUNNEL_KEY = "gencore_progression";
    private static final Set<String> GEN_SHOP_CMDS = Set.of("genshop", "sell", "rankmua");
    private static final Set<String> GEN_CORE_CMDS = Set.of("gen", "genkits", "genevents", "level", "bounty");

    private final AtomicLong triggers = new AtomicLong();
    private final ConcurrentHashMap<UUID, Integer> lastClaimable = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, Integer> lastState = new ConcurrentHashMap<>();

    private Plugin corePlugin;
    private Object generatorsObj;
    private MethodHandle countOwnedBy;
    private MethodHandle genLimitMethod;

    private Plugin levelPlugin;
    private Object levelStore;
    private MethodHandle storeGet;
    private MethodHandle claimableMethod;
    private Field dataLevelField;
    private Field dataRebirthField;

    private FunnelDef funnelDef;

    @Override
    public String id() {
        return "gen-core";
    }

    @Override
    public String pluginName() {
        return "GenCore";
    }

    @Override
    public HookStatus install(HookContext ctx) {
        Plugin target = Bukkit.getPluginManager().getPlugin("GenCore");
        if (target == null || !target.isEnabled()) {
            return new HookStatus(id(), pluginName(), HookStatus.State.NOT_INSTALLED, "not enabled", 0L);
        }
        ClassLoader cl = target.getClass().getClassLoader();
        Class<?> coreClass = DynamicEventBridge.loadClass(cl, "com.dex.gencore.GenCorePlugin");
        Class<?> gensClass = DynamicEventBridge.loadClass(cl, "com.dex.gencore.world.Generators");

        MethodHandle getGens = DynamicEventBridge.findVirtual(coreClass, "gens", gensClass);
        genLimitMethod = DynamicEventBridge.findVirtual(coreClass, "genLimit", int.class, Player.class);
        countOwnedBy = DynamicEventBridge.findVirtual(gensClass, "countOwnedBy", int.class, UUID.class);

        if (getGens == null || countOwnedBy == null) {
            return new HookStatus(id(), pluginName(), HookStatus.State.FAILED, "GenCorePlugin API mismatch", 0L);
        }
        try {
            generatorsObj = getGens.invoke(target);
        } catch (Throwable t) {
            return new HookStatus(id(), pluginName(), HookStatus.State.FAILED, "gens lookup error", 0L);
        }
        if (generatorsObj == null) {
            return new HookStatus(id(), pluginName(), HookStatus.State.FAILED, "generatorsObj null", 0L);
        }
        this.corePlugin = target;

        funnelDef = new FunnelDef(
                FUNNEL_KEY,
                "Tiến Trình GenPvP (GenCore)",
                FunnelMode.ONBOARDING,
                Material.BEACON,
                List.of(
                        new StepDef(1, "Đặt Máy Gen đầu tiên", TriggerType.EXTERNAL, "", List.of(), 0),
                        new StepDef(2, "Bán đồ / Mở GenShop", TriggerType.EXTERNAL, "", List.of(), 0),
                        new StepDef(3, "Chạm trần Gen hoặc Level 5+", TriggerType.EXTERNAL, "", List.of(), 0),
                        new StepDef(4, "Phá Core địch hoặc Rebirth", TriggerType.EXTERNAL, "", List.of(), 0)
                )
        );
        ctx.tracking().registerDynamicFunnel(funnelDef);

        int wired = 1;

        Class<?> coreBreakClass = DynamicEventBridge.loadClass(cl, "com.dex.gencore.api.event.CoreBreakEvent");
        MethodHandle breakerMethod = DynamicEventBridge.findVirtual(coreBreakClass, "breaker", UUID.class);
        if (breakerMethod != null && ctx.bridge().registerEvent(
                id(), cl, "com.dex.gencore.api.event.CoreBreakEvent", false, ev -> {
                    try {
                        UUID breaker = (UUID) breakerMethod.invoke(ev);
                        if (breaker != null) {
                            ctx.runOnPlayerMain(breaker, p -> {
                                ctx.tracking().setPlayerContext(p, "gencore:core_break");
                                ctx.tracking().recordFeature(p, "gencore", FeatureKind.ADOPTION, "Lối chơi GenCore (GenPvP)");
                                ctx.tracking().recordStep(p, FUNNEL_KEY, 1, funnelDef);
                                ctx.tracking().recordStep(p, FUNNEL_KEY, 4, funnelDef);
                                ctx.tracking().markEngaged(p);
                                triggers.incrementAndGet();
                            });
                        }
                    } catch (Throwable t) {
                        ctx.bridge().warnThrottled(id(), t);
                    }
                })) {
            wired++;
        }

        Plugin lvl = Bukkit.getPluginManager().getPlugin("GenLevel");
        if (lvl != null && lvl.isEnabled()) {
            ClassLoader lvlCl = lvl.getClass().getClassLoader();
            Class<?> lvlClass = DynamicEventBridge.loadClass(lvlCl, "com.dex.genlevel.GenLevelPlugin");
            Class<?> stClass = DynamicEventBridge.loadClass(lvlCl, "com.dex.genlevel.Store");
            Class<?> dataClass = DynamicEventBridge.loadClass(lvlCl, "com.dex.genlevel.Store$Data");
            MethodHandle getStore = DynamicEventBridge.findVirtual(lvlClass, "store", stClass);
            storeGet = DynamicEventBridge.findVirtual(stClass, "get", dataClass, UUID.class);
            claimableMethod = DynamicEventBridge.findVirtual(lvlClass, "claimable", int.class, Player.class);
            dataLevelField = DynamicEventBridge.findField(dataClass, "level");
            dataRebirthField = DynamicEventBridge.findField(dataClass, "rebirths");
            if (getStore != null && storeGet != null) {
                try {
                    levelStore = getStore.invoke(lvl);
                    levelPlugin = lvl;
                    if (levelStore != null) {
                        wired++;
                    }
                } catch (Throwable ignored) {
                }
            }
        }

        ctx.tracking().registerCommandObserver((player, label) -> {
            if (GEN_SHOP_CMDS.contains(label)) {
                ctx.tracking().setPlayerContext(player, "shop:genshop");
                ctx.tracking().recordFeature(player, "shop", FeatureKind.ADOPTION, "Mua/Bán Shop");
                ctx.tracking().recordStep(player, FUNNEL_KEY, 1, funnelDef);
                ctx.tracking().recordStep(player, FUNNEL_KEY, 2, funnelDef);
                ctx.tracking().markUsedMenuOrCmd(player);
                triggers.incrementAndGet();
            } else if (GEN_CORE_CMDS.contains(label)) {
                ctx.tracking().setPlayerContext(player, "gencore:" + label);
                ctx.tracking().recordFeature(player, "gencore", FeatureKind.ADOPTION, "Lối chơi GenCore (GenPvP)");
                ctx.tracking().markUsedMenuOrCmd(player);
                triggers.incrementAndGet();
            }
        });

        return new HookStatus(id(), pluginName(), HookStatus.State.ACTIVE, "GenCore/Level (" + wired + " signals)", 0L);
    }

    @Override
    public void pollOnline(Player player, HookContext ctx) {
        if (generatorsObj == null || countOwnedBy == null) {
            return;
        }
        UUID uuid = player.getUniqueId();
        try {
            int owned = (int) countOwnedBy.invoke(generatorsObj, uuid);
            int limit = genLimitMethod != null ? (int) genLimitMethod.invoke(corePlugin, player) : 0;
            boolean atCap = limit > 0 && owned >= limit;

            int level = 0;
            int rebirths = 0;
            int claimable = 0;
            if (levelStore != null && storeGet != null) {
                Object data = storeGet.invoke(levelStore, uuid);
                if (data != null) {
                    level = dataLevelField != null ? dataLevelField.getInt(data) : 0;
                    rebirths = dataRebirthField != null ? dataRebirthField.getInt(data) : 0;
                }
                if (claimableMethod != null && levelPlugin != null) {
                    claimable = (int) claimableMethod.invoke(levelPlugin, player);
                }
            }

            if (lastClaimable.size() > 2048) {
                lastClaimable.clear();
            }
            lastClaimable.put(uuid, claimable);

            int hash = (owned > 0 ? 1 : 0) | (atCap ? 2 : 0) | (level >= 5 ? 4 : 0) | (rebirths > 0 ? 8 : 0);
            if (lastState.size() > 2048) {
                lastState.clear();
            }
            Integer prev = lastState.put(uuid, hash);
            if (prev != null && prev == hash) {
                return;
            }

            if (atCap) {
                ctx.tracking().recordFeature(player, "friction:gen_limit_cap", FeatureKind.FRICTION,
                        "Chạm giới hạn đặt máy Gen");
            }
            if (hash != 0) {
                ctx.tracking().recordFeature(player, "gencore", FeatureKind.ADOPTION, "Lối chơi GenCore (GenPvP)");
                ctx.tracking().recordStep(player, FUNNEL_KEY, 1, funnelDef);
                if (atCap || level >= 5) {
                    ctx.tracking().recordStep(player, FUNNEL_KEY, 3, funnelDef);
                }
                if (rebirths > 0) {
                    ctx.tracking().recordStep(player, FUNNEL_KEY, 4, funnelDef);
                }
                triggers.incrementAndGet();
            }
        } catch (Throwable t) {
            ctx.bridge().warnThrottled(id(), t);
        }
    }

    @Override
    public void onPlayerQuit(Player player, HookContext ctx) {
        if (player == null) {
            return;
        }
        UUID uuid = player.getUniqueId();
        Integer c = lastClaimable.get(uuid);
        if (c != null && c > 0) {
            ctx.tracking().recordFeature(player, "friction:genlevel_unclaimed", FeatureKind.FRICTION,
                    "Thoát khi còn quà GenLevel chưa nhận");
            triggers.incrementAndGet();
        }
        onPlayerQuit(uuid);
    }

    @Override
    public void onPlayerQuit(UUID playerId) {
        lastClaimable.remove(playerId);
        lastState.remove(playerId);
    }

    @Override
    public long triggerCount() {
        return triggers.get();
    }
}
