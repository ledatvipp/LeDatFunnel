package com.ledat.funnel.hook;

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
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Zero-dependency O(1) RAM hook for LeDatRNG's {@code OnboardingRuntime} across SkyRNG servers.
 */
public final class LeDatRngHook implements PluginHook {

    private static final String FUNNEL_W1 = "skyrng_w1";
    private static final String FUNNEL_WORLDS = "skyrng_worlds";
    private static final int MAX_WORLDS = 6;

    private static final Map<String, Integer> W1_STAGE_STEPS = Map.ofEntries(
            Map.entry("roll", 1),
            Map.entry("lootbox", 2),
            Map.entry("box:2", 2),
            Map.entry("lootbox-index", 3),
            Map.entry("index:1", 3),
            Map.entry("hoe", 4),
            Map.entry("wheat", 5),
            Map.entry("wheat-discovery", 5),
            Map.entry("wheat-index", 6),
            Map.entry("autoroll", 7),
            Map.entry("collection", 8),
            Map.entry("rebirth", 9),
            Map.entry("world-rebirth", 9),
            Map.entry("complete", 10)
    );

    private final AtomicLong triggers = new AtomicLong();

    private FunnelDef w1Def;
    private FunnelDef worldsDef;
    private MethodHandle getInstanceMethod;
    private MethodHandle currentWorldMethod;
    private MethodHandle currentStageMethod;

    @Override
    public String id() {
        return "ledat-rng";
    }

    @Override
    public String pluginName() {
        return "LeDatRNG";
    }

    @Override
    public HookStatus install(HookContext ctx) {
        Plugin target = Bukkit.getPluginManager().getPlugin(pluginName());
        if (target == null || !target.isEnabled()) {
            return new HookStatus(id(), pluginName(), HookStatus.State.NOT_INSTALLED, "not enabled", 0L);
        }
        Class<?> runtimeClass = DynamicEventBridge.loadClass(
                target.getClass().getClassLoader(), "vn.ledat.rng.onboarding.OnboardingRuntime");
        if (runtimeClass == null) {
            return new HookStatus(id(), pluginName(), HookStatus.State.FAILED, "OnboardingRuntime missing", 0L);
        }
        getInstanceMethod = DynamicEventBridge.findStatic(runtimeClass, "getInstance", runtimeClass);
        currentWorldMethod = DynamicEventBridge.findVirtual(runtimeClass, "currentWorld", int.class, UUID.class);
        currentStageMethod = DynamicEventBridge.findVirtual(runtimeClass, "currentStage", String.class, UUID.class);
        if (getInstanceMethod == null || currentWorldMethod == null || currentStageMethod == null) {
            return new HookStatus(id(), pluginName(), HookStatus.State.FAILED, "methods mismatch", 0L);
        }

        w1Def = buildW1Def();
        worldsDef = buildWorldsDef();
        ctx.tracking().registerDynamicFunnel(w1Def);
        ctx.tracking().registerDynamicFunnel(worldsDef);
        return new HookStatus(id(), pluginName(), HookStatus.State.ACTIVE, "10 W1 stages + 6 worlds", 0L);
    }

    @Override
    public void pollOnline(Player player, HookContext ctx) {
        if (getInstanceMethod == null) {
            return;
        }
        try {
            Object runtime = getInstanceMethod.invoke();
            if (runtime == null) {
                return;
            }
            UUID uuid = player.getUniqueId();
            int worldNum = (int) currentWorldMethod.invoke(runtime, uuid);
            String stage = (String) currentStageMethod.invoke(runtime, uuid);
            if (worldNum >= 1) {
                int worldStep = Math.min(MAX_WORLDS, worldNum);
                if (ctx.tracking().recordStep(player, FUNNEL_WORLDS, worldStep, worldsDef)) {
                    triggers.incrementAndGet();
                }
            }
            int w1Step = resolveW1Step(worldNum, stage);
            if (w1Step > 0) {
                if (ctx.tracking().recordStep(player, FUNNEL_W1, w1Step, w1Def)) {
                    triggers.incrementAndGet();
                }
                if (w1Step > 1) {
                    ctx.tracking().markEngaged(player);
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

    static int resolveW1Step(int worldNum, String stage) {
        if (worldNum >= 2) {
            return 10;
        }
        if (stage == null || stage.isBlank()) {
            return 0;
        }
        Integer mapped = W1_STAGE_STEPS.get(stage.trim().toLowerCase(Locale.ROOT));
        return mapped != null ? mapped : 0;
    }

    private static FunnelDef buildW1Def() {
        List<String> labels = List.of(
                "Roll đầu tiên",
                "Mở Lootbox",
                "Xem Lootbox Index",
                "Nhận Cuốc (Hoe)",
                "Thu hoạch Wheat",
                "Xem Wheat Index",
                "Bật Auto-Roll",
                "Mở Bộ Sưu Tập",
                "Rebirth / Lên World 2",
                "Hoàn tất World 1"
        );
        List<StepDef> steps = new ArrayList<>(labels.size());
        for (int i = 0; i < labels.size(); i++) {
            steps.add(new StepDef(i + 1, labels.get(i), TriggerType.EXTERNAL, "", List.of(), 0));
        }
        return new FunnelDef(FUNNEL_W1, "SkyRNG World 1 Onboarding", FunnelMode.ONBOARDING, Material.NETHER_STAR, steps);
    }

    private static FunnelDef buildWorldsDef() {
        List<StepDef> steps = new ArrayList<>(MAX_WORLDS);
        for (int i = 1; i <= MAX_WORLDS; i++) {
            String label = i == MAX_WORLDS ? "World " + i + "+" : "World " + i;
            steps.add(new StepDef(i, label, TriggerType.EXTERNAL, "", List.of(), 0));
        }
        return new FunnelDef(FUNNEL_WORLDS, "SkyRNG Tiến Trình World", FunnelMode.ONBOARDING, Material.COMPASS, steps);
    }
}
