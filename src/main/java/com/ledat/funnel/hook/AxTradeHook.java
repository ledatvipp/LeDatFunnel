package com.ledat.funnel.hook;

import com.ledat.funnel.model.FeatureKind;
import com.ledat.funnel.model.HookStatus;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.lang.invoke.MethodHandle;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Hooks {@code AxTrade} completion and abort events for P2P trading adoption and friction signals.
 */
public final class AxTradeHook implements PluginHook {

    private final AtomicLong triggers = new AtomicLong();

    @Override
    public String id() {
        return "ax-trade";
    }

    @Override
    public String pluginName() {
        return "AxTrade";
    }

    @Override
    public HookStatus install(HookContext ctx) {
        Plugin target = Bukkit.getPluginManager().getPlugin(pluginName());
        if (target == null || !target.isEnabled()) {
            return new HookStatus(id(), pluginName(), HookStatus.State.NOT_INSTALLED, "not enabled", 0L);
        }
        ClassLoader cl = target.getClass().getClassLoader();
        DynamicEventBridge bridge = ctx.bridge();

        Class<?> tradeClass = DynamicEventBridge.loadClass(cl, "com.artillexstudios.axtrade.trade.Trade");
        Class<?> tradePlayerClass = DynamicEventBridge.loadClass(cl, "com.artillexstudios.axtrade.trade.TradePlayer");
        MethodHandle getPlayer1 = DynamicEventBridge.findVirtual(tradeClass, "getPlayer1", tradePlayerClass);
        MethodHandle getPlayer2 = DynamicEventBridge.findVirtual(tradeClass, "getPlayer2", tradePlayerClass);
        MethodHandle getTradePlayer = DynamicEventBridge.findVirtual(tradePlayerClass, "getPlayer", Player.class);

        if (getPlayer1 == null || getPlayer2 == null || getTradePlayer == null) {
            return new HookStatus(id(), pluginName(), HookStatus.State.FAILED, "AxTrade Trade API mismatch", 0L);
        }

        int wired = 0;
        if (wireTradeEvent(ctx, bridge, cl, "com.artillexstudios.axtrade.api.events.AxTradeCompleteEvent",
                tradeClass, getPlayer1, getPlayer2, getTradePlayer, false)) {
            wired++;
        }
        if (wireTradeEvent(ctx, bridge, cl, "com.artillexstudios.axtrade.api.events.AxTradeAbortEvent",
                tradeClass, getPlayer1, getPlayer2, getTradePlayer, true)) {
            wired++;
        }

        return wired > 0
                ? new HookStatus(id(), pluginName(), HookStatus.State.ACTIVE, wired + " trade events", 0L)
                : new HookStatus(id(), pluginName(), HookStatus.State.FAILED, "no AxTrade events wired", 0L);
    }

    private boolean wireTradeEvent(
            HookContext ctx,
            DynamicEventBridge bridge,
            ClassLoader cl,
            String eventClassName,
            Class<?> tradeClass,
            MethodHandle getPlayer1,
            MethodHandle getPlayer2,
            MethodHandle getTradePlayer,
            boolean abort
    ) {
        Class<?> evClass = DynamicEventBridge.loadClass(cl, eventClassName);
        MethodHandle getTrade = DynamicEventBridge.findVirtual(evClass, "getTrade", tradeClass);
        if (getTrade == null) {
            return false;
        }
        return bridge.registerEvent(id(), cl, eventClassName, true, ev -> {
            try {
                Object trade = getTrade.invoke(ev);
                if (trade == null) {
                    return;
                }
                Object tp1 = getPlayer1.invoke(trade);
                Object tp2 = getPlayer2.invoke(trade);
                Player p1 = tp1 != null ? (Player) getTradePlayer.invoke(tp1) : null;
                Player p2 = tp2 != null ? (Player) getTradePlayer.invoke(tp2) : null;
                recordParticipant(ctx, p1, abort);
                recordParticipant(ctx, p2, abort);
            } catch (Throwable t) {
                bridge.warnThrottled(id(), t);
            }
        });
    }

    private void recordParticipant(HookContext ctx, Player player, boolean abort) {
        if (player == null) {
            return;
        }
        ctx.runOnPlayerMain(player, p -> {
            if (abort) {
                ctx.tracking().setPlayerContext(p, "trade:abort");
                ctx.tracking().recordFeature(p, "friction:trade_abort", FeatureKind.FRICTION, "Hủy giao dịch Trade");
            } else {
                ctx.tracking().setPlayerContext(p, "trade:complete");
                ctx.tracking().recordFeature(p, "trade", FeatureKind.ADOPTION, "Giao Dịch Trade");
                ctx.tracking().markEngaged(p);
            }
            triggers.incrementAndGet();
        });
    }

    @Override
    public long triggerCount() {
        return triggers.get();
    }
}
