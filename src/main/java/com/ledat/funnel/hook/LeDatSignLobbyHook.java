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
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Hooks {@code LeDatSignLobby} ({@code LeDatLobbySignApi}) for Lobby onboarding, Discord link sync,
 * daily check-in streak segments, lucky wheel / referral adoption, and verification friction.
 */
public final class LeDatSignLobbyHook implements PluginHook {

    public static final String FUNNEL_KEY = "lobby_sign_funnel";
    private static final Set<String> CHECKIN_CMDS = Set.of("litesignin", "diemdanh");
    private static final Set<String> DISCORD_CMDS = Set.of("discord", "dclink");
    private static final Set<String> REFERRAL_CMDS = Set.of("referral", "ref", "gioithieu");
    private static final Set<String> WHEEL_CMDS = Set.of("luckywheel", "wheel", "vongquay");
    private static final Set<String> MEMBER_CMDS = Set.of("hoivien", "membership");

    private final AtomicLong triggers = new AtomicLong();
    private final ConcurrentHashMap<UUID, Integer> lastStateHash = new ConcurrentHashMap<>();

    private FunnelDef funnelDef;
    private Class<?> apiClass;
    private volatile Object cachedApi;
    private MethodHandle checkInMethod;
    private MethodHandle isDiscordLinkedMethod;
    private MethodHandle isDiscordVerificationEnabledMethod;
    private MethodHandle snapStreak;
    private MethodHandle snapTotal;
    private MethodHandle snapCheckedIn;

    @Override
    public String id() {
        return "ledat-sign-lobby";
    }

    @Override
    public String pluginName() {
        return "LeDatSignLobby";
    }

    @Override
    public HookStatus install(HookContext ctx) {
        Plugin target = Bukkit.getPluginManager().getPlugin(pluginName());
        if (target == null || !target.isEnabled()) {
            return new HookStatus(id(), pluginName(), HookStatus.State.NOT_INSTALLED, "not enabled", 0L);
        }
        ClassLoader cl = target.getClass().getClassLoader();
        apiClass = DynamicEventBridge.loadClass(cl, "org.ledat.ledatsignlobby.api.LeDatLobbySignApi");
        Class<?> snapClass = DynamicEventBridge.loadClass(cl, "org.ledat.ledatsignlobby.api.LobbySignCheckInSnapshot");

        checkInMethod = DynamicEventBridge.findVirtual(apiClass, "checkIn", Optional.class, UUID.class);
        isDiscordLinkedMethod = DynamicEventBridge.findVirtual(apiClass, "isDiscordLinked", boolean.class, UUID.class);
        isDiscordVerificationEnabledMethod = DynamicEventBridge.findVirtual(apiClass, "isDiscordVerificationEnabled", boolean.class);
        snapStreak = DynamicEventBridge.findVirtual(snapClass, "currentStreak", int.class);
        snapTotal = DynamicEventBridge.findVirtual(snapClass, "totalCheckIns", int.class);
        snapCheckedIn = DynamicEventBridge.findVirtual(snapClass, "checkedInCurrentPeriod", boolean.class);

        if (apiClass == null || checkInMethod == null || isDiscordLinkedMethod == null || snapStreak == null) {
            return new HookStatus(id(), pluginName(), HookStatus.State.FAILED, "LeDatLobbySignApi mismatch", 0L);
        }

        funnelDef = new FunnelDef(
                FUNNEL_KEY,
                "Lobby Điểm Danh & Discord",
                FunnelMode.ONBOARDING,
                Material.BOOK,
                List.of(
                        new StepDef(1, "Vào Lobby lần đầu", TriggerType.FIRST_JOIN, "", List.of(), 0),
                        new StepDef(2, "Mở Điểm danh / Giới thiệu", TriggerType.EXTERNAL, "", List.of(), 0),
                        new StepDef(3, "Liên kết Discord", TriggerType.EXTERNAL, "", List.of(), 0),
                        new StepDef(4, "Điểm danh ngày đầu", TriggerType.EXTERNAL, "", List.of(), 0),
                        new StepDef(5, "Đạt chuỗi Streak 3+ ngày", TriggerType.EXTERNAL, "", List.of(), 0),
                        new StepDef(6, "Đạt chuỗi Streak 7+ ngày", TriggerType.EXTERNAL, "", List.of(), 0)
                )
        );
        ctx.tracking().registerDynamicFunnel(funnelDef);
        ctx.tracking().registerCommandObserver((player, label) -> handleCmd(player, label, ctx));

        return new HookStatus(id(), pluginName(), HookStatus.State.ACTIVE, "LeDatLobbySignApi (6 steps + segments)", 0L);
    }

    private void handleCmd(Player player, String label, HookContext ctx) {
        if (CHECKIN_CMDS.contains(label)) {
            ctx.tracking().setPlayerContext(player, "lobby:checkin");
            ctx.tracking().recordFeature(player, "lobby_checkin", FeatureKind.ADOPTION, "Điểm danh (SignLobby)");
            ctx.tracking().recordStep(player, FUNNEL_KEY, 2, funnelDef);
            checkVerificationFriction(player, ctx);
            triggers.incrementAndGet();
        } else if (DISCORD_CMDS.contains(label)) {
            ctx.tracking().setPlayerContext(player, "lobby:discord");
            ctx.tracking().recordFeature(player, "lobby_discord", FeatureKind.ADOPTION, "Liên kết Discord");
            triggers.incrementAndGet();
        } else if (REFERRAL_CMDS.contains(label)) {
            ctx.tracking().setPlayerContext(player, "lobby:referral");
            ctx.tracking().recordFeature(player, "lobby_referral", FeatureKind.ADOPTION, "Mã giới thiệu (/ref)");
            ctx.tracking().recordStep(player, FUNNEL_KEY, 2, funnelDef);
            triggers.incrementAndGet();
        } else if (WHEEL_CMDS.contains(label)) {
            ctx.tracking().setPlayerContext(player, "lobby:luckywheel");
            ctx.tracking().recordFeature(player, "lobby_luckywheel", FeatureKind.ADOPTION, "Vòng quay (SignLobby)");
            ctx.tracking().markEngaged(player);
            triggers.incrementAndGet();
        } else if (MEMBER_CMDS.contains(label)) {
            ctx.tracking().setPlayerContext(player, "lobby:membership");
            ctx.tracking().recordFeature(player, "lobby_membership", FeatureKind.ADOPTION, "Hội viên (/hoivien)");
            triggers.incrementAndGet();
        }
    }

    private void checkVerificationFriction(Player player, HookContext ctx) {
        Object api = resolveApi();
        if (api == null || isDiscordVerificationEnabledMethod == null) {
            return;
        }
        try {
            boolean required = (boolean) isDiscordVerificationEnabledMethod.invoke(api);
            if (!required) {
                return;
            }
            boolean linked = (boolean) isDiscordLinkedMethod.invoke(api, player.getUniqueId());
            if (!linked) {
                ctx.tracking().recordFeature(player, "friction:checkin_needs_discord",
                        FeatureKind.FRICTION, "Điểm danh bị chặn (Chưa link Discord)");
            }
        } catch (Throwable ignored) {
        }
    }

    @Override
    @SuppressWarnings("unchecked")
    public void pollOnline(Player player, HookContext ctx) {
        Object api = resolveApi();
        if (api == null || funnelDef == null) {
            return;
        }
        try {
            UUID uuid = player.getUniqueId();
            boolean linked = (boolean) isDiscordLinkedMethod.invoke(api, uuid);
            Optional<Object> opt = (Optional<Object>) checkInMethod.invoke(api, uuid);

            int streak = 0;
            int total = 0;
            boolean checkedIn = false;
            if (opt != null && opt.isPresent()) {
                Object snap = opt.get();
                streak = (int) snapStreak.invoke(snap);
                total = snapTotal != null ? (int) snapTotal.invoke(snap) : 0;
                checkedIn = snapCheckedIn != null && (boolean) snapCheckedIn.invoke(snap);
            }

            int stateHash = (linked ? 1 : 0)
                    | ((checkedIn || total > 0) ? 2 : 0)
                    | (streak >= 1 ? 4 : 0)
                    | (streak >= 3 ? 8 : 0)
                    | (streak >= 7 ? 16 : 0);
            Integer prev = lastStateHash.get(uuid);
            if (prev != null && prev == stateHash) {
                return;
            }
            if (lastStateHash.size() > 2048) {
                lastStateHash.clear();
            }
            lastStateHash.put(uuid, stateHash);

            int addFlags = 0;
            int clearFlags = 0;
            if (linked) {
                addFlags |= PlayerPdcCodec.BIT_DISCORD_LINKED;
            } else {
                clearFlags |= PlayerPdcCodec.BIT_DISCORD_LINKED;
            }
            if (streak >= 7) {
                addFlags |= PlayerPdcCodec.BIT_CHECKIN_7PLUS;
                clearFlags |= PlayerPdcCodec.BIT_CHECKIN_1_6;
            } else if (streak >= 1 || checkedIn || total > 0) {
                addFlags |= PlayerPdcCodec.BIT_CHECKIN_1_6;
                clearFlags |= PlayerPdcCodec.BIT_CHECKIN_7PLUS;
            }
            ctx.tracking().updatePlayerProfile(player, addFlags, clearFlags);

            if (linked) {
                ctx.tracking().recordFeature(player, "lobby_discord", FeatureKind.ADOPTION, "Liên kết Discord");
                ctx.tracking().recordStep(player, FUNNEL_KEY, 3, funnelDef);
                triggers.incrementAndGet();
            }
            if (checkedIn || total > 0) {
                ctx.tracking().recordFeature(player, "lobby_checkin", FeatureKind.ADOPTION, "Điểm danh (SignLobby)");
                ctx.tracking().recordStep(player, FUNNEL_KEY, 4, funnelDef);
                triggers.incrementAndGet();
            }
            if (streak >= 3) {
                ctx.tracking().recordStep(player, FUNNEL_KEY, 5, funnelDef);
            }
            if (streak >= 7) {
                ctx.tracking().recordStep(player, FUNNEL_KEY, 6, funnelDef);
            }
        } catch (Throwable t) {
            ctx.bridge().warnThrottled(id(), t);
        }
    }

    private Object resolveApi() {
        Object api = cachedApi;
        if (api == null && apiClass != null) {
            api = Bukkit.getServicesManager().load(apiClass);
            if (api != null) {
                cachedApi = api;
            }
        }
        return api;
    }

    @Override
    public void onPlayerQuit(UUID playerId) {
        lastStateHash.remove(playerId);
    }

    @Override
    public long triggerCount() {
        return triggers.get();
    }
}
