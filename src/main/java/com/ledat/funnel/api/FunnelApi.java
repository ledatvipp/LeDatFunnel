package com.ledat.funnel.api;

import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.ApiStatus;

import java.util.Set;
import java.util.concurrent.CompletableFuture;

/**
 * Public API of LeDatFunnel, obtained through {@link FunnelProvider} or Bukkit's {@code ServicesManager}.
 *
 * <p><b>Threading:</b> every method is safe to call from any thread unless its documentation says otherwise.
 * Signals raised off the player's owning thread are forwarded to it in call order. Signals raised during
 * {@code PlayerJoinEvent}, before the session exists, are recorded one tick later.</p>
 *
 * <p><b>Errors:</b> tracking methods never throw and their futures never complete exceptionally; the
 * {@link TrackResult} explains what happened. Futures complete on the player's owning thread or
 * immediately. Never block a server thread on them.</p>
 */
@ApiStatus.NonExtendable
public interface FunnelApi {

    /** Current value of {@link #apiVersion()}. */
    int VERSION = 2;

    /**
     * API revision implemented by the running plugin. Unlike {@link #VERSION}, which the compiler inlines
     * into your code, this reflects what the server really has.
     */
    int apiVersion();

    // ---------------------------------------------------------------- simple calls

    /**
     * Records a funnel step for an online player.
     *
     * @param player    online player
     * @param funnelKey funnel key (for example {@code dungeon_run})
     * @param step      1-based step index
     * @return {@code true} if counted, or if queued because it could not be recorded right now;
     *         use {@link #trackStep} for the final outcome
     */
    boolean step(Player player, String funnelKey, int step);

    /**
     * Checks whether a funnel key is defined by the configuration, a built-in hook, or another plugin.
     *
     * @param funnelKey funnel key
     * @return {@code true} if tracked
     */
    boolean isTracked(String funnelKey);

    /**
     * Records one positive feature usage event (and daily deduplicated unique user) for an online player.
     *
     * @param player     online player
     * @param featureKey short feature key (e.g. {@code dungeon_craft})
     * @return {@code true} if counted or queued, see {@link #step}
     */
    boolean feature(Player player, String featureKey);

    /**
     * Records one player friction/error signal (and daily deduplicated unique user) for an online player.
     *
     * @param player      online player
     * @param frictionKey short friction key (e.g. {@code craft_no_mana})
     * @return {@code true} if counted or queued, see {@link #step}
     */
    boolean friction(Player player, String frictionKey);

    // ---------------------------------------------------------------- calls with a result

    /** Same as {@link #step}, reporting the outcome. */
    CompletableFuture<TrackResult> trackStep(Player player, String funnelKey, int step);

    /**
     * Same as {@link #feature}, reporting the outcome.
     *
     * @param displayName dashboard label, or {@code null} to derive one from the key
     */
    CompletableFuture<TrackResult> trackFeature(Player player, String featureKey, String displayName);

    /**
     * Same as {@link #friction}, reporting the outcome.
     *
     * @param displayName dashboard label, or {@code null} to derive one from the key
     */
    CompletableFuture<TrackResult> trackFriction(Player player, String frictionKey, String displayName);

    /**
     * Records a currency movement in the economy report.
     *
     * <p>Balance changes made through PlayerPoints are already picked up automatically; reporting them here
     * would count them twice. Use {@link #context} to name their source instead. Amounts share one total with
     * PlayerPoints, so do not report currencies of a different value.</p>
     *
     * @param sourceKey   short source key (e.g. {@code pet_upgrade})
     * @param amount      positive amount; direction is given by {@code flow}
     * @param displayName dashboard label, or {@code null} to derive one from the key
     */
    CompletableFuture<TrackResult> trackEconomy(
            Player player, String sourceKey, EconomyFlow flow, long amount, String displayName);

    /**
     * Tags what the player is doing right now (e.g. {@code pet:upgrade}). The latest tag is used to explain
     * quits and to attribute PlayerPoints changes that follow shortly after. Ignored if the player has no session.
     */
    void context(Player player, String contextTag);

    // ---------------------------------------------------------------- funnel definitions

    /**
     * Adds a funnel without requiring the server owner to edit config.yml. Call it on every enable;
     * registering the same key again from the same plugin replaces the definition. Definitions stay
     * visible in reports after {@code owner} is disabled, until LeDatFunnel itself restarts.
     */
    RegisterResult registerFunnel(Plugin owner, FunnelSpec spec);

    /**
     * Removes a funnel previously registered by {@code owner}. Stored statistics are kept.
     *
     * @return {@code true} if a funnel was removed
     */
    boolean unregisterFunnel(Plugin owner, String funnelKey);

    /** Snapshot of all known funnel keys. */
    Set<String> funnelKeys();

    /** Number of steps in a funnel, or {@code 0} if the key is unknown. */
    int stepCount(String funnelKey);

    /**
     * Highest step the player has reached in a funnel, or {@code 0} if not started or unknown.
     * For {@link FunnelType#SESSION} funnels this is the latest attempt of the current session.
     *
     * @throws IllegalStateException if not called on the player's owning thread
     */
    int currentStep(Player player, String funnelKey);
}
