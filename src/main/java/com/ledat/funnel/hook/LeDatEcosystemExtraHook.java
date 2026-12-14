package com.ledat.funnel.hook;

import com.ledat.funnel.core.FeatureRegistry;
import com.ledat.funnel.model.FeatureKind;
import com.ledat.funnel.model.HookStatus;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.plugin.Plugin;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Lightweight zero-BlockState-snapshot ({@code getHolder(false)}) + {@link ClassValue} GUI hook
 * covering LeDat/Ax/AuraSkills ecosystem plugins across 19 servers without per-event string allocations.
 */
public final class LeDatEcosystemExtraHook implements PluginHook {

    private static final String NONE = "";

    private static final ClassValue<String> HOLDER_FEATURE_CACHE = new ClassValue<>() {
        @Override
        protected String computeValue(Class<?> type) {
            String cls = type.getName().toLowerCase(Locale.ROOT);
            if (cls.startsWith("org.ledat.plugin.cosmetic.")) {
                return "cosmetics";
            }
            if (cls.startsWith("vn.ledat.recombobulator.")) {
                return "recombobulator";
            }
            if (cls.startsWith("org.sieunhanngao.ledatlottery.")) {
                return "lottery";
            }
            if (cls.startsWith("com.ledat.packmenu.")) {
                return "packmenu";
            }
            if (cls.startsWith("me.ledat.bundle.")) {
                return "bundle";
            }
            if (cls.startsWith("com.artillexstudios.axvaults.")) {
                return "axvaults";
            }
            if (cls.startsWith("dev.aurelium.auraskills.")) {
                return "auraskills";
            }
            if (cls.startsWith("org.ledat.ledatrunes.")) {
                return "runes";
            }
            return NONE;
        }
    };

    private static final String[] ECOSYSTEM_PLUGINS = {
            "LeDatCosmetics",
            "LeDatRecombobulator",
            "LeDatLottery",
            "LeDatPackMenu",
            "LeDatBundle",
            "AxVaults",
            "AuraSkills",
            "LeDatRunes"
    };

    private final AtomicLong triggers = new AtomicLong();

    @Override
    public String id() {
        return "ledat-ecosystem-extra";
    }

    @Override
    public String pluginName() {
        return "LeDatEcosystemExtra";
    }

    @Override
    public HookStatus install(HookContext ctx) {
        List<String> present = new ArrayList<>();
        for (String name : ECOSYSTEM_PLUGINS) {
            Plugin target = Bukkit.getPluginManager().getPlugin(name);
            if (target != null && target.isEnabled()) {
                present.add(name);
            }
        }
        if (present.isEmpty()) {
            return new HookStatus(id(), pluginName(), HookStatus.State.NOT_INSTALLED, "not enabled", 0L);
        }

        Bukkit.getPluginManager().registerEvent(
                InventoryOpenEvent.class,
                new Listener() {
                },
                EventPriority.MONITOR,
                (listener, rawEvent) -> {
                    if (!(rawEvent instanceof InventoryOpenEvent ev) || !(ev.getPlayer() instanceof Player player)) {
                        return;
                    }
                    InventoryHolder holder = ev.getInventory().getHolder(false);
                    if (holder == null) {
                        return;
                    }
                    String featureKey = HOLDER_FEATURE_CACHE.get(holder.getClass());
                    if (featureKey.isEmpty()) {
                        return;
                    }
                    ctx.runOnPlayerMain(player, p -> {
                        ctx.tracking().markUsedMenuOrCmd(p);
                        ctx.tracking().setPlayerContext(p, featureKey);
                        ctx.tracking().recordFeature(
                                p,
                                featureKey,
                                FeatureKind.ADOPTION,
                                FeatureRegistry.defaultDisplayName(featureKey)
                        );
                        triggers.incrementAndGet();
                    });
                },
                ctx.plugin(),
                true
        );

        return new HookStatus(id(), pluginName(), HookStatus.State.ACTIVE, String.join(", ", present), 0L);
    }

    @Override
    public long triggerCount() {
        return triggers.get();
    }
}
