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
            Map.entry("friction:unknown_cmd", 24),
            Map.entry("zmenu", 25),
            Map.entry("deluxemenus", 26),
            Map.entry("shop", 27),
            Map.entry("trade", 28),
            Map.entry("auctions", 29),
            Map.entry("giftcode", 30),
            Map.entry("kits", 31)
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
            Map.entry("skyblock_bank", "Ngân hàng đảo Skyblock"),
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
            Map.entry("zmenu", "Mở menu zMenu"),
            Map.entry("deluxemenus", "Mở menu DeluxeMenus"),
            Map.entry("dm", "Mở menu DeluxeMenus"),
            Map.entry("kamenu", "Mở menu KAMenu"),
            Map.entry("gui", "Mở GUI Custom"),
            Map.entry("shop", "Mua/Bán Shop"),
            Map.entry("mmoupgrade", "Nâng/Ghép trang bị MMOUpgrade"),
            Map.entry("tutien_physique", "Roll Thể Chất (Tu Tiên)"),
            Map.entry("trade", "Giao dịch AxTrade"),
            Map.entry("auctions", "Đấu giá Auctions"),
            Map.entry("giftcode", "Nhập GiftCode"),
            Map.entry("kits", "Nhận Kit"),
            Map.entry("friction:authme_fail", "Sai mật khẩu AuthMe"),
            Map.entry("friction:rp_fail", "Lỗi tải Resource Pack"),
            Map.entry("friction:bm_recover", "Kẹt quest BoxMine (Recover)"),
            Map.entry("friction:stage_fail", "Thất bại ải Stages"),
            Map.entry("friction:dungeon_abort", "Hủy / thua phó bản"),
            Map.entry("friction:unknown_cmd", "Gõ sai lệnh"),
            Map.entry("friction:kit_fail", "Lỗi nhận Kit"),
            Map.entry("friction:kit_claim_fail", "Nhận Kit thất bại"),
            Map.entry("friction:trade_abort", "Hủy giao dịch AxTrade"),
            Map.entry("topup_open", "Mở menu Nạp (/topup)"),
            Map.entry("topup_paid", "Nạp thành công (Topup)"),
            Map.entry("topup_referral", "Liên kết giới thiệu Nạp"),
            Map.entry("topup_card", "Nạp thẻ cào (/topup)"),
            Map.entry("topup_coupon", "Áp dụng Coupon nạp xu"),
            Map.entry("topup_comeback", "Ưu đãi Comeback Topup"),
            Map.entry("topup_vip_tier", "Hạng VIP Topup"),
            Map.entry("chuyenxu", "Chuyển Xu (/chuyenxu)"),
            Map.entry("chuyenxu_gui_open", "Mở GUI Chuyển Xu"),
            Map.entry("chuyenxu_received", "Nhận Chuyển Xu vào cụm"),
            Map.entry("lobby_checkin", "Điểm danh (SignLobby)"),
            Map.entry("lobby_discord", "Liên kết Discord"),
            Map.entry("lobby_luckywheel", "Vòng quay (SignLobby)"),
            Map.entry("lobby_referral", "Mã giới thiệu (/ref)"),
            Map.entry("lobby_membership", "Hội viên (/hoivien)"),
            Map.entry("lobby_transfer", "Rời Lobby sang cụm chơi"),
            Map.entry("ledat_island", "Đảo LeDatIsland"),
            Map.entry("axkoth", "Chiếm KOTH (LeDatAxKoth)"),
            Map.entry("afk_zone", "Khu AFK (SuperAFK/AFKZone)"),
            Map.entry("friction:topup_expired", "Đơn nạp hết hạn (Chưa thanh toán)"),
            Map.entry("friction:topup_cancelled", "Hủy đơn nạp"),
            Map.entry("friction:topup_underpaid", "Chuyển khoản thiếu tiền nạp"),
            Map.entry("friction:chuyenxu_failed", "Giao dịch Chuyển Xu lỗi"),
            Map.entry("friction:chuyenxu_expired", "Giao dịch Chuyển Xu hết hạn"),
            Map.entry("friction:checkin_needs_discord", "Điểm danh bị chặn (Chưa link Discord)"),
            Map.entry("friction:island_reset", "Reset đảo LeDatIsland"),
            Map.entry("friction:island_deleted", "Xóa đảo LeDatIsland"),
            Map.entry("vote", "Vote Server"),
            Map.entry("store_browse", "Duyệt Store (/store)"),
            Map.entry("store_paid", "Mua hàng LeDatStore"),
            Map.entry("blackmarket", "Mua Chợ Đen (BlackMarket)"),
            Map.entry("orders", "Đặt hàng LeDatOrder"),
            Map.entry("pickaxe_upgrade", "Nâng cấp Cúp (LeDatPickaxe)"),
            Map.entry("pickaxe_respec", "Respec Cúp (LeDatPickaxe)"),
            Map.entry("theforge", "Rèn đồ (LeDatTheForge)"),
            Map.entry("duels", "Đấu 1v1 (Duels)"),
            Map.entry("bf_devilfruit", "Cày Trái Ác Quỷ (BF)"),
            Map.entry("bf_raid", "Kích hoạt Raid Altar (BF)"),
            Map.entry("vylongen", "Máy tạo VyLonGen"),
            Map.entry("mocnap", "Mốc Nạp BoxMine"),
            Map.entry("practice_pvp", "PvP / Queue (LeDatPractice)"),
            Map.entry("practice_bot", "Đánh Bot (TrainingBot)"),
            Map.entry("gencore", "Lối chơi GenCore (GenPvP)"),
            Map.entry("gen_tutorial", "Hướng dẫn GenTutorial"),
            Map.entry("friction:vote_unclaimed_credits", "Mở Vote nhưng còn credit chưa đổi"),
            Map.entry("friction:store_cart_abandon", "Bỏ giỏ hàng Store chưa mua"),
            Map.entry("friction:store_qr_expired", "Đơn QR LeDatStore hết hạn"),
            Map.entry("friction:store_qr_cancelled", "Hủy đơn QR LeDatStore"),
            Map.entry("friction:blackmarket_no_buy", "Xem Chợ Đen nhưng không mua"),
            Map.entry("friction:auction_cap_hit", "Đấu giá bị đầy slot đăng bán"),
            Map.entry("friction:auction_unclaimed", "Thoát khi còn đồ AH chưa nhận"),
            Map.entry("friction:pickaxe_ready_skip", "Đủ điều kiện nâng Cúp nhưng không nâng"),
            Map.entry("friction:forge_low_quality", "Rèn thất bại / chất lượng thấp"),
            Map.entry("friction:duelroom_intrusion", "Trận DuelsRoom bị phá (Intrusion)"),
            Map.entry("friction:duelroom_fled", "Bỏ chạy / thoát khỏi DuelsRoom"),
            Map.entry("friction:vylongen_slot_cap", "Chạm giới hạn slot VyLonGen"),
            Map.entry("friction:crate_no_key", "Mở GUI hòm nhưng thiếu chìa khóa"),
            Map.entry("friction:duel_queue_abandon", "Hủy hàng chờ Duel giữa chừng"),
            Map.entry("friction:pass_unclaimed_ready", "Pass còn quà đã mở chưa nhận"),
            Map.entry("friction:mocnap_open_ticket", "Còn ticket Mốc Nạp chưa xử lý"),
            Map.entry("friction:practice_queue_abandon", "Rời hàng chờ Practice chưa có trận"),
            Map.entry("friction:ffa_combat_ban", "Bị cấm FFA do thoát khi đang combat"),
            Map.entry("friction:bot_arena_error", "Lỗi Arena/Tick khi đánh Bot"),
            Map.entry("friction:bot_quit_mid", "Thoát giữa trận đánh Bot"),
            Map.entry("friction:gentut_away", "Đi lạc khỏi vùng hướng dẫn GenTutorial"),
            Map.entry("friction:gentut_skip", "Bỏ qua hướng dẫn GenTutorial"),
            Map.entry("tutorial:skip", "Bỏ qua Tutorial giữa chừng (/tutorial skip)"),
            Map.entry("tutorial:skipall", "Bỏ qua toàn bộ Tutorial (/tutorial skipall)"),
            Map.entry("tutorial:complete_real", "Hoàn thành thật 100% Tutorial"),
            Map.entry("friction:gen_limit_cap", "Chạm giới hạn đặt máy Gen"),
            Map.entry("friction:genlevel_unclaimed", "Thoát khi còn quà GenLevel chưa nhận"),
            Map.entry("friction:quit_after_tutorial", "Thoát ngay sau khi xong Tutorial"),
            Map.entry("friction:high_ping_quit", "Thoát / Timeout khi ping cao"),
            Map.entry("friction:death_loop", "Chết liên tiếp nhiều lần trong 5 phút"),
            Map.entry("friction:quit_on_death_screen", "Thoát ngay tại màn hình chết"),
            Map.entry("friction:world_bounce", "Rời world phụ ngay không tương tác (<20s)"),
            Map.entry("core_loop:completed_5m", "Hoàn thành 1 vòng lặp chơi (5 phút đầu)"),
            Map.entry("friction:onboard_spawn_idle", "Đứng yên tại Spawn >30s (Thiếu chỉ dẫn trực quan)"),
            Map.entry("friction:onboard_step_stalled", "Đứng kẹt >45s ở bước hướng dẫn"),
            Map.entry("client:bedrock", "Client: Bedrock (Geyser)"),
            Map.entry("client:lunar", "Client: Lunar Client"),
            Map.entry("client:badlion", "Client: Badlion Client"),
            Map.entry("client:feather", "Client: Feather Client"),
            Map.entry("client:labymod", "Client: LabyMod"),
            Map.entry("client:fabric", "Client: Fabric / Quilt"),
            Map.entry("client:forge", "Client: Forge / NeoForge"),
            Map.entry("client:vanilla", "Client: Vanilla Java"),
            Map.entry("client:other", "Client: Modded Khác"),
            Map.entry("client:unknown", "Client: Không rõ"),
            Map.entry("milestone:first_craft", "Chế tạo vật phẩm đầu tiên"),
            Map.entry("milestone:xp_level_10", "Đạt mốc XP Level 10+"),
            Map.entry("social:chat", "Tương tác chat cộng đồng"),
            Map.entry("friction:kick:afk", "Bị Kick do AFK quá lâu"),
            Map.entry("friction:kick:anticheat", "Bị Anticheat Kick"),
            Map.entry("friction:kick:restart", "Bị Kick do Restart / Bảo trì"),
            Map.entry("friction:kick:full", "Bị Kick do Server đầy"),
            Map.entry("friction:kick:timeout", "Bị Kick do Timeout / Mất kết nối"),
            Map.entry("friction:kick:spam", "Bị Kick do Spam / Packet flood"),
            Map.entry("friction:kick:ban", "Bị Kick do Lệnh cấm (Ban)"),
            Map.entry("friction:kick:other", "Bị Server Kick (Khác)"),
            Map.entry("friction:rp_fail:declined", "RP Lỗi: Từ chối tải Pack (DECLINED)"),
            Map.entry("friction:rp_fail:failed_download", "RP Lỗi: Không tải được Pack (FAILED_DOWNLOAD)"),
            Map.entry("friction:rp_fail:invalid_url", "RP Lỗi: URL Pack hỏng (INVALID_URL)"),
            Map.entry("friction:rp_fail:failed_reload", "RP Lỗi: Giải nén Pack thất bại (FAILED_RELOAD)"),
            Map.entry("friction:rp_fail:discarded", "RP Lỗi: Pack bị hủy/gửi đè (DISCARDED)"),
            Map.entry("friction:shop_no_money", "Mua Shop thất bại (Thiếu tiền)"),
            Map.entry("friction:shop_full_inv", "Mua Shop thất bại (Đầy túi đồ)"),
            Map.entry("friction:shop_no_items", "Bán Shop thất bại (Không đủ vật phẩm)"),
            Map.entry("friction:shop_no_perm", "Shop bị chặn (Không đủ quyền)"),
            Map.entry("friction:shop_cancelled", "Giao dịch Shop bị hủy"),
            Map.entry("friction:tutien_breakthrough_fail", "Đột phá cảnh giới thất bại (Tu Tiên)"),
            Map.entry("friction:mmoupgrade_fail", "Nâng/Ghép trang bị MMO thất bại"),
            Map.entry("friction:auction_restricted_item", "Đấu giá bị chặn (Vật phẩm cấm bán)"),
            Map.entry("friction:auction_purchase_blocked", "Mua đồ AxAuctions bị chặn"),
            Map.entry("friction:ssb_island_disband", "Giải tán đảo Skyblock (SSB2)"),
            Map.entry("friction:ssb_island_reset", "Reset thế giới đảo (SSB2)"),
            Map.entry("friction:koth_restricted", "Bị cấm/hạn chế tham gia KOTH"),
            Map.entry("boxmine_rebirth", "Rebirth / Chuyển sinh BoxMine"),
            Map.entry("bm_enchant", "Phù phép / Rửa đồ BM-Enchant"),
            Map.entry("bm_wishing_well", "Giếng Ước Nguyện (BM-WishingWell)"),
            Map.entry("bm_charms", "Kích hoạt Bùa (BM-Charms)"),
            Map.entry("bm_boss_soul", "Linh hồn Boss (BM-BossSoul)"),
            Map.entry("bm_miner", "Thợ mỏ tự động (BM-Miner)"),
            Map.entry("rozen_vault", "Kho đồ RozenVault"),
            Map.entry("koth_win", "Thắng sự kiện KOTH"),
            Map.entry("turtle_pet", "Trang bị Pet (TurtlePet)"),
            Map.entry("turtle_pet_evolve", "Tiến hóa Pet (TurtlePet)"),
            Map.entry("turtle_gamble", "Minigame (TurtleGamble)"),
            Map.entry("turtle_lands", "Sở hữu vùng đất (TurtleLands)"),
            Map.entry("turtle_garden", "Vườn dược liệu (TurtleGarden)"),
            Map.entry("turtle_premium_shop", "Cửa hàng đặc biệt (TurtlePremiumShop)"),
            Map.entry("turtle_heritage", "Chuyển giao tài sản (TurtleHeritage)"),
            Map.entry("turtle_booster", "Kích hoạt Booster (TurtleBooster)"),
            Map.entry("turtle_event", "Tham gia Sự kiện (TurtleEvent)"),
            Map.entry("mythic_kill", "Hạ Boss / Quái MythicMobs"),
            Map.entry("envoy_open", "Nhặt hòm Envoy"),
            Map.entry("envoy_flare", "Gọi sự kiện Envoy"),
            Map.entry("cosmetics", "Mở Mỹ phẩm (LeDatCosmetics)"),
            Map.entry("recombobulator", "Nâng bậc (LeDatRecombobulator)"),
            Map.entry("lottery", "Xổ số (LeDatLottery)"),
            Map.entry("packmenu", "Gói quà (LeDatPackMenu)"),
            Map.entry("bundle", "Gói vật phẩm (LeDatBundle)"),
            Map.entry("axvaults", "Kho đồ AxVaults"),
            Map.entry("auraskills", "Kỹ năng AuraSkills"),
            Map.entry("runes", "Cổ ngữ (LeDatRunes)"),
            Map.entry("equip:mod:recombobulated", "Trang bị đã Recombobulate"),
            Map.entry("equip:mod:runed", "Trang bị đã gắn Rune"),
            Map.entry("equip:mod:upgraded", "Trang bị đã cường hóa"),
            Map.entry("equip:tool:ledat_pickaxe", "Cúp LeDatPickaxe"),
            Map.entry("rank_menu:open", "Mở xem Menu Rank / VIP"),
            Map.entry("rank_menu:click", "Bấm xem / chọn gói Rank"),
            Map.entry("friction:rank_browse_no_buy", "Mở xem Menu Rank nhưng không mua"),
            Map.entry("friction:rank_click_no_buy", "Bấm chọn gói Rank nhưng bỏ không mua"),
            Map.entry("friction:rank_insufficient_xu", "Bấm mua Rank nhưng thiếu Xu"),
            Map.entry("activity:slot_00_04", "Khung giờ 00h–04h (Đêm khuya)"),
            Map.entry("activity:slot_04_08", "Khung giờ 04h–08h (Sáng sớm)"),
            Map.entry("activity:slot_08_12", "Khung giờ 08h–12h (Buổi sáng)"),
            Map.entry("activity:slot_12_16", "Khung giờ 12h–16h (Buổi chiều)"),
            Map.entry("activity:slot_16_20", "Khung giờ 16h–20h (Chiều tối)"),
            Map.entry("activity:slot_20_24", "Khung giờ 20h–24h (Giờ vàng)"),
            Map.entry("activity:afk_5m", "Đứng AFK >= 5 phút"),
            Map.entry("activity:afk_20m", "Treo máy AFK >= 20 phút"),
            Map.entry("activity:pvp_combat", "Tham gia giao tranh PvP"),
            Map.entry("activity:pve_combat", "Tham gia đánh Quái / Boss PvE"),
            Map.entry("mcver:bedrock", "Phiên bản MC: Bedrock (Geyser)"),
            Map.entry("mcver:1_21_plus", "Phiên bản MC: Java 1.21+"),
            Map.entry("mcver:1_20", "Phiên bản MC: Java 1.20.x"),
            Map.entry("mcver:1_19", "Phiên bản MC: Java 1.19.x"),
            Map.entry("mcver:1_18_or_older", "Phiên bản MC: Java <= 1.18"),
            Map.entry("milestone:session_30m", "Chơi liền mạch >= 30 phút"),
            Map.entry("milestone:session_60m", "Chơi liền mạch >= 60 phút"),
            Map.entry("milestone:streak_3d", "Chuỗi quay lại >= 3 ngày"),
            Map.entry("milestone:streak_7d", "Chuỗi quay lại >= 7 ngày"),
            Map.entry("friction:server_low_tps", "Trải nghiệm khi Server tụt TPS (<17.5)"),
            Map.entry("friction:high_ping_session", "Ping cao kéo dài trong phiên"),
            Map.entry("friction:inventory_full", "Đầy túi đồ khi đang chơi/farm"),
            Map.entry("canvas_strength", "Chỉ số Sức mạnh (LeDatStrength)"),
            Map.entry("canvas_rtp", "Dịch chuyển hoang dã (BetterRTP)"),
            Map.entry("canvas_teams", "Tổ đội (LeDatTeams)"),
            Map.entry("canvas_bounty", "Săn tiền thưởng (LeDatBounty)"),
            Map.entry("canvas_country", "Quốc gia (LeDatCountry)"),
            Map.entry("canvas_afkshards", "Đổi mảnh AFK (LeDatAFKShards)"),
            Map.entry("canvas_billford", "BillFord Trade (LeDatBillFord)"),
            Map.entry("canvas_elotier", "Bậc xếp hạng (LeDatEloTier)"),
            Map.entry("canvas_keyall", "Sự kiện KeyAll (LeDatKeyAll)"),
            Map.entry("canvas_mythictools", "Công cụ Mythic (LeDatMythicTools)"),
            Map.entry("canvas_rtpzone", "Khu vực RTPQueue (LeDatRTPZone)"),
            Map.entry("canvas_settings", "Cài đặt / BXH (LeDatSettings)"),
            Map.entry("canvas_tp", "Dịch chuyển TPA (LeDatTP)"),
            Map.entry("canvas_findplayers", "Tìm người chơi (LeDatFindPlayers)"),
            Map.entry("canvas_worth", "Định giá đồ (LeDatWorth)"),
            Map.entry("legendary_weapons", "Vũ khí Huyền Thoại (LegendaryWeapons)"),
            Map.entry("hpet_incubate", "Ấp trứng Pet (LeDatHPet)"),
            Map.entry("hpet_hatch", "Nở Pet thành công (LeDatHPet)"),
            Map.entry("hpet_charge", "Sạc năng lượng Pet (LeDatHPet)"),
            Map.entry("ledat_garden", "Thu hoạch Vườn (LeDatGarden)"),
            Map.entry("elo_ranked", "Đấu Hạng (LeDatElo)"),
            Map.entry("interactive_board", "Tương tác Bảng Spawn (InteractiveBoard)"),
            Map.entry("world_boss", "Săn WorldBoss (LeDatWorldBoss)"),
            Map.entry("global_quest", "Nhiệm vụ Toàn Server (GlobalQuest)"),
            Map.entry("ledat_tindung", "Ngân hàng Tín Dụng (LeDatTinDung)"),
            Map.entry("item_upgrader", "Cường hóa Đồ (LeDatItemUpgrader)"),
            Map.entry("ledat_crops", "Nông trại (LeDatCrops)"),
            Map.entry("ledat_marry", "Kết hôn (LeDatMarry)"),
            Map.entry("battle_royale", "Đấu trường Sinh tồn (BattleRoyale)"),
            Map.entry("help_desk", "Phiếu hỗ trợ (LeDatHelpDesk)"),
            Map.entry("ledat_dungeons", "Phó bản (LeDatDungeons)"),
            Map.entry("auto_events", "Sự kiện Tự động (LeDatAutoEvents)"),
            Map.entry("sellwands", "Gậy bán nhanh (LeDatSellwands)"),
            Map.entry("skyfree_fishing", "Câu cá SkyFree (SkyFreeFishing)"),
            Map.entry("vietcraft_upgrade", "Nâng cấp Đồ (VietCraftUpgrade)"),
            Map.entry("ledat_abilities", "Kỹ năng Chiến đấu (LeDatAbilities)"),
            Map.entry("shulker_rooms", "Phòng Shulker (LeDatShulkerRooms)"),
            Map.entry("solo_room", "Phòng Solo PvP (LeDatSoloRoom)"),
            Map.entry("warlord_trades", "Thương nhân (LeDatWarlordTrades)"),
            Map.entry("equip:mod:legendary_tier", "Vũ khí Huyền Thoại có Bậc/Cấp"),
            Map.entry("equip:mod:locked", "Trang bị đã Khóa bảo vệ"),
            Map.entry("equip:mod:masterwork", "Trang bị Masterwork / Cổ đại"),
            Map.entry("ledat_scyther", "Lưỡi Hái (LeDatScyther)"),
            Map.entry("ledat_scyther_levelup", "Lên cấp Lưỡi Hái (LeDatScyther)"),
            Map.entry("ledat_chillpets", "Thú cưng (LeDatChillPets)"),
            Map.entry("ledat_classes", "Nghề nghiệp (LeDatClasses)"),
            Map.entry("ledat_skills", "Kỹ năng (LeDatSkills)"),
            Map.entry("ledat_slayer", "Thợ săn (LeDatSlayer)"),
            Map.entry("ledat_fishing", "Câu cá (LeDatFishing)"),
            Map.entry("ledat_boxupgrades", "Nâng cấp Box (LeDatBoxUpgrades)"),
            Map.entry("ledat_faction_tools", "Công cụ Factions"),
            Map.entry("ledat_horse", "Thú cưỡi (LeDatHorse)"),
            Map.entry("ledat_lockitems", "Khóa vật phẩm (LeDatLockItems)"),
            Map.entry("ledat_lifesteal", "Tim LifeSteal (LeDatLifeSteal)"),
            Map.entry("viet_crates", "Hòm quà (VietCrates)"),
            Map.entry("viet_infinity_bag", "Túi Vô Hạn (VietInfinityBag)"),
            Map.entry("viet_leagues", "Giải đấu (VietLeagues)"),
            Map.entry("turtle_skills", "Kỹ năng (TurtleSkills)"),
            Map.entry("turtle_storage", "Kho đồ (TurtleStorageUltra)"),
            Map.entry("bm_crate_items", "Vật phẩm Hòm (BM-CrateItems)"),
            Map.entry("bm_collections", "Bộ sưu tập (BM-Collections)"),
            Map.entry("bm_daily_reward", "Điểm danh (BM-DailyReward)"),
            Map.entry("friction:strength_loss", "Mất Sức mạnh (LeDatStrength)"),
            Map.entry("friction:rtp_failed", "BetterRTP không tìm được điểm an toàn"),
            Map.entry("friction:rtp_cancelled", "Hủy bay BetterRTP do di chuyển"),
            Map.entry("friction:inv_restored", "Phải khôi phục túi đồ (AxInventoryRestore)"),
            Map.entry("friction:hpet_hatch_fail", "Ấp trứng Pet thất bại (LeDatHPet)"),
            Map.entry("friction:elo_combat_rejected", "Bị từ chối tính điểm Elo (Anti-Abuse)")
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
        if (clean.startsWith("lobby_transfer:")) {
            return "Chuyển sang cụm: " + clean.substring("lobby_transfer:".length());
        }
        if (clean.startsWith("lobby_pick:")) {
            return "Click chọn cụm: " + clean.substring("lobby_pick:".length());
        }
        if (clean.startsWith(UNKNOWN_CMD_PREFIX)) {
            return "Lệnh lỗi: /" + clean.substring(UNKNOWN_CMD_PREFIX.length());
        }
        if (clean.startsWith("friction:quit_after:switch:")) {
            return "Rời Lobby sang cụm: " + clean.substring("friction:quit_after:switch:".length());
        }
        if (clean.startsWith("friction:quit_after:")) {
            return "Thoát sau: " + clean.substring("friction:quit_after:".length());
        }
        if (clean.startsWith("friction:world_bounce:")) {
            return "Rời world '" + clean.substring("friction:world_bounce:".length()) + "' ngay (<20s, chưa tương tác)";
        }
        if (clean.startsWith("friction:step_block:")) {
            return "Uẩn khúc tại bước hướng dẫn (" + clean.substring("friction:step_block:".length()) + ")";
        }
        if (clean.startsWith("friction:onboard_stall:")) {
            return "Kẹt >45s ở bước hướng dẫn (" + clean.substring("friction:onboard_stall:".length()) + ")";
        }
        if (clean.startsWith("friction:death_loop:")) {
            String rest = clean.substring("friction:death_loop:".length());
            int sep = rest.indexOf(':');
            if (sep > 0 && sep + 1 < rest.length()) {
                String mode = "pvp".equals(rest.substring(0, sep)) ? "PvP" : "PvE";
                return "Chết liên tiếp (" + mode + " tại " + rest.substring(sep + 1) + ")";
            }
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
