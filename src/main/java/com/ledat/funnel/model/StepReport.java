package com.ledat.funnel.model;

/**
 * Computed metrics for a single step in a funnel report.
 */
public record StepReport(
        int step,
        String name,
        long reached,
        double fromStartPct,
        double fromPrevPct,
        double dropPct,
        long lost,
        long quitHere,
        double avgSeconds,
        boolean bottleneck,
        long fastCount,
        long medCount,
        long slowCount,
        long skippedHere
) {
    public StepReport(
            int step,
            String name,
            long reached,
            double fromStartPct,
            double fromPrevPct,
            double dropPct,
            long lost,
            long quitHere,
            double avgSeconds,
            boolean bottleneck
    ) {
        this(step, name, reached, fromStartPct, fromPrevPct, dropPct, lost, quitHere, avgSeconds, bottleneck, 0L, 0L, 0L, 0L);
    }

    public StepReport(
            int step,
            String name,
            long reached,
            double fromStartPct,
            double fromPrevPct,
            double dropPct,
            long lost,
            long quitHere,
            double avgSeconds,
            boolean bottleneck,
            long fastCount,
            long medCount,
            long slowCount
    ) {
        this(step, name, reached, fromStartPct, fromPrevPct, dropPct, lost, quitHere, avgSeconds, bottleneck, fastCount, medCount, slowCount, 0L);
    }

    public long timedTotal() {
        return fastCount + medCount + slowCount;
    }

    public double fastPct() {
        long t = timedTotal();
        return t > 0 ? (fastCount * 100.0) / t : 0.0;
    }

    public double medPct() {
        long t = timedTotal();
        return t > 0 ? (medCount * 100.0) / t : 0.0;
    }

    public double slowPct() {
        long t = timedTotal();
        return t > 0 ? (slowCount * 100.0) / t : 0.0;
    }
}
