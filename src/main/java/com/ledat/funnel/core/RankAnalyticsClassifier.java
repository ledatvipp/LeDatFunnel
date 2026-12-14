package com.ledat.funnel.core;

import java.util.Collection;
import java.util.Locale;
import java.util.Set;

/**
 * Pure LuckPerms rank classifier, effective-group resolver, and Rank-menu funnel helpers.
 */
public final class RankAnalyticsClassifier {

    public enum RankCategory {
        FREE("free", "Mặc định (Free)"),
        VIP("vip", "Rank VIP / Trả phí"),
        MEDIA("media", "Creator / Media"),
        STAFF("staff", "Ban Quản Trị (Staff)");

        private final String id;
        private final String label;

        RankCategory(String id, String label) {
            this.id = id;
            this.label = label;
        }

        public String id() {
            return id;
        }

        public String label() {
            return label;
        }
    }

    public record GroupCandidate(String name, String displayName, int weight) {
    }

    private static final Set<String> FREE_GROUPS = Set.of(
            "default", "member", "player", "players", "newbie", "guest", "starter",
            "tanthu", "thanhvien", "nguoichoi", "nguoi_choi"
    );

    private RankAnalyticsClassifier() {
    }

    public static RankCategory classifyCategory(String groupName) {
        if (groupName == null || groupName.isBlank()) {
            return RankCategory.FREE;
        }
        String low = groupName.trim().toLowerCase(Locale.ROOT);
        if (FREE_GROUPS.contains(low)) {
            return RankCategory.FREE;
        }
        if (low.contains("admin")
                || low.contains("owner")
                || low.contains("staff")
                || low.contains("helper")
                || low.equals("mod")
                || low.startsWith("mod_")
                || low.endsWith("_mod")
                || low.contains("moderator")
                || low.contains("builder")
                || low.equals("dev")
                || low.startsWith("dev_")
                || low.contains("developer")
                || low.contains("manager")
                || low.contains("founder")
                || low.equals("op")
                || low.contains("operator")
                || low.contains("support")
                || low.contains("tmod")
                || low.contains("smod")
                || low.equals("qa")
                || low.contains("tester")) {
            return RankCategory.STAFF;
        }
        if (low.contains("media")
                || low.contains("youtuber")
                || low.contains("youtube")
                || low.equals("yt")
                || low.startsWith("yt_")
                || low.endsWith("_yt")
                || low.contains("tiktok")
                || low.contains("streamer")
                || low.contains("creator")
                || low.contains("partner")
                || low.equals("kol")) {
            return RankCategory.MEDIA;
        }
        return RankCategory.VIP;
    }

    /**
     * Picks the highest-weight rank group for a player from their inherited groups,
     * falling back to {@code primaryGroup} or {@code "default"}.
     */
    public static GroupCandidate selectEffectiveGroup(String primaryGroup, Collection<GroupCandidate> inheritedGroups) {
        String cleanPrimary = (primaryGroup == null || primaryGroup.isBlank())
                ? "default"
                : primaryGroup.trim().toLowerCase(Locale.ROOT);

        GroupCandidate best = null;
        if (inheritedGroups != null) {
            for (GroupCandidate c : inheritedGroups) {
                if (c == null || c.name() == null || c.name().isBlank()) {
                    continue;
                }
                if (best == null || isHigherPriority(c, best)) {
                    best = c;
                }
            }
        }
        if (best != null) {
            return best;
        }
        return new GroupCandidate(cleanPrimary, prettifyRankName(cleanPrimary), 0);
    }

    private static boolean isHigherPriority(GroupCandidate candidate, GroupCandidate current) {
        if (candidate.weight() != current.weight()) {
            return candidate.weight() > current.weight();
        }
        RankCategory candCat = classifyCategory(candidate.name());
        RankCategory currCat = classifyCategory(current.name());
        if (candCat != currCat) {
            if (currCat == RankCategory.FREE) {
                return true;
            }
            if (candCat == RankCategory.FREE) {
                return false;
            }
        }
        boolean candDefault = "default".equalsIgnoreCase(candidate.name());
        boolean currDefault = "default".equalsIgnoreCase(current.name());
        return !candDefault && currDefault;
    }

    public static boolean isRankMenuName(String menuName) {
        if (menuName == null || menuName.isBlank()) {
            return false;
        }
        String low = FeatureRegistry.sanitizeKey(menuName);
        return low.equals("rank")
                || low.equals("ranks")
                || low.equals("vip")
                || low.contains("rank_")
                || low.contains("_rank")
                || low.contains("muarank")
                || low.contains("nangrank")
                || low.contains("rankup")
                || low.contains("quyenloi")
                || low.contains("quyen_loi")
                || low.contains("vip_")
                || low.contains("_vip")
                || low.contains("goi_vip");
    }

    public static boolean isRankCommand(String commandLabel) {
        if (commandLabel == null || commandLabel.isBlank()) {
            return false;
        }
        String low = commandLabel.trim().toLowerCase(Locale.ROOT);
        return low.equals("rank")
                || low.equals("ranks")
                || low.equals("vip")
                || low.equals("nangrank")
                || low.equals("muarank")
                || low.equals("rankup")
                || low.equals("quyenloi")
                || low.equals("buyrank");
    }

    public static String prettifyRankName(String groupName) {
        if (groupName == null || groupName.isBlank() || "default".equalsIgnoreCase(groupName.trim())) {
            return "Mặc định (Free)";
        }
        String raw = groupName.trim();
        if (raw.length() <= 5 && raw.toUpperCase(Locale.ROOT).startsWith("MVP")) {
            return raw.toUpperCase(Locale.ROOT);
        }
        if (raw.toLowerCase(Locale.ROOT).startsWith("vip")) {
            return "VIP" + (raw.length() > 3 ? " " + raw.substring(3).replace('_', ' ').trim().toUpperCase(Locale.ROOT) : "");
        }
        String[] parts = raw.split("[_-]+");
        StringBuilder sb = new StringBuilder();
        for (String p : parts) {
            if (p.isEmpty()) continue;
            if (!sb.isEmpty()) sb.append(' ');
            sb.append(Character.toUpperCase(p.charAt(0)));
            if (p.length() > 1) sb.append(p.substring(1));
        }
        return sb.toString();
    }

    /**
     * Compact deterministic JSON stored in {@code fn_dict.meta} for {@code lp_group:<group>}.
     */
    public static String buildRankDictMeta(
            String groupSlug,
            String displayName,
            int weight,
            RankCategory category,
            long priceXu
    ) {
        String cleanSlug = FeatureRegistry.sanitizeKey(groupSlug);
        String strippedDisplay = MenuEconCatalog.stripColors(displayName);
        String friendly = (!strippedDisplay.isBlank() && !"default".equalsIgnoreCase(strippedDisplay))
                ? strippedDisplay
                : prettifyRankName(cleanSlug);
        String label = "Rank: " + friendly;
        if (label.length() > 56) {
            label = label.substring(0, 56).trim();
        }
        StringBuilder sb = new StringBuilder(128);
        sb.append("{\"v\":1,\"t\":\"rank\"");
        sb.append(",\"g\":\"");
        escapeJson(sb, cleanSlug);
        sb.append("\",\"n\":\"");
        escapeJson(sb, label);
        sb.append("\",\"w\":").append(weight);
        sb.append(",\"cat\":\"").append(category.id()).append('"');
        if (priceXu > 0L) {
            sb.append(",\"p\":").append(priceXu);
        }
        sb.append('}');
        return sb.toString();
    }

    private static void escapeJson(StringBuilder sb, String s) {
        if (s == null) return;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '"' || c == '\\') {
                sb.append('\\').append(c);
            } else if (c >= 0x20) {
                sb.append(c);
            }
        }
    }
}
