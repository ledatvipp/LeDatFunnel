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
import java.math.BigDecimal;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Hooks {@code BM-MocNap} cumulative topup milestones on BoxMine for payer segmentation,
 * milestone claim funnel, and pending-ticket friction.
 */
public final class BmMocNapHook implements PluginHook {

    public static final String FUNNEL_KEY = "mocnap_funnel";

    private final AtomicLong triggers = new AtomicLong();
    private final ConcurrentHashMap<UUID, Integer> lastState = new ConcurrentHashMap<>();

    private Plugin targetPlugin;
    private MethodHandle getProfile;
    private MethodHandle getTotal;
    private MethodHandle profClaimed;
    private MethodHandle profOpenTickets;
    private FunnelDef funnelDef;

    @Override
    public String id() {
        return "bm-mocnap";
    }

    @Override
    public String pluginName() {
        return "BM-MocNap";
    }

    @Override
    public HookStatus install(HookContext ctx) {
        Plugin target = Bukkit.getPluginManager().getPlugin(pluginName());
        if (target == null || !target.isEnabled()) {
            return new HookStatus(id(), pluginName(), HookStatus.State.NOT_INSTALLED, "not enabled", 0L);
        }
        ClassLoader cl = target.getClass().getClassLoader();
        Class<?> plClass = DynamicEventBridge.loadClass(cl, "com.boxmine.mocnap.MocNapPlugin");
        Class<?> profClass = DynamicEventBridge.loadClass(cl, "com.boxmine.mocnap.SqliteStore$Profile");

        getProfile = DynamicEventBridge.findVirtual(plClass, "profile", profClass, UUID.class);
        getTotal = DynamicEventBridge.findVirtual(plClass, "total", BigDecimal.class, UUID.class);
        profClaimed = DynamicEventBridge.findVirtual(profClass, "claimed", Set.class);
        profOpenTickets = DynamicEventBridge.findVirtual(profClass, "openTickets", List.class);

        if (getProfile == null || getTotal == null || profClaimed == null) {
            return new HookStatus(id(), pluginName(), HookStatus.State.FAILED, "MocNapPlugin mismatch", 0L);
        }
        this.targetPlugin = target;

        funnelDef = new FunnelDef(
                FUNNEL_KEY,
                "Phễu Mốc Nạp (BoxMine)",
                FunnelMode.ONBOARDING,
                Material.GOLD_BLOCK,
                List.of(
                        new StepDef(1, "Mở Mốc Nạp (/mocnap)", TriggerType.EXTERNAL, "", List.of(), 0),
                        new StepDef(2, "Có tích lũy nạp", TriggerType.EXTERNAL, "", List.of(), 0),
                        new StepDef(3, "Nhận thưởng Mốc Nạp", TriggerType.EXTERNAL, "", List.of(), 0)
                )
        );
        ctx.tracking().registerDynamicFunnel(funnelDef);
        ctx.tracking().registerCommandObserver((player, label) -> {
            if ("mocnap".equals(label)) {
                ctx.tracking().setPlayerContext(player, "topup:mocnap");
                ctx.tracking().recordFeature(player, "mocnap", FeatureKind.ADOPTION, "Mốc Nạp BoxMine");
                ctx.tracking().recordStep(player, FUNNEL_KEY, 1, funnelDef);
                ctx.tracking().markUsedMenuOrCmd(player);
                triggers.incrementAndGet();
            }
        });

        return new HookStatus(id(), pluginName(), HookStatus.State.ACTIVE, "MocNapPlugin profile + total", 0L);
    }

    @Override
    public void pollOnline(Player player, HookContext ctx) {
        if (targetPlugin == null || getProfile == null || getTotal == null) {
            return;
        }
        UUID uuid = player.getUniqueId();
        try {
            BigDecimal total = (BigDecimal) getTotal.invoke(targetPlugin, uuid);
            Object prof = getProfile.invoke(targetPlugin, uuid);
            boolean hasTopup = total != null && total.compareTo(BigDecimal.ZERO) > 0;
            int claimed = 0;
            int openTickets = 0;
            if (prof != null) {
                Set<?> c = (Set<?>) profClaimed.invoke(prof);
                claimed = c != null ? c.size() : 0;
                if (profOpenTickets != null) {
                    List<?> t = (List<?>) profOpenTickets.invoke(prof);
                    openTickets = t != null ? t.size() : 0;
                }
            }
            if (openTickets > 0) {
                ctx.tracking().recordFeature(player, "friction:mocnap_open_ticket", FeatureKind.FRICTION,
                        "Còn ticket Mốc Nạp chưa xử lý");
            }
            int hash = (hasTopup ? 1 : 0) | (claimed > 0 ? 2 : 0) ^ (claimed << 4);
            if (lastState.size() > 2048) {
                lastState.clear();
            }
            Integer prev = lastState.put(uuid, hash);
            if (prev != null && prev == hash) {
                return;
            }
            if (hasTopup || claimed > 0) {
                ctx.tracking().updatePlayerProfile(player, PlayerPdcCodec.BIT_PAYER, 0);
                ctx.tracking().recordFeature(player, "mocnap", FeatureKind.ADOPTION, "Mốc Nạp BoxMine");
                ctx.tracking().recordStep(player, FUNNEL_KEY, 1, funnelDef);
                if (hasTopup) {
                    ctx.tracking().recordStep(player, FUNNEL_KEY, 2, funnelDef);
                }
                if (claimed > 0) {
                    ctx.tracking().recordStep(player, FUNNEL_KEY, 3, funnelDef);
                }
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
