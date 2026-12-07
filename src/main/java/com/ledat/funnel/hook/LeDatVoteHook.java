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
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Hooks {@code LeDatVote-Lobby} or {@code LeDatVote-Backend} using async repository balance polling
 * and command signals to measure vote completion, VoteShop redemption, and unclaimed credit friction.
 */
public final class LeDatVoteHook implements PluginHook {

    public static final String FUNNEL_KEY = "vote_funnel";
    private static final long POLL_COOLDOWN_MS = 60_000L;
    private static final long ACTIVE_VOTE_WINDOW_MS = 600_000L;
    private static final Set<String> VOTE_CMDS = Set.of("vote", "voteshop", "votetop", "votehistory", "votecode");

    private record VoteSnapshot(int lifetimeVotes, int availableCredits) {
    }

    private final AtomicLong triggers = new AtomicLong();
    private final ConcurrentHashMap<UUID, Long> lastPollMs = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, VoteSnapshot> baselines = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, Boolean> touchedVote = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, Long> touchedVoteUntilMs = new ConcurrentHashMap<>();
    private final Set<UUID> inFlight = ConcurrentHashMap.newKeySet();

    private Object voteRepository;
    private MethodHandle getBalanceMethod;
    private MethodHandle availableCreditsMethod;
    private MethodHandle lifetimeVotesMethod;
    private FunnelDef funnelDef;

    @Override
    public String id() {
        return "ledat-vote";
    }

    @Override
    public String pluginName() {
        return "LeDatVote";
    }

    @Override
    public HookStatus install(HookContext ctx) {
        Plugin target = Bukkit.getPluginManager().getPlugin("LeDatVote-Lobby");
        String mainClassName = "dev.ledat.vote.lobby.LeDatVoteLobbyPlugin";
        if (target == null || !target.isEnabled()) {
            target = Bukkit.getPluginManager().getPlugin("LeDatVote-Backend");
            mainClassName = "dev.ledat.vote.backend.LeDatVoteBackendPlugin";
        }
        if (target == null || !target.isEnabled()) {
            return new HookStatus(id(), pluginName(), HookStatus.State.NOT_INSTALLED, "not enabled", 0L);
        }

        ClassLoader cl = target.getClass().getClassLoader();
        Class<?> pluginClass = DynamicEventBridge.loadClass(cl, mainClassName);
        Class<?> repoClass = DynamicEventBridge.loadClass(cl, "dev.ledat.vote.common.repository.VoteRepository");
        Class<?> balClass = DynamicEventBridge.loadClass(cl, "dev.ledat.vote.common.model.VoteBalance");

        MethodHandle getRepo = DynamicEventBridge.findVirtual(pluginClass, "voteRepository", repoClass);
        getBalanceMethod = DynamicEventBridge.findVirtual(repoClass, "getBalance", balClass, UUID.class);
        availableCreditsMethod = DynamicEventBridge.findVirtual(balClass, "availableCredits", int.class);
        lifetimeVotesMethod = DynamicEventBridge.findVirtual(balClass, "lifetimeVotes", int.class);

        if (getRepo == null || getBalanceMethod == null || availableCreditsMethod == null || lifetimeVotesMethod == null) {
            return new HookStatus(id(), target.getName(), HookStatus.State.FAILED, "VoteRepository API mismatch", 0L);
        }

        try {
            voteRepository = getRepo.invoke(target);
        } catch (Throwable t) {
            return new HookStatus(id(), target.getName(), HookStatus.State.FAILED, "voteRepository unavailable", 0L);
        }
        if (voteRepository == null) {
            return new HookStatus(id(), target.getName(), HookStatus.State.FAILED, "voteRepository null", 0L);
        }

        funnelDef = new FunnelDef(
                FUNNEL_KEY,
                "Phễu Vote & Đổi Quà",
                FunnelMode.SESSION,
                Material.NETHER_STAR,
                List.of(
                        new StepDef(1, "Mở Vote (/vote)", TriggerType.EXTERNAL, "", List.of(), 0),
                        new StepDef(2, "Hoàn thành Vote", TriggerType.EXTERNAL, "", List.of(), 0),
                        new StepDef(3, "Đổi quà VoteShop", TriggerType.EXTERNAL, "", List.of(), 0)
                )
        );
        ctx.tracking().registerDynamicFunnel(funnelDef);
        ctx.tracking().registerCommandObserver((player, label) -> {
            if (!VOTE_CMDS.contains(label)) {
                return;
            }
            UUID uuid = player.getUniqueId();
            if (touchedVote.size() > 2048) {
                touchedVote.clear();
            }
            if (touchedVoteUntilMs.size() > 2048) {
                touchedVoteUntilMs.clear();
            }
            touchedVote.put(uuid, Boolean.TRUE);
            touchedVoteUntilMs.put(uuid, System.currentTimeMillis() + ACTIVE_VOTE_WINDOW_MS);
            ctx.tracking().recordStep(player, FUNNEL_KEY, 1, funnelDef);
            ctx.tracking().markUsedMenuOrCmd(player);
            if ("voteshop".equals(label) || "votecode".equals(label)) {
                ctx.tracking().setPlayerContext(player, "vote:shop");
                ctx.tracking().recordFeature(player, "vote", FeatureKind.ADOPTION, "Vote Server");
                ctx.tracking().recordStep(player, FUNNEL_KEY, 3, funnelDef);
            } else {
                ctx.tracking().setPlayerContext(player, "vote");
            }
            lastPollMs.remove(uuid);
            triggers.incrementAndGet();
        });

        return new HookStatus(id(), target.getName(), HookStatus.State.ACTIVE, "VoteRepository + VoteShop", 0L);
    }

    @Override
    public void pollOnline(Player player, HookContext ctx) {
        if (voteRepository == null || getBalanceMethod == null) {
            return;
        }
        UUID uuid = player.getUniqueId();
        long nowMs = System.currentTimeMillis();
        boolean needsBaseline = !baselines.containsKey(uuid);
        boolean activeWindow = touchedVoteUntilMs.getOrDefault(uuid, 0L) > nowMs;
        if (!needsBaseline && !activeWindow) {
            return;
        }
        Long prevPoll = lastPollMs.get(uuid);
        if (prevPoll != null && (nowMs - prevPoll) < POLL_COOLDOWN_MS) {
            return;
        }
        if (!inFlight.add(uuid)) {
            return;
        }
        if (lastPollMs.size() > 2048) {
            lastPollMs.clear();
        }
        lastPollMs.put(uuid, nowMs);

        ctx.platform().scheduler().scoped(ctx.plugin()).runAsync("funnel-vote-poll", () -> {
            try {
                Object bal = getBalanceMethod.invoke(voteRepository, uuid);
                if (bal == null) {
                    return;
                }
                int credits = (int) availableCreditsMethod.invoke(bal);
                int lifetime = (int) lifetimeVotesMethod.invoke(bal);
                VoteSnapshot next = new VoteSnapshot(lifetime, credits);
                if (baselines.size() > 2048) {
                    baselines.clear();
                }
                VoteSnapshot prev = baselines.put(uuid, next);
                if (prev == null) {
                    return;
                }
                boolean voted = lifetime > prev.lifetimeVotes();
                boolean redeemed = credits < prev.availableCredits();
                if (!voted && !redeemed) {
                    return;
                }
                ctx.runOnPlayerMain(uuid, online -> {
                    ctx.tracking().recordFeature(online, "vote", FeatureKind.ADOPTION, "Vote Server");
                    ctx.tracking().recordStep(online, FUNNEL_KEY, 1, funnelDef);
                    if (voted) {
                        ctx.tracking().setPlayerContext(online, "vote");
                        ctx.tracking().recordStep(online, FUNNEL_KEY, 2, funnelDef);
                        ctx.tracking().markEngaged(online);
                    }
                    if (redeemed) {
                        ctx.tracking().setPlayerContext(online, "vote:shop");
                        ctx.tracking().recordStep(online, FUNNEL_KEY, 3, funnelDef);
                        ctx.tracking().markUsedMenuOrCmd(online);
                    }
                    triggers.incrementAndGet();
                });
            } catch (Throwable t) {
                ctx.bridge().warnThrottled(id(), t);
            } finally {
                inFlight.remove(uuid);
            }
        });
    }

    @Override
    public void onPlayerQuit(Player player, HookContext ctx) {
        if (player == null) {
            return;
        }
        UUID uuid = player.getUniqueId();
        VoteSnapshot snap = baselines.get(uuid);
        if (touchedVote.containsKey(uuid) && snap != null && snap.availableCredits() > 0) {
            ctx.tracking().recordFeature(player, "friction:vote_unclaimed_credits", FeatureKind.FRICTION,
                    "Mở Vote nhưng còn credit chưa đổi");
            triggers.incrementAndGet();
        }
        onPlayerQuit(uuid);
    }

    @Override
    public void onPlayerQuit(UUID playerId) {
        lastPollMs.remove(playerId);
        baselines.remove(playerId);
        touchedVote.remove(playerId);
        touchedVoteUntilMs.remove(playerId);
        inFlight.remove(playerId);
    }

    @Override
    public long triggerCount() {
        return triggers.get();
    }
}
