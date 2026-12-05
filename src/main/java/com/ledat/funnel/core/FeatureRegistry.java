package com.ledat.funnel.core;

import java.util.Locale;
import java.util.Map;

/**
 * Deterministic 64-bit slot registry and key sanitizer for daily unique-user feature/friction dedup inside PDC v2.
 *
 * <p>Slots 0..31 are reserved for built-in core features and frictions so they never collide with one another;
 * dynamic keys hash deterministically into slots 32..63.</p>
 */
public final class FeatureRegistry {

    public static final String UNKNOWN_CMD_PREFIX = "friction:unknown_cmd:";

    private static final Map<String, Integer> FIXED_SLOTS = Map.ofEntries(
            Map.entry("crates", 0),
            Map.entry("quests", 1),
            Map.entry("battlepass", 2),
            Map.entry("stages", 3),
            Map.entry("dungeon206", 4),
            Map.entry("fancynpcs", 5),
            Map.entry("skyblock_island", 6),
            Map.entry("skyblock_upgrade", 7),
            Map.entry("skyblock_mission", 8),
            Map.entry("tutien_realm", 9),
            Map.entry("tutien_rebirth", 10),
            Map.entry("tutien_skill", 11),
            Map.entry("tutien_temper", 12),
            Map.entry("tutien_encounter", 13),
            Map.entry("boxmine_mine", 14),
            Map.entry("boxmine_pet", 15),
            Map.entry("boxmine_electric", 16),
            Map.entry("authme_register", 17),
            Map.entry("authme_login", 18),
            Map.entry("friction:authme_fail", 19),
            Map.entry("friction:rp_fail", 20),
            Map.entry("friction:bm_recover", 21),
            Map.entry("friction:stage_fail", 22),
            Map.entry("friction:dungeon_abort", 23),
            Map.entry("friction:unknown_cmd", 24)
    );

    private static final Map<String, String> DEFAULT_LABELS = Map.ofEntries(
            Map.entry("crates", "Mở hòm Crates"),
            Map.entry("quests", "Nhiệm vụ"),
            Map.entry("battlepass", "BattlePass"),
            Map.entry("stages", "Vượt ải (Stages)"),
            Map.entry("dungeon206", "Phó bản (Dungeon206)"),
            Map.entry("fancynpcs", "Tương tác NPC"),
            Map.entry("skyblock_island", "Tạo đảo Skyblock"),
            Map.entry("skyblock_upgrade", "Nâng cấp đảo Skyblock"),
            Map.entry("skyblock_mission", "Nhiệm vụ đảo Skyblock"),
            Map.entry("tutien_realm", "Đột phá cảnh giới"),
            Map.entry("tutien_rebirth", "Chuyển sinh Tu Tiên"),
            Map.entry("tutien_skill", "Kỹ năng môn phái"),
            Map.entry("tutien_temper", "Tôi luyện linh căn"),
            Map.entry("tutien_encounter", "Kỳ ngộ Tu Tiên"),
            Map.entry("boxmine_mine", "Đào BoxMine"),
            Map.entry("boxmine_pet", "Bắt Pet BoxMine"),
            Map.entry("boxmine_electric", "Đặt khối điện BoxMine"),
            Map.entry("authme_register", "Đăng ký AuthMe"),
            Map.entry("authme_login", "Đăng nhập AuthMe"),
            Map.entry("friction:authme_fail", "Sai mật khẩu AuthMe"),
            Map.entry("friction:rp_fail", "Lỗi tải Resource Pack"),
            Map.entry("friction:bm_recover", "Kẹt quest BoxMine (Recover)"),
            Map.entry("friction:stage_fail", "Thất bại ải Stages"),
            Map.entry("friction:dungeon_abort", "Hủy / thua phó bản"),
            Map.entry("friction:unknown_cmd", "Gõ sai lệnh")
    );

    private FeatureRegistry() {
    }

    /**
     * Normalizes an arbitrary feature or friction key to {@code [a-z0-9_:-]}, max 48 chars.
     */
    public static String sanitizeKey(String raw) {
        if (raw == null) {
            return "unknown";
        }
        String lower = raw.trim().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_:-]+", "_");
        while (lower.startsWith("_")) {
            lower = lower.substring(1);
        }
        while (lower.endsWith("_")) {
            lower = lower.substring(0, lower.length() - 1);
        }
        if (lower.isEmpty()) {
            return "unknown";
        }
        return lower.length() <= 48 ? lower : lower.substring(0, 48);
    }

    /**
     * Returns a deterministic PDC bit index in {@code [0, 63]} for daily unique-user deduplication.
     */
    public static int bitSlot(String featureKey) {
        String clean = sanitizeKey(featureKey);
        Integer fixed = FIXED_SLOTS.get(clean);
        if (fixed != null) {
            return fixed;
        }
        if (clean.startsWith("friction:stage_fail:")) {
            return 22;
        }
        if (clean.startsWith("friction:dungeon_abort:")) {
            return 23;
        }
        if (clean.startsWith(UNKNOWN_CMD_PREFIX)) {
            return 24;
        }
        return 32 + Math.floorMod(clean.hashCode(), 32);
    }

    public static String defaultDisplayName(String featureKey) {
        String clean = sanitizeKey(featureKey);
        String label = DEFAULT_LABELS.get(clean);
        if (label != null) {
            return label;
        }
        if (clean.startsWith(UNKNOWN_CMD_PREFIX)) {
            return "Lệnh lỗi: /" + clean.substring(UNKNOWN_CMD_PREFIX.length());
        }
        return clean;
    }

    public static boolean isUnknownCommandKey(String featureFullName) {
        if (featureFullName == null) {
            return false;
        }
        int colon = featureFullName.indexOf(':');
        String local = colon >= 0 && colon + 1 < featureFullName.length()
                ? featureFullName.substring(colon + 1)
                : featureFullName;
        return local.startsWith(UNKNOWN_CMD_PREFIX);
    }
}
