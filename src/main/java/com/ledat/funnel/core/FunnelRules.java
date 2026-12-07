package com.ledat.funnel.core;

import com.ledat.funnel.core.PlayerPdcCodec.FunnelProgress;
import com.ledat.funnel.model.FunnelDef;
import com.ledat.funnel.model.FunnelMode;
import com.ledat.funnel.model.FunnelReport;
import com.ledat.funnel.model.Insight;
import com.ledat.funnel.model.StepDef;
import com.ledat.funnel.model.StepReport;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Pure funnel step progression rules and cohort report calculations.
 */
public final class FunnelRules {

    private FunnelRules() {
    }

    public record StepTransition(
            boolean accepted,
            FunnelProgress updated,
            int cohortDay,
            int fromStep,
            int toStep,
            boolean timed,
            int deltaSeconds
    ) {
        public static StepTransition rejected() {
            return new StepTransition(false, null, 0, 0, 0, false, 0);
        }
    }

    public record StepAggregate(
            long reached,
            long timed,
            long sumSecs,
            long quitHere,
            long fastCount,
            long medCount,
            long slowCount,
            long skippedHere
    ) {
        public StepAggregate(long reached, long timed, long sumSecs, long quitHere) {
            this(reached, timed, sumSecs, quitHere, 0L, 0L, 0L, 0L);
        }

        public StepAggregate(long reached, long timed, long sumSecs, long quitHere,
                             long fastCount, long medCount, long slowCount) {
            this(reached, timed, sumSecs, quitHere, fastCount, medCount, slowCount, 0L);
        }

        public static final StepAggregate ZERO = new StepAggregate(0, 0, 0, 0, 0, 0, 0, 0);
    }

    public record SkipTransition(
            boolean accepted,
            boolean needStartReached,
            int targetSkipStep,
            FunnelProgress updated
    ) {
        public static SkipTransition rejected() {
            return new SkipTransition(false, false, 0, null);
        }
    }

    /**
     * Evaluates skipping or aborting an onboarding/session funnel without backfilling intermediate steps as reached.
     */
    public static SkipTransition evaluateSkip(
            FunnelProgress current,
            int skipStepHint,
            int stepCount,
            int today,
            long nowEpoch
    ) {
        if (stepCount <= 0) {
            return SkipTransition.rejected();
        }
        if (current != null && current.completed()) {
            return SkipTransition.rejected();
        }
        boolean needStart = (current == null);
        int cohortDay = current != null ? current.startDay() : today;
        int currentMax = current != null ? Math.max(1, current.maxStep()) : 1;
        int targetStep = skipStepHint > 0
                ? Math.min(stepCount, Math.max(1, skipStepHint))
                : Math.min(stepCount, current == null ? 1 : (currentMax + 1));
        FunnelProgress updated = new FunnelProgress(cohortDay, currentMax, nowEpoch, true);
        return new SkipTransition(true, needStart, targetStep, updated);
    }

    /**
     * Evaluates a step transition for either {@link FunnelMode#ONBOARDING} or {@link FunnelMode#SESSION}.
     */
    public static StepTransition evaluateStep(
            FunnelProgress current,
            int step,
            int stepCount,
            int today,
            long nowEpoch,
            boolean startStepRequired,
            long timeCapSeconds,
            FunnelMode mode,
            long sessionAttemptTimeoutSeconds
    ) {
        if (step < 1 || step > stepCount || stepCount <= 0) {
            return StepTransition.rejected();
        }
        FunnelProgress active = current;
        if (mode == FunnelMode.SESSION && active != null) {
            boolean expired = active.lastStepEpoch() > 0
                    && nowEpoch - active.lastStepEpoch() > sessionAttemptTimeoutSeconds;
            if (active.completed() || expired) {
                active = null;
            }
        }
        if (active == null) {
            if (step != 1 && startStepRequired) {
                return StepTransition.rejected();
            }
            active = new FunnelProgress(today, 0, 0L, false);
        }
        if (step <= active.maxStep()) {
            return StepTransition.rejected();
        }
        int fromStep = active.maxStep() + 1;
        long dt = active.lastStepEpoch() > 0 ? nowEpoch - active.lastStepEpoch() : 0L;
        boolean timed = active.lastStepEpoch() > 0 && dt > 0L && dt <= timeCapSeconds;
        int deltaSecs = timed ? (int) Math.min(Integer.MAX_VALUE, dt) : 0;
        boolean completed = (step == stepCount);
        FunnelProgress updated = new FunnelProgress(active.startDay(), step, nowEpoch, completed);
        return new StepTransition(true, updated, active.startDay(), fromStep, step, timed, deltaSecs);
    }

    /**
     * Builds a complete {@link FunnelReport} from raw per-step aggregates.
     */
    public static FunnelReport buildReport(
            String funnelFullName,
            FunnelDef def,
            int rangeDays,
            Map<Integer, StepAggregate> aggregates,
            int minSample
    ) {
        int totalSteps = def.stepCount();
        long[] reached = new long[totalSteps + 1];
        long[] quitHere = new long[totalSteps + 1];
        double[] avgSecs = new double[totalSteps + 1];
        long[] fastCounts = new long[totalSteps + 1];
        long[] medCounts = new long[totalSteps + 1];
        long[] slowCounts = new long[totalSteps + 1];
        long[] skippedCounts = new long[totalSteps + 1];

        for (int s = 1; s <= totalSteps; s++) {
            StepAggregate agg = aggregates.getOrDefault(s, StepAggregate.ZERO);
            reached[s] = agg.reached();
            quitHere[s] = agg.quitHere();
            avgSecs[s] = agg.timed() > 0 ? (double) agg.sumSecs() / agg.timed() : 0.0;
            fastCounts[s] = agg.fastCount();
            medCounts[s] = agg.medCount();
            slowCounts[s] = agg.slowCount();
            skippedCounts[s] = agg.skippedHere();
        }

        int bottleneckStep = -1;
        long maxLost = 0L;
        double maxDrop = 0.0;
        for (int s = 2; s <= totalSteps; s++) {
            long prev = reached[s - 1];
            if (prev < minSample) {
                continue;
            }
            long lost = Math.max(0L, prev - reached[s]);
            double drop = prev > 0 ? (lost * 100.0) / prev : 0.0;
            if (lost > maxLost || (lost == maxLost && lost > 0 && drop > maxDrop)) {
                maxLost = lost;
                maxDrop = drop;
                bottleneckStep = s;
            }
        }

        long started = totalSteps >= 1 ? reached[1] : 0L;
        long finished = totalSteps >= 1 ? reached[totalSteps] : 0L;
        double completionPct = started > 0 ? (finished * 100.0) / started : 0.0;

        List<StepReport> stepReports = new ArrayList<>(totalSteps);
        for (int s = 1; s <= totalSteps; s++) {
            StepDef stepDef = def.step(s);
            long r = reached[s];
            double fromStart = started > 0 ? (r * 100.0) / started : 0.0;
            double fromPrev;
            long lost;
            double drop;
            if (s == 1) {
                fromPrev = r > 0 ? 100.0 : 0.0;
                lost = 0L;
                drop = 0.0;
            } else {
                long prev = reached[s - 1];
                fromPrev = prev > 0 ? (r * 100.0) / prev : 0.0;
                lost = Math.max(0L, prev - r);
                drop = prev > 0 ? Math.max(0.0, 100.0 - fromPrev) : 0.0;
            }
            stepReports.add(new StepReport(
                    s,
                    stepDef != null ? stepDef.name() : ("Step " + s),
                    r,
                    fromStart,
                    fromPrev,
                    drop,
                    lost,
                    quitHere[s],
                    avgSecs[s],
                    s == bottleneckStep,
                    fastCounts[s],
                    medCounts[s],
                    slowCounts[s],
                    skippedCounts[s]
            ));
        }

        Insight insight = InsightRules.forFunnel(stepReports, started, bottleneckStep, minSample);
        return new FunnelReport(
                funnelFullName,
                def.name(),
                def.mode(),
                rangeDays,
                started,
                completionPct,
                bottleneckStep,
                stepReports,
                insight
        );
    }
}
