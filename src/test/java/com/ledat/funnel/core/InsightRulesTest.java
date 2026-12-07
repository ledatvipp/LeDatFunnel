package com.ledat.funnel.core;

import com.ledat.funnel.model.CohortReport;
import com.ledat.funnel.model.DurationBucket;
import com.ledat.funnel.model.Insight;
import com.ledat.funnel.model.PlayerSegment;
import com.ledat.funnel.model.QuitReasonCode;
import com.ledat.funnel.model.StepReport;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class InsightRulesTest {

    @Test
    void prioritizesBottleneckThenSlowStepOrHealthy() {
        Insight insufficient = InsightRules.forFunnel(List.of(), 10, -1, 30);
        assertEquals("insight.not-enough-data", insufficient.messageKey());

        List<StepReport> steps = List.of(
                new StepReport(1, "Start", 100, 100, 100, 0, 0, 0, 0, false),
                new StepReport(2, "Hard Task", 50, 50, 50, 50, 50, 20, 40, true)
        );
        Insight bottleneck = InsightRules.forFunnel(steps, 100, 2, 30);
        assertEquals("insight.funnel-bottleneck", bottleneck.messageKey());
        assertEquals("2", bottleneck.placeholders().get("step"));
    }

    @Test
    void churnInsightsDetectResourcePackEarlyQuitSpawnConfusionAndPvp() {
        Insight rp = InsightRules.forChurn(
                PlayerSegment.NEW, 100,
                Map.of(DurationBucket.UNDER_1M, 80L),
                Map.of(QuitReasonCode.RESOURCE_PACK_FAIL, 20L),
                CohortReport.EMPTY, 30
        );
        assertEquals("insight.resource-pack-drop", rp.messageKey());

        Insight early = InsightRules.forChurn(
                PlayerSegment.NEW, 100,
                Map.of(DurationBucket.M1_5, 25L, DurationBucket.M5_15, 25L),
                Map.of(QuitReasonCode.ZERO_PROGRESS_IDLE, 40L),
                CohortReport.EMPTY, 30
        );
        assertEquals("insight.early-quit-spike", early.messageKey());

        Insight spawn = InsightRules.forChurn(
                PlayerSegment.NEW, 100,
                Map.of(DurationBucket.M15_60, 80L),
                Map.of(QuitReasonCode.NORMAL, 80L),
                new CohortReport(50, 20, 40, 10, 30, 5, 20, 50.0, 40.0, 40.0, 10.0),
                30
        );
        assertEquals("insight.spawn-confusion", spawn.messageKey());

        Insight pvp = InsightRules.forChurn(
                PlayerSegment.NEW, 100,
                Map.of(DurationBucket.M15_60, 80L),
                Map.of(QuitReasonCode.QUIT_AFTER_PVP_DEATH, 20L),
                new CohortReport(50, 20, 40, 10, 30, 5, 20, 90.0, 80.0, 70.0, 20.0),
                30
        );
        assertEquals("insight.newbie-pvp-churn", pvp.messageKey());
    }
}
