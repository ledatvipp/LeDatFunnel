package com.ledat.funnel.core;

/**
 * Spatial grid and radius helper math for the server heatmap.
 */
public final class HeatmapMath {

    private HeatmapMath() {
    }

    public static int cellCoord(int blockCoord, int cellSize) {
        int size = Math.max(1, cellSize);
        int cell = Math.floorDiv(blockCoord, size);
        return Math.max(Short.MIN_VALUE, Math.min(Short.MAX_VALUE, cell));
    }

    public static int cellCenter(int cellCoord, int cellSize) {
        int size = Math.max(1, cellSize);
        return cellCoord * size + size / 2;
    }

    public static boolean withinRadius(double x, double z, double originX, double originZ, int radius) {
        if (radius < 0) {
            return true;
        }
        double dx = x - originX;
        double dz = z - originZ;
        double maxSq = (double) radius * radius;
        return dx * dx + dz * dz <= maxSq;
    }
}
