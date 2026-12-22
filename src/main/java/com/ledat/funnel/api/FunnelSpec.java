package com.ledat.funnel.api;

import org.bukkit.Material;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Immutable, validated definition of a funnel supplied by another plugin.
 *
 * <pre>{@code
 * FunnelSpec spec = FunnelSpec.builder("dungeon_run")
 *         .name("Dungeon Run")
 *         .type(FunnelType.SESSION)
 *         .step("Enter")
 *         .step("Kill boss")
 *         .step("Claim reward")
 *         .build();
 * }</pre>
 */
public final class FunnelSpec {

    public static final int MAX_STEPS = 250;
    private static final Pattern KEY_PATTERN = Pattern.compile("[a-z0-9_]{1,48}");

    private final String key;
    private final String name;
    private final FunnelType type;
    private final Material icon;
    private final List<String> steps;

    private FunnelSpec(Builder builder) {
        this.key = builder.key;
        this.name = builder.name;
        this.type = builder.type;
        this.icon = builder.icon;
        this.steps = List.copyOf(builder.steps);
    }

    /**
     * @param key stable identifier matching {@code [a-z0-9_]{1,48}}; never derive it from player data
     * @throws IllegalArgumentException if the key is malformed
     */
    public static Builder builder(String key) {
        return new Builder(key);
    }

    public String key() {
        return key;
    }

    public String name() {
        return name;
    }

    public FunnelType type() {
        return type;
    }

    public Material icon() {
        return icon;
    }

    /** Step names in order; step number {@code n} is at index {@code n - 1}. */
    public List<String> steps() {
        return steps;
    }

    public static final class Builder {

        private final String key;
        private final List<String> steps = new ArrayList<>();
        private String name;
        private FunnelType type = FunnelType.SESSION;
        private Material icon = Material.LADDER;

        private Builder(String key) {
            if (key == null || !KEY_PATTERN.matcher(key).matches()) {
                throw new IllegalArgumentException("Funnel key must match [a-z0-9_]{1,48}, got: " + key);
            }
            this.key = key;
            this.name = key;
        }

        /** Display name shown in the dashboard; defaults to the key. */
        public Builder name(String name) {
            this.name = requireText(name, "name");
            return this;
        }

        /** Defaults to {@link FunnelType#SESSION}. */
        public Builder type(FunnelType type) {
            if (type == null) {
                throw new IllegalArgumentException("type is required");
            }
            this.type = type;
            return this;
        }

        /** Dashboard icon; defaults to {@link Material#LADDER}. */
        public Builder icon(Material icon) {
            if (icon == null) {
                throw new IllegalArgumentException("icon is required");
            }
            this.icon = icon;
            return this;
        }

        /** Appends the next step. */
        public Builder step(String stepName) {
            if (steps.size() >= MAX_STEPS) {
                throw new IllegalArgumentException("A funnel supports at most " + MAX_STEPS + " steps");
            }
            steps.add(requireText(stepName, "step name"));
            return this;
        }

        /** @throws IllegalArgumentException if no step was added */
        public FunnelSpec build() {
            if (steps.isEmpty()) {
                throw new IllegalArgumentException("Funnel '" + key + "' needs at least 1 step");
            }
            return new FunnelSpec(this);
        }

        private static String requireText(String value, String what) {
            if (value == null || value.isBlank()) {
                throw new IllegalArgumentException(what + " must not be blank");
            }
            return value.trim();
        }
    }
}
