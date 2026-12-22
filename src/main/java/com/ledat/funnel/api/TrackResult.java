package com.ledat.funnel.api;

/**
 * Outcome of a tracking call, so integrations can tell a harmless duplicate from a wiring mistake.
 */
public enum TrackResult {
    /** The signal was accepted and added to the counters. */
    COUNTED,
    /** Step already reached, or step 1 has not been recorded yet while {@code start-step-required} is on. */
    REJECTED,
    /** No funnel with that key exists in config.yml, the built-in hooks, or {@link FunnelApi#registerFunnel}. */
    UNKNOWN_FUNNEL,
    /** Null/blank key, step outside the funnel, or a non-positive amount. */
    INVALID_ARGUMENT,
    /** The matching module (features or economy) is turned off in config.yml. */
    DISABLED,
    /** The player is an NPC, a fake player, or holds the exclude permission. */
    EXEMPT,
    /** The player left before the signal could be recorded. */
    OFFLINE,
    /** The player is online but LeDatFunnel holds no session for them. */
    NO_SESSION,
    /** LeDatFunnel is disabled or shutting down; look the service up again. */
    NOT_READY,
    /** An unexpected internal error occurred; details are in the LeDatFunnel console log. */
    ERROR;

    public boolean counted() {
        return this == COUNTED;
    }
}
