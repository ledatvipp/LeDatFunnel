package com.ledat.funnel.hook;

import com.ledat.funnel.model.HookStatus;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.lang.invoke.MethodHandle;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Hooks FancyNpcs interactions for NPC funnel triggers, lobby navigation, and feature adoption.
 */
public final class FancyNpcsHook implements PluginHook {

    private final AtomicLong triggers = new AtomicLong();

    @Override
    public String id() {
        return "fancy-npcs";
    }

    @Override
    public String pluginName() {
        return "FancyNpcs";
    }

    @Override
    public HookStatus install(HookContext ctx) {
        Plugin target = Bukkit.getPluginManager().getPlugin(pluginName());
        if (target == null || !target.isEnabled()) {
            return new HookStatus(id(), pluginName(), HookStatus.State.NOT_INSTALLED, "not enabled", 0L);
        }
        ClassLoader cl = target.getClass().getClassLoader();
        Class<?> evClass = DynamicEventBridge.loadClass(cl, "de.oliver.fancynpcs.api.events.NpcInteractEvent");
        Class<?> npcClass = DynamicEventBridge.loadClass(cl, "de.oliver.fancynpcs.api.Npc");
        Class<?> dataClass = DynamicEventBridge.loadClass(cl, "de.oliver.fancynpcs.api.NpcData");

        MethodHandle getPlayer = DynamicEventBridge.findVirtual(evClass, "getPlayer", Player.class);
        MethodHandle getNpc = DynamicEventBridge.findVirtual(evClass, "getNpc", npcClass);
        MethodHandle getData = DynamicEventBridge.findVirtual(npcClass, "getData", dataClass);
        MethodHandle getName = DynamicEventBridge.findVirtual(dataClass, "getName", String.class);

        if (getPlayer == null || getNpc == null || getData == null || getName == null) {
            return new HookStatus(id(), pluginName(), HookStatus.State.FAILED, "NPC API mismatch", 0L);
        }

        boolean ok = ctx.bridge().registerEvent(
                id(), cl, "de.oliver.fancynpcs.api.events.NpcInteractEvent", true, ev -> {
                    try {
                        Player player = (Player) getPlayer.invoke(ev);
                        Object npc = getNpc.invoke(ev);
                        String npcName = "";
                        if (npc != null) {
                            Object data = getData.invoke(npc);
                            if (data != null) {
                                npcName = (String) getName.invoke(data);
                            }
                        }
                        final String resolvedName = npcName == null ? "" : npcName;
                        ctx.runOnPlayerMain(player, p -> {
                            ctx.tracking().handleNpcInteract(p, resolvedName);
                            triggers.incrementAndGet();
                        });
                    } catch (Throwable t) {
                        ctx.bridge().warnThrottled(id(), t);
                    }
                }
        );
        return ok
                ? new HookStatus(id(), pluginName(), HookStatus.State.ACTIVE, "NpcInteractEvent", 0L)
                : new HookStatus(id(), pluginName(), HookStatus.State.FAILED, "event registration failed", 0L);
    }

    @Override
    public long triggerCount() {
        return triggers.get();
    }
}
