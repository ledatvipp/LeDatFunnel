package com.ledat.funnel.model;

import java.util.List;

/**
 * Immutable definition of a single step inside a funnel.
 */
public record StepDef(
        int step,
        String name,
        TriggerType trigger,
        String world,
        List<String> commands,
        int playtimeMinutes,
        String npcName
) {
    public StepDef(
            int step,
            String name,
            TriggerType trigger,
            String world,
            List<String> commands,
            int playtimeMinutes
    ) {
        this(step, name, trigger, world, commands, playtimeMinutes, "");
    }

    public StepDef {
        if (step < 1 || step > 250) {
            throw new IllegalArgumentException("Step must be in 1..250, got " + step);
        }
        name = name == null ? ("Step " + step) : name;
        world = world == null ? "" : world;
        commands = commands == null ? List.of() : List.copyOf(commands);
        playtimeMinutes = Math.max(0, playtimeMinutes);
        npcName = npcName == null ? "" : npcName.trim();
    }
}
