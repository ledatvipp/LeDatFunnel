package com.ledat.funnel.model;

/**
 * Aggregated cohort retention and first-5-minute onboarding checklist metrics.
 */
public record CohortReport(
        long newPlayers,
        double d1Pct,
        long d1Cohort,
        double d3Pct,
        long d3Cohort,
        double d7Pct,
        long d7Cohort,
        double d14Pct,
        long d14Cohort,
        double d30Pct,
        long d30Cohort,
        double m5MovedPct,
        double m5EngagedPct,
        double m5CmdGuiPct,
        double m5DeathPct
) {
    public CohortReport(
            long newPlayers,
            double d1Pct,
            long d1Cohort,
            double d3Pct,
            long d3Cohort,
            double d7Pct,
            long d7Cohort,
            double m5MovedPct,
            double m5EngagedPct,
            double m5CmdGuiPct,
            double m5DeathPct
    ) {
        this(newPlayers, d1Pct, d1Cohort, d3Pct, d3Cohort, d7Pct, d7Cohort, 0.0, 0L, 0.0, 0L,
                m5MovedPct, m5EngagedPct, m5CmdGuiPct, m5DeathPct);
    }

    public static final CohortReport EMPTY = new CohortReport(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0);
}
