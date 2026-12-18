package com.ledat.funnel.core;

import java.util.ArrayList;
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
    public static final int MAX_ECON_KEYS = 4_000;
    public static final int MAX_SEGMENT_KEYS = 2_000;
    public static final int MAX_PLAYER_SNAP_KEYS = 4_000;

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

    public record EconDayKey(String serverId, int day, String sourceFullName, int kind, int segment) {
    }

    public record SegmentDayKey(String serverId, int day, int dim, int bucket) {
    }

    public record PlayerSnapKey(String serverId, String playerUuid) {
    }

    public record PlayerSnapData(
            String playerName,
            int firstDay,
            long lastJoinEpoch,
            long lastQuitEpoch,
            int lastSessionSecs,
            int totalSessions,
            int totalPlaytimeMins,
            int playStreak,
            int lastQuitReason,
            String lastQuitContext,
            String lastWorld,
            int lastPingMs,
            String clientBrand,
            int profileFlags,
            String activeFunnel,
            int activeStep,
            String recentQuits,
            int gearScore,
            int gearHighCount,
            String gearSummary
    ) {
        public PlayerSnapData(
                String playerName,
                int firstDay,
                long lastJoinEpoch,
                long lastQuitEpoch,
                int lastSessionSecs,
                int totalSessions,
                int totalPlaytimeMins,
                int playStreak,
                int lastQuitReason,
                String lastQuitContext,
                String lastWorld,
                int lastPingMs,
                String clientBrand,
                int profileFlags,
                String activeFunnel,
                int activeStep,
                String recentQuits
        ) {
            this(playerName, firstDay, lastJoinEpoch, lastQuitEpoch, lastSessionSecs, totalSessions,
                    totalPlaytimeMins, playStreak, lastQuitReason, lastQuitContext, lastWorld, lastPingMs,
                    clientBrand, profileFlags, activeFunnel, activeStep, recentQuits, 0, 0, "");
        }
    }

    public record FunnelDelta(
            long reached,
            long timed,
            long sumSecs,
            long quitHere,
            long fastCount,
            long medCount,
            long slowCount,
            long skippedHere
    ) {
        public FunnelDelta(long reached, long timed, long sumSecs, long quitHere) {
            this(reached, timed, sumSecs, quitHere, 0L, 0L, 0L, 0L);
        }

        public FunnelDelta(long reached, long timed, long sumSecs, long quitHere,
                           long fastCount, long medCount, long slowCount) {
            this(reached, timed, sumSecs, quitHere, fastCount, medCount, slowCount, 0L);
        }

        public boolean isEmpty() {
            return reached == 0 && timed == 0 && sumSecs == 0 && quitHere == 0
                    && fastCount == 0 && medCount == 0 && slowCount == 0 && skippedHere == 0;
        }
    }

    public record FeatureDelta(long uses, long uniqueUsers) {
        public boolean isEmpty() {
            return uses == 0 && uniqueUsers == 0;
        }
    }

    public record EconDelta(long txCount, long uniqueUsers, long totalAmount, long maxTx) {
        public boolean isEmpty() {
            return txCount == 0 && uniqueUsers == 0 && totalAmount == 0 && maxTx == 0;
        }
    }

    public record SegmentDelta(
            long activeUsers,
            long newUsers,
            long d1Returned,
            long d7Returned,
            long sessions,
            long playtimeMinutes,
            long earlyQuits,
            long payers
    ) {
        public boolean isEmpty() {
            return activeUsers == 0 && newUsers == 0 && d1Returned == 0 && d7Returned == 0
                    && sessions == 0 && playtimeMinutes == 0 && earlyQuits == 0 && payers == 0;
        }
    }

    public record CohortDelta(
            long newPlayers,
            long d1Returned,
            long d3Returned,
            long d7Returned,
            long d14Returned,
            long d30Returned,
            long m5MovedSpawn,
            long m5Engaged,
            long m5UsedCmdGui,
            long m5EarlyDeath
    ) {
        public CohortDelta(
                long newPlayers,
                long d1Returned,
                long d3Returned,
                long d7Returned,
                long m5MovedSpawn,
                long m5Engaged,
                long m5UsedCmdGui,
                long m5EarlyDeath
        ) {
            this(newPlayers, d1Returned, d3Returned, d7Returned, 0L, 0L, m5MovedSpawn, m5Engaged, m5UsedCmdGui, m5EarlyDeath);
        }

        public boolean isEmpty() {
            return newPlayers == 0 && d1Returned == 0 && d3Returned == 0 && d7Returned == 0
                    && d14Returned == 0 && d30Returned == 0
                    && m5MovedSpawn == 0 && m5Engaged == 0 && m5UsedCmdGui == 0 && m5EarlyDeath == 0;
        }
    }

    public record Snapshot(
            Map<FunnelStepKey, FunnelDelta> funnelSteps,
            Map<CohortDayKey, CohortDelta> cohorts,
            Map<QuitDayKey, Long> quits,
            Map<HeatCellKey, Long> heatCells,
            Map<FeatureDayKey, FeatureDelta> features,
            Map<EconDayKey, EconDelta> econs,
            Map<SegmentDayKey, SegmentDelta> segments,
            Map<PlayerSnapKey, PlayerSnapData> playerSnaps
    ) {
        public Snapshot(
                Map<FunnelStepKey, FunnelDelta> funnelSteps,
                Map<CohortDayKey, CohortDelta> cohorts,
                Map<QuitDayKey, Long> quits,
                Map<HeatCellKey, Long> heatCells
        ) {
            this(funnelSteps, cohorts, quits, heatCells, Map.of(), Map.of(), Map.of(), Map.of());
        }

        public Snapshot(
                Map<FunnelStepKey, FunnelDelta> funnelSteps,
                Map<CohortDayKey, CohortDelta> cohorts,
                Map<QuitDayKey, Long> quits,
                Map<HeatCellKey, Long> heatCells,
                Map<FeatureDayKey, FeatureDelta> features
        ) {
            this(funnelSteps, cohorts, quits, heatCells, features, Map.of(), Map.of(), Map.of());
        }

        public Snapshot(
                Map<FunnelStepKey, FunnelDelta> funnelSteps,
                Map<CohortDayKey, CohortDelta> cohorts,
                Map<QuitDayKey, Long> quits,
                Map<HeatCellKey, Long> heatCells,
                Map<FeatureDayKey, FeatureDelta> features,
                Map<EconDayKey, EconDelta> econs
        ) {
            this(funnelSteps, cohorts, quits, heatCells, features, econs, Map.of(), Map.of());
        }

        public Snapshot(
                Map<FunnelStepKey, FunnelDelta> funnelSteps,
                Map<CohortDayKey, CohortDelta> cohorts,
                Map<QuitDayKey, Long> quits,
                Map<HeatCellKey, Long> heatCells,
                Map<FeatureDayKey, FeatureDelta> features,
                Map<EconDayKey, EconDelta> econs,
                Map<SegmentDayKey, SegmentDelta> segments
        ) {
            this(funnelSteps, cohorts, quits, heatCells, features, econs, segments, Map.of());
        }

        public boolean isEmpty() {
            return funnelSteps.isEmpty() && cohorts.isEmpty() && quits.isEmpty()
                    && heatCells.isEmpty() && features.isEmpty() && econs.isEmpty()
                    && segments.isEmpty() && playerSnaps.isEmpty();
        }
    }

    private static final class EconAcc {
        long txCount;
        long uniqueUsers;
        long totalAmount;
        long maxTx;

        synchronized void add(long tx, long uniq, long amt, long mx) {
            txCount += tx;
            uniqueUsers += uniq;
            totalAmount += amt;
            if (mx > maxTx) {
                maxTx = mx;
            }
        }

        synchronized EconDelta drain() {
            EconDelta d = new EconDelta(txCount, uniqueUsers, totalAmount, maxTx);
            txCount = 0;
            uniqueUsers = 0;
            totalAmount = 0;
            maxTx = 0;
            return d;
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
        long fastCount;
        long medCount;
        long slowCount;
        long skippedHere;

        synchronized void add(long r, long t, long s, long q, long fast, long med, long slow, long skipped) {
            reached += r;
            timed += t;
            sumSecs += s;
            quitHere += q;
            fastCount += fast;
            medCount += med;
            slowCount += slow;
            skippedHere += skipped;
        }

        synchronized FunnelDelta drain() {
            FunnelDelta delta = new FunnelDelta(reached, timed, sumSecs, quitHere, fastCount, medCount, slowCount, skippedHere);
            reached = 0;
            timed = 0;
            sumSecs = 0;
            quitHere = 0;
            fastCount = 0;
            medCount = 0;
            slowCount = 0;
            skippedHere = 0;
            return delta;
        }
    }

    private static final class SegmentAcc {
        long activeUsers;
        long newUsers;
        long d1Returned;
        long d7Returned;
        long sessions;
        long playtimeMinutes;
        long earlyQuits;
        long payers;

        synchronized void add(long a, long n, long d1, long d7, long s, long pt, long eq, long p) {
            activeUsers += a;
            newUsers += n;
            d1Returned += d1;
            d7Returned += d7;
            sessions += s;
            playtimeMinutes += pt;
            earlyQuits += eq;
            payers += p;
        }

        synchronized SegmentDelta drain() {
            SegmentDelta delta = new SegmentDelta(activeUsers, newUsers, d1Returned, d7Returned,
                    sessions, playtimeMinutes, earlyQuits, payers);
            activeUsers = 0;
            newUsers = 0;
            d1Returned = 0;
            d7Returned = 0;
            sessions = 0;
            playtimeMinutes = 0;
            earlyQuits = 0;
            payers = 0;
            return delta;
        }
    }

    private static final class CohortAcc {
        long newPlayers;
        long d1;
        long d3;
        long d7;
        long d14;
        long d30;
        long m5Moved;
        long m5Engaged;
        long m5CmdGui;
        long m5Death;

        synchronized void add(long n, long d1r, long d3r, long d7r, long d14r, long d30r, long m, long e, long c, long d) {
            newPlayers += n;
            d1 += d1r;
            d3 += d3r;
            d7 += d7r;
            d14 += d14r;
            d30 += d30r;
            m5Moved += m;
            m5Engaged += e;
            m5CmdGui += c;
            m5Death += d;
        }

        synchronized CohortDelta drain() {
            CohortDelta delta = new CohortDelta(newPlayers, d1, d3, d7, d14, d30, m5Moved, m5Engaged, m5CmdGui, m5Death);
            newPlayers = 0;
            d1 = 0;
            d3 = 0;
            d7 = 0;
            d14 = 0;
            d30 = 0;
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
    private final ConcurrentHashMap<EconDayKey, EconAcc> econMap = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<SegmentDayKey, SegmentAcc> segmentMap = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<PlayerSnapKey, PlayerSnapData> playerSnapMap = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Set<Long>> worldDayCells = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Set<String>> serverDayFeatures = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Set<String>> serverDayUnknownCmds = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Set<String>> serverDayEconSources = new ConcurrentHashMap<>();
    private final AtomicLong droppedOnOverflow = new AtomicLong();
    private volatile int maxCellsPerWorldPerDay;
    private volatile int maxFeaturesPerDay;
    private volatile int maxUnknownCommandsPerDay;
    private volatile int maxEconSourcesPerDay;

    public Counters(int maxCellsPerWorldPerDay) {
        this(maxCellsPerWorldPerDay, 64, 16, 64);
    }

    public Counters(int maxCellsPerWorldPerDay, int maxFeaturesPerDay, int maxUnknownCommandsPerDay) {
        this(maxCellsPerWorldPerDay, maxFeaturesPerDay, maxUnknownCommandsPerDay, 64);
    }

    public Counters(int maxCellsPerWorldPerDay, int maxFeaturesPerDay, int maxUnknownCommandsPerDay, int maxEconSourcesPerDay) {
        this.maxCellsPerWorldPerDay = Math.max(100, maxCellsPerWorldPerDay);
        this.maxFeaturesPerDay = Math.max(8, maxFeaturesPerDay);
        this.maxUnknownCommandsPerDay = Math.max(0, maxUnknownCommandsPerDay);
        this.maxEconSourcesPerDay = Math.max(8, maxEconSourcesPerDay);
    }

    public void setMaxCellsPerWorldPerDay(int maxCellsPerWorldPerDay) {
        this.maxCellsPerWorldPerDay = Math.max(100, maxCellsPerWorldPerDay);
    }

    public void setFeatureLimits(int maxFeaturesPerDay, int maxUnknownCommandsPerDay) {
        this.maxFeaturesPerDay = Math.max(8, maxFeaturesPerDay);
        this.maxUnknownCommandsPerDay = Math.max(0, maxUnknownCommandsPerDay);
    }

    public void setEconLimit(int maxEconSourcesPerDay) {
        this.maxEconSourcesPerDay = Math.max(8, maxEconSourcesPerDay);
    }

    public void recordFunnelStep(String funnelFullName, int day, int step, long reached, long timed, long sumSecs, long quitHere) {
        recordFunnelStep(funnelFullName, day, step, reached, timed, sumSecs, quitHere, 0L, 0L, 0L);
    }

    public void recordFunnelStep(
            String funnelFullName,
            int day,
            int step,
            long reached,
            long timed,
            long sumSecs,
            long quitHere,
            long fastCount,
            long medCount,
            long slowCount
    ) {
        recordFunnelStep(funnelFullName, day, step, reached, timed, sumSecs, quitHere, fastCount, medCount, slowCount, 0L);
    }

    public void recordFunnelStep(
            String funnelFullName,
            int day,
            int step,
            long reached,
            long timed,
            long sumSecs,
            long quitHere,
            long fastCount,
            long medCount,
            long slowCount,
            long skippedHere
    ) {
        FunnelStepKey key = new FunnelStepKey(funnelFullName, day, step);
        FunnelAcc acc = funnelMap.get(key);
        if (acc == null) {
            if (funnelMap.size() >= MAX_FUNNEL_KEYS) {
                droppedOnOverflow.incrementAndGet();
                return;
            }
            acc = funnelMap.computeIfAbsent(key, ignored -> new FunnelAcc());
        }
        acc.add(reached, timed, sumSecs, quitHere, fastCount, medCount, slowCount, skippedHere);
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
        recordCohort(serverId, day, newPlayers, d1, d3, d7, 0L, 0L, m5Moved, m5Engaged, m5CmdGui, m5Death);
    }

    public void recordCohort(
            String serverId,
            int day,
            long newPlayers,
            long d1,
            long d3,
            long d7,
            long d14,
            long d30,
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
        acc.add(newPlayers, d1, d3, d7, d14, d30, m5Moved, m5Engaged, m5CmdGui, m5Death);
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

    public void recordEcon(
            String serverId,
            int day,
            String sourceFullName,
            int kind,
            int segment,
            long txCount,
            long uniqueUsers,
            long totalAmount,
            long maxTx
    ) {
        if (txCount <= 0 && uniqueUsers <= 0 && totalAmount <= 0 && maxTx <= 0) {
            return;
        }
        EconDayKey key = new EconDayKey(serverId, day, sourceFullName, kind, segment);
        EconAcc acc = econMap.get(key);
        if (acc == null) {
            if (econMap.size() >= MAX_ECON_KEYS) {
                droppedOnOverflow.incrementAndGet();
                return;
            }
            if (!sourceFullName.endsWith(":" + EconAttribution.ACTIVE_MINUTES_KEY)) {
                String sdKey = serverId + ":" + day;
                Set<String> sources = serverDayEconSources.computeIfAbsent(sdKey, ignored -> ConcurrentHashMap.newKeySet());
                if (!sources.contains(sourceFullName)) {
                    if (sources.size() >= maxEconSourcesPerDay) {
                        droppedOnOverflow.incrementAndGet();
                        return;
                    }
                    sources.add(sourceFullName);
                }
            }
            acc = econMap.computeIfAbsent(key, ignored -> new EconAcc());
        }
        acc.add(txCount, uniqueUsers, totalAmount, maxTx);
    }

    public void recordSegment(
            String serverId,
            int day,
            int dim,
            int bucket,
            long activeUsers,
            long newUsers,
            long d1Returned,
            long d7Returned,
            long sessions,
            long playtimeMinutes,
            long earlyQuits,
            long payers
    ) {
        if (activeUsers <= 0 && newUsers <= 0 && d1Returned <= 0 && d7Returned <= 0
                && sessions <= 0 && playtimeMinutes <= 0 && earlyQuits <= 0 && payers <= 0) {
            return;
        }
        SegmentDayKey key = new SegmentDayKey(serverId, day, dim, bucket);
        SegmentAcc acc = segmentMap.get(key);
        if (acc == null) {
            if (segmentMap.size() >= MAX_SEGMENT_KEYS) {
                droppedOnOverflow.incrementAndGet();
                return;
            }
            acc = segmentMap.computeIfAbsent(key, ignored -> new SegmentAcc());
        }
        acc.add(activeUsers, newUsers, d1Returned, d7Returned, sessions, playtimeMinutes, earlyQuits, payers);
    }

    public void recordPlayerSnapshot(String serverId, String playerUuid, PlayerSnapData incoming) {
        if (serverId == null || serverId.isBlank() || playerUuid == null || playerUuid.isBlank() || incoming == null) {
            return;
        }
        PlayerSnapKey key = new PlayerSnapKey(serverId, playerUuid);
        if (!playerSnapMap.containsKey(key) && playerSnapMap.size() >= MAX_PLAYER_SNAP_KEYS) {
            droppedOnOverflow.incrementAndGet();
            return;
        }
        playerSnapMap.compute(key, (ignored, prev) -> prev == null ? incoming : mergePlayerSnapshots(prev, incoming));
    }

    private static PlayerSnapData mergePlayerSnapshots(PlayerSnapData prev, PlayerSnapData next) {
        boolean nextHasQuit = next.lastQuitEpoch() > 0L;
        long quitEpoch = nextHasQuit ? next.lastQuitEpoch() : prev.lastQuitEpoch();
        int sessSecs = nextHasQuit ? next.lastSessionSecs() : prev.lastSessionSecs();
        int quitReason = nextHasQuit ? next.lastQuitReason() : prev.lastQuitReason();
        String quitCtx = nextHasQuit ? next.lastQuitContext() : prev.lastQuitContext();
        int ping = nextHasQuit ? next.lastPingMs() : (next.lastPingMs() > 0 ? next.lastPingMs() : prev.lastPingMs());
        String brand = (next.clientBrand() != null && !next.clientBrand().isBlank()) ? next.clientBrand() : prev.clientBrand();

        String mergedQuits = prev.recentQuits();
        if (nextHasQuit) {
            String nextToken = next.recentQuits();
            if (nextToken != null && !nextToken.isBlank()) {
                for (PlayerSnapshotCodec.RecentQuit rq : PlayerSnapshotCodec.parseRecentQuits(nextToken)) {
                    mergedQuits = PlayerSnapshotCodec.appendRecentQuit(mergedQuits, rq);
                }
            } else {
                mergedQuits = PlayerSnapshotCodec.appendRecentQuit(mergedQuits,
                        new PlayerSnapshotCodec.RecentQuit(quitEpoch, sessSecs, quitReason, next.lastWorld(), quitCtx));
            }
        }
        boolean nextHasGear = next.gearScore() > 0 || (next.gearSummary() != null && !next.gearSummary().isBlank());
        int mergedGearScore = nextHasGear ? next.gearScore() : prev.gearScore();
        int mergedGearHighCount = nextHasGear ? next.gearHighCount() : prev.gearHighCount();
        String mergedGearSummary = nextHasGear
                ? (next.gearSummary() != null ? next.gearSummary() : "")
                : (prev.gearSummary() != null ? prev.gearSummary() : "");

        return new PlayerSnapData(
                (next.playerName() != null && !next.playerName().isBlank()) ? next.playerName() : prev.playerName(),
                next.firstDay() != 0 ? next.firstDay() : prev.firstDay(),
                Math.max(prev.lastJoinEpoch(), next.lastJoinEpoch()),
                quitEpoch,
                sessSecs,
                Math.max(prev.totalSessions(), next.totalSessions()),
                Math.max(prev.totalPlaytimeMins(), next.totalPlaytimeMins()),
                Math.max(prev.playStreak(), next.playStreak()),
                quitReason,
                quitCtx != null ? quitCtx : "",
                (next.lastWorld() != null && !next.lastWorld().isBlank()) ? next.lastWorld() : prev.lastWorld(),
                ping,
                brand != null ? brand : "",
                next.profileFlags() | prev.profileFlags(),
                (next.activeFunnel() != null && !next.activeFunnel().isBlank()) ? next.activeFunnel() : prev.activeFunnel(),
                Math.max(0, next.activeStep()),
                mergedQuits != null ? mergedQuits : "",
                mergedGearScore,
                mergedGearHighCount,
                mergedGearSummary
        );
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

        Map<EconDayKey, EconDelta> econOut = new HashMap<>();
        Set<String> activeEconDays = new HashSet<>();
        econMap.forEach((k, acc) -> {
            EconDelta d = acc.drain();
            if (!d.isEmpty()) {
                econOut.put(k, d);
                activeEconDays.add(k.serverId() + ":" + k.day());
            } else {
                econMap.remove(k, acc);
            }
        });
        serverDayEconSources.keySet().removeIf(sd -> !activeEconDays.contains(sd) && serverDayEconSources.size() > 64);

        Map<SegmentDayKey, SegmentDelta> segOut = new HashMap<>();
        segmentMap.forEach((k, acc) -> {
            SegmentDelta d = acc.drain();
            if (!d.isEmpty()) {
                segOut.put(k, d);
            } else {
                segmentMap.remove(k, acc);
            }
        });

        Map<PlayerSnapKey, PlayerSnapData> snapOut = new HashMap<>();
        for (PlayerSnapKey key : new ArrayList<>(playerSnapMap.keySet())) {
            PlayerSnapData data = playerSnapMap.remove(key);
            if (data != null) {
                snapOut.put(key, data);
            }
        }

        return new Snapshot(fOut, cOut, qOut, hOut, featOut, econOut, segOut, snapOut);
    }

    public void mergeBack(Snapshot snapshot) {
        if (snapshot == null || snapshot.isEmpty()) {
            return;
        }
        snapshot.funnelSteps().forEach((k, d) ->
                recordFunnelStep(k.funnelFullName(), k.day(), k.step(),
                        d.reached(), d.timed(), d.sumSecs(), d.quitHere(),
                        d.fastCount(), d.medCount(), d.slowCount(), d.skippedHere()));
        snapshot.cohorts().forEach((k, d) ->
                recordCohort(k.serverId(), k.day(), d.newPlayers(),
                        d.d1Returned(), d.d3Returned(), d.d7Returned(), d.d14Returned(), d.d30Returned(),
                        d.m5MovedSpawn(), d.m5Engaged(), d.m5UsedCmdGui(), d.m5EarlyDeath()));
        snapshot.quits().forEach((k, v) ->
                recordQuit(k.serverId(), k.day(), k.segment(), k.bucket(), k.reason(), v));
        snapshot.heatCells().forEach((k, v) ->
                recordHeat(k.worldFullName(), k.day(), k.kind(), k.cx(), k.cz(), v));
        snapshot.features().forEach((k, d) ->
                recordFeature(k.serverId(), k.day(), k.featureFullName(), k.kind(), k.segment(), d.uses(), d.uniqueUsers()));
        snapshot.econs().forEach((k, d) ->
                recordEcon(k.serverId(), k.day(), k.sourceFullName(), k.kind(), k.segment(),
                        d.txCount(), d.uniqueUsers(), d.totalAmount(), d.maxTx()));
        snapshot.segments().forEach((k, d) ->
                recordSegment(k.serverId(), k.day(), k.dim(), k.bucket(),
                        d.activeUsers(), d.newUsers(), d.d1Returned(), d.d7Returned(),
                        d.sessions(), d.playtimeMinutes(), d.earlyQuits(), d.payers()));
        snapshot.playerSnaps().forEach((k, d) ->
                recordPlayerSnapshot(k.serverId(), k.playerUuid(), d));
    }

    public void clearOnOverflow(Snapshot dropped) {
        if (dropped == null) {
            return;
        }
        long count = dropped.funnelSteps().size() + dropped.cohorts().size()
                + dropped.quits().size() + dropped.heatCells().size()
                + dropped.features().size() + dropped.econs().size()
                + dropped.segments().size() + dropped.playerSnaps().size();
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

    public int econKeyCount() {
        return econMap.size();
    }

    public int segmentKeyCount() {
        return segmentMap.size();
    }

    public long droppedOnOverflow() {
        return droppedOnOverflow.get();
    }
}
