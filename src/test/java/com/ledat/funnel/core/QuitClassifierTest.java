package com.ledat.funnel.core;

import com.ledat.funnel.core.QuitClassifier.QuitSnapshot;
import com.ledat.funnel.model.DurationBucket;
import com.ledat.funnel.model.QuitReasonCode;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class QuitClassifierTest {

    @Test
    void classifiesDurationBuckets() {
        assertEquals(DurationBucket.UNDER_1M, QuitClassifier.bucketOf(0));
        assertEquals(DurationBucket.UNDER_1M, QuitClassifier.bucketOf(59));
        assertEquals(DurationBucket.M1_5, QuitClassifier.bucketOf(60));
        assertEquals(DurationBucket.M1_5, QuitClassifier.bucketOf(299));
        assertEquals(DurationBucket.M5_15, QuitClassifier.bucketOf(300));
        assertEquals(DurationBucket.M15_60, QuitClassifier.bucketOf(900));
        assertEquals(DurationBucket.OVER_60M, QuitClassifier.bucketOf(3600));
    }

    @Test
    void enforcesReasonPriorityOrder() {
        // Resource pack fail within 180s wins over everything else
        assertEquals(QuitReasonCode.RESOURCE_PACK_FAIL, QuitClassifier.classify(
                new QuitSnapshot(90, true, true, true, false, false, false, false, true)));
        // Resource pack fail after 180s falls through to next priority
        assertEquals(QuitReasonCode.KICKED_OR_TIMEOUT, QuitClassifier.classify(
                new QuitSnapshot(400, true, true, true, false, false, false, false, true)));
        assertEquals(QuitReasonCode.QUIT_AFTER_PVP_DEATH, QuitClassifier.classify(
                new QuitSnapshot(400, false, false, true, true, true, true, true, true)));
        assertEquals(QuitReasonCode.QUIT_AFTER_PVE_DEATH, QuitClassifier.classify(
                new QuitSnapshot(400, false, false, false, true, true, true, true, true)));
        assertEquals(QuitReasonCode.ZERO_PROGRESS_IDLE, QuitClassifier.classify(
                new QuitSnapshot(400, false, false, false, false, false, false, false, true)));
        assertEquals(QuitReasonCode.STUCK_IN_FUNNEL, QuitClassifier.classify(
                new QuitSnapshot(400, false, false, false, false, true, false, false, true)));
        assertEquals(QuitReasonCode.QUIT_AFTER_TUTORIAL_COMPLETE, QuitClassifier.classify(
                new QuitSnapshot(400, false, false, false, false, true, true, true, false, true)));
        assertEquals(QuitReasonCode.NORMAL, QuitClassifier.classify(
                new QuitSnapshot(400, false, false, false, false, true, true, true, false)));
    }

    @Test
    void classifiesServerKickReasons() {
        assertEquals("kick:afk", QuitClassifier.classifyKickReason("You have been kicked for being AFK too long"));
        assertEquals("kick:anticheat", QuitClassifier.classifyKickReason("GrimAC: Unfair advantage detected"));
        assertEquals("kick:restart", QuitClassifier.classifyKickReason("Server is restarting, please rejoin!"));
        assertEquals("kick:full", QuitClassifier.classifyKickReason("Server is full! Upgrade rank to join."));
        assertEquals("kick:timeout", QuitClassifier.classifyKickReason("Timed out waiting for proxy packet"));
        assertEquals("kick:spam", QuitClassifier.classifyKickReason("Disconnect.spam: Too many packets"));
        assertEquals("kick:ban", QuitClassifier.classifyKickReason("Bạn đã bị cấm khỏi máy chủ"));
        assertEquals("kick:other", QuitClassifier.classifyKickReason(null));
    }
}
