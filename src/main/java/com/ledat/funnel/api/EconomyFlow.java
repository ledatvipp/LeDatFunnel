package com.ledat.funnel.api;

/**
 * Direction of a currency movement reported through {@link FunnelApi#trackEconomy}.
 */
public enum EconomyFlow {
    /** Earned through gameplay. */
    EARN_FREE,
    /** Bought with real money. */
    EARN_PAID,
    /** Spent and removed from the economy. */
    SPEND,
    /** Moved between two players. */
    TRANSFER
}
