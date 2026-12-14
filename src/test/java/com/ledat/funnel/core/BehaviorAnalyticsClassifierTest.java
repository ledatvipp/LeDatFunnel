package com.ledat.funnel.core;

import org.junit.jupiter.api.Test;

import java.time.ZoneId;
import java.time.ZonedDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class BehaviorAnalyticsClassifierTest {

    @Test
    void mapsPeakHourSlotsInConfiguredTimezone() {
        ZoneId vn = ZoneId.of("Asia/Ho_Chi_Minh");
        long midnight = ZonedDateTime.of(2026, 12, 14, 1, 30, 0, 0, vn).toEpochSecond();
        long morning = ZonedDateTime.of(2026, 12, 14, 9, 15, 0, 0, vn).toEpochSecond();
        long afternoon = ZonedDateTime.of(2026, 12, 14, 14, 45, 0, 0, vn).toEpochSecond();
        long primeTime = ZonedDateTime.of(2026, 12, 14, 21, 10, 0, 0, vn).toEpochSecond();

        assertEquals("activity:slot_00_04", BehaviorAnalyticsClassifier.peakHourSlotKey(midnight, vn));
        assertEquals("activity:slot_08_12", BehaviorAnalyticsClassifier.peakHourSlotKey(morning, vn));
        assertEquals("activity:slot_12_16", BehaviorAnalyticsClassifier.peakHourSlotKey(afternoon, vn));
        assertEquals("activity:slot_20_24", BehaviorAnalyticsClassifier.peakHourSlotKey(primeTime, vn));
    }

    @Test
    void mapsProtocolVersionsAndBedrockIntoFixedBuckets() {
        assertEquals("mcver:bedrock", BehaviorAnalyticsClassifier.mcVersionKey(767, true));
        assertEquals("mcver:1_21_plus", BehaviorAnalyticsClassifier.mcVersionKey(769, false));
        assertEquals("mcver:1_21_plus", BehaviorAnalyticsClassifier.mcVersionKey(767, false));
        assertEquals("mcver:1_20", BehaviorAnalyticsClassifier.mcVersionKey(766, false));
        assertEquals("mcver:1_19", BehaviorAnalyticsClassifier.mcVersionKey(762, false));
        assertEquals("mcver:1_18_or_older", BehaviorAnalyticsClassifier.mcVersionKey(754, false));
        assertNull(BehaviorAnalyticsClassifier.mcVersionKey(0, false));
        assertNull(BehaviorAnalyticsClassifier.mcVersionKey(-1, false));
    }

    @Test
    void normalizesYawBucketsCleanly() {
        assertEquals(0, BehaviorAnalyticsClassifier.yawBucket(0f));
        assertEquals(0, BehaviorAnalyticsClassifier.yawBucket(360f));
        assertEquals(12, BehaviorAnalyticsClassifier.yawBucket(180f));
        assertEquals(18, BehaviorAnalyticsClassifier.yawBucket(-90f));
    }
}
