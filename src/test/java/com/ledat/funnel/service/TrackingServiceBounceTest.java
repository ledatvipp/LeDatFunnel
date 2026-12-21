package com.ledat.funnel.service;

import com.ledat.funnel.core.FeatureRegistry;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TrackingServiceBounceTest {

    @Test
    void identifiesTransitAndSafeWorldsCorrectly() {
        assertTrue(TrackingService.isTransitOrSafeWorld("world"));
        assertTrue(TrackingService.isTransitOrSafeWorld("spawn"));
        assertTrue(TrackingService.isTransitOrSafeWorld("world_spawn"));
        assertTrue(TrackingService.isTransitOrSafeWorld("Lobby_1"));
        assertTrue(TrackingService.isTransitOrSafeWorld("afk"));
        assertTrue(TrackingService.isTransitOrSafeWorld("zone_afk"));
        assertTrue(TrackingService.isTransitOrSafeWorld("superiorworld"));
        assertTrue(TrackingService.isTransitOrSafeWorld("bskyblock_world"));
        assertTrue(TrackingService.isTransitOrSafeWorld("mat_tutorial_void"));
        assertTrue(TrackingService.isTransitOrSafeWorld("plotworld"));

        assertFalse(TrackingService.isTransitOrSafeWorld("dungeon1"));
        assertFalse(TrackingService.isTransitOrSafeWorld("sea1"));
        assertFalse(TrackingService.isTransitOrSafeWorld("noel_bangvuc_2026"));
        assertFalse(TrackingService.isTransitOrSafeWorld("world_farmdua"));
        assertFalse(TrackingService.isTransitOrSafeWorld("boxpvp"));
    }

    @Test
    void formatsUpdatedBounceAndStepBlockLabels() {
        assertTrue(FeatureRegistry.defaultDisplayName("friction:world_bounce").contains("<20s"));
        assertTrue(FeatureRegistry.defaultDisplayName("friction:world_bounce:dungeon1").contains("dungeon1"));
        assertTrue(FeatureRegistry.defaultDisplayName("friction:auction_purchase_blocked").contains("AxAuctions"));
        assertTrue(FeatureRegistry.defaultDisplayName("friction:step_block:mat_tutorial_b3:death").contains("Uẩn khúc"));
    }
}
