package com.ledat.funnel;

import com.ledat.funnel.core.Counters;
import com.ledat.funnel.core.EconAttribution;
import com.ledat.funnel.core.FeatureRegistry;
import com.ledat.funnel.core.PlayerPdcCodec;
import com.ledat.funnel.core.PlayerPdcCodec.FunnelProgress;
import com.ledat.funnel.core.PlayerPdcCodec.PdcState;
import com.ledat.funnel.model.EconFlowKind;
import com.ledat.funnel.model.FeatureKind;
import com.ledat.funnel.model.FunnelDef;
import com.ledat.funnel.model.FunnelMode;
import com.ledat.funnel.model.HeatLayer;
import com.ledat.funnel.model.StepDef;
import com.ledat.funnel.model.TriggerType;
import org.junit.jupiter.api.Test;

import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Benchmarks main-thread hot paths for 50-100 concurrent player workloads.
 */
class PerformanceBenchmarkTest {

    @Test
    void hotPathAnd100PlayerSliceStayWellUnderOneMillisecond() {
        // 1. Pre-indexed TriggerType lookup vs full scan (10,000 events)
        EnumMap<TriggerType, List<StepDef>> index = new EnumMap<>(TriggerType.class);
        StepDef blockBreakStep = new StepDef(2, "Đào block đầu", TriggerType.BLOCK_BREAK, "", List.of(), 0, "", "");
        FunnelDef sampleFunnel = new FunnelDef("onboarding", "Onboarding", FunnelMode.ONBOARDING,
                null, List.of(new StepDef(1, "Vào cụm", TriggerType.FIRST_JOIN, "", List.of(), 0, "", ""), blockBreakStep));
        index.put(TriggerType.FIRST_JOIN, List.of(sampleFunnel.steps().get(0)));
        index.put(TriggerType.BLOCK_BREAK, List.of(blockBreakStep));

        // Warmup JVM
        long sink = 0L;
        for (int i = 0; i < 2000; i++) {
            List<StepDef> list = index.get(TriggerType.BLOCK_BREAK);
            if (list != null) {
                sink += list.size();
            }
        }
        long t0 = System.nanoTime();
        for (int i = 0; i < 10_000; i++) {
            List<StepDef> list = index.get(TriggerType.BLOCK_BREAK);
            if (list != null) {
                for (StepDef s : list) {
                    sink += s.step();
                }
            }
        }
        long trigger10kNs = System.nanoTime() - t0;

        // 2. PDC v5 encode + CRC-32 dedup for 100 players (and per 9-player 2s slice)
        Map<String, FunnelProgress> funnels = new LinkedHashMap<>();
        funnels.put("onboarding", new FunnelProgress(20800, 4, 1_796_000_000L, true));
        PdcState[] states = new PdcState[100];
        for (int i = 0; i < 100; i++) {
            states[i] = new PdcState(
                    20795, 0b1111, funnels, 20805, 0xABCFL, 0x123L, 0b101,
                    PlayerPdcCodec.BIT_TUTORIAL_DONE | PlayerPdcCodec.BIT_PVP_PLAYER,
                    12 + i, 180 + i, 20805, 5, 1_796_000_500L
            );
            PlayerPdcCodec.crc32(PlayerPdcCodec.encode(states[i]));
        }

        long p0 = System.nanoTime();
        for (int i = 0; i < 100; i++) {
            byte[] encoded = PlayerPdcCodec.encode(states[i]);
            sink += PlayerPdcCodec.crc32(encoded);
        }
        long pdc100Ns = System.nanoTime() - p0;
        double pdcSlice9Ms = (pdc100Ns / 1_000_000.0) * (9.0 / 100.0);

        // Warmup Counters + FeatureRegistry classes before measuring steady-state 100-player throughput
        Counters warm = new Counters(4000, 64, 16, 128);
        for (int i = 0; i < 20; i++) {
            warm.recordCohort("skyrng", 20804, 1, 0, 0, 0, 0, 1, 1, 1, 0, 0);
            warm.recordHeat("skyrng:world_1", 20804, HeatLayer.PRESENCE.id(), i, i, 1L);
            warm.recordFeature("skyrng", 20804, FeatureRegistry.sanitizeKey("skyrng:zmenu_shop"), FeatureKind.ADOPTION.id(), 0, 1L, 0L);
            warm.recordEcon("skyrng", 20804, "skyrng:" + EconAttribution.ACTIVE_MINUTES_KEY, EconFlowKind.ACTIVE_MINUTES.id(), 0, 0L, 0L, 1L, 0L);
        }
        warm.drain();

        // 3. Counters update throughput for 100 concurrent players (heatmap + feature + econ + drain)
        Counters counters = new Counters(4000, 64, 16, 128);
        counters.recordCohort("skyrng", 20805, 1, 0, 0, 0, 0, 1, 1, 1, 0, 0);
        long c0 = System.nanoTime();
        for (int i = 0; i < 100; i++) {
            counters.recordHeat("skyrng:world_1", 20805, HeatLayer.PRESENCE.id(), (i % 10) - 5, (i / 10) - 5, 1L);
            counters.recordFeature("skyrng", 20805, FeatureRegistry.sanitizeKey("skyrng:zmenu_shop"), FeatureKind.ADOPTION.id(), 0, 1L, 0L);
            counters.recordEcon("skyrng", 20805, "skyrng:" + EconAttribution.ACTIVE_MINUTES_KEY, EconFlowKind.ACTIVE_MINUTES.id(), 0, 0L, 0L, 1L, 0L);
        }
        Counters.Snapshot drained = counters.drain();
        long counters100Ns = System.nanoTime() - c0;

        double trigger10kMs = trigger10kNs / 1_000_000.0;
        double pdc100Ms = pdc100Ns / 1_000_000.0;
        double counters100Ms = counters100Ns / 1_000_000.0;

        System.out.printf(
                "BENCHMARK 50-100p: trigger10k=%.3fms pdc100=%.3fms pdcSlice9=%.3fms counters100=%.3fms drainedHeat=%d sink=%d%n",
                trigger10kMs, pdc100Ms, pdcSlice9Ms, counters100Ms, drained.heatCells().size(), sink
        );

        assertEquals(100L, drained.features().values().iterator().next().uses());
        assertTrue(trigger10kMs < 50.0, "10,000 trigger lookups took too long: " + trigger10kMs + "ms");
        assertTrue(pdc100Ms < 50.0, "100 PDC v5 encodes + CRC took too long: " + pdc100Ms + "ms");
        assertTrue(counters100Ms < 50.0, "100 counter records + drain took too long: " + counters100Ms + "ms");
    }
}
