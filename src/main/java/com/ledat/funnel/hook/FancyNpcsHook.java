package com.ledat.funnel.hook;

import com.ledat.funnel.core.MenuEconCatalog;
import com.ledat.funnel.model.HookStatus;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.lang.invoke.MethodHandle;
import java.util.List;
import java.util.Locale;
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
        Class<?> actionDataClass = DynamicEventBridge.loadClass(cl, "de.oliver.fancynpcs.api.actions.NpcAction$NpcActionData");
        Class<?> actionClass = DynamicEventBridge.loadClass(cl, "de.oliver.fancynpcs.api.actions.NpcAction");

        MethodHandle getPlayer = DynamicEventBridge.findVirtual(evClass, "getPlayer", Player.class);
        MethodHandle getNpc = DynamicEventBridge.findVirtual(evClass, "getNpc", npcClass);
        MethodHandle getData = DynamicEventBridge.findVirtual(npcClass, "getData", dataClass);
        MethodHandle getName = DynamicEventBridge.findVirtual(dataClass, "getName", String.class);
        MethodHandle getDisplayName = DynamicEventBridge.findVirtual(dataClass, "getDisplayName", String.class);
        MethodHandle getEvActions = DynamicEventBridge.findVirtual(evClass, "getActions", List.class);
        MethodHandle actDataAction = DynamicEventBridge.findVirtual(actionDataClass, "action", actionClass);
        MethodHandle actDataValue = DynamicEventBridge.findVirtual(actionDataClass, "value", String.class);
        MethodHandle actGetName = DynamicEventBridge.findVirtual(actionClass, "getName", String.class);

        if (getPlayer == null || getNpc == null || getData == null || getName == null) {
            return new HookStatus(id(), pluginName(), HookStatus.State.FAILED, "NPC API mismatch", 0L);
        }

        boolean ok = ctx.bridge().registerEvent(
                id(), cl, "de.oliver.fancynpcs.api.events.NpcInteractEvent", true, ev -> {
                    try {
                        Player player = (Player) getPlayer.invoke(ev);
                        Object npc = getNpc.invoke(ev);
                        String npcName = "";
                        String npcDisplay = "";
                        if (npc != null) {
                            Object data = getData.invoke(npc);
                            if (data != null) {
                                npcName = (String) getName.invoke(data);
                                if (getDisplayName != null) {
                                    Object rawDisp = getDisplayName.invoke(data);
                                    if (rawDisp != null) {
                                        String d = String.valueOf(rawDisp);
                                        if (!"<empty>".equalsIgnoreCase(d.trim())) {
                                            npcDisplay = MenuEconCatalog.stripColors(d);
                                        }
                                    }
                                }
                            }
                        }
                        String targetServer = null;
                        boolean opensMenu = false;
                        if (getEvActions != null && actDataAction != null && actDataValue != null && actGetName != null) {
                            @SuppressWarnings("unchecked")
                            List<Object> actionList = (List<Object>) getEvActions.invoke(ev);
                            if (actionList != null) {
                                for (Object actData : actionList) {
                                    if (actData == null) {
                                        continue;
                                    }
                                    Object actObj = actDataAction.invoke(actData);
                                    String actName = actObj != null ? String.valueOf(actGetName.invoke(actObj)) : "";
                                    String actVal = String.valueOf(actDataValue.invoke(actData));
                                    String parsed = MenuEconCatalog.extractServerTargetFromAction(actName, actVal);
                                    if (parsed != null && targetServer == null) {
                                        targetServer = parsed;
                                    }
                                    if (isMenuOpeningAction(actName, actVal)) {
                                        opensMenu = true;
                                    }
                                }
                            }
                        }
                        final String resolvedName = npcName == null ? "" : npcName;
                        final String resolvedDisplay = npcDisplay;
                        final String resolvedTarget = targetServer;
                        final boolean resolvedOpensMenu = opensMenu;
                        ctx.runOnPlayerMain(player, p -> {
                            ctx.tracking().handleNpcInteract(p, resolvedName, resolvedDisplay, resolvedTarget, resolvedOpensMenu);
                            triggers.incrementAndGet();
                        });
                    } catch (Throwable t) {
                        ctx.bridge().warnThrottled(id(), t);
                    }
                }
        );
        return ok
                ? new HookStatus(id(), pluginName(), HookStatus.State.ACTIVE, "NpcInteractEvent + actions", 0L)
                : new HookStatus(id(), pluginName(), HookStatus.State.FAILED, "event registration failed", 0L);
    }

    private static boolean isMenuOpeningAction(String actionName, String actionValue) {
        if (actionValue == null || actionValue.isBlank()) {
            return false;
        }
        String actLow = actionName == null ? "" : actionName.toLowerCase(Locale.ROOT);
        if (!actLow.contains("command")) {
            return false;
        }
        String valLow = actionValue.trim().toLowerCase(Locale.ROOT);
        if (valLow.startsWith("/")) {
            valLow = valLow.substring(1).trim();
        }
        return valLow.startsWith("dm open ")
                || valLow.startsWith("deluxemenus open ")
                || valLow.startsWith("zm open ")
                || valLow.startsWith("zmenu open ")
                || valLow.startsWith("kamenu ")
                || valLow.equals("menu")
                || valLow.equals("choncum")
                || valLow.equals("servers")
                || valLow.equals("selector");
    }

    @Override
    public long triggerCount() {
        return triggers.get();
    }
}
