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
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Hooks {@code LeDatHPet} egg incubation start, egg hatch completion, and pet charging
 * for automatic pet-hatching session funnel tracking and hatch failure friction signals.
 */
public final class LeDatHPetHook implements PluginHook {

    private static final String FUNNEL_KEY = "hpet_hatch";

    private final AtomicLong triggers = new AtomicLong();

    @Override
    public String id() {
        return "ledat-hpet";
    }

    @Override
    public String pluginName() {
        return "LeDatHPet";
    }

    @Override
    public HookStatus install(HookContext ctx) {
        Plugin target = Bukkit.getPluginManager().getPlugin(pluginName());
        if (target == null || !target.isEnabled()) {
            return new HookStatus(id(), pluginName(), HookStatus.State.NOT_INSTALLED, "not enabled", 0L);
        }
        ClassLoader cl = target.getClass().getClassLoader();
        DynamicEventBridge bridge = ctx.bridge();

        FunnelDef def = new FunnelDef(
                FUNNEL_KEY,
                "Ấp Trứng Pet (LeDatHPet)",
                FunnelMode.SESSION,
                Material.EGG,
                List.of(
                        new StepDef(1, "Bắt đầu ấp trứng", TriggerType.EXTERNAL, "", List.of(), 0),
                        new StepDef(2, "Nở Pet thành công", TriggerType.EXTERNAL, "", List.of(), 0)
                )
        );
        ctx.tracking().registerDynamicFunnel(def);

        int wired = 0;

        Class<?> incClass = DynamicEventBridge.loadClass(cl, "com.ledath.hpet.api.event.EggIncubateStartEvent");
        MethodHandle incPlayer = DynamicEventBridge.findAnyVirtual(incClass, "getPlayer", Player.class);
        MethodHandle incOwner = DynamicEventBridge.findAnyVirtual(incClass, "getOwnerId", UUID.class);
        MethodHandle incWillFail = DynamicEventBridge.findAnyVirtual(incClass, "isWillFail", boolean.class);
        if ((incPlayer != null || incOwner != null) && bridge.registerEvent(
                id(), cl, "com.ledath.hpet.api.event.EggIncubateStartEvent", true, ev -> {
                    try {
                        Player pl = incPlayer != null ? (Player) incPlayer.invoke(ev) : null;
                        UUID uuid = pl != null ? pl.getUniqueId() : (incOwner != null ? (UUID) incOwner.invoke(ev) : null);
                        boolean willFail = incWillFail != null && (boolean) incWillFail.invoke(ev);
                        ctx.runOnPlayerMain(uuid, p -> {
                            ctx.tracking().recordStep(p, FUNNEL_KEY, 1, def);
                            ctx.tracking().recordFeature(p, "hpet_incubate", FeatureKind.ADOPTION,
                                    FeatureRegistry.defaultDisplayName("hpet_incubate"));
                            if (willFail) {
                                ctx.tracking().recordFeature(p, "friction:hpet_hatch_fail", FeatureKind.FRICTION,
                                        FeatureRegistry.defaultDisplayName("friction:hpet_hatch_fail"));
                                ctx.tracking().setPlayerContext(p, "hpet:hatch_fail");
                            } else {
                                ctx.tracking().setPlayerContext(p, "hpet:incubate");
                            }
                            ctx.tracking().markEngaged(p);
                            triggers.incrementAndGet();
                        });
                    } catch (Throwable t) {
                        bridge.warnThrottled(id(), t);
                    }
                })) {
            wired++;
        }

        Class<?> hatchClass = DynamicEventBridge.loadClass(cl, "com.ledath.hpet.api.event.EggHatchEvent");
        MethodHandle hatchPlayer = DynamicEventBridge.findAnyVirtual(hatchClass, "getPlayer", Player.class);
        MethodHandle hatchOwner = DynamicEventBridge.findAnyVirtual(hatchClass, "getOwnerId", UUID.class);
        if ((hatchPlayer != null || hatchOwner != null) && bridge.registerEvent(
                id(), cl, "com.ledath.hpet.api.event.EggHatchEvent", true, ev -> {
                    try {
                        Player pl = hatchPlayer != null ? (Player) hatchPlayer.invoke(ev) : null;
                        UUID uuid = pl != null ? pl.getUniqueId() : (hatchOwner != null ? (UUID) hatchOwner.invoke(ev) : null);
                        ctx.runOnPlayerMain(uuid, p -> {
                            ctx.tracking().recordStep(p, FUNNEL_KEY, 2, def);
                            ctx.tracking().recordFeature(p, "hpet_hatch", FeatureKind.ADOPTION,
                                    FeatureRegistry.defaultDisplayName("hpet_hatch"));
                            ctx.tracking().markEngaged(p);
                            triggers.incrementAndGet();
                        });
                    } catch (Throwable t) {
                        bridge.warnThrottled(id(), t);
                    }
                })) {
            wired++;
        }

        Class<?> chargeClass = DynamicEventBridge.loadClass(cl, "com.ledath.hpet.api.event.PetChargeCompleteEvent");
        MethodHandle chargePlayer = DynamicEventBridge.findAnyVirtual(chargeClass, "getPlayer", Player.class);
        MethodHandle chargeOwner = DynamicEventBridge.findAnyVirtual(chargeClass, "getOwnerId", UUID.class);
        if ((chargePlayer != null || chargeOwner != null) && bridge.registerEvent(
                id(), cl, "com.ledath.hpet.api.event.PetChargeCompleteEvent", true, ev -> {
                    try {
                        Player pl = chargePlayer != null ? (Player) chargePlayer.invoke(ev) : null;
                        UUID uuid = pl != null ? pl.getUniqueId() : (chargeOwner != null ? (UUID) chargeOwner.invoke(ev) : null);
                        ctx.runOnPlayerMain(uuid, p -> {
                            ctx.tracking().recordFeature(p, "hpet_charge", FeatureKind.ADOPTION,
                                    FeatureRegistry.defaultDisplayName("hpet_charge"));
                            ctx.tracking().markEngaged(p);
                            triggers.incrementAndGet();
                        });
                    } catch (Throwable t) {
                        bridge.warnThrottled(id(), t);
                    }
                })) {
            wired++;
        }

        return wired > 0
                ? new HookStatus(id(), pluginName(), HookStatus.State.ACTIVE, wired + " hpet events", 0L)
                : new HookStatus(id(), pluginName(), HookStatus.State.FAILED, "no LeDatHPet events wired", 0L);
    }

    @Override
    public long triggerCount() {
        return triggers.get();
    }
}
