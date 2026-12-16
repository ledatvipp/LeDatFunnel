package com.ledat.funnel.hook;

import com.ledat.funnel.core.FeatureRegistry;
import com.ledat.funnel.model.FeatureKind;
import com.ledat.funnel.model.HookStatus;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.lang.invoke.MethodHandle;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Hooks {@code LeDatInteractiveBoard} object clicks and scene transitions to measure
 * interactive spawn board / tutorial board engagement.
 */
public final class LeDatInteractiveBoardHook implements PluginHook {

    private final AtomicLong triggers = new AtomicLong();

    @Override
    public String id() {
        return "ledat-interactive-board";
    }

    @Override
    public String pluginName() {
        return "LeDatInteractiveBoard";
    }

    @Override
    public HookStatus install(HookContext ctx) {
        Plugin target = Bukkit.getPluginManager().getPlugin(pluginName());
        if (target == null || !target.isEnabled()) {
            return new HookStatus(id(), pluginName(), HookStatus.State.NOT_INSTALLED, "not enabled", 0L);
        }
        ClassLoader cl = target.getClass().getClassLoader();
        DynamicEventBridge bridge = ctx.bridge();

        int wired = 0;

        Class<?> clickClass = DynamicEventBridge.loadClass(cl, "com.ledat.interactiveboard.api.event.BoardObjectClickEvent");
        MethodHandle clickPlayer = DynamicEventBridge.findAnyVirtual(clickClass, "player", Player.class);
        if (clickPlayer != null && bridge.registerEvent(
                id(), cl, "com.ledat.interactiveboard.api.event.BoardObjectClickEvent", true, ev -> {
                    try {
                        Player pl = (Player) clickPlayer.invoke(ev);
                        ctx.runOnPlayerMain(pl != null ? pl.getUniqueId() : null, p -> {
                            ctx.tracking().markUsedMenuOrCmd(p);
                            ctx.tracking().markEngaged(p);
                            ctx.tracking().setPlayerContext(p, "interactive_board");
                            ctx.tracking().recordFeature(p, "interactive_board", FeatureKind.ADOPTION,
                                    FeatureRegistry.defaultDisplayName("interactive_board"));
                            triggers.incrementAndGet();
                        });
                    } catch (Throwable t) {
                        bridge.warnThrottled(id(), t);
                    }
                })) {
            wired++;
        }

        Class<?> sceneClass = DynamicEventBridge.loadClass(cl, "com.ledat.interactiveboard.api.event.BoardSceneChangeEvent");
        MethodHandle scenePlayer = DynamicEventBridge.findAnyVirtual(sceneClass, "player", Player.class);
        if (scenePlayer != null && bridge.registerEvent(
                id(), cl, "com.ledat.interactiveboard.api.event.BoardSceneChangeEvent", true, ev -> {
                    try {
                        Player pl = (Player) scenePlayer.invoke(ev);
                        ctx.runOnPlayerMain(pl != null ? pl.getUniqueId() : null, p -> {
                            ctx.tracking().recordFeature(p, "interactive_board", FeatureKind.ADOPTION,
                                    FeatureRegistry.defaultDisplayName("interactive_board"));
                            triggers.incrementAndGet();
                        });
                    } catch (Throwable t) {
                        bridge.warnThrottled(id(), t);
                    }
                })) {
            wired++;
        }

        return wired > 0
                ? new HookStatus(id(), pluginName(), HookStatus.State.ACTIVE, wired + " board events", 0L)
                : new HookStatus(id(), pluginName(), HookStatus.State.FAILED, "no LeDatInteractiveBoard events wired", 0L);
    }

    @Override
    public long triggerCount() {
        return triggers.get();
    }
}
