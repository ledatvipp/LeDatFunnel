package com.ledat.funnel.core;

import com.ledat.funnel.core.RankAnalyticsClassifier.GroupCandidate;
import com.ledat.funnel.core.RankAnalyticsClassifier.RankCategory;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RankAnalyticsClassifierTest {

    @Test
    void classifiesLuckPermsGroupsAndSelectsHighestWeightRank() {
        assertEquals(RankCategory.FREE, RankAnalyticsClassifier.classifyCategory("default"));
        assertEquals(RankCategory.FREE, RankAnalyticsClassifier.classifyCategory("member"));
        assertEquals(RankCategory.VIP, RankAnalyticsClassifier.classifyCategory("vip1"));
        assertEquals(RankCategory.VIP, RankAnalyticsClassifier.classifyCategory("mvp+"));
        assertEquals(RankCategory.VIP, RankAnalyticsClassifier.classifyCategory("thanthoai"));
        assertEquals(RankCategory.STAFF, RankAnalyticsClassifier.classifyCategory("helper"));
        assertEquals(RankCategory.STAFF, RankAnalyticsClassifier.classifyCategory("admin"));
        assertEquals(RankCategory.MEDIA, RankAnalyticsClassifier.classifyCategory("youtuber"));

        GroupCandidate chosen = RankAnalyticsClassifier.selectEffectiveGroup(
                "default",
                List.of(
                        new GroupCandidate("default", "Member", 0),
                        new GroupCandidate("vip1", "VIP I", 15),
                        new GroupCandidate("vip2", "VIP II", 30)
                )
        );
        assertEquals("vip2", chosen.name());
        assertEquals(30, chosen.weight());

        GroupCandidate freeFallback = RankAnalyticsClassifier.selectEffectiveGroup("default", List.of());
        assertEquals("default", freeFallback.name());
    }

    @Test
    void buildsDeterministicRankMetaJsonAndDetectsRankMenusAndCommands() {
        String json = RankAnalyticsClassifier.buildRankDictMeta("vip1", "&aVIP I", 20, RankCategory.VIP, 150L);
        assertTrue(json.startsWith("{"));
        assertTrue(json.contains("\"t\":\"rank\""));
        assertTrue(json.contains("\"g\":\"vip1\""));
        assertTrue(json.contains("\"n\":\"Rank: VIP I\""));
        assertTrue(json.contains("\"w\":20"));
        assertTrue(json.contains("\"cat\":\"vip\""));
        assertTrue(json.contains("\"p\":150"));

        assertTrue(RankAnalyticsClassifier.isRankMenuName("rank_gui"));
        assertTrue(RankAnalyticsClassifier.isRankMenuName("muarank"));
        assertTrue(RankAnalyticsClassifier.isRankMenuName("vip_shop"));
        assertFalse(RankAnalyticsClassifier.isRankMenuName("shop_blocks"));

        assertTrue(RankAnalyticsClassifier.isRankCommand("rank"));
        assertTrue(RankAnalyticsClassifier.isRankCommand("vip"));
        assertTrue(RankAnalyticsClassifier.isRankCommand("nangrank"));
        assertFalse(RankAnalyticsClassifier.isRankCommand("shop"));
    }
}
