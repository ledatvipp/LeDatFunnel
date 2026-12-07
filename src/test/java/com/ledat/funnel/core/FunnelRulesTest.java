package com.ledat.funnel.core;

import com.ledat.funnel.core.FunnelRules.StepAggregate;
import com.ledat.funnel.core.FunnelRules.StepTransition;
import com.ledat.funnel.core.PlayerPdcCodec.FunnelProgress;
import com.ledat.funnel.model.FunnelDef;
import com.ledat.funnel.model.FunnelMode;
import com.ledat.funnel.model.FunnelReport;
import com.ledat.funnel.model.StepDef;
import com.ledat.funnel.model.TriggerType;
import org.bukkit.Material;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FunnelRulesTest {

    @Test
    void onboardingRequiresStepOneAndSkipFillsWithCohortDay() {
        StepTransition rejected = FunnelRules.evaluateStep(null, 2, 4, 100, 1000L, true, 86400L, FunnelMode.ONBOARDING, 1800L);
        assertFalse(rejected.accepted());

        StepTransition step1 = FunnelRules.evaluateStep(null, 1, 4, 100, 1000L, true, 86400L, FunnelMode.ONBOARDING, 1800L);
        assertTrue(step1.accepted());
        assertEquals(100, step1.cohortDay());

        // Duplicate step 1 rejected
        StepTransition dup = FunnelRules.evaluateStep(step1.updated(), 1, 4, 101, 2000L, true, 86400L, FunnelMode.ONBOARDING, 1800L);
        assertFalse(dup.accepted());

        // Skip-fill from step 1 to step 3 on day 102 keeps cohortDay = 100
        StepTransition skip = FunnelRules.evaluateStep(step1.updated(), 3, 4, 102, 1120L, true, 86400L, FunnelMode.ONBOARDING, 1800L);
        assertTrue(skip.accepted());
        assertEquals(100, skip.cohortDay());
        assertEquals(2, skip.fromStep());
        assertEquals(3, skip.toStep());
        assertTrue(skip.timed());
        assertEquals(120, skip.deltaSeconds());
    }

    @Test
    void sessionModeResetsAfterCompletionOrTimeout() {
        StepTransition s1 = FunnelRules.evaluateStep(null, 1, 2, 100, 1000L, true, 86400L, FunnelMode.SESSION, 600L);
        StepTransition s2 = FunnelRules.evaluateStep(s1.updated(), 2, 2, 100, 1100L, true, 86400L, FunnelMode.SESSION, 600L);
        assertTrue(s2.updated().completed());

        // New attempt after completion works
        StepTransition replay = FunnelRules.evaluateStep(s2.updated(), 1, 2, 101, 2000L, true, 86400L, FunnelMode.SESSION, 600L);
        assertTrue(replay.accepted());
        assertEquals(101, replay.cohortDay());

        // Unfinished attempt expired by timeout allows step 1 again
        FunnelProgress stale = new FunnelProgress(100, 1, 1000L, false);
        StepTransition restarted = FunnelRules.evaluateStep(stale, 1, 2, 101, 2000L, true, 86400L, FunnelMode.SESSION, 600L);
        assertTrue(restarted.accepted());
        assertEquals(101, restarted.cohortDay());
    }

    @Test
    void buildsReportAndDetectsBottleneckRespectingMinSample() {
        FunnelDef def = new FunnelDef("onboard", "Onboarding", FunnelMode.ONBOARDING, Material.LADDER, List.of(
                new StepDef(1, "Join", TriggerType.FIRST_JOIN, "", List.of(), 0),
                new StepDef(2, "Mine", TriggerType.BLOCK_BREAK, "", List.of(), 0),
                new StepDef(3, "Kill", TriggerType.MOB_KILL, "", List.of(), 0)
        ));

        FunnelReport report = FunnelRules.buildReport("survival:onboard", def, 7, Map.of(
                1, new StepAggregate(100, 0, 0, 10),
                2, new StepAggregate(40, 40, 2400, 25),
                3, new StepAggregate(30, 30, 3000, 5)
        ), 30);

        assertEquals(100, report.started());
        assertEquals(30.0, report.completionPct(), 0.01);
        assertEquals(2, report.bottleneckStep());
        assertTrue(report.steps().get(1).bottleneck());
        assertEquals(60L, report.steps().get(1).lost());
        assertEquals(60.0, report.steps().get(1).dropPct(), 0.01);
        assertEquals(25L, report.steps().get(1).quitHere());
    }

    @Test
    void evaluatesSkipWithoutBackfillingLaterSteps() {
        var progress = new PlayerPdcCodec.FunnelProgress(100, 2, 1_000L, false);
        FunnelRules.SkipTransition skip = FunnelRules.evaluateSkip(progress, 3, 5, 100, 1_050L);
        assertTrue(skip.accepted());
        assertFalse(skip.needStartReached());
        assertEquals(3, skip.targetSkipStep());
        assertTrue(skip.updated().completed());
        assertEquals(2, skip.updated().maxStep());

        // Skipping again after already skipped/completed must be rejected
        FunnelRules.SkipTransition dup = FunnelRules.evaluateSkip(skip.updated(), 4, 5, 100, 1_060L);
        assertFalse(dup.accepted());

        // SkipAll before starting any step ensures started (step 1) is counted without touching step 2..5 reached
        FunnelRules.SkipTransition skipAllFromStart = FunnelRules.evaluateSkip(null, 1, 5, 100, 1_050L);
        assertTrue(skipAllFromStart.accepted());
        assertTrue(skipAllFromStart.needStartReached());
        assertEquals(1, skipAllFromStart.targetSkipStep());
        assertTrue(skipAllFromStart.updated().completed());
    }
}
