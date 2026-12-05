package com.ledat.funnel.core;

import org.junit.jupiter.api.Test;

import java.time.ZoneId;
import java.time.ZonedDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RetentionMathTest {

    @Test
    void daySwitchesAtLocalMidnight() {
        ZoneId vn = ZoneId.of("Asia/Ho_Chi_Minh");
        long beforeMidnight = ZonedDateTime.of(2026, 12, 4, 23, 59, 59, 0, vn).toEpochSecond();
        long afterMidnight = ZonedDateTime.of(2026, 12, 5, 0, 0, 0, 0, vn).toEpochSecond();

        int day1 = RetentionMath.day(beforeMidnight, vn);
        int day2 = RetentionMath.day(afterMidnight, vn);
        assertEquals(day1 + 1, day2);
    }

    @Test
    void bitMaskAndCohortMaturityWorkCorrectly() {
        int mask = 1;
        assertFalse(RetentionMath.isBitSet(mask, 1));
        mask = RetentionMath.setBit(mask, 1);
        mask = RetentionMath.setBit(mask, 3);
        assertTrue(RetentionMath.isBitSet(mask, 0));
        assertTrue(RetentionMath.isBitSet(mask, 1));
        assertFalse(RetentionMath.isBitSet(mask, 2));
        assertTrue(RetentionMath.isBitSet(mask, 3));

        int today = 20_800;
        assertFalse(RetentionMath.isCohortMature(20_799, 1, today)); // joined yesterday -> D1 not mature until day ends
        assertTrue(RetentionMath.isCohortMature(20_798, 1, today));
        assertFalse(RetentionMath.isCohortMature(20_793, 7, today));
        assertTrue(RetentionMath.isCohortMature(20_792, 7, today));
    }
}
