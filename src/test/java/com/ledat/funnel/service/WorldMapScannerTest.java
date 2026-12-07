package com.ledat.funnel.service;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WorldMapScannerTest {

    @Test
    void classifiesBlocksIntoTerrainPaletteAndBoundsMetaLength() {
        assertEquals(WorldMapScanner.TERRAIN_WATER, WorldMapScanner.classifyMaterialName("WATER"));
        assertEquals(WorldMapScanner.TERRAIN_GRASS, WorldMapScanner.classifyMaterialName("GRASS_BLOCK"));
        assertEquals(WorldMapScanner.TERRAIN_DEEPSLATE, WorldMapScanner.classifyMaterialName("DEEPSLATE"));
        assertEquals(WorldMapScanner.TERRAIN_PATH_BRICK, WorldMapScanner.classifyMaterialName("STONE_BRICKS"));
        assertEquals(WorldMapScanner.TERRAIN_VOID, WorldMapScanner.classifyMaterialName("AIR"));

        Map<Long, Integer> huge = new LinkedHashMap<>();
        for (int i = 0; i < 400; i++) {
            long key = (((long) (i - 200)) << 32) ^ ((i - 100) & 0xffffffffL);
            huge.put(key, (i % 10) + 1);
        }
        String encoded = WorldMapScanner.serializeTerrainTiles(huge);
        assertTrue(encoded.length() <= 1850, "Terrain meta exceeded safety bound: " + encoded.length());
        assertTrue(encoded.contains(","));
    }

    @Test
    void buildsDeduplicatedMultiAnchorCellsAndParsesWarpCoords() {
        int[] parsed = WorldMapScanner.parseBlockCoords("128|-64|75|phoban_boss||||");
        assertNotNull(parsed);
        assertArrayEquals(new int[]{128, -64}, parsed);

        List<int[]> anchors = WorldMapScanner.buildAnchorCells(16, 0, 0, Arrays.asList(
                new int[]{8, 8},       // same cell as spawn (0, 0) -> deduplicated
                new int[]{128, -64},   // warp in dungeon -> cell (8, -4)
                new int[]{-96, 80}     // pvp arena -> cell (-6, 5)
        ));
        assertEquals(3, anchors.size());
        assertArrayEquals(new int[]{0, 0}, anchors.get(0));
        assertArrayEquals(new int[]{8, -4}, anchors.get(1));
        assertArrayEquals(new int[]{-6, 5}, anchors.get(2));

        // Wilderness world scan skips spawn (0, 0) and anchors ONLY at warps
        List<int[]> warpOnlyAnchors = WorldMapScanner.buildAnchorCells(16, 0, 0, false, List.of(
                new int[]{128, -64},
                new int[]{-96, 80}
        ));
        assertEquals(2, warpOnlyAnchors.size());
        assertArrayEquals(new int[]{8, -4}, warpOnlyAnchors.get(0));
        assertArrayEquals(new int[]{-6, 5}, warpOnlyAnchors.get(1));
    }
}
