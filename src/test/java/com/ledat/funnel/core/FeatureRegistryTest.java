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

    @Test
    void expandedHookAdoptionsAndFrictionsHaveFriendlyLabels() {
        List<String> keys = List.of(
                "vote", "store_browse", "store_paid", "blackmarket", "orders",
                "pickaxe_upgrade", "pickaxe_respec", "theforge", "duels",
                "bf_devilfruit", "bf_raid", "vylongen", "mocnap",
                "practice_pvp", "practice_bot", "gencore", "gen_tutorial",
                "friction:vote_unclaimed_credits", "friction:store_cart_abandon",
                "friction:store_qr_expired", "friction:store_qr_cancelled",
                "friction:blackmarket_no_buy", "friction:auction_cap_hit",
                "friction:auction_unclaimed", "friction:pickaxe_ready_skip",
                "friction:forge_low_quality", "friction:duelroom_intrusion",
                "friction:duelroom_fled", "friction:vylongen_slot_cap",
                "friction:crate_no_key", "friction:duel_queue_abandon",
                "friction:pass_unclaimed_ready", "friction:mocnap_open_ticket",
                "friction:practice_queue_abandon", "friction:ffa_combat_ban",
                "friction:bot_arena_error", "friction:bot_quit_mid",
                "friction:gentut_away", "friction:gentut_skip",
                "friction:gen_limit_cap", "friction:genlevel_unclaimed",
                "friction:high_ping_quit", "friction:death_loop",
                "friction:quit_on_death_screen", "friction:world_bounce",
                "client:bedrock", "client:lunar", "client:badlion",
                "client:feather", "client:labymod", "client:fabric",
                "client:forge", "client:vanilla", "client:other", "client:unknown",
                "milestone:first_craft", "milestone:xp_level_10", "social:chat",
                "topup_card", "topup_coupon", "topup_comeback", "topup_vip_tier",
                "chuyenxu_gui_open", "chuyenxu_received",
                "friction:chuyenxu_failed", "friction:chuyenxu_expired",
                "friction:kick:afk", "friction:kick:anticheat", "friction:kick:restart",
                "friction:kick:full", "friction:kick:timeout", "friction:kick:spam",
                "friction:kick:ban", "friction:kick:other",
                "dm", "mmoupgrade", "tutien_physique",
                "friction:rp_fail:declined", "friction:rp_fail:failed_download",
                "friction:rp_fail:discarded", "friction:shop_no_money",
                "friction:shop_full_inv", "friction:shop_no_perm",
                "friction:tutien_breakthrough_fail", "friction:mmoupgrade_fail",
                "friction:auction_restricted_item", "friction:ssb_island_disband",
                "friction:ssb_island_reset", "friction:koth_restricted",
                "boxmine_rebirth", "bm_enchant", "bm_wishing_well", "bm_charms",
                "bm_boss_soul", "bm_miner", "rozen_vault", "koth_win",
                "turtle_pet", "turtle_pet_evolve", "turtle_gamble", "turtle_lands",
                "turtle_garden", "turtle_premium_shop", "turtle_heritage",
                "turtle_booster", "turtle_event",
                "core_loop:completed_5m", "friction:onboard_spawn_idle", "friction:onboard_step_stalled"
        );
        for (String key : keys) {
            String clean = FeatureRegistry.sanitizeKey(key);
            assertEquals(key, clean, "Key truncated or altered: " + key);
            int slot = FeatureRegistry.bitSlot(clean);
            assertTrue(slot >= 0 && slot < 64);
            String label = FeatureRegistry.defaultDisplayName(clean);
            assertFalse(label.equals(clean), "Missing Vietnamese label for " + key);
        }
        assertTrue(FeatureRegistry.defaultDisplayName("friction:world_bounce:superiorworld").contains("superiorworld"));
        assertTrue(FeatureRegistry.defaultDisplayName("friction:death_loop:pve:dungeon").contains("PvE"));
        assertTrue(FeatureRegistry.defaultDisplayName("friction:onboard_stall:onboarding_b3").contains("onboarding_b3"));
    }
}
