package com.ledat.funnel.model;

import org.bukkit.Material;

import java.util.List;
import java.util.stream.Collectors;

/**
 * Immutable definition of a tracked funnel.
 */
public record FunnelDef(
        String key,
        String name,
        FunnelMode mode,
        Material icon,
        List<StepDef> steps
) {
    public FunnelDef {
        if (key == null || key.isBlank()) {
            throw new IllegalArgumentException("Funnel key is required");
        }
        name = (name == null || name.isBlank()) ? key : name;
        mode = mode == null ? FunnelMode.ONBOARDING : mode;
        icon = icon == null ? Material.LADDER : icon;
        steps = steps == null ? List.of() : List.copyOf(steps);
    }

    public int stepCount() {
        return steps.size();
    }

    public StepDef step(int stepNumber) {
        if (stepNumber < 1 || stepNumber > steps.size()) {
            return null;
        }
        return steps.get(stepNumber - 1);
    }

    /**
     * Pipe-delimited step names stored in {@code fn_dict.meta} for Grafana queries.
     */
    public String stepsMeta() {
        return steps.stream()
                .map(s -> s.name().replace('|', '/'))
                .collect(Collectors.joining("|"));
    }
}
