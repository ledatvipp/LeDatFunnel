package com.ledat.funnel.hook;

import com.ledat.funnel.core.PlayerPdcCodec;
import com.ledat.funnel.model.FeatureKind;
import com.ledat.funnel.model.HookStatus;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.lang.invoke.MethodHandle;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Hooks {@code TurtleTrade} ({@code me.rozen.turtletrade.api.events.*}) on MineRua clusters
 * to capture completed P2P trades and aborted trade frictions.
 */
public final class TurtleTradeHook implements PluginHook {

    private final AtomicLong triggers = new AtomicLong();

    @Override
    public String id() {
        return "turtle-trade";
    }

    @Override
    public String pluginName() {
        return "TurtleTrade";
    }

    @Override
    public HookStatus install(HookContext ctx) {
        Plugin target = Bukkit.getPluginManager().getPlugin(pluginName());
        if (target == null || !target.isEnabled()) {
            return new HookStatus(id(), pluginName(), HookStatus.State.NOT_INSTALLED, "not enabled", 0L);
        }
        ClassLoader cl = target.getClass().getClassLoader();
        Class<?> completeClass = DynamicEventBridge.loadClass(cl, "me.rozen.turtletrade.api.events.TradeCompleteEvent");
        Class<?> abortClass = DynamicEventBridge.loadClass(cl, "me.rozen.turtletrade.api.events.TradeAbortEvent");
        Class<?> tradeClass = DynamicEventBridge.loadClass(cl, "me.rozen.turtletrade.trade.Trade");

        MethodHandle completeTrade = DynamicEventBridge.findVirtual(completeClass, "getTrade", tradeClass);
        MethodHandle abortTrade = DynamicEventBridge.findVirtual(abortClass, "getTrade", tradeClass);
        MethodHandle getPlayer1 = DynamicEventBridge.findVirtual(tradeClass, "getPlayer1", Player.class);
        MethodHandle getPlayer2 = DynamicEventBridge.findVirtual(tradeClass, "getPlayer2", Player.class);

        if (completeTrade == null || getPlayer1 == null) {
            return new HookStatus(id(), pluginName(), HookStatus.State.FAILED, "TradeCompleteEvent mismatch", 0L);
        }

        int hooked = 0;
        if (ctx.bridge().registerEvent(id(), cl, "me.rozen.turtletrade.api.events.TradeCompleteEvent", true, ev -> {
            try {
                Object trade = completeTrade.invoke(ev);
                if (trade == null) {
                    return;
                }
                Player p1 = (Player) getPlayer1.invoke(trade);
                Player p2 = getPlayer2 != null ? (Player) getPlayer2.invoke(trade) : null;
                recordTradeSuccess(ctx, p1);
                recordTradeSuccess(ctx, p2);
            } catch (Throwable t) {
                ctx.bridge().warnThrottled(id(), t);
            }
        })) {
            hooked++;
        }

        if (abortTrade != null && ctx.bridge().registerEvent(
                id(), cl, "me.rozen.turtletrade.api.events.TradeAbortEvent", true, ev -> {
                    try {
                        Object trade = abortTrade.invoke(ev);
                        if (trade == null) {
                            return;
                        }
                        Player p1 = (Player) getPlayer1.invoke(trade);
                        Player p2 = getPlayer2 != null ? (Player) getPlayer2.invoke(trade) : null;
                        recordTradeAbort(ctx, p1);
                        recordTradeAbort(ctx, p2);
                    } catch (Throwable t) {
                        ctx.bridge().warnThrottled(id(), t);
                    }
                })) {
            hooked++;
        }

        return hooked > 0
                ? new HookStatus(id(), pluginName(), HookStatus.State.ACTIVE, "TradeComplete + TradeAbort (" + hooked + ")", 0L)
                : new HookStatus(id(), pluginName(), HookStatus.State.FAILED, "register failed", 0L);
    }

    private void recordTradeSuccess(HookContext ctx, Player p) {
        if (p == null) {
            return;
        }
        ctx.runOnPlayerMain(p, online -> {
            ctx.tracking().setPlayerContext(online, "trade:complete");
            ctx.tracking().recordFeature(online, "trade", FeatureKind.ADOPTION, "Giao dịch TurtleTrade");
            ctx.tracking().markEngaged(online);
            ctx.tracking().updatePlayerProfile(online, PlayerPdcCodec.BIT_SOCIAL_PLAYER, 0);
            triggers.incrementAndGet();
        });
    }

    private void recordTradeAbort(HookContext ctx, Player p) {
        if (p == null) {
            return;
        }
        ctx.runOnPlayerMain(p, online -> {
            ctx.tracking().setPlayerContext(online, "trade:abort");
            ctx.tracking().recordFeature(online, "friction:trade_abort", FeatureKind.FRICTION, "Hủy giao dịch TurtleTrade");
            triggers.incrementAndGet();
        });
    }

    @Override
    public long triggerCount() {
        return triggers.get();
    }
}
