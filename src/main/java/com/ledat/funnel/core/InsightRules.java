package com.ledat.funnel.core;

import com.ledat.funnel.model.CohortReport;
import com.ledat.funnel.model.DurationBucket;
import com.ledat.funnel.model.Insight;
import com.ledat.funnel.model.PlayerSegment;
import com.ledat.funnel.model.QuitReasonCode;
import com.ledat.funnel.model.SegmentDimension;
import com.ledat.funnel.model.SegmentEntry;
import com.ledat.funnel.model.StepReport;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/**
 * Deterministic rule-based insights answering why players drop off.
 */
public final class InsightRules {

    private InsightRules() {
    }

    public static Insight forFunnel(List<StepReport> steps, long started, int bottleneckStep, int minSample) {
        if (started < minSample || steps.isEmpty()) {
            return new Insight(
                    "insight.not-enough-data",
                    Map.of("min_sample", String.valueOf(minSample)),
                    Insight.Severity.INFO
            );
        }
        if (bottleneckStep >= 2 && bottleneckStep <= steps.size()) {
            StepReport b = steps.get(bottleneckStep - 1);
            if (b.dropPct() >= 30.0) {
                return new Insight(
                        "insight.funnel-bottleneck",
                        Map.of(
                                "step", String.valueOf(b.step()),
                                "name", b.name(),
                                "rate", formatPct(b.dropPct())
                        ),
                        Insight.Severity.CRITICAL
                );
            }
        }
        List<Double> positiveTimes = new ArrayList<>();
        StepReport slowest = null;
        for (StepReport s : steps) {
            if (s.step() >= 2 && s.avgSeconds() > 0.0) {
                positiveTimes.add(s.avgSeconds());
                if (slowest == null || s.avgSeconds() > slowest.avgSeconds()) {
                    slowest = s;
                }
            }
        }
        if (slowest != null && positiveTimes.size() >= 2) {
            positiveTimes.sort(Double::compareTo);
            double median = positiveTimes.get(positiveTimes.size() / 2);
            if (median > 0.0 && slowest.avgSeconds() > 2.0 * median) {
                return new Insight(
                        "insight.slow-step",
                        Map.of(
                                "step", String.valueOf(slowest.step()),
                                "name", slowest.name(),
                                "time", formatDuration(slowest.avgSeconds())
                        ),
                        Insight.Severity.WARNING
                );
            }
        }
        for (StepReport s : steps) {
            if (s.step() >= 2 && s.timedTotal() >= minSample && s.slowPct() >= 40.0) {
                return new Insight(
                        "insight.step-slow-distribution",
                        Map.of(
                                "step", String.valueOf(s.step()),
                                "name", s.name(),
                                "rate", formatPct(s.slowPct())
                        ),
                        Insight.Severity.WARNING
                );
            }
        }
        return new Insight("insight.healthy", Map.of(), Insight.Severity.INFO);
    }

    public static Insight forChurn(
            PlayerSegment segment,
            long totalQuits,
            Map<DurationBucket, Long> byBucket,
            Map<QuitReasonCode, Long> byReason,
            CohortReport cohort,
            int minSample
    ) {
        if (totalQuits < minSample) {
            return new Insight(
                    "insight.not-enough-data",
                    Map.of("min_sample", String.valueOf(minSample)),
                    Insight.Severity.INFO
            );
        }

        long rpFails = byReason.getOrDefault(QuitReasonCode.RESOURCE_PACK_FAIL, 0L);
        double rpPct = (rpFails * 100.0) / totalQuits;
        if (rpPct >= 10.0) {
            return new Insight(
                    "insight.resource-pack-drop",
                    Map.of("rate", formatPct(rpPct)),
                    Insight.Severity.CRITICAL
            );
        }

        long earlyQuits = byBucket.getOrDefault(DurationBucket.UNDER_1M, 0L)
                + byBucket.getOrDefault(DurationBucket.M1_5, 0L);
        double earlyPct = (earlyQuits * 100.0) / totalQuits;
        if (earlyPct >= 45.0) {
            QuitReasonCode topReason = byReason.entrySet().stream()
                    .filter(e -> e.getKey() != QuitReasonCode.NORMAL && e.getValue() > 0)
                    .max(Comparator.comparingLong(Map.Entry::getValue))
                    .map(Map.Entry::getKey)
                    .orElse(QuitReasonCode.NORMAL);
            return new Insight(
                    "insight.early-quit-spike",
                    Map.of(
                            "rate", formatPct(earlyPct),
                            "reason", topReason.langKey()
                    ),
                    Insight.Severity.CRITICAL
            );
        }

        if (segment != PlayerSegment.RETURNING && cohort.newPlayers() >= minSample) {
            double idleSpawnPct = Math.max(0.0, 100.0 - cohort.m5MovedPct());
            if (idleSpawnPct >= 35.0) {
                return new Insight(
                        "insight.spawn-confusion",
                        Map.of("rate", formatPct(idleSpawnPct)),
                        Insight.Severity.WARNING
                );
            }
        }

        long pvpQuits = byReason.getOrDefault(QuitReasonCode.QUIT_AFTER_PVP_DEATH, 0L);
        double pvpPct = (pvpQuits * 100.0) / totalQuits;
        if (pvpPct >= 15.0) {
            return new Insight(
                    "insight.newbie-pvp-churn",
                    Map.of("rate", formatPct(pvpPct)),
                    Insight.Severity.WARNING
            );
        }

        return new Insight("insight.healthy", Map.of(), Insight.Severity.INFO);
    }

    public static Insight forSegments(SegmentDimension dim, List<SegmentEntry> entries, int minSample) {
        if (entries == null || entries.isEmpty()) {
            return new Insight("insight.not-enough-data", Map.of("min_sample", String.valueOf(minSample)), Insight.Severity.INFO);
        }
        long totalActive = 0L;
        for (SegmentEntry e : entries) {
            totalActive += e.activeUsers();
        }
        if (totalActive < minSample) {
            return new Insight("insight.not-enough-data", Map.of("min_sample", String.valueOf(minSample)), Insight.Severity.INFO);
        }
        if (dim == SegmentDimension.PLATFORM) {
            SegmentEntry java = findBucket(entries, 0);
            SegmentEntry bedrock = findBucket(entries, 1);
            if (java != null && bedrock != null && java.activeUsers() >= minSample && bedrock.activeUsers() >= minSample
                    && (bedrock.earlyQuitPct() - java.earlyQuitPct()) >= 12.0) {
                return new Insight("insight.segment-bedrock-gap", Map.of(
                        "bedrock_pct", formatPct(bedrock.earlyQuitPct()),
                        "java_pct", formatPct(java.earlyQuitPct())
                ), Insight.Severity.WARNING);
            }
        } else if (dim == SegmentDimension.DISCORD) {
            SegmentEntry unlinked = findBucket(entries, 0);
            SegmentEntry linked = findBucket(entries, 1);
            if (unlinked != null && linked != null && unlinked.activeUsers() >= minSample && linked.activeUsers() >= minSample
                    && (linked.d1Pct() - unlinked.d1Pct()) >= 10.0) {
                return new Insight("insight.segment-discord-lift", Map.of(
                        "linked_d1", formatPct(linked.d1Pct()),
                        "unlinked_d1", formatPct(unlinked.d1Pct())
                ), Insight.Severity.INFO);
            }
        } else if (dim == SegmentDimension.ACQUISITION) {
            SegmentEntry organic = findBucket(entries, 0);
            SegmentEntry referred = findBucket(entries, 1);
            if (organic != null && referred != null && organic.activeUsers() >= minSample && referred.activeUsers() >= minSample
                    && (referred.d1Pct() - organic.d1Pct() >= 10.0
                    || referred.payerConversionPct() - organic.payerConversionPct() >= 5.0)) {
                return new Insight("insight.segment-referral-lift", Map.of(
                        "ref_d1", formatPct(referred.d1Pct()),
                        "org_d1", formatPct(organic.d1Pct())
                ), Insight.Severity.INFO);
            }
        } else if (dim == SegmentDimension.CHECKIN) {
            SegmentEntry none = findBucket(entries, 0);
            SegmentEntry streak7 = findBucket(entries, 2);
            if (none != null && streak7 != null && none.activeUsers() >= minSample && streak7.activeUsers() >= minSample
                    && (streak7.d1Pct() - none.d1Pct()) >= 10.0) {
                return new Insight("insight.segment-checkin-lift", Map.of(
                        "streak_d1", formatPct(streak7.d1Pct()),
                        "none_d1", formatPct(none.d1Pct())
                ), Insight.Severity.INFO);
            }
        }
        return new Insight("insight.healthy", Map.of(), Insight.Severity.INFO);
    }

    private static SegmentEntry findBucket(List<SegmentEntry> entries, int bucket) {
        for (SegmentEntry e : entries) {
            if (e.bucket() == bucket) {
                return e;
            }
        }
        return null;
    }

    public static String formatPct(double pct) {
        return String.format(java.util.Locale.ROOT, "%.1f", pct);
    }

    public static String formatDuration(double seconds) {
        long s = Math.round(seconds);
        if (s < 60) {
            return s + "s";
        }
        long m = s / 60;
        long rem = s % 60;
        if (m < 60) {
            return rem == 0 ? (m + "m") : (m + "m " + rem + "s");
        }
        long h = m / 60;
        long remM = m % 60;
        return remM == 0 ? (h + "h") : (h + "h " + remM + "m");
    }
}
