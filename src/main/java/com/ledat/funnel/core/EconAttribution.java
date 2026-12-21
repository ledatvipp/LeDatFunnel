package com.ledat.funnel.core;

import com.ledat.funnel.model.EconFlowKind;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Pure, low-overhead attribution engine for PlayerPoints earn/spend/P2P sources.
 *
 * <p>Combines short-lived console/menu hints (e.g. {@code /p give} executed by Crates/zMenu/DeluxeMenus/Topup)
 * with {@link StackWalker} package classification when direct API calls fire {@code PlayerPointsChangeEvent}.</p>
 */
public final class EconAttribution {

    public static final String ACTIVE_MINUTES_KEY = "__active_mins";
    private static final long HINT_TTL_MS = 2_500L;
    private static final int MAX_PENDING_HINTS = 256;

    public record PendingHint(String sourceKey, String displayName, EconFlowKind overrideKind, long expiresAtMs) {
    }

    public record ResolvedEcon(String sourceKey, String displayName, EconFlowKind kind) {
    }

    private record PrefixRule(String prefix, String tag, String displayName) {
    }

    private static final List<PrefixRule> STACK_RULES = List.of(
            new PrefixRule("org.ledat.leDatChuyenXuBackend.", "topup:chuyenxu", "Nạp xu (Chuyển Xu)"),
            new PrefixRule("org.ledat.leDatChuyenXuLobby.", "topup:chuyenxu", "Nạp xu (Chuyển Xu)"),
            new PrefixRule("com.ledata.autotopupbanking.", "topup:banking", "Nạp xu (Banking)"),
            new PrefixRule("fr.maxlego08.menu.", "zmenu", "zMenu"),
            new PrefixRule("com.extendedclip.deluxemenus.", "deluxemenus", "DeluxeMenus"),
            new PrefixRule("com.kamenu.", "kamenu", "KAMenu"),
            new PrefixRule("io.github.katacr.", "kamenu", "KAMenu"),
            new PrefixRule("me.katacr.", "kamenu", "KAMenu"),
            new PrefixRule("dev.katacr.", "kamenu", "KAMenu"),
            new PrefixRule("vn.katacr.", "kamenu", "KAMenu"),
            new PrefixRule("org.ledat.kamenu.", "kamenu", "KAMenu"),
            new PrefixRule("org.ledat.leDatShop.", "shop:ledatshop", "LeDatShop"),
            new PrefixRule("net.brcdev.shopgui.", "shop:shopguiplus", "ShopGUIPlus"),
            new PrefixRule("dev.ledat.store.", "shop:ledatstore", "LeDatStore"),
            new PrefixRule("vn.ledat.blackmarket.", "shop:blackmarket", "Chợ Đen (BlackMarket)"),
            new PrefixRule("com.artillexstudios.axauctions.", "auctions:axauctions", "Đấu giá AxAuctions"),
            new PrefixRule("org.ledat.auctions.", "auctions:ledatauctions", "Đấu giá LeDatAuctions"),
            new PrefixRule("com.artillexstudios.axtrade.", "trade:axtrade", "Giao dịch AxTrade"),
            new PrefixRule("vn.ledat.quests.", "quests", "Nhiệm vụ LeDatQuests"),
            new PrefixRule("vn.ledat.battlepass.", "battlepass", "BattlePass"),
            new PrefixRule("su.nightexpress.excellentcrates.", "crates", "Mở hòm Crates"),
            new PrefixRule("com.turtlegiftcode.", "giftcode", "GiftCode"),
            new PrefixRule("dev.ledat.vote.", "vote", "Vote Server"),
            new PrefixRule("vn.ledat.kits.", "kits", "Nhận Kit"),
            new PrefixRule("vn.ledat.superafk.", "afk", "AFK Rewards"),
            new PrefixRule("vn.ledat.islandssb.", "islandssb", "Tiến trình Đảo"),
            new PrefixRule("vn.ledat.island.", "island", "Đảo Skyblock"),
            new PrefixRule("org.tutien.", "tutien", "Tu Tiên Core"),
            new PrefixRule("vn.ledat.rng.", "skyrng", "SkyRNG"),
            new PrefixRule("dev.boxmine.", "boxmine", "BoxMine"),
            new PrefixRule("dev.duxg.boxminecore.", "boxmine", "BoxMine Core"),
            new PrefixRule("org.nexus.leDatOrder.", "order:ledatorder", "Đặt hàng LeDatOrder"),
            new PrefixRule("org.ledat.leDatCrates.", "crates", "Mở hòm Crates"),
            new PrefixRule("com.turtle.battlepass.", "battlepass", "BattlePass"),
            new PrefixRule("vn.turtleearth.turtlepass.", "battlepass", "BattlePass"),
            new PrefixRule("com.boxmine.mocnap.", "topup:mocnap", "Mốc Nạp BoxMine"),
            new PrefixRule("com.dex.genshop.", "shop:genshop", "GenShop (GenPvP)"),
            new PrefixRule("com.dex.gencore.", "gencore", "GenCore (GenPvP)"),
            new PrefixRule("vn.ledat.pickaxe.", "pickaxe", "Nâng cấp Cúp (LeDatPickaxe)"),
            new PrefixRule("vn.ledat.theforge.", "theforge", "Rèn đồ (LeDatTheForge)"),
            new PrefixRule("org.ledat.vyLonGen.", "vylongen", "Máy tạo VyLonGen"),
            new PrefixRule("com.artillexstudios.axafkzone.", "afk", "AFK Rewards"),
            new PrefixRule("org.ledat.plugin.practice.", "practice", "Practice / FFA"),
            new PrefixRule("org.ledat.plugin.cosmetic.", "cosmetics", "Mỹ phẩm (LeDatCosmetics)"),
            new PrefixRule("org.sieunhanngao.leDatLottery.", "lottery", "Xổ số (LeDatLottery)"),
            new PrefixRule("vn.ledat.recombobulator.", "recombobulator", "Nâng bậc (LeDatRecombobulator)"),
            new PrefixRule("com.ledat.packmenu.", "packmenu", "Gói quà (LeDatPackMenu)"),
            new PrefixRule("me.ledat.bundle.", "bundle", "Gói vật phẩm (LeDatBundle)"),
            new PrefixRule("org.ledat.leDatRunes.", "runes", "Cổ ngữ (LeDatRunes)"),
            new PrefixRule("vn.ledat.skyfreeruby.", "skyfree_ruby", "Cửa hàng Ruby (SkyFree)"),
            new PrefixRule("org.ledat.leDatTinDung.", "tindung", "Tín dụng (LeDatTinDung)"),
            new PrefixRule("org.ledat.leDatWorldBoss.", "worldboss", "Boss Thế Giới"),
            new PrefixRule("dev.anhcraft.timedmmoitems.", "timed_mmoitems", "Trang bị MMO có hạn"),
            new PrefixRule("net.Indyuce.mmoitems.", "mmoitems", "Trang bị MMOItems"),
            new PrefixRule("com.nexomc.nexo.", "nexo", "Vật phẩm Nexo"),
            new PrefixRule("io.lumine.mythic.", "mythicmobs", "Boss MythicMobs"),
            new PrefixRule("dev.aurelium.auraskills.", "auraskills", "Kỹ năng AuraSkills"),
            new PrefixRule("com.artillexstudios.axvaults.", "axvaults", "Kho đồ AxVaults"),
            new PrefixRule("com.badbones69.crazyenvoys.", "crazyenvoys", "Sự kiện Envoy")
    );

    private static final Map<String, Integer> FIXED_SLOTS = Map.ofEntries(
            Map.entry("topup:chuyenxu", 0),
            Map.entry("topup:banking", 1),
            Map.entry("p2p:send", 2),
            Map.entry("p2p:receive", 3),
            Map.entry("crates", 4),
            Map.entry("quests", 5),
            Map.entry("battlepass", 6),
            Map.entry("giftcode", 7),
            Map.entry("vote", 8),
            Map.entry("kits", 9),
            Map.entry("afk", 10),
            Map.entry("zmenu", 11),
            Map.entry("deluxemenus", 12),
            Map.entry("shop:ledatshop", 13),
            Map.entry("shop:shopguiplus", 14),
            Map.entry("shop:ledatstore", 15),
            Map.entry("shop:blackmarket", 16),
            Map.entry("auctions:axauctions", 17),
            Map.entry("auctions:ledatauctions", 18),
            Map.entry("trade:axtrade", 19),
            Map.entry("console:p_give", 20),
            Map.entry("console:p_take", 21),
            Map.entry("console:p_set", 22),
            Map.entry("plugin:other_earn", 23),
            Map.entry("plugin:other_spend", 24),
            Map.entry("kamenu", 25),
            Map.entry("gui", 26),
            Map.entry("p2p:axauctions_buy", 27),
            Map.entry("p2p:axauctions_sell", 28),
            Map.entry("p2p:ledatauctions_buy", 29),
            Map.entry("p2p:ledatauctions_sell", 30),
            Map.entry("p2p:trade_send", 31),
            Map.entry("p2p:trade_receive", 31)
    );

    private static final Map<String, String> TAG_LABELS = Map.ofEntries(
            Map.entry("topup:chuyenxu", "Nạp xu (Chuyển Xu)"),
            Map.entry("topup:banking", "Nạp xu (Banking)"),
            Map.entry("topup:card", "Nạp xu (Thẻ cào)"),
            Map.entry("p2p:send", "Chuyển xu (/p pay)"),
            Map.entry("p2p:receive", "Nhận xu (/p pay)"),
            Map.entry("p2p:axauctions_buy", "Mua đồ AxAuctions (P2P)"),
            Map.entry("p2p:axauctions_sell", "Bán đồ nhận Xu AxAuctions (P2P)"),
            Map.entry("p2p:ledatauctions_buy", "Mua đồ LeDatAuctions (P2P)"),
            Map.entry("p2p:ledatauctions_sell", "Bán đồ nhận Xu LeDatAuctions (P2P)"),
            Map.entry("p2p:trade_send", "Giao dịch Trade - Trả Xu (P2P)"),
            Map.entry("p2p:trade_receive", "Giao dịch Trade - Nhận Xu (P2P)"),
            Map.entry("crates", "Mở hòm Crates"),
            Map.entry("quests", "Nhiệm vụ"),
            Map.entry("battlepass", "BattlePass"),
            Map.entry("giftcode", "GiftCode"),
            Map.entry("vote", "Vote Server"),
            Map.entry("kits", "Nhận Kit"),
            Map.entry("afk", "AFK Rewards"),
            Map.entry("zmenu", "Shop / Menu zMenu"),
            Map.entry("deluxemenus", "Shop / Menu DeluxeMenus"),
            Map.entry("kamenu", "Shop / Menu KAMenu"),
            Map.entry("gui", "GUI Custom"),
            Map.entry("shop:ledatshop", "LeDatShop"),
            Map.entry("shop:shopguiplus", "ShopGUIPlus"),
            Map.entry("shop:ledatstore", "LeDatStore"),
            Map.entry("shop:blackmarket", "Chợ Đen (BlackMarket)"),
            Map.entry("auctions:axauctions", "Đấu giá AxAuctions"),
            Map.entry("auctions:ledatauctions", "Đấu giá LeDatAuctions"),
            Map.entry("trade:axtrade", "Giao dịch AxTrade"),
            Map.entry("console:p_give", "Lệnh /p give (Free/Console)"),
            Map.entry("console:p_take", "Lệnh /p take (Tiêu xu)"),
            Map.entry("console:p_set", "Lệnh /p set"),
            Map.entry("plugin:other_earn", "Plugin khác (+Xu)"),
            Map.entry("plugin:other_spend", "Plugin khác (-Xu)"),
            Map.entry("order:ledatorder", "Đặt hàng LeDatOrder"),
            Map.entry("topup:mocnap", "Mốc Nạp BoxMine"),
            Map.entry("shop:genshop", "GenShop (GenPvP)"),
            Map.entry("gencore", "GenCore (GenPvP)"),
            Map.entry("pickaxe", "Nâng cấp Cúp (LeDatPickaxe)"),
            Map.entry("theforge", "Rèn đồ (LeDatTheForge)"),
            Map.entry("vylongen", "Máy tạo VyLonGen"),
            Map.entry("practice", "Practice / FFA"),
            Map.entry("cosmetics", "Mỹ phẩm (LeDatCosmetics)"),
            Map.entry("lottery", "Xổ số (LeDatLottery)"),
            Map.entry("recombobulator", "Nâng bậc (LeDatRecombobulator)"),
            Map.entry("packmenu", "Gói quà (LeDatPackMenu)"),
            Map.entry("bundle", "Gói vật phẩm (LeDatBundle)"),
            Map.entry("runes", "Cổ ngữ (LeDatRunes)"),
            Map.entry("skyfree_ruby", "Cửa hàng Ruby (SkyFree)"),
            Map.entry("tindung", "Tín dụng (LeDatTinDung)"),
            Map.entry("worldboss", "Boss Thế Giới"),
            Map.entry("timed_mmoitems", "Trang bị MMO có hạn"),
            Map.entry("mmoitems", "Trang bị MMOItems"),
            Map.entry("nexo", "Vật phẩm Nexo"),
            Map.entry("mythicmobs", "Boss MythicMobs"),
            Map.entry("auraskills", "Kỹ năng AuraSkills"),
            Map.entry("axvaults", "Kho đồ AxVaults"),
            Map.entry("crazyenvoys", "Sự kiện Envoy")
    );

    private final ConcurrentHashMap<String, PendingHint> pendingHints = new ConcurrentHashMap<>();

    /**
     * Classifies a fully-qualified class name from {@link StackWalker} into a compact plugin tag.
     */
    public static String classifyStackClass(String className) {
        if (className == null || className.isBlank()) {
            return null;
        }
        for (PrefixRule rule : STACK_RULES) {
            if (className.startsWith(rule.prefix())) {
                return rule.tag();
            }
        }
        return null;
    }

    /**
     * Records a short-lived attribution hint from a console {@code /p give|take|set} command.
     */
    public void recordCommandHint(
            String rawCommand,
            String stackTag,
            java.util.function.Function<String, String> recentMenuLookup,
            long nowMs
    ) {
        if (rawCommand == null || rawCommand.isBlank()) {
            return;
        }
        String trimmed = rawCommand.trim();
        if (trimmed.startsWith("/")) {
            trimmed = trimmed.substring(1);
        }
        String[] parts = trimmed.split("\\s+");
        if (parts.length < 3) {
            return;
        }
        String root = parts[0].toLowerCase(Locale.ROOT);
        int colon = root.indexOf(':');
        if (colon >= 0 && colon + 1 < root.length()) {
            root = root.substring(colon + 1);
        }
        if (!root.equals("p") && !root.equals("points") && !root.equals("playerpoints")) {
            return;
        }
        String action = parts[1].toLowerCase(Locale.ROOT);
        if (!action.equals("give") && !action.equals("take") && !action.equals("set")) {
            return;
        }
        String targetLower = parts[2].toLowerCase(Locale.ROOT);
        if (targetLower.isBlank()) {
            return;
        }

        String resolvedTag = stackTag;
        String recent = recentMenuLookup != null ? recentMenuLookup.apply(targetLower) : null;
        String safeRecent = (recent != null && !recent.isBlank() && !isNonEconContext(recent)) ? recent : null;
        if ((resolvedTag == null || resolvedTag.isBlank()) && safeRecent != null) {
            resolvedTag = safeRecent;
        }
        if (resolvedTag == null || resolvedTag.isBlank()) {
            resolvedTag = switch (action) {
                case "give" -> "console:p_give";
                case "take" -> "console:p_take";
                default -> "console:p_set";
            };
        }
        String cleanKey = FeatureRegistry.sanitizeKey(resolvedTag);
        String label = defaultDisplayName(cleanKey);
        EconFlowKind override = action.equals("take") ? EconFlowKind.SPEND : null;

        if (pendingHints.size() >= MAX_PENDING_HINTS) {
            pendingHints.entrySet().removeIf(e -> e.getValue().expiresAtMs() < nowMs);
            if (pendingHints.size() >= MAX_PENDING_HINTS) {
                pendingHints.clear();
            }
        }
        pendingHints.put(targetLower, new PendingHint(cleanKey, label, override, nowMs + HINT_TTL_MS));
    }

    /**
     * Resolves the final source key, friendly display name, and flow kind for a PlayerPoints delta.
     */
    public ResolvedEcon resolve(
            String playerNameLower,
            int change,
            String txTypeName,
            String stackTag,
            String recentContext,
            Set<String> paidSources,
            long nowMs
    ) {
        String txUpper = txTypeName == null ? "" : txTypeName.toUpperCase(Locale.ROOT);
        if ("PAY_SENDER".equals(txUpper) || "PAY_RECEIVER".equals(txUpper)) {
            boolean sender = "PAY_SENDER".equals(txUpper) || change < 0;
            String key = sender ? "p2p:send" : "p2p:receive";
            return new ResolvedEcon(key, defaultDisplayName(key), EconFlowKind.P2P_TRANSFER);
        }

        PendingHint hint = playerNameLower == null ? null : pendingHints.remove(playerNameLower);
        if (hint != null && hint.expiresAtMs() < nowMs) {
            hint = null;
        }

        String chosenTag;
        EconFlowKind kind;
        if (change < 0) {
            kind = EconFlowKind.SPEND;
        } else if (hint != null && hint.overrideKind() != null) {
            kind = hint.overrideKind();
        } else {
            kind = EconFlowKind.EARN_FREE;
        }

        String safeRecent = (recentContext != null && !recentContext.isBlank() && !isNonEconContext(recentContext))
                ? recentContext
                : null;
        if (hint != null) {
            chosenTag = hint.sourceKey();
        } else if (stackTag != null && !stackTag.isBlank()) {
            chosenTag = FeatureRegistry.sanitizeKey(stackTag);
        } else if (safeRecent != null) {
            chosenTag = FeatureRegistry.sanitizeKey(safeRecent);
        } else {
            chosenTag = change >= 0 ? "plugin:other_earn" : "plugin:other_spend";
        }

        // Enrich generic zmenu / deluxemenus / kamenu / gui stack frames with exact menu name if open recently
        if (("zmenu".equals(chosenTag) || "deluxemenus".equals(chosenTag)
                || "kamenu".equals(chosenTag) || "gui".equals(chosenTag))
                && safeRecent != null
                && (safeRecent.startsWith("zmenu:")
                || safeRecent.startsWith("dm:")
                || safeRecent.startsWith("kamenu:")
                || safeRecent.startsWith("gui:"))) {
            chosenTag = FeatureRegistry.sanitizeKey(safeRecent);
        }

        // Normalize P2P auction & player-trade sources into clean P2P_TRANSFER buckets
        // so player-to-player exchanges never inflate server spend sinks or free earn faucets.
        String p2pNormalized = normalizeP2pKey(chosenTag, change);
        if (p2pNormalized != null) {
            return new ResolvedEcon(p2pNormalized, defaultDisplayName(p2pNormalized), EconFlowKind.P2P_TRANSFER);
        }

        if (kind == EconFlowKind.EARN_FREE && isPaidSource(chosenTag, paidSources)) {
            kind = EconFlowKind.EARN_PAID;
        }

        return new ResolvedEcon(chosenTag, defaultDisplayName(chosenTag), kind);
    }

    /**
     * Maps auction and player-trade keys into canonical P2P transfer keys (without noisy GUI item suffixes).
     */
    public static String normalizeP2pKey(String sourceKey, int change) {
        if (sourceKey == null || sourceKey.isBlank()) {
            return null;
        }
        String low = sourceKey.trim().toLowerCase(Locale.ROOT);
        if (low.startsWith("auctions:axauctions")
                || "auctions:purchase".equals(low)
                || "auctions:sell".equals(low)
                || "p2p:axauctions_buy".equals(low)
                || "p2p:axauctions_sell".equals(low)
                || low.startsWith("gui:auctionmenuholder")
                || low.startsWith("gui:axauctions")) {
            return change < 0 ? "p2p:axauctions_buy" : "p2p:axauctions_sell";
        }
        if (low.startsWith("auctions:ledatauctions")
                || "p2p:ledatauctions_buy".equals(low)
                || "p2p:ledatauctions_sell".equals(low)) {
            return change < 0 ? "p2p:ledatauctions_buy" : "p2p:ledatauctions_sell";
        }
        if (low.startsWith("trade:")
                || "p2p:trade_send".equals(low)
                || "p2p:trade_receive".equals(low)) {
            return change < 0 ? "p2p:trade_send" : "p2p:trade_receive";
        }
        return null;
    }

    public static boolean isNonEconContext(String contextTag) {
        if (contextTag == null || contextTag.isBlank()) {
            return true;
        }
        String low = contextTag.trim().toLowerCase(Locale.ROOT);
        return low.startsWith("stalled_")
                || low.startsWith("world:")
                || low.startsWith("rp_fail")
                || low.startsWith("death_loop_")
                || low.startsWith("kick:")
                || low.startsWith("bounce_")
                || low.startsWith("switch:")
                || low.startsWith("lobby_pick:")
                || low.startsWith("quit_after")
                || low.startsWith("onboard_")
                || low.startsWith("tutorial:");
    }

    public static boolean isPaidSource(String cleanKey, Set<String> paidSources) {
        if (cleanKey == null || paidSources == null || paidSources.isEmpty()) {
            return false;
        }
        if (paidSources.contains(cleanKey)) {
            return true;
        }
        for (String prefix : paidSources) {
            if (!prefix.isBlank() && (cleanKey.equals(prefix) || cleanKey.startsWith(prefix + ":"))) {
                return true;
            }
        }
        return false;
    }

    public static int bitSlot(String sourceKey) {
        String clean = FeatureRegistry.sanitizeKey(sourceKey);
        Integer fixed = FIXED_SLOTS.get(clean);
        if (fixed != null) {
            return fixed;
        }
        return 32 + Math.floorMod(clean.hashCode(), 32);
    }

    public static String defaultDisplayName(String sourceKey) {
        if (ACTIVE_MINUTES_KEY.equals(sourceKey)) {
            return "Active Minutes";
        }
        String clean = FeatureRegistry.sanitizeKey(sourceKey);
        String known = TAG_LABELS.get(clean);
        if (known != null) {
            return known;
        }
        if (clean.startsWith("lp_rank:")) {
            return "Rank LuckPerms: " + clean.substring("lp_rank:".length());
        }
        if (clean.startsWith("lp_gift:")) {
            return "Xu theo Rank: " + clean.substring("lp_gift:".length());
        }
        if (clean.startsWith("zmenu:")) {
            return "[zMenu] " + clean.substring("zmenu:".length());
        }
        if (clean.startsWith("dm:")) {
            return "[DeluxeMenus] " + clean.substring("dm:".length());
        }
        if (clean.startsWith("kamenu:")) {
            return "[KAMenu] " + clean.substring("kamenu:".length());
        }
        if (clean.startsWith("gui:")) {
            return "[GUI] " + clean.substring("gui:".length());
        }
        if (clean.startsWith("npc:")) {
            return "NPC: " + clean.substring("npc:".length());
        }
        if (clean.startsWith("topup:")) {
            return "Nạp xu: " + clean.substring("topup:".length());
        }
        return clean;
    }
}
