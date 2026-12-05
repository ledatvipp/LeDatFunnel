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
import org.bukkit.plugin.Plugin;

import java.lang.invoke.MethodHandle;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Hooks {@code LeDatDungeon206} via {@code DungeonRunEvent} for automatic dungeon SESSION funnel
 * and abort/failure friction diagnostics.
 */
public final class LeDatDungeon206Hook implements PluginHook {

    private static final String FUNNEL_KEY = "dungeon206";

    private final AtomicLong triggers = new AtomicLong();

    @Override
    public String id() {
        return "ledat-dungeon206";
    }

    @Override
    public String pluginName() {
        return "LeDatDungeon206";
    }

    @Override
    public HookStatus install(HookContext ctx) {
        Plugin target = Bukkit.getPluginManager().getPlugin(pluginName());
        if (target == null || !target.isEnabled()) {
            return new HookStatus(id(), pluginName(), HookStatus.State.NOT_INSTALLED, "not enabled", 0L);
        }
        ClassLoader cl = target.getClass().getClassLoader();
        Class<?> evClass = DynamicEventBridge.loadClass(cl, "vn.ledat.dungeon206.DungeonRunEvent");
        Class<?> kindEnum = DynamicEventBridge.loadClass(cl, "vn.ledat.dungeon206.DungeonRunEvent$Kind");

        MethodHandle kindMethod = DynamicEventBridge.findVirtual(evClass, "kind", kindEnum);
        MethodHandle rosterMethod = DynamicEventBridge.findVirtual(evClass, "roster", Set.class);
        MethodHandle outcomeMethod = DynamicEventBridge.findVirtual(evClass, "outcome", String.class);

        if (kindMethod == null || rosterMethod == null) {
            return new HookStatus(id(), pluginName(), HookStatus.State.FAILED, "DungeonRunEvent mismatch", 0L);
        }

        FunnelDef def = new FunnelDef(
                FUNNEL_KEY,
                "Phó Bản (Dungeon206)",
                FunnelMode.SESSION,
                Material.NETHERITE_SWORD,
                List.of(
                        new StepDef(1, "Bắt đầu phó bản", TriggerType.EXTERNAL, "", List.of(), 0),
                        new StepDef(2, "Qua mục tiêu", TriggerType.EXTERNAL, "", List.of(), 0),
                        new StepDef(3, "Hoàn thành phó bản", TriggerType.EXTERNAL, "", List.of(), 0)
                )
        );
        ctx.tracking().registerDynamicFunnel(def);

        boolean ok = ctx.bridge().registerEvent(
                id(), cl, "vn.ledat.dungeon206.DungeonRunEvent", true, ev -> {
                    try {
                        Enum<?> kind = (Enum<?>) kindMethod.invoke(ev);
                        Set<?> roster = (Set<?>) rosterMethod.invoke(ev);
                        if (kind == null || roster == null || roster.isEmpty()) {
                            return;
                        }
                        String kindName = kind.name();
                        String outcome = outcomeMethod != null ? (String) outcomeMethod.invoke(ev) : "";
                        for (Object rawId : roster) {
                            if (!(rawId instanceof UUID uuid)) {
                                continue;
                            }
                            ctx.runOnPlayerMain(uuid, p -> {
                                switch (kindName) {
                                    case "STARTED" -> {
                                        ctx.tracking().recordStep(p, FUNNEL_KEY, 1, def);
                                        ctx.tracking().recordFeature(p, "dungeon206", FeatureKind.ADOPTION, "Phó bản (Dungeon206)");
                                        ctx.tracking().markEngaged(p);
                                        triggers.incrementAndGet();
                                    }
                                    case "OBJECTIVE_CHANGED" -> {
                                        ctx.tracking().recordStep(p, FUNNEL_KEY, 2, def);
                                        triggers.incrementAndGet();
                                    }
                                    case "COMPLETED" -> {
                                        ctx.tracking().recordStep(p, FUNNEL_KEY, 3, def);
                                        triggers.incrementAndGet();
                                    }
                                    case "ABORTED" -> {
                                        String cleanOutcome = sanitizeOutcome(outcome);
                                        String key = cleanOutcome.isEmpty()
                                                ? "friction:dungeon_abort"
                                                : "friction:dungeon_abort:" + cleanOutcome;
                                        String label = cleanOutcome.isEmpty()
                                                ? "Hủy / thua phó bản"
                                                : "Thua phó bản: " + cleanOutcome;
                                        ctx.tracking().recordFeature(p, key, FeatureKind.FRICTION, label);
                                        triggers.incrementAndGet();
                                    }
                                    default -> { }
                                }
                            });
                        }
                    } catch (Throwable t) {
                        ctx.bridge().warnThrottled(id(), t);
                    }
                }
        );

        return ok
                ? new HookStatus(id(), pluginName(), HookStatus.State.ACTIVE, "DungeonRunEvent", 0L)
                : new HookStatus(id(), pluginName(), HookStatus.State.FAILED, "register failed", 0L);
    }

    @Override
    public long triggerCount() {
        return triggers.get();
    }

    private static String sanitizeOutcome(String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        String clean = FeatureRegistry.sanitizeKey(raw);
        return clean.length() <= 18 ? clean : clean.substring(0, 18);
    }
}
