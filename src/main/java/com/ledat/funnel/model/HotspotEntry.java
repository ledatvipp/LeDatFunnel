package com.ledat.funnel.model;

/**
 * Ranked spatial heatmap cell entry.
 */
public record HotspotEntry(
        String worldFullName,
        int cellSize,
        int cx,
        int cz,
        int centerX,
        int centerZ,
        long hits,
        double sharePct
) {
}
