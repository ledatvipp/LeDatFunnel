package com.ledat.funnel.service;

import com.ledat.funnel.api.EconomyFlow;
import com.ledat.funnel.api.FunnelApi;
import com.ledat.funnel.api.FunnelSpec;
import com.ledat.funnel.api.FunnelType;
import com.ledat.funnel.api.RegisterResult;
import com.ledat.funnel.api.TrackResult;
import com.ledat.funnel.core.FeatureRegistry;
import com.ledat.funnel.model.EconFlowKind;
import com.ledat.funnel.model.FeatureKind;
import com.ledat.funnel.model.FunnelDef;
import com.ledat.funnel.model.FunnelMode;
import com.ledat.funnel.model.StepDef;
import com.ledat.funnel.model.TriggerType;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * {@link FunnelApi} implementation isolating {@link TrackingService} from foreign threads and bad input.
 */
public final class FunnelApiImpl implements FunnelApi {

    /** Onboarding progress shares a 64-entry budget per player with the built-in hooks, so keep these low. */
    static final int MAX_FUNNELS_PER_PLUGIN = 16;
    static final int MAX_FUNNELS_TOTAL = 64;
    static final int MAX_ONBOARDING_FUNNELS_TOTAL = 24;
    private static final int MAX_LABEL_LENGTH = 64;
    private static final long ERROR_LOG_INTERVAL_MS = 60_000L;

    /** Moves work onto the thread owning a player. */
    interface EntityDispatcher {

        boolean isOwned(Player player);

        /** Runs {@code task} on the owning thread, or {@code retired} if the player is gone by then. */
        void dispatch(Player player, Runnable task, Runnable retired);
    }

    private record Owned(String owner, FunnelType type) {
    }

    private final TrackingService tracking;
    private final EntityDispatcher dispatcher;
    private final Consumer<FunnelDef> onRegistered;
    private final Logger logger;
    /** Owners are kept by name so a disabled plugin's class loader is never retained. Guarded by itself. */
    private final Map<String, Owned> owned = new HashMap<>();
    private final Set<CompletableFuture<TrackResult>> pending = ConcurrentHashMap.newKeySet();
    private final AtomicLong lastErrorLogMs = new AtomicLong();
    private volatile boolean closed;

    public FunnelApiImpl(
            TrackingService tracking, FoliaBridge bridge, Consumer<FunnelDef> onRegistered, Logger logger) {
        this(tracking, new EntityDispatcher() {
            @Override
            public boolean isOwned(Player player) {
                return bridge.isOwnedByCurrentRegion(player);
            }

            @Override
            public void dispatch(Player player, Runnable task, Runnable retired) {
                bridge.runAtEntityOrElse(player, task, retired);
            }
        }, onRegistered, logger);
    }

    FunnelApiImpl(
            TrackingService tracking, EntityDispatcher dispatcher, Consumer<FunnelDef> onRegistered, Logger logger) {
        this.tracking = tracking;
        this.dispatcher = dispatcher;
        this.onRegistered = onRegistered;
        this.logger = logger;
    }

    /** Rejects further calls and resolves everything still queued. */
    public void close() {
        closed = true;
        for (CompletableFuture<TrackResult> future : pending) {
            future.complete(TrackResult.NOT_READY);
        }
        pending.clear();
    }

    @Override
    public int apiVersion() {
        return VERSION;
    }

    @Override
    public boolean step(Player player, String funnelKey, int step) {
        return countedOrQueued(trackStep(player, funnelKey, step));
    }

    @Override
    public boolean isTracked(String funnelKey) {
        return funnelKey != null && tracking.isTrackedFunnel(funnelKey);
    }

    @Override
    public boolean feature(Player player, String featureKey) {
        return countedOrQueued(trackFeature(player, featureKey, null));
    }

    @Override
    public boolean friction(Player player, String frictionKey) {
        return countedOrQueued(trackFriction(player, frictionKey, null));
    }

    @Override
    public CompletableFuture<TrackResult> trackStep(Player player, String funnelKey, int step) {
        if (player == null || isBlank(funnelKey)) {
            return done(TrackResult.INVALID_ARGUMENT);
        }
        return submit(player, () -> {
            FunnelDef def = tracking.findFunnel(funnelKey);
            if (def == null) {
                return TrackResult.UNKNOWN_FUNNEL;
            }
            if (step < 1 || step > def.stepCount()) {
                return TrackResult.INVALID_ARGUMENT;
            }
            return counted(tracking.recordStep(player, funnelKey, step, null));
        });
    }

    @Override
    public CompletableFuture<TrackResult> trackFeature(Player player, String featureKey, String displayName) {
        if (player == null || isBlank(featureKey)) {
            return done(TrackResult.INVALID_ARGUMENT);
        }
        return submitFeature(player, featureKey, FeatureKind.ADOPTION, displayName);
    }

    @Override
    public CompletableFuture<TrackResult> trackFriction(Player player, String frictionKey, String displayName) {
        if (player == null || isBlank(frictionKey)) {
            return done(TrackResult.INVALID_ARGUMENT);
        }
        String key = frictionKey.startsWith("friction:") ? frictionKey : "friction:" + frictionKey;
        return submitFeature(player, key, FeatureKind.FRICTION, displayName);
    }

    @Override
    public CompletableFuture<TrackResult> trackEconomy(
            Player player, String sourceKey, EconomyFlow flow, long amount, String displayName) {
        if (player == null || isBlank(sourceKey) || flow == null || amount <= 0L) {
            return done(TrackResult.INVALID_ARGUMENT);
        }
        EconFlowKind kind = switch (flow) {
            case EARN_FREE -> EconFlowKind.EARN_FREE;
            case EARN_PAID -> EconFlowKind.EARN_PAID;
            case SPEND -> EconFlowKind.SPEND;
            case TRANSFER -> EconFlowKind.P2P_TRANSFER;
        };
        String label = cleanLabel(displayName);
        return submit(player, () -> tracking.config().economyEnabled()
                ? counted(tracking.recordEcon(player, sourceKey, kind, label, amount))
                : TrackResult.DISABLED);
    }

    @Override
    public void context(Player player, String contextTag) {
        if (!closed) {
            tracking.setPlayerContext(player, contextTag);
        }
    }

    @Override
    public RegisterResult registerFunnel(Plugin owner, FunnelSpec spec) {
        if (owner == null || spec == null) {
            throw new IllegalArgumentException("owner and spec are required");
        }
        FunnelDef def = toDef(spec);
        boolean added;
        synchronized (owned) {
            if (closed) {
                return RegisterResult.NOT_READY;
            }
            Owned current = owned.get(spec.key());
            if (current == null ? tracking.hasDynamicFunnel(spec.key()) : !current.owner().equals(owner.getName())) {
                return RegisterResult.KEY_TAKEN;
            }
            if (exceedsLimit(owner.getName(), spec, current)) {
                logger.warning("[api] " + owner.getName() + " reached the funnel limit; '" + spec.key() + "' ignored.");
                return RegisterResult.LIMIT_REACHED;
            }
            added = current == null;
            owned.put(spec.key(), new Owned(owner.getName(), spec.type()));
            tracking.registerDynamicFunnel(def);
        }
        if (added) {
            logger.info("[api] " + owner.getName() + " registered funnel '" + spec.key()
                    + "' (" + def.stepCount() + " steps).");
        }
        if (tracking.config().funnels().containsKey(spec.key())) {
            return RegisterResult.CONFIG_OVERRIDE;
        }
        onRegistered.accept(def);
        return RegisterResult.REGISTERED;
    }

    @Override
    public boolean unregisterFunnel(Plugin owner, String funnelKey) {
        if (owner == null || funnelKey == null) {
            return false;
        }
        synchronized (owned) {
            Owned current = owned.get(funnelKey);
            if (closed || current == null || !current.owner().equals(owner.getName())) {
                return false;
            }
            owned.remove(funnelKey);
            tracking.unregisterDynamicFunnel(funnelKey);
            return true;
        }
    }

    @Override
    public Set<String> funnelKeys() {
        return Set.copyOf(tracking.allKnownFunnels().keySet());
    }

    @Override
    public int stepCount(String funnelKey) {
        FunnelDef def = funnelKey == null ? null : tracking.findFunnel(funnelKey);
        return def == null ? 0 : def.stepCount();
    }

    @Override
    public int currentStep(Player player, String funnelKey) {
        if (closed || player == null || funnelKey == null) {
            return 0;
        }
        if (!dispatcher.isOwned(player)) {
            throw new IllegalStateException("currentStep must be called on the player's owning thread");
        }
        return tracking.currentStep(player, funnelKey);
    }

    private boolean exceedsLimit(String owner, FunnelSpec spec, Owned current) {
        boolean newOnboarding = spec.type() == FunnelType.ONBOARDING
                && (current == null || current.type() != FunnelType.ONBOARDING);
        if (newOnboarding && owned.values().stream()
                .filter(o -> o.type() == FunnelType.ONBOARDING).count() >= MAX_ONBOARDING_FUNNELS_TOTAL) {
            return true;
        }
        return current == null && (owned.size() >= MAX_FUNNELS_TOTAL
                || owned.values().stream().filter(o -> o.owner().equals(owner)).count() >= MAX_FUNNELS_PER_PLUGIN);
    }

    private CompletableFuture<TrackResult> submitFeature(
            Player player, String key, FeatureKind kind, String displayName) {
        String label = cleanLabel(displayName);
        return submit(player, () -> tracking.config().featuresEnabled()
                ? counted(tracking.recordFeature(player, key, kind,
                        label != null ? label : FeatureRegistry.defaultDisplayName(key)))
                : TrackResult.DISABLED);
    }

    private CompletableFuture<TrackResult> submit(Player player, Supplier<TrackResult> action) {
        if (closed) {
            return done(TrackResult.NOT_READY);
        }
        try {
            if (dispatcher.isOwned(player)) {
                TrackResult result = attempt(player, action);
                if (result != TrackResult.NO_SESSION) {
                    return done(result);
                }
                // Sessions open at MONITOR priority of PlayerJoinEvent; retry once every join listener has run.
            }
        } catch (RuntimeException | LinkageError error) {
            return done(failure(error));
        }
        return enqueue(player, action);
    }

    private CompletableFuture<TrackResult> enqueue(Player player, Supplier<TrackResult> action) {
        CompletableFuture<TrackResult> future = new CompletableFuture<>();
        pending.add(future);
        future.whenComplete((result, error) -> pending.remove(future));
        try {
            dispatcher.dispatch(player, () -> {
                if (future.isDone()) {
                    return;
                }
                TrackResult result;
                try {
                    result = attempt(player, action);
                } catch (RuntimeException | LinkageError error) {
                    result = failure(error);
                }
                future.complete(result);
            }, () -> future.complete(TrackResult.OFFLINE));
        } catch (RuntimeException error) {
            // The scheduler refuses tasks once the plugin is disabled.
            future.complete(closed ? TrackResult.NOT_READY : failure(error));
        }
        if (closed) {
            // close() may have drained the set just before this future was added.
            future.complete(TrackResult.NOT_READY);
        }
        return future;
    }

    /** Must run on the player's owning thread. */
    private TrackResult attempt(Player player, Supplier<TrackResult> action) {
        if (closed) {
            return TrackResult.NOT_READY;
        }
        if (!player.isOnline()) {
            return TrackResult.OFFLINE;
        }
        if (tracking.isExempt(player)) {
            return TrackResult.EXEMPT;
        }
        if (!tracking.hasSession(player.getUniqueId())) {
            return TrackResult.NO_SESSION;
        }
        return action.get();
    }

    private TrackResult failure(Throwable error) {
        long now = System.currentTimeMillis();
        long previous = lastErrorLogMs.get();
        if (now - previous >= ERROR_LOG_INTERVAL_MS && lastErrorLogMs.compareAndSet(previous, now)) {
            logger.log(Level.WARNING, "[api] Could not record a signal from another plugin", error);
        }
        return TrackResult.ERROR;
    }

    private static FunnelDef toDef(FunnelSpec spec) {
        List<StepDef> steps = new ArrayList<>(spec.steps().size());
        for (String name : spec.steps()) {
            steps.add(new StepDef(steps.size() + 1, cleanLabel(name), TriggerType.EXTERNAL, "", List.of(), 0));
        }
        return new FunnelDef(
                spec.key(),
                cleanLabel(spec.name()),
                spec.type() == FunnelType.ONBOARDING ? FunnelMode.ONBOARDING : FunnelMode.SESSION,
                spec.icon(),
                steps
        );
    }

    /** Labels end up in SQL metadata where a leading brace marks JSON, so strip that and control characters. */
    static String cleanLabel(String raw) {
        if (raw == null) {
            return null;
        }
        String clean = raw.replaceAll("\\p{Cntrl}+", " ").replaceFirst("^[\\s{]+", "").trim();
        if (clean.isEmpty()) {
            return null;
        }
        if (clean.length() <= MAX_LABEL_LENGTH) {
            return clean;
        }
        int end = Character.isHighSurrogate(clean.charAt(MAX_LABEL_LENGTH - 1)) ? MAX_LABEL_LENGTH - 1 : MAX_LABEL_LENGTH;
        return clean.substring(0, end);
    }

    private static TrackResult counted(boolean accepted) {
        return accepted ? TrackResult.COUNTED : TrackResult.REJECTED;
    }

    private static boolean countedOrQueued(CompletableFuture<TrackResult> future) {
        return !future.isDone() || future.join().counted();
    }

    private static CompletableFuture<TrackResult> done(TrackResult result) {
        return CompletableFuture.completedFuture(result);
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
