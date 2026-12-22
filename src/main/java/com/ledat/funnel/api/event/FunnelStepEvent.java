package com.ledat.funnel.api.event;

import org.bukkit.entity.Player;
import org.bukkit.event.HandlerList;
import org.bukkit.event.player.PlayerEvent;

/**
 * Fired after a funnel step has been counted, whatever its source (config trigger, built-in hook,
 * command, or API). Not cancellable. Normally fired on the player's owning thread; check
 * {@link #isAsynchronous()} before touching the world. The player may be quitting.
 */
public final class FunnelStepEvent extends PlayerEvent {

    private static final HandlerList HANDLERS = new HandlerList();

    private final String funnelKey;
    private final int fromStep;
    private final int step;
    private final int stepCount;

    public FunnelStepEvent(Player player, String funnelKey, int fromStep, int step, int stepCount, boolean async) {
        super(player, async);
        this.funnelKey = funnelKey;
        this.fromStep = fromStep;
        this.step = step;
        this.stepCount = stepCount;
    }

    public String getFunnelKey() {
        return funnelKey;
    }

    /** First step counted by this transition; lower than {@link #getStep()} when steps were jumped over. */
    public int getFromStep() {
        return fromStep;
    }

    /** 1-based step the player has now reached. */
    public int getStep() {
        return step;
    }

    public int getStepCount() {
        return stepCount;
    }

    /** Whether the player just reached the last step. */
    public boolean isCompleted() {
        return step >= stepCount;
    }

    @Override
    public HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
