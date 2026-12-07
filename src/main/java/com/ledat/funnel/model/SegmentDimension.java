package com.ledat.funnel.model;

import java.util.List;
import java.util.Locale;

/**
 * Roblox-style segmentation dimensions aggregated compactly in {@code fn_segment_day}.
 */
public enum SegmentDimension {
    PLATFORM(0, "platform", "segment.dim.platform", List.of(0, 1)),
    MONETIZATION(1, "monetization", "segment.dim.monetization", List.of(0, 1, 2)),
    ACQUISITION(2, "acquisition", "segment.dim.acquisition", List.of(0, 1)),
    DISCORD(3, "discord", "segment.dim.discord", List.of(0, 1)),
    CHECKIN(4, "checkin", "segment.dim.checkin", List.of(0, 1, 2));

    private final int id;
    private final String cliName;
    private final String langKey;
    private final List<Integer> buckets;

    SegmentDimension(int id, String cliName, String langKey, List<Integer> buckets) {
        this.id = id;
        this.cliName = cliName;
        this.langKey = langKey;
        this.buckets = buckets;
    }

    public int id() {
        return id;
    }

    public String cliName() {
        return cliName;
    }

    public String langKey() {
        return langKey;
    }

    public List<Integer> buckets() {
        return buckets;
    }

    public String bucketLangKey(int bucket) {
        return switch (this) {
            case PLATFORM -> bucket == 1 ? "segment.bucket.platform.1" : "segment.bucket.platform.0";
            case MONETIZATION -> switch (bucket) {
                case 1 -> "segment.bucket.monetization.1";
                case 2 -> "segment.bucket.monetization.2";
                default -> "segment.bucket.monetization.0";
            };
            case ACQUISITION -> bucket == 1 ? "segment.bucket.acquisition.1" : "segment.bucket.acquisition.0";
            case DISCORD -> bucket == 1 ? "segment.bucket.discord.1" : "segment.bucket.discord.0";
            case CHECKIN -> switch (bucket) {
                case 1 -> "segment.bucket.checkin.1";
                case 2 -> "segment.bucket.checkin.2";
                default -> "segment.bucket.checkin.0";
            };
        };
    }

    public SegmentDimension next() {
        SegmentDimension[] all = values();
        return all[(ordinal() + 1) % all.length];
    }

    public static SegmentDimension fromId(int id) {
        for (SegmentDimension d : values()) {
            if (d.id == id) {
                return d;
            }
        }
        return PLATFORM;
    }

    public static SegmentDimension fromCli(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String clean = raw.trim().toLowerCase(Locale.ROOT);
        for (SegmentDimension d : values()) {
            if (d.cliName.equals(clean)) {
                return d;
            }
        }
        return null;
    }
}
