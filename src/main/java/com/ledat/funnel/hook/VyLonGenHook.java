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
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Hooks {@code VyLonGen} {@code PersonalGeneratorManager} to track PlotGen generator progression
 * and detect island generator slot cap friction.
 */
public final class VyLonGenHook implements PluginHook {

    public static final String FUNNEL_KEY = "vylongen_progression";
    private static final Set<String> GEN_CMDS = Set.of("gen", "generator");

    private final AtomicLong triggers = new AtomicLong();
    private final ConcurrentHashMap<UUID, Integer> lastState = new ConcurrentHashMap<>();

    private Object personalMgr;
    private MethodHandle getPlacedCount;
    private MethodHandle getMaxSlots;
    private MethodHandle getUnlockedTier;
    private FunnelDef funnelDef;

    @Override
    public String id() {
        return "vylongen";
    }

    @Override
    public String pluginName() {
        return "VyLonGen";
    }

    @Override
    public HookStatus install(HookContext ctx) {
        Plugin target = Bukkit.getPluginManager().getPlugin(pluginName());
        if (target == null || !target.isEnabled()) {
            return new HookStatus(id(), pluginName(), HookStatus.State.NOT_INSTALLED, "not enabled", 0L);
        }
        ClassLoader cl = target.getClass().getClassLoader();
        Class<?> pluginClass = DynamicEventBridge.loadClass(cl, "org.ledat.vyLonGen.VyLonGen");
        Class<?> mgrClass = DynamicEventBridge.loadClass(cl, "org.ledat.vyLonGen.personal.PersonalGeneratorManager");

        MethodHandle getMgr = DynamicEventBridge.findVirtual(pluginClass, "getPersonalGeneratorManager", mgrClass);
        getPlacedCount = DynamicEventBridge.findVirtual(mgrClass, "getPlacedCount", int.class, UUID.class);
        getMaxSlots = DynamicEventBridge.findVirtual(mgrClass, "getMaxIslandSlots", int.class, UUID.class);
        getUnlockedTier = DynamicEventBridge.findVirtual(mgrClass, "getHighestUnlockedTier", int.class, UUID.class);

        if (getMgr == null || getPlacedCount == null || getMaxSlots == null || getUnlockedTier == null) {
            return new HookStatus(id(), pluginName(), HookStatus.State.FAILED, "PersonalGeneratorManager mismatch", 0L);
        }

        try {
            personalMgr = getMgr.invoke(target);
        } catch (Throwable t) {
            return new HookStatus(id(), pluginName(), HookStatus.State.FAILED, "manager lookup error", 0L);
        }
        if (personalMgr == null) {
            return new HookStatus(id(), pluginName(), HookStatus.State.FAILED, "personalMgr null", 0L);
        }

        funnelDef = new FunnelDef(
                FUNNEL_KEY,
                "Tiến Trình Máy Tạo (VyLonGen)",
                FunnelMode.ONBOARDING,
                Material.FURNACE,
                List.of(
                        new StepDef(1, "Đặt Máy Tạo đầu tiên", TriggerType.EXTERNAL, "", List.of(), 0),
                        new StepDef(2, "Mở khóa Tier 2+", TriggerType.EXTERNAL, "", List.of(), 0),
                        new StepDef(3, "Mở khóa Tier 5+", TriggerType.EXTERNAL, "", List.of(), 0),
                        new StepDef(4, "Chạm trần Slot Đảo", TriggerType.EXTERNAL, "", List.of(), 0)
                )
        );
        ctx.tracking().registerDynamicFunnel(funnelDef);
        ctx.tracking().registerCommandObserver((player, label) -> {
            if (GEN_CMDS.contains(label)) {
                ctx.tracking().setPlayerContext(player, "vylongen");
                ctx.tracking().recordFeature(player, "vylongen", FeatureKind.ADOPTION, "Máy tạo VyLonGen");
                ctx.tracking().markUsedMenuOrCmd(player);
                triggers.incrementAndGet();
            }
        });

        return new HookStatus(id(), pluginName(), HookStatus.State.ACTIVE, "PersonalGeneratorManager", 0L);
    }

    @Override
    public void pollOnline(Player player, HookContext ctx) {
        if (personalMgr == null || getPlacedCount == null) {
            return;
        }
        UUID uuid = player.getUniqueId();
        try {
            int placed = (int) getPlacedCount.invoke(personalMgr, uuid);
            int maxSlots = (int) getMaxSlots.invoke(personalMgr, uuid);
            int tier = (int) getUnlockedTier.invoke(personalMgr, uuid);
            boolean atCap = maxSlots > 0 && placed >= maxSlots;

            int hash = (placed * 131) ^ (tier * 31) ^ (atCap ? 1 : 0);
            if (lastState.size() > 2048) {
                lastState.clear();
            }
            Integer prev = lastState.put(uuid, hash);
            if (prev != null && prev == hash) {
                return;
            }
            if (placed > 0 || tier >= 2) {
                ctx.tracking().recordFeature(player, "vylongen", FeatureKind.ADOPTION, "Máy tạo VyLonGen");
                ctx.tracking().setPlayerContext(player, "vylongen");
                ctx.tracking().recordStep(player, FUNNEL_KEY, 1, funnelDef);
                if (tier >= 2) {
                    ctx.tracking().recordStep(player, FUNNEL_KEY, 2, funnelDef);
                }
                if (tier >= 5) {
                    ctx.tracking().recordStep(player, FUNNEL_KEY, 3, funnelDef);
                }
                if (atCap) {
                    ctx.tracking().recordStep(player, FUNNEL_KEY, 4, funnelDef);
                    ctx.tracking().recordFeature(player, "friction:vylongen_slot_cap", FeatureKind.FRICTION,
                            "Chạm giới hạn slot VyLonGen");
                }
                ctx.tracking().markEngaged(player);
                triggers.incrementAndGet();
            }
        } catch (Throwable t) {
            ctx.bridge().warnThrottled(id(), t);
        }
    }

    @Override
    public void onPlayerQuit(UUID playerId) {
        lastState.remove(playerId);
    }

    @Override
    public long triggerCount() {
        return triggers.get();
    }
}
