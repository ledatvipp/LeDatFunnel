package com.ledat.funnel.core;

import com.ledat.funnel.core.Counters.Snapshot;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CountersTest {

    @Test
    void drainAndMergeBackPreserveTotals() {
        Counters counters = new Counters(500);
        counters.recordFunnelStep("srv:onboard", 100, 1, 5, 0, 0, 1);
        counters.recordCohort("srv", 100, 3, 1, 0, 0, 2, 1, 1, 0);
        counters.recordQuit("srv", 100, 0, 1, 5, 4);
        counters.recordHeat("srv:world", 100, 3, 1, -2, 7);

        Snapshot snap = counters.drain();
        assertEquals(1, snap.funnelSteps().size());
        assertEquals(1, snap.cohorts().size());
        assertEquals(1, snap.quits().size());
        assertEquals(1, snap.heatCells().size());
        assertTrue(counters.drain().isEmpty());

        counters.mergeBack(snap);
        Snapshot reDrained = counters.drain();
        assertEquals(5L, reDrained.funnelSteps().values().iterator().next().reached());
        assertEquals(3L, reDrained.cohorts().values().iterator().next().newPlayers());
        assertEquals(4L, reDrained.quits().values().iterator().next());
        assertEquals(7L, reDrained.heatCells().values().iterator().next());
    }

    @Test
    void enforcesMaxHeatCellsPerWorldPerDay() {
        Counters counters = new Counters(100);
        for (int i = 0; i < 150; i++) {
            counters.recordHeat("srv:world", 100, 0, i, 0, 1);
        }
        Snapshot snap = counters.drain();
        assertEquals(100, snap.heatCells().size());
        assertEquals(50L, counters.droppedOnOverflow());
    }

    @Test
    void enforcesFeatureAndUnknownCommandDailyCapsSeparately() {
        Counters counters = new Counters(100, 8, 3);
        for (int i = 0; i < 12; i++) {
            counters.recordFeature("srv", 100, "srv:feat_" + i, 0, 0, 2, 1);
        }
        for (int i = 0; i < 6; i++) {
            counters.recordFeature("srv", 100, "srv:friction:unknown_cmd:cmd_" + i, 1, 0, 1, 1);
        }
        Snapshot snap = counters.drain();
        long regularCount = snap.features().keySet().stream()
                .filter(k -> !FeatureRegistry.isUnknownCommandKey(k.featureFullName()))
                .count();
        long cmdCount = snap.features().keySet().stream()
                .filter(k -> FeatureRegistry.isUnknownCommandKey(k.featureFullName()))
                .count();
        assertEquals(8L, regularCount);
        assertEquals(3L, cmdCount);
        assertEquals(7L, counters.droppedOnOverflow());

        counters.mergeBack(snap);
        Snapshot reDrained = counters.drain();
        assertEquals(11, reDrained.features().size());
    }

    @Test
    void enforcesEconSourceCapWhilePreservingActiveMinutesKey() {
        Counters counters = new Counters(100, 10, 5, 8);
        counters.recordEcon("srv", 100, "srv:" + EconAttribution.ACTIVE_MINUTES_KEY, 4, 0, 0, 1, 60, 0);
        for (int i = 0; i < 12; i++) {
            counters.recordEcon("srv", 100, "srv:src_" + i, 0, 0, 1, 1, 100, 100);
        }
        Snapshot snap = counters.drain();
        assertEquals(9, snap.econs().size()); // 8 sources + __active_mins
        assertEquals(4L, counters.droppedOnOverflow());

        counters.mergeBack(snap);
        Snapshot reDrained = counters.drain();
        assertEquals(9, reDrained.econs().size());
    }
}
