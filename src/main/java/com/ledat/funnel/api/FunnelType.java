package com.ledat.funnel.api;

/**
 * How a funnel counts repeated runs by the same player.
 */
public enum FunnelType {
    /** Once per player lifetime; progress is stored on the player. */
    ONBOARDING,
    /** Repeatable; every attempt is counted and progress only lives for the current session. */
    SESSION
}
