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
}
