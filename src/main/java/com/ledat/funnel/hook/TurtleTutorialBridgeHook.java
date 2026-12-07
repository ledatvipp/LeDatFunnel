package com.ledat.funnel.hook;

import com.ledat.funnel.listener.TutorialHook;
import com.ledat.funnel.model.HookStatus;
import com.turtle.turtletutorial.api.TutorialDefinition;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.lang.invoke.MethodHandle;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Integrates {@link TutorialHook} into {@link HookManager} lifecycle and status reporting.
 */
public final class TurtleTutorialBridgeHook implements PluginHook {

    private final AtomicLong triggers = new AtomicLong();

    @Override
    public String id() {
        return "turtle-tutorial";
    }

    @Override
    public String pluginName() {
        return "TurtleTutorial";
    }

    @Override
    public HookStatus install(HookContext ctx) {
        Plugin target = Bukkit.getPluginManager().getPlugin(pluginName());
        if (target == null || !target.isEnabled()) {
            return new HookStatus(id(), pluginName(), HookStatus.State.NOT_INSTALLED, "not enabled", 0L);
        }
        TutorialHook hook = new TutorialHook(ctx.plugin(), ctx.tracking(), triggers);
        Bukkit.getPluginManager().registerEvents(hook, ctx.plugin());

        ClassLoader cl = target.getClass().getClassLoader();
        Class<?> skipClass = DynamicEventBridge.loadClass(
                cl, "com.turtle.turtletutorial.api.event.TutorialSkipEvent");
        Class<?> reasonClass = DynamicEventBridge.loadClass(
                cl, "com.turtle.turtletutorial.api.event.TutorialSkipEvent$SkipReason");
        if (skipClass != null && reasonClass != null) {
            MethodHandle getPlayer = DynamicEventBridge.findVirtual(skipClass, "getPlayer", Player.class);
            MethodHandle getTutorial = DynamicEventBridge.findVirtual(skipClass, "getTutorial", TutorialDefinition.class);
            MethodHandle getReason = DynamicEventBridge.findVirtual(skipClass, "getReason", reasonClass);
            MethodHandle getFirstIdx = DynamicEventBridge.findVirtual(skipClass, "getFirstIncompleteTaskIndex", int.class);
            MethodHandle getCompleted = DynamicEventBridge.findVirtual(skipClass, "getCompletedTaskCount", int.class);
            MethodHandle getTotal = DynamicEventBridge.findVirtual(skipClass, "getTotalTaskCount", int.class);
            if (getPlayer != null && getTutorial != null && getReason != null) {
                ctx.bridge().registerEvent(
                        id() + "_skip",
                        cl,
                        "com.turtle.turtletutorial.api.event.TutorialSkipEvent",
                        false,
                        ev -> {
                            try {
                                Player player = (Player) getPlayer.invoke(ev);
                                TutorialDefinition tut = (TutorialDefinition) getTutorial.invoke(ev);
                                Object reasonObj = getReason.invoke(ev);
                                String reason = reasonObj != null ? reasonObj.toString() : "SKIP_ACTIVE";
                                int firstIdx = getFirstIdx != null ? (int) getFirstIdx.invoke(ev) : -1;
                                int completedCount = getCompleted != null ? (int) getCompleted.invoke(ev) : 0;
                                int totalCount = getTotal != null ? (int) getTotal.invoke(ev) : 0;
                                ctx.runOnPlayerMain(player, p -> hook.handleSkipEvent(
                                        p, tut, reason, firstIdx, completedCount, totalCount));
                            } catch (Throwable t) {
                                ctx.bridge().warnThrottled(id(), t);
                            }
                        }
                );
            }
        }
        return new HookStatus(id(), pluginName(), HookStatus.State.ACTIVE,
                skipClass != null ? "event + skip bridge" : "event listener", 0L);
    }

    @Override
    public long triggerCount() {
        return triggers.get();
    }
}
