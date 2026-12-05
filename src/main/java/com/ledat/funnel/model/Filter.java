package com.ledat.funnel.model;

/**
 * Per-admin report filter state.
 */
public record Filter(
        int rangeDays,
        String serverId,
        PlayerSegment segment
) {
    public Filter {
        if (rangeDays != 7 && rangeDays != 14 && rangeDays != 30 && rangeDays != 90) {
            rangeDays = 7;
        }
        serverId = (serverId == null || serverId.isBlank()) ? "all" : serverId;
        segment = segment == null ? PlayerSegment.ALL : segment;
    }

    public static Filter defaults(String serverId) {
        return new Filter(7, serverId, PlayerSegment.ALL);
    }
}
