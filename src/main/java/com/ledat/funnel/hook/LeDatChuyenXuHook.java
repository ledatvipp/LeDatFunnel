package com.ledat.funnel.hook;

import com.ledat.funnel.model.FeatureKind;
import com.ledat.funnel.model.HookStatus;
import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;

import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Hooks {@code LeDatChuyenXuLobby} / {@code LeDatChuyenXuBackend} for cluster coin-transfer tracking
 * and step-5 progression of {@code topup_funnel}.
 */
public final class LeDatChuyenXuHook implements PluginHook {

    private static final Set<String> CHUYENXU_CMDS = Set.of(
            "transfercoins", "chuyenxushop", "chuyenxu", "transfershop", "cxshop"
    );

    private final AtomicLong triggers = new AtomicLong();

    @Override
    public String id() {
        return "ledat-chuyenxu";
    }

    @Override
    public String pluginName() {
        return "LeDatChuyenXuLobby";
    }

    @Override
    public HookStatus install(HookContext ctx) {
        Plugin target = Bukkit.getPluginManager().getPlugin("LeDatChuyenXuLobby");
        if (target == null || !target.isEnabled()) {
            target = Bukkit.getPluginManager().getPlugin("LeDatChuyenXuBackend");
        }
        if (target == null || !target.isEnabled()) {
            return new HookStatus(id(), pluginName(), HookStatus.State.NOT_INSTALLED, "not enabled", 0L);
        }

        String foundName = target.getName();
        ctx.tracking().registerCommandObserver((player, label) -> {
            if (CHUYENXU_CMDS.contains(label)) {
                ctx.tracking().setPlayerContext(player, "topup:chuyenxu");
                ctx.tracking().recordFeature(player, "chuyenxu", FeatureKind.ADOPTION, "Chuyển Xu (/chuyenxu)");
                ctx.tracking().markEngaged(player);
                if (ctx.tracking().isTrackedFunnel(LeDatTopupHook.FUNNEL_KEY)) {
                    ctx.tracking().recordStep(player, LeDatTopupHook.FUNNEL_KEY, 5, null);
                }
                triggers.incrementAndGet();
            }
        });

        return new HookStatus(id(), foundName, HookStatus.State.ACTIVE, "Command + topup funnel step 5", 0L);
    }

    @Override
    public long triggerCount() {
        return triggers.get();
    }
}
