package com.ledat.funnel.api;

/**
 * Outcome of {@link FunnelApi#registerFunnel}.
 */
public enum RegisterResult {
    /** The funnel is active (newly added, or replaced by the same owner). */
    REGISTERED,
    /** Steps can be tracked, but config.yml defines the same key and that definition wins. */
    CONFIG_OVERRIDE,
    /** Another plugin or a built-in hook already owns this key. */
    KEY_TAKEN,
    /** The per-plugin or server-wide funnel limit is reached. */
    LIMIT_REACHED,
    /** LeDatFunnel is disabled or shutting down. */
    NOT_READY;

    /** Whether steps for this funnel key can be tracked by the registering plugin. */
    public boolean usable() {
        return this == REGISTERED || this == CONFIG_OVERRIDE;
    }
}
