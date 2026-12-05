package com.ledat.funnel.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HeatmapMathTest {

    @Test
    void floorDivHandlesNegativeCoordinatesAndClampsShort() {
        assertEquals(0, HeatmapMath.cellCoord(15, 16));
        assertEquals(1, HeatmapMath.cellCoord(16, 16));
        assertEquals(-1, HeatmapMath.cellCoord(-1, 16));
        assertEquals(-1, HeatmapMath.cellCoord(-16, 16));
        assertEquals(-2, HeatmapMath.cellCoord(-17, 16));

        assertEquals(Short.MAX_VALUE, HeatmapMath.cellCoord(1_000_000, 16));
        assertEquals(Short.MIN_VALUE, HeatmapMath.cellCoord(-1_000_000, 16));
    }

    @Test
    void cellCenterAndSpawnRadiusWork() {
        assertEquals(8, HeatmapMath.cellCenter(0, 16));
        assertEquals(-8, HeatmapMath.cellCenter(-1, 16));

        assertTrue(HeatmapMath.withinRadius(30, 40, 0, 0, 50));
        assertFalse(HeatmapMath.withinRadius(31, 40, 0, 0, 50));
        assertTrue(HeatmapMath.withinRadius(10_000, -10_000, 0, 0, -1));
    }
}
