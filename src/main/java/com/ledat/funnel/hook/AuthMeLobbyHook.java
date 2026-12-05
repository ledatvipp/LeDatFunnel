package com.ledat.funnel.hook;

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
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Lobby funnel & failed-login friction hook for AuthMe (MineRua & IS7MC Lobbies).
 */
public final class AuthMeLobbyHook implements PluginHook {

    public static final String FUNNEL_KEY = "authme_lobby";

    private final AtomicLong triggers = new AtomicLong();

    @Override
    public String id() {
        return "authme";
    }

    @Override
    public String pluginName() {
        return "AuthMe";
    }

    @Override
    public HookStatus install(HookContext ctx) {
        Plugin target = Bukkit.getPluginManager().getPlugin(pluginName());
        if (target == null || !target.isEnabled()) {
            return new HookStatus(id(), pluginName(), HookStatus.State.NOT_INSTALLED, "not enabled", 0L);
        }
        ClassLoader cl = target.getClass().getClassLoader();
        DynamicEventBridge bridge = ctx.bridge();

        FunnelDef lobbyDef = new FunnelDef(
                FUNNEL_KEY,
                "Lobby Xác Thực AuthMe",
                FunnelMode.ONBOARDING,
                Material.TRIPWIRE_HOOK,
                List.of(
                        new StepDef(1, "Vào Lobby", TriggerType.JOIN, "", List.of(), 0),
                        new StepDef(2, "Đăng ký / Đăng nhập", TriggerType.EXTERNAL, "", List.of(), 0),
                        new StepDef(3, "Chọn NPC / Menu cụm", TriggerType.EXTERNAL, "", List.of(), 0),
                        new StepDef(4, "Rời Lobby sang cụm chơi", TriggerType.EXTERNAL, "", List.of(), 0)
                )
        );
        ctx.tracking().registerDynamicFunnel(lobbyDef);

        int wired = 0;
        if (registerAuthEvent(ctx, bridge, cl, "fr.xephi.authme.events.RegisterEvent", p -> {
            ctx.tracking().recordStep(p, FUNNEL_KEY, 2, lobbyDef);
            ctx.tracking().recordFeature(p, "authme_register", FeatureKind.ADOPTION, "Đăng ký AuthMe");
            ctx.tracking().markEngaged(p);
            triggers.incrementAndGet();
        })) {
            wired++;
        }
        if (registerAuthEvent(ctx, bridge, cl, "fr.xephi.authme.events.LoginEvent", p -> {
            ctx.tracking().recordStep(p, FUNNEL_KEY, 2, lobbyDef);
            ctx.tracking().recordFeature(p, "authme_login", FeatureKind.ADOPTION, "Đăng nhập AuthMe");
            ctx.tracking().markEngaged(p);
            triggers.incrementAndGet();
        })) {
            wired++;
        }
        if (registerAuthEvent(ctx, bridge, cl, "fr.xephi.authme.events.FailedLoginEvent", p -> {
            ctx.tracking().recordFeature(p, "friction:authme_fail", FeatureKind.FRICTION, "Sai mật khẩu AuthMe");
            triggers.incrementAndGet();
        })) {
            wired++;
        }

        if (wired == 0) {
            return new HookStatus(id(), pluginName(), HookStatus.State.FAILED, "events missing", 0L);
        }
        return new HookStatus(id(), pluginName(), HookStatus.State.ACTIVE, wired + " auth events", 0L);
    }

    @Override
    public long triggerCount() {
        return triggers.get();
    }

    private boolean registerAuthEvent(
            HookContext ctx,
            DynamicEventBridge bridge,
            ClassLoader cl,
            String eventFqn,
            java.util.function.Consumer<Player> handler
    ) {
        Class<?> evClass = DynamicEventBridge.loadClass(cl, eventFqn);
        MethodHandle getPlayer = DynamicEventBridge.findAnyVirtual(evClass, "getPlayer", Player.class);
        if (getPlayer == null) {
            return false;
        }
        return bridge.registerEvent(id(), cl, eventFqn, false, ev -> {
            try {
                Player player = (Player) getPlayer.invoke(ev);
                ctx.runOnPlayerMain(player, handler);
            } catch (Throwable t) {
                bridge.warnThrottled(id(), t);
            }
        });
    }
}
