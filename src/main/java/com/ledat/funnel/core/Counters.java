package com.ledat.funnel.core;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Bounded, thread-safe in-memory aggregators for the 4 aggregate SQL tables.
 *
 * <p>Uses per-key synchronized accumulators inside {@link ConcurrentHashMap} so increments are
 * O(1) without DB I/O and {@link #drain()} captures exact multi-field snapshots without tearing.</p>
 */
public final class Counters {

    public static final int MAX_FUNNEL_KEYS = 10_000;
    public static final int MAX_COHORT_KEYS = 1_000;
    public static final int MAX_QUIT_KEYS = 10_000;
    public static final int MAX_HEAT_KEYS = 50_000;
    public static final int MAX_FEATURE_KEYS = 4_000;

    public record FunnelStepKey(String funnelFullName, int day, int step) {
    }

    public record CohortDayKey(String serverId, int day) {
    }

    public record QuitDayKey(String serverId, int day, int segment, int bucket, int reason) {
    }

    public record HeatCellKey(String worldFullName, int day, int kind, int cx, int cz) {
    }

    public record FeatureDayKey(String serverId, int day, String featureFullName, int kind, int segment) {
    }

    public record FunnelDelta(long reached, long timed, long sumSecs, long quitHere) {
        public boolean isEmpty() {
            return reached == 0 && timed == 0 && sumSecs == 0 && quitHere == 0;
        }
    }

    public record FeatureDelta(long uses, long uniqueUsers) {
        public boolean isEmpty() {
            return uses == 0 && uniqueUsers == 0;
        }
    }

    public record CohortDelta(
            long newPlayers,
            long d1Returned,
            long d3Returned,
            long d7Returned,
            long m5MovedSpawn,
            long m5Engaged,
            long m5UsedCmdGui,
            long m5EarlyDeath
    ) {
        public boolean isEmpty() {
            return newPlayers == 0 && d1Returned == 0 && d3Returned == 0 && d7Returned == 0
                    && m5MovedSpawn == 0 && m5Engaged == 0 && m5UsedCmdGui == 0 && m5EarlyDeath == 0;
        }
    }

    public record Snapshot(
            Map<FunnelStepKey, FunnelDelta> funnelSteps,
            Map<CohortDayKey, CohortDelta> cohorts,
            Map<QuitDayKey, Long> quits,
            Map<HeatCellKey, Long> heatCells,
            Map<FeatureDayKey, FeatureDelta> features
    ) {
        public Snapshot(
                Map<FunnelStepKey, FunnelDelta> funnelSteps,
                Map<CohortDayKey, CohortDelta> cohorts,
                Map<QuitDayKey, Long> quits,
                Map<HeatCellKey, Long> heatCells
        ) {
            this(funnelSteps, cohorts, quits, heatCells, Map.of());
        }

        public boolean isEmpty() {
            return funnelSteps.isEmpty() && cohorts.isEmpty() && quits.isEmpty()
                    && heatCells.isEmpty() && features.isEmpty();
        }
    }

    private static final class FeatureAcc {
        long uses;
        long uniqueUsers;

        synchronized void add(long u, long uniq) {
            uses += u;
            uniqueUsers += uniq;
        }

        synchronized FeatureDelta drain() {
            FeatureDelta d = new FeatureDelta(uses, uniqueUsers);
            uses = 0;
            uniqueUsers = 0;
            return d;
        }
    }

    private static final class FunnelAcc {
        long reached;
        long timed;
        long sumSecs;
        long quitHere;

        synchronized void add(long r, long t, long s, long q) {
            reached += r;
            timed += t;
            sumSecs += s;
            quitHere += q;
        }

        synchronized FunnelDelta drain() {
            FunnelDelta delta = new FunnelDelta(reached, timed, sumSecs, quitHere);
            reached = 0;
            timed = 0;
            sumSecs = 0;
            quitHere = 0;
            return delta;
        }
    }

    private static final class CohortAcc {
        long newPlayers;
        long d1;
        long d3;
        long d7;
        long m5Moved;
        long m5Engaged;
        long m5CmdGui;
        long m5Death;

        synchronized void add(long n, long d1r, long d3r, long d7r, long m, long e, long c, long d) {
            newPlayers += n;
            d1 += d1r;
            d3 += d3r;
            d7 += d7r;
            m5Moved += m;
            m5Engaged += e;
            m5CmdGui += c;
            m5Death += d;
        }

        synchronized CohortDelta drain() {
            CohortDelta delta = new CohortDelta(newPlayers, d1, d3, d7, m5Moved, m5Engaged, m5CmdGui, m5Death);
            newPlayers = 0;
            d1 = 0;
            d3 = 0;
            d7 = 0;
            m5Moved = 0;
            m5Engaged = 0;
            m5CmdGui = 0;
            m5Death = 0;
            return delta;
        }
    }

    private static final class LongAcc {
        long value;

        synchronized void add(long delta) {
            value += delta;
        }

        synchronized long drain() {
            long v = value;
            value = 0;
            return v;
        }
    }

    private final ConcurrentHashMap<FunnelStepKey, FunnelAcc> funnelMap = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<CohortDayKey, CohortAcc> cohortMap = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<QuitDayKey, LongAcc> quitMap = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<HeatCellKey, LongAcc> heatMap = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<FeatureDayKey, FeatureAcc> featureMap = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Set<Long>> worldDayCells = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Set<String>> serverDayFeatures = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Set<String>> serverDayUnknownCmds = new ConcurrentHashMap<>();
    private final AtomicLong droppedOnOverflow = new AtomicLong();
    private volatile int maxCellsPerWorldPerDay;
    private volatile int maxFeaturesPerDay;
    private volatile int maxUnknownCommandsPerDay;

    public Counters(int maxCellsPerWorldPerDay) {
        this(maxCellsPerWorldPerDay, 64, 16);
    }

    public Counters(int maxCellsPerWorldPerDay, int maxFeaturesPerDay, int maxUnknownCommandsPerDay) {
        this.maxCellsPerWorldPerDay = Math.max(100, maxCellsPerWorldPerDay);
        this.maxFeaturesPerDay = Math.max(8, maxFeaturesPerDay);
        this.maxUnknownCommandsPerDay = Math.max(0, maxUnknownCommandsPerDay);
    }

    public void setMaxCellsPerWorldPerDay(int maxCellsPerWorldPerDay) {
        this.maxCellsPerWorldPerDay = Math.max(100, maxCellsPerWorldPerDay);
    }

    public void setFeatureLimits(int maxFeaturesPerDay, int maxUnknownCommandsPerDay) {
        this.maxFeaturesPerDay = Math.max(8, maxFeaturesPerDay);
        this.maxUnknownCommandsPerDay = Math.max(0, maxUnknownCommandsPerDay);
    }

    public void recordFunnelStep(String funnelFullName, int day, int step, long reached, long timed, long sumSecs, long quitHere) {
        FunnelStepKey key = new FunnelStepKey(funnelFullName, day, step);
        FunnelAcc acc = funnelMap.get(key);
        if (acc == null) {
            if (funnelMap.size() >= MAX_FUNNEL_KEYS) {
                droppedOnOverflow.incrementAndGet();
                return;
            }
            acc = funnelMap.computeIfAbsent(key, ignored -> new FunnelAcc());
        }
        acc.add(reached, timed, sumSecs, quitHere);
    }

    public void recordCohort(
            String serverId,
            int day,
            long newPlayers,
            long d1,
            long d3,
            long d7,
            long m5Moved,
            long m5Engaged,
            long m5CmdGui,
            long m5Death
    ) {
        CohortDayKey key = new CohortDayKey(serverId, day);
        CohortAcc acc = cohortMap.get(key);
        if (acc == null) {
            if (cohortMap.size() >= MAX_COHORT_KEYS) {
                droppedOnOverflow.incrementAndGet();
                return;
            }
            acc = cohortMap.computeIfAbsent(key, ignored -> new CohortAcc());
        }
        acc.add(newPlayers, d1, d3, d7, m5Moved, m5Engaged, m5CmdGui, m5Death);
    }

    public void recordQuit(String serverId, int day, int segment, int bucket, int reason, long delta) {
        QuitDayKey key = new QuitDayKey(serverId, day, segment, bucket, reason);
        LongAcc acc = quitMap.get(key);
        if (acc == null) {
            if (quitMap.size() >= MAX_QUIT_KEYS) {
                droppedOnOverflow.incrementAndGet();
                return;
            }
            acc = quitMap.computeIfAbsent(key, ignored -> new LongAcc());
        }
        acc.add(delta);
    }

    public void recordHeat(String worldFullName, int day, int kind, int cx, int cz, long delta) {
        HeatCellKey key = new HeatCellKey(worldFullName, day, kind, cx, cz);
        LongAcc acc = heatMap.get(key);
        if (acc == null) {
            if (heatMap.size() >= MAX_HEAT_KEYS) {
                droppedOnOverflow.incrementAndGet();
                return;
            }
            String wdKey = worldFullName + ":" + day;
            Set<Long> cells = worldDayCells.computeIfAbsent(wdKey, ignored -> ConcurrentHashMap.newKeySet());
            long packed = (((long) cx & 0xFFFFL) << 20) | (((long) cz & 0xFFFFL) << 4) | (kind & 0xFL);
            if (!cells.contains(packed)) {
                if (cells.size() >= maxCellsPerWorldPerDay) {
                    droppedOnOverflow.incrementAndGet();
                    return;
                }
                cells.add(packed);
            }
            acc = heatMap.computeIfAbsent(key, ignored -> new LongAcc());
        }
        acc.add(delta);
    }

    public void recordFeature(
            String serverId,
            int day,
            String featureFullName,
            int kind,
            int segment,
            long uses,
            long uniqueUsers
    ) {
        if (uses <= 0 && uniqueUsers <= 0) {
            return;
        }
        FeatureDayKey key = new FeatureDayKey(serverId, day, featureFullName, kind, segment);
        FeatureAcc acc = featureMap.get(key);
        if (acc == null) {
            if (featureMap.size() >= MAX_FEATURE_KEYS) {
                droppedOnOverflow.incrementAndGet();
                return;
            }
            String sdKey = serverId + ":" + day;
            if (FeatureRegistry.isUnknownCommandKey(featureFullName)) {
                if (maxUnknownCommandsPerDay <= 0) {
                    return;
                }
                Set<String> cmds = serverDayUnknownCmds.computeIfAbsent(sdKey, ignored -> ConcurrentHashMap.newKeySet());
                if (!cmds.contains(featureFullName)) {
                    if (cmds.size() >= maxUnknownCommandsPerDay) {
                        droppedOnOverflow.incrementAndGet();
                        return;
                    }
                    cmds.add(featureFullName);
                }
            } else {
                Set<String> features = serverDayFeatures.computeIfAbsent(sdKey, ignored -> ConcurrentHashMap.newKeySet());
                if (!features.contains(featureFullName)) {
                    if (features.size() >= maxFeaturesPerDay) {
                        droppedOnOverflow.incrementAndGet();
                        return;
                    }
                    features.add(featureFullName);
                }
            }
            acc = featureMap.computeIfAbsent(key, ignored -> new FeatureAcc());
        }
        acc.add(uses, uniqueUsers);
    }

    public Snapshot drain() {
        Map<FunnelStepKey, FunnelDelta> fOut = new HashMap<>();
        funnelMap.forEach((k, acc) -> {
            FunnelDelta d = acc.drain();
            if (!d.isEmpty()) {
                fOut.put(k, d);
            } else {
                funnelMap.remove(k, acc);
            }
        });

        Map<CohortDayKey, CohortDelta> cOut = new HashMap<>();
        cohortMap.forEach((k, acc) -> {
            CohortDelta d = acc.drain();
            if (!d.isEmpty()) {
                cOut.put(k, d);
            } else {
                cohortMap.remove(k, acc);
            }
        });

        Map<QuitDayKey, Long> qOut = new HashMap<>();
        quitMap.forEach((k, acc) -> {
            long v = acc.drain();
            if (v != 0L) {
                qOut.put(k, v);
            } else {
                quitMap.remove(k, acc);
            }
        });

        Map<HeatCellKey, Long> hOut = new HashMap<>();
        Set<String> activeWorldDays = new HashSet<>();
        heatMap.forEach((k, acc) -> {
            long v = acc.drain();
            if (v != 0L) {
                hOut.put(k, v);
                activeWorldDays.add(k.worldFullName() + ":" + k.day());
            } else {
                heatMap.remove(k, acc);
            }
        });
        worldDayCells.keySet().removeIf(wd -> !activeWorldDays.contains(wd) && worldDayCells.size() > 64);

        Map<FeatureDayKey, FeatureDelta> featOut = new HashMap<>();
        Set<String> activeServerDays = new HashSet<>();
        featureMap.forEach((k, acc) -> {
            FeatureDelta d = acc.drain();
            if (!d.isEmpty()) {
                featOut.put(k, d);
                activeServerDays.add(k.serverId() + ":" + k.day());
            } else {
                featureMap.remove(k, acc);
            }
        });
        serverDayFeatures.keySet().removeIf(sd -> !activeServerDays.contains(sd) && serverDayFeatures.size() > 64);
        serverDayUnknownCmds.keySet().removeIf(sd -> !activeServerDays.contains(sd) && serverDayUnknownCmds.size() > 64);

        return new Snapshot(fOut, cOut, qOut, hOut, featOut);
    }

    public void mergeBack(Snapshot snapshot) {
        if (snapshot == null || snapshot.isEmpty()) {
            return;
        }
        snapshot.funnelSteps().forEach((k, d) ->
                recordFunnelStep(k.funnelFullName(), k.day(), k.step(), d.reached(), d.timed(), d.sumSecs(), d.quitHere()));
        snapshot.cohorts().forEach((k, d) ->
                recordCohort(k.serverId(), k.day(), d.newPlayers(), d.d1Returned(), d.d3Returned(), d.d7Returned(),
                        d.m5MovedSpawn(), d.m5Engaged(), d.m5UsedCmdGui(), d.m5EarlyDeath()));
        snapshot.quits().forEach((k, v) ->
                recordQuit(k.serverId(), k.day(), k.segment(), k.bucket(), k.reason(), v));
        snapshot.heatCells().forEach((k, v) ->
                recordHeat(k.worldFullName(), k.day(), k.kind(), k.cx(), k.cz(), v));
        snapshot.features().forEach((k, d) ->
                recordFeature(k.serverId(), k.day(), k.featureFullName(), k.kind(), k.segment(), d.uses(), d.uniqueUsers()));
    }

    public void clearOnOverflow(Snapshot dropped) {
        if (dropped == null) {
            return;
        }
        long count = dropped.funnelSteps().size() + dropped.cohorts().size()
                + dropped.quits().size() + dropped.heatCells().size() + dropped.features().size();
        droppedOnOverflow.addAndGet(count);
    }

    public int funnelKeyCount() {
        return funnelMap.size();
    }

    public int cohortKeyCount() {
        return cohortMap.size();
    }

    public int quitKeyCount() {
        return quitMap.size();
    }

    public int heatKeyCount() {
        return heatMap.size();
    }

    public int featureKeyCount() {
        return featureMap.size();
    }

    public long droppedOnOverflow() {
        return droppedOnOverflow.get();
    }
}
