package com.ledat.funnel.core;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FeatureRegistryTest {

    @Test
    void coreFeaturesReceiveUniqueSlotsIn0To31Range() {
        List<String> core = List.of(
                "crates", "quests", "battlepass", "stages", "dungeon206",
                "fancynpcs", "skyblock_island", "tutien_realm", "boxmine_mine",
                "authme_login", "friction:authme_fail", "friction:rp_fail",
                "friction:bm_recover", "friction:stage_fail", "friction:dungeon_abort",
                "friction:unknown_cmd"
        );
        Set<Integer> seen = new HashSet<>();
        for (String key : core) {
            int slot = FeatureRegistry.bitSlot(key);
            assertTrue(slot >= 0 && slot < 32, "Expected core slot 0..31 for " + key);
            assertTrue(seen.add(slot), "Duplicate fixed slot for " + key);
        }
    }

    @Test
    void dynamicFeaturesHashDeterministicallyTo32To63AndSanitize() {
        int slotA = FeatureRegistry.bitSlot("Custom Guild War!");
        int slotB = FeatureRegistry.bitSlot("custom guild war");
        assertTrue(slotA >= 32 && slotA < 64);
        assertEquals(slotA, slotB);
        assertEquals("custom_guild_war", FeatureRegistry.sanitizeKey("Custom Guild War!"));
        assertTrue(FeatureRegistry.isUnknownCommandKey("survival:friction:unknown_cmd:helpme"));
        assertFalse(FeatureRegistry.isUnknownCommandKey("survival:crates"));
    }
}
