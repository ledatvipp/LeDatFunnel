package com.ledat.funnel.hook;

import com.ledat.funnel.model.FeatureKind;
import com.ledat.funnel.model.FunnelDef;
import com.ledat.funnel.model.FunnelMode;
import com.ledat.funnel.model.HookStatus;
import com.ledat.funnel.model.StepDef;
import com.ledat.funnel.model.TriggerType;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.plugin.Plugin;

import java.lang.invoke.MethodHandle;
import java.lang.reflect.Proxy;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Hooks {@code LeDatIsland} via {@code LeDatIslandApi.events().subscribe(...)} for island creation,
 * co-op joins, border upgrades, and reset/delete friction signals.
 */
public final class LeDatIslandHook implements PluginHook {

    public static final String FUNNEL_KEY = "ledat_island";

    private final AtomicLong triggers = new AtomicLong();
    private volatile AutoCloseable subscription;

    @Override
    public String id() {
        return "ledat-island";
    }

    @Override
    public String pluginName() {
        return "LeDatIsland";
    }

    @Override
    public HookStatus install(HookContext ctx) {
        Plugin target = Bukkit.getPluginManager().getPlugin(pluginName());
        if (target == null || !target.isEnabled()) {
            return new HookStatus(id(), pluginName(), HookStatus.State.NOT_INSTALLED, "not enabled", 0L);
        }
        ClassLoader cl = target.getClass().getClassLoader();
        Class<?> apiClass = DynamicEventBridge.loadClass(cl, "vn.ledat.island.api.LeDatIslandApi");
        Class<?> eventsClass = DynamicEventBridge.loadClass(cl, "vn.ledat.island.api.LeDatIslandApi$IslandEvents");
        Class<?> listenerClass = DynamicEventBridge.loadClass(cl, "vn.ledat.island.api.IslandEventListener");
        Class<?> eventClass = DynamicEventBridge.loadClass(cl, "vn.ledat.island.api.IslandEvent");

        MethodHandle eventsMethod = DynamicEventBridge.findVirtual(apiClass, "events", eventsClass);
        MethodHandle subscribeMethod = DynamicEventBridge.findVirtual(eventsClass, "subscribe", AutoCloseable.class, listenerClass);
        MethodHandle kindMethod = DynamicEventBridge.findAnyVirtual(eventClass, "kind", Enum.class);
        MethodHandle ownerIdMethod = DynamicEventBridge.findVirtual(eventClass, "ownerId", UUID.class);
        MethodHandle borderLevelMethod = DynamicEventBridge.findVirtual(eventClass, "borderLevel", int.class);

        Object api = apiClass != null ? Bukkit.getServicesManager().load(apiClass) : null;
        if (api == null || eventsMethod == null || subscribeMethod == null || kindMethod == null || ownerIdMethod == null) {
            return new HookStatus(id(), pluginName(), HookStatus.State.FAILED, "LeDatIslandApi service/signature mismatch", 0L);
        }

        FunnelDef def = new FunnelDef(
                FUNNEL_KEY,
                "Khởi Đầu LeDatIsland",
                FunnelMode.ONBOARDING,
                Material.OAK_SAPLING,
                List.of(
                        new StepDef(1, "Vào server lần đầu", TriggerType.FIRST_JOIN, "", List.of(), 0),
                        new StepDef(2, "Tạo đảo LeDatIsland", TriggerType.EXTERNAL, "", List.of(), 0),
                        new StepDef(3, "Thay đổi thành viên / Cài đặt", TriggerType.EXTERNAL, "", List.of(), 0),
                        new StepDef(4, "Nâng cấp viền đảo", TriggerType.EXTERNAL, "", List.of(), 0)
                )
        );
        ctx.tracking().registerDynamicFunnel(def);

        try {
            Object eventsObj = eventsMethod.invoke(api);
            Object proxy = Proxy.newProxyInstance(cl, new Class<?>[]{listenerClass}, (pObj, method, args) -> {
                if ("onEvent".equals(method.getName()) && args != null && args.length == 1 && args[0] != null) {
                    handleIslandEvent(ctx, def, args[0], kindMethod, ownerIdMethod, borderLevelMethod);
                }
                return null;
            });
            this.subscription = (AutoCloseable) subscribeMethod.invoke(eventsObj, proxy);
            return new HookStatus(id(), pluginName(), HookStatus.State.ACTIVE, "LeDatIslandApi.events()", 0L);
        } catch (Throwable t) {
            return new HookStatus(id(), pluginName(), HookStatus.State.FAILED,
                    t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName(), 0L);
        }
    }

    private void handleIslandEvent(
            HookContext ctx,
            FunnelDef def,
            Object ev,
            MethodHandle kindMethod,
            MethodHandle ownerIdMethod,
            MethodHandle borderLevelMethod
    ) {
        try {
            Enum<?> kind = (Enum<?>) kindMethod.invoke(ev);
            UUID ownerId = (UUID) ownerIdMethod.invoke(ev);
            int borderLevel = borderLevelMethod != null ? (int) borderLevelMethod.invoke(ev) : 0;
            if (kind == null || ownerId == null) {
                return;
            }
            String name = kind.name();
            ctx.runOnPlayerMain(ownerId, p -> {
                switch (name) {
                    case "CREATED" -> {
                        ctx.tracking().setPlayerContext(p, "island:create");
                        ctx.tracking().recordFeature(p, "ledat_island", FeatureKind.ADOPTION, "Đảo LeDatIsland");
                        ctx.tracking().recordStep(p, FUNNEL_KEY, 2, def);
                        ctx.tracking().markEngaged(p);
                        triggers.incrementAndGet();
                    }
                    case "MEMBERS_CHANGED", "SETTINGS_CHANGED" -> {
                        ctx.tracking().recordFeature(p, "ledat_island", FeatureKind.ADOPTION, "Đảo LeDatIsland");
                        ctx.tracking().recordStep(p, FUNNEL_KEY, 3, def);
                        triggers.incrementAndGet();
                    }
                    case "BORDER_CHANGED" -> {
                        ctx.tracking().recordFeature(p, "ledat_island", FeatureKind.ADOPTION, "Đảo LeDatIsland");
                        if (borderLevel > 1) {
                            ctx.tracking().recordStep(p, FUNNEL_KEY, 4, def);
                        }
                        triggers.incrementAndGet();
                    }
                    case "RESET" -> {
                        ctx.tracking().recordFeature(p, "friction:island_reset", FeatureKind.FRICTION, "Reset đảo LeDatIsland");
                        triggers.incrementAndGet();
                    }
                    case "DELETED" -> {
                        ctx.tracking().recordFeature(p, "friction:island_deleted", FeatureKind.FRICTION, "Xóa đảo LeDatIsland");
                        triggers.incrementAndGet();
                    }
                    default -> {
                    }
                }
            });
        } catch (Throwable t) {
            ctx.bridge().warnThrottled(id(), t);
        }
    }

    @Override
    public void uninstall() {
        AutoCloseable sub = this.subscription;
        this.subscription = null;
        if (sub != null) {
            try {
                sub.close();
            } catch (Exception ignored) {
            }
        }
    }

    @Override
    public long triggerCount() {
        return triggers.get();
    }
}
