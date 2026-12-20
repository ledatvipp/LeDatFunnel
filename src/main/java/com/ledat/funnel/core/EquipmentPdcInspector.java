package com.ledat.funnel.core;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Pure, zero-dependency Paper PDC inspector covering MineRua & IS7MC ecosystems
 * (LeDat*, Turtle*, TuTienCore/SkyTuTien, BoxMine/BM-*, BlockFruit/BF-*, MAT-*, GenPvP/GenCore,
 * MMOItems, Nexo, ItemsAdder, EvenMoreFish, CustomCrops, Ax*) while preserving 20.0 TPS.
 */
public final class EquipmentPdcInspector {

    private static final int MAX_META_JSON_LEN = 1024;
    private static final int MAX_LORE_LINES = 8;
    private static final int MAX_LORE_LINE_LEN = 84;
    private static final int MAX_ENCHANTS = 8;
    private static final int MAX_PDC_PROG_SIGNALS = 6;

    public static final int MAX_PROFILE_TOP_ITEMS = 6;
    public static final int MAX_GEAR_SUMMARY_LEN = 512;
    public static final int HIGH_TIER_SCORE_THRESHOLD = 46;
    public static final int LEGENDARY_SCORE_THRESHOLD = 72;

    private static final LegacyComponentSerializer AMPERSAND_HEX_SERIALIZER =
            LegacyComponentSerializer.builder()
                    .character('&')
                    .hexColors()
                    .build();

    public record InspectedGear(String key, String displayName, String metaJson) {
        public InspectedGear(String key, String displayName) {
            this(key, displayName, "");
        }

        public String dictMeta() {
            return (metaJson != null && !metaJson.isBlank()) ? metaJson : displayName;
        }
    }

    public record EquipmentSnapshot(List<InspectedGear> gears, List<InspectedGear> modifiers) {
    }

    public record ScoredGearItem(
            InspectedGear gear,
            int itemScore,
            int rarityTier,
            String slotGroup,
            int quantity,
            List<String> modifiers
    ) {
    }

    public record PlayerGearProfile(
            int totalScore,
            int highTierCount,
            int legendaryCount,
            int modifiedCount,
            int trackedItemCount,
            List<ScoredGearItem> topItems,
            EquipmentSnapshot aggregateSnapshot
    ) {
        public static PlayerGearProfile empty() {
            return new PlayerGearProfile(0, 0, 0, 0, 0, List.of(), new EquipmentSnapshot(List.of(), List.of()));
        }
    }

    private static final Set<String> IGNORED_PDC_NAMESPACES = Set.of(
            "minecraft", "bukkit", "spigot", "paper", "craftbukkit", "purpur",
            "protocollib", "packetevents", "viaversion", "viabackwards", "viarewind",
            "placeholderapi", "vault", "luckperms", "essentials", "essentialsx", "cmi",
            "worldguard", "worldedit", "fastasyncworldedit", "fawe",
            "authme", "nlogin", "fastlogin", "ledatfunnel", "skript",
            "citizens", "fancynpcs", "fancyholograms", "decentholograms",
            "grimac", "vulcan", "matrix", "spartan", "stellaranticheat", "multiverse-core"
    );

    private static final Set<String> IGNORED_ITEM_PDC_KEY_PARTS = Set.of(
            "packet_rendered", "rendered_count", "menu_control", "ledathorse_menu_item",
            "venchants-ui", "recipe_cache_id", "shift_amount", "random_roll_button",
            "virtual_item_id", "bmminer_setup_wand"
    );

    private static final Set<String> IGNORED_PLAYER_PDC_KEY_PARTS = Set.of(
            "fx-mode", "cinematic_camera", "effects_hidden", "effects_nearby_hidden",
            "wings_hidden", "orbit_opt_out", "orbit_nearby_opt_out"
    );

    private static final List<String> TRUSTED_ECOSYSTEM_PREFIXES = List.of(
            "ledat",
            "turtle",
            "tutien",
            "skytutien",
            "boxmine",
            "minebox",
            "bm-",
            "bm_",
            "bmsoul",
            "bmboss",
            "bf-",
            "bf_",
            "blockfruit",
            "bloxfruit",
            "devilfruit",
            "maiantiem",
            "mat-",
            "mat_",
            "genpvp",
            "gencore",
            "genlevel",
            "genshop",
            "vylon",
            "vietcraft",
            "vietcrates",
            "vietinfinity",
            "excellentcrates",
            "combatpets",
            "ax",
            "mmo",
            "mythic",
            "eco",
            "pyro",
            "customcrops",
            "customfishing",
            "evenmorefish",
            "survivalworldcontent",
            "duelsroom",
            "rozen"
    );

    private static final Map<String, String> PLAYER_PDC_LABELS = Map.ofEntries(
            // LeDat Suite
            Map.entry("ledatpickaxe", "Tiến trình Cúp LeDatPickaxe"),
            Map.entry("ledatquests", "Tiến trình Nhiệm vụ (LeDatQuests)"),
            Map.entry("ledatstages", "Tiến trình Ải (LeDatStages)"),
            Map.entry("ledatcosmetics", "Bộ sưu tập Mỹ phẩm"),
            Map.entry("recombobulator", "Hệ thống Recombobulator"),
            Map.entry("ledatrecombobulator", "Hệ thống Recombobulator"),
            Map.entry("ledatrunes", "Cổ ngữ LeDatRunes"),
            Map.entry("ledatbattlepass", "Sổ Sứ Mệnh BattlePass"),
            Map.entry("ledatpets", "Hệ thống Thú cưng (LeDatPets)"),
            Map.entry("ledatminion", "Hệ thống Đệ tử (LeDatMinion)"),
            Map.entry("ledatrng", "Vận may LeDatRNG"),
            Map.entry("ledatclans", "Bang hội LeDatClans"),
            Map.entry("ledatdungeon", "Phó bản LeDatDungeon"),
            Map.entry("ledattheforge", "Rèn trang bị LeDatTheForge"),
            Map.entry("ledatweapons", "Vũ khí LeDatWeapons"),
            Map.entry("ledatgear", "Trang bị LeDatGear"),
            Map.entry("ledatisland", "Đảo LeDatIsland"),
            Map.entry("ledatduels", "Đấu trường LeDatDuels"),
            Map.entry("ledatlegendaryweapons", "Vũ khí Huyền Thoại"),
            Map.entry("ledatstrength", "Sức mạnh LeDatStrength"),
            Map.entry("ledatgarden", "Khu Vườn LeDatGarden"),
            Map.entry("ledathpet", "Thú cưng LeDatHPet"),
            Map.entry("ledatelo", "Đấu Hạng LeDatElo"),
            Map.entry("ledattindung", "Ngân hàng Tín Dụng"),
            Map.entry("ledatcrops", "Nông trại LeDatCrops"),
            Map.entry("ledatitemupgrader", "Cường hóa ItemUpgrader"),
            Map.entry("ledatworldboss", "WorldBoss LeDat"),
            Map.entry("ledatmythictools", "Công cụ MythicTools"),
            Map.entry("ledatscyther", "Lưỡi Hái (LeDatScyther)"),
            Map.entry("ledatsellwands", "Gậy Bán Đồ (Sellwands)"),
            Map.entry("ledatabilities", "Kỹ năng BoxPvP (LeDatAbilities)"),
            Map.entry("ledatfishing", "Câu cá (LeDatFishing)"),
            Map.entry("ledatboxupgrades", "Nâng cấp Box (LeDatBoxUpgrades)"),
            Map.entry("ledatchillpets", "Thú cưng (LeDatChillPets)"),
            Map.entry("ledatclasses", "Nghề nghiệp (LeDatClasses)"),
            Map.entry("ledatskills", "Kỹ năng (LeDatSkills)"),
            Map.entry("ledatslayer", "Thợ săn (LeDatSlayer)"),
            Map.entry("ledatsoul", "Linh hồn (LeDatSoul)"),
            Map.entry("ledatlockitems", "Khóa vật phẩm (LeDatLockItems)"),
            Map.entry("ledatbundle", "Gói vật phẩm (LeDatBundle)"),
            Map.entry("ledatbuilderwand", "Gậy Xây Dựng (BuilderWand)"),
            Map.entry("ledatcupno", "Cúp Nổ (LeDatCupNo)"),
            Map.entry("ledatlifesteal", "Sinh lực (LeDatLifeSteal)"),
            Map.entry("ledathorse", "Thú cưỡi (LeDatHorse)"),
            Map.entry("ledatfactiontools", "Công cụ Factions"),
            Map.entry("ledattutien", "Tu Tiên (LeDatTuTien)"),
            Map.entry("ledatmmoupgrade", "Cường hóa MMOUpgrade"),
            Map.entry("vietcraftupgrade", "Lò rèn (VietCraftUpgrade)"),
            Map.entry("vietcrates", "Hòm quà (VietCrates)"),
            Map.entry("vietinfinitybag", "Túi Vô Hạn (VietInfinityBag)"),
            Map.entry("turtleskills", "Kỹ năng (TurtleSkills)"),
            Map.entry("turtlestorageultra", "Kho đồ (TurtleStorageUltra)"),
            Map.entry("excellentcrates", "Hòm quà (ExcellentCrates)"),
            Map.entry("ledatbm-bosssoul", "Linh hồn Boss (BM-BossSoul)"),
            Map.entry("bmsoul", "Linh hồn Boss (BM-BossSoul)"),
            Map.entry("ledatbm-enchant", "Cường hóa (BM-Enchant)"),
            Map.entry("ledatbm-crateitems", "Vật phẩm Hòm (BM-CrateItems)"),
            Map.entry("ledatbm-miner", "Thợ mỏ (BM-Miner)"),
            Map.entry("ledatbm-collections", "Bộ sưu tập (BM-Collections)"),
            // Turtle Suite (MineRua SMP / Earth / Global / SkyTuTien)
            Map.entry("turtlepet", "Thú cưng (TurtlePet)"),
            Map.entry("turtlelands", "Lãnh địa (TurtleLands)"),
            Map.entry("turtlegarden", "Khu Vườn (TurtleGarden)"),
            Map.entry("turtlegamble", "MiniGame (TurtleGamble)"),
            Map.entry("turtlepass", "Sổ Sứ Mệnh (TurtlePass)"),
            Map.entry("turtlebattlepass", "Sổ Sứ Mệnh (TurtlePass)"),
            Map.entry("turtlemilestone", "Mốc thưởng (TurtleMilestone)"),
            Map.entry("turtlepremiumshop", "Cửa hàng (TurtlePremiumShop)"),
            Map.entry("turtleheritage", "Di sản (TurtleHeritage)"),
            Map.entry("turtlebooster", "Booster (TurtleBooster)"),
            Map.entry("turtleevent", "Sự kiện (TurtleEvent)"),
            Map.entry("turtlekoth", "KOTH (TurtleKOTH)"),
            Map.entry("turtletrade", "Giao dịch (TurtleTrade)"),
            Map.entry("turtlegiftcode", "Giftcode (TurtleGiftCode)"),
            Map.entry("turtletutorial", "Hướng dẫn (TurtleTutorial)"),
            // SkyTuTien & TuTienCore
            Map.entry("tutien", "Cảnh giới Tu Tiên"),
            Map.entry("tutien_core", "Cảnh giới Tu Tiên"),
            Map.entry("tutiencore", "Cảnh giới Tu Tiên"),
            Map.entry("skytutien", "Cảnh giới SkyTuTien"),
            // BoxMine Suite
            Map.entry("boxmine", "Tiến trình BoxMine"),
            Map.entry("boxminecore", "Chuyển sinh BoxMineCore"),
            Map.entry("bm-charms", "Bùa chú (BM-Charms)"),
            Map.entry("bmcharms", "Bùa chú (BM-Charms)"),
            Map.entry("bm-enchant", "Cường hóa (BM-Enchant)"),
            Map.entry("bmenchant", "Cường hóa (BM-Enchant)"),
            Map.entry("bm-bosssoul", "Linh hồn Boss (BM-BossSoul)"),
            Map.entry("bmbosssoul", "Linh hồn Boss (BM-BossSoul)"),
            Map.entry("bm-miner", "Thợ mỏ (BM-Miner)"),
            Map.entry("bmminer", "Thợ mỏ (BM-Miner)"),
            Map.entry("bm-wishingwell", "Giếng Ước Nguyện (BM)"),
            Map.entry("rozenvault", "Kho đồ (RozenVault)"),
            // BlockFruit Suite
            Map.entry("bf-core", "Chỉ số Haki / BF-Core"),
            Map.entry("bfcore", "Chỉ số Haki / BF-Core"),
            Map.entry("bf-devilfruit", "Trái Ác Quỷ (BF-DevilFruit)"),
            Map.entry("bfdevilfruit", "Trái Ác Quỷ (BF-DevilFruit)"),
            Map.entry("devilfruit", "Trái Ác Quỷ (DevilFruit)"),
            Map.entry("bf-raidaltar", "Raid Altar (BlockFruit)"),
            Map.entry("bf-dungeon", "Phó bản BlockFruit"),
            Map.entry("blockfruit", "Tiến trình BlockFruit"),
            // Mai An Tiem & GenPvP & SkyOP
            Map.entry("mat-tutorial", "Hành trình Mai An Tiêm"),
            Map.entry("maiantiem", "Tiến trình Mai An Tiêm"),
            Map.entry("gencore", "Lõi GenCore (GenPvP)"),
            Map.entry("genlevel", "Cấp độ (GenLevel)"),
            Map.entry("genshop", "Cửa hàng (GenShop)"),
            Map.entry("genpvp", "Tiến trình GenPvP"),
            Map.entry("vylongen", "Máy tạo (VyLonGen)"),
            // Third-party MMO / Fishing / Islands / Resource Plugins
            Map.entry("mmoitems", "Dữ liệu MMOItems"),
            Map.entry("mmocore", "Cấp độ MMOCore"),
            Map.entry("auraskills", "Chỉ số AuraSkills"),
            Map.entry("pyrofishingpro", "Nghề Câu cá PyroFishingPro"),
            Map.entry("evenmorefish", "Câu cá (EvenMoreFish)"),
            Map.entry("customcrops", "Nông trại (CustomCrops)"),
            Map.entry("customfishing", "Câu cá (CustomFishing)"),
            Map.entry("survivalworldcontent", "Di vật & Sinh tồn (SMP)"),
            Map.entry("bentobox", "Đảo SkyBlock (BentoBox)"),
            Map.entry("superiorskyblock2", "Đảo SkyBlock (Superior)"),
            Map.entry("towny", "Quốc gia Towny"),
            Map.entry("factions", "Bang hội Factions"),
            Map.entry("slimefun", "Công nghệ Slimefun"),
            Map.entry("nexo", "Tài nguyên Nexo"),
            Map.entry("itemsadder", "Tài nguyên ItemsAdder"),
            Map.entry("craftengine", "Tài nguyên CraftEngine")
    );

    private EquipmentPdcInspector() {
    }

    /**
     * Inspects a player's currently equipped armor (4 slots), main hand, off-hand,
     * plus a lightweight hotbar fallback (max 1 primary weapon/pickaxe/rod if main hand had none).
     */
    public static EquipmentSnapshot inspectPlayerEquipment(Player player) {
        if (player == null) {
            return new EquipmentSnapshot(List.of(), List.of());
        }
        EntityEquipment eq = player.getEquipment();
        if (eq == null) {
            return new EquipmentSnapshot(List.of(), List.of());
        }
        Map<String, InspectedGear> gears = new LinkedHashMap<>();
        Map<String, InspectedGear> modifiers = new LinkedHashMap<>();

        ItemStack[] armor = eq.getArmorContents();
        if (armor != null) {
            for (ItemStack piece : armor) {
                collectFromItem(piece, "armor", gears, modifiers);
            }
        }
        int gearsBeforeMainHand = gears.size();
        collectFromItem(eq.getItemInMainHand(), "weapon", gears, modifiers);
        boolean foundWeaponInMainHand = gears.size() > gearsBeforeMainHand;

        collectFromItem(eq.getItemInOffHand(), "offhand", gears, modifiers);

        if (!foundWeaponInMainHand) {
            PlayerInventory inv = player.getInventory();
            for (int slot = 0; slot < 9; slot++) {
                ItemStack hotbarItem = inv.getItem(slot);
                if (hotbarItem == null || hotbarItem.getType().isAir()) {
                    continue;
                }
                String matName = hotbarItem.getType().name();
                if (!hotbarItem.hasItemMeta() && !isTrackedWeaponOrTool(matName)) {
                    continue;
                }
                int before = gears.size();
                collectFromItem(hotbarItem, "weapon", gears, modifiers);
                if (gears.size() > before) {
                    break;
                }
            }
        }

        return new EquipmentSnapshot(List.copyOf(gears.values()), List.copyOf(modifiers.values()));
    }

    /**
     * TPS-safe player gear auditor: scans equipped armor, main hand, off-hand, and storage inventory,
     * scoring notable/high-tier items without retaining full inventory spam or hitting main-thread TPS.
     */
    public static PlayerGearProfile inspectPlayerGearProfile(Player player) {
        if (player == null) {
            return PlayerGearProfile.empty();
        }
        EntityEquipment eq = player.getEquipment();
        if (eq == null) {
            return PlayerGearProfile.empty();
        }
        PlayerInventory inv = player.getInventory();
        int heldSlot = inv.getHeldItemSlot();

        List<ScoredGearItem> rawItems = new ArrayList<>(12);
        List<InspectedGear> extraModifiers = new ArrayList<>(8);

        ItemStack[] armor = eq.getArmorContents();
        if (armor != null) {
            for (ItemStack piece : armor) {
                ScoredGearItem scored = scoreItemStack(piece, "armor", false, extraModifiers);
                if (scored != null) {
                    rawItems.add(scored);
                }
            }
        }

        ScoredGearItem mainScored = scoreItemStack(eq.getItemInMainHand(), "weapon", false, extraModifiers);
        if (mainScored != null) {
            rawItems.add(mainScored);
        }

        ScoredGearItem offScored = scoreItemStack(eq.getItemInOffHand(), "offhand", false, extraModifiers);
        if (offScored != null) {
            rawItems.add(offScored);
        }

        ItemStack[] storage = inv.getStorageContents();
        for (int slot = 0; slot < storage.length; slot++) {
            if (slot == heldSlot) {
                continue;
            }
            ItemStack item = storage[slot];
            if (item == null || item.getType().isAir()) {
                continue;
            }
            String matName = item.getType().name();
            if (!item.hasItemMeta() && !isTrackedWeaponOrTool(matName) && !isArmorPiece(matName)) {
                continue;
            }
            ScoredGearItem scored = scoreItemStack(item, "inventory", true, extraModifiers);
            if (scored != null) {
                rawItems.add(scored);
            }
        }

        return buildGearProfile(rawItems, extraModifiers);
    }

    private static ScoredGearItem scoreItemStack(
            ItemStack item,
            String slotGroup,
            boolean inventoryOnlyHighValue,
            List<InspectedGear> modifierSink
    ) {
        if (item == null) {
            return null;
        }
        Material mat = item.getType();
        if (mat == null || mat.isAir()) {
            return null;
        }
        ExtractedItemData data = extractItemData(item, true);
        ScoredGearItem scored = scoreRawItem(
                mat.name(),
                data.plainName(),
                data.legacyColoredName(),
                data.loreLines(),
                data.enchants(),
                data.customModelData(),
                data.keyStrings(),
                data.pdcStrings(),
                data.pdcNumbers(),
                slotGroup
        );
        if (scored == null) {
            return null;
        }
        if (inventoryOnlyHighValue && data.keyStrings().isEmpty() && scored.itemScore() < 16) {
            return null;
        }
        if (modifierSink != null && !scored.modifiers().isEmpty()) {
            for (String modKey : scored.modifiers()) {
                InspectedGear modGear = modifierGearForCode(modKey);
                if (modGear != null) {
                    modifierSink.add(modGear);
                }
            }
        }
        return scored;
    }

    private record ExtractedItemData(
            String plainName,
            String legacyColoredName,
            List<String> loreLines,
            List<String> enchants,
            int customModelData,
            List<String> keyStrings,
            Map<String, String> pdcStrings,
            Map<String, Long> pdcNumbers
    ) {
    }

    private static ExtractedItemData extractItemData(ItemStack item, boolean readNumericPdc) {
        String plainName = "";
        String legacyColoredName = "";
        List<String> loreLines = List.of();
        List<String> enchants = List.of();
        int customModelData = 0;
        List<String> keyStrings = List.of();
        Map<String, String> pdcStrings = Map.of();
        Map<String, Long> pdcNumbers = Map.of();

        if (item.hasItemMeta()) {
            ItemMeta meta = item.getItemMeta();
            if (meta != null) {
                Component dnComp = meta.displayName();
                if (meta.hasDisplayName() && dnComp != null) {
                    plainName = PlainTextComponentSerializer.plainText().serialize(dnComp);
                    legacyColoredName = truncateLabel(serializeLegacyColored(dnComp), 140);
                }
                List<Component> loreComps = meta.lore();
                if (meta.hasLore() && loreComps != null && !loreComps.isEmpty()) {
                    int cap = Math.min(MAX_LORE_LINES, loreComps.size());
                    List<String> extracted = new ArrayList<>(cap);
                    for (int i = 0; i < cap; i++) {
                        Component lc = loreComps.get(i);
                        if (lc == null) {
                            continue;
                        }
                        String line = serializeLegacyColored(lc).trim();
                        if (line.length() > MAX_LORE_LINE_LEN) {
                            line = line.substring(0, MAX_LORE_LINE_LEN).trim();
                        }
                        extracted.add(line);
                    }
                    loreLines = extracted;
                }
                customModelData = readCustomModelData(meta);

                Map<Enchantment, Integer> enchMap = meta.getEnchants();
                if (enchMap != null && !enchMap.isEmpty()) {
                    enchants = formatEnchants(enchMap);
                }

                PersistentDataContainer pdc = meta.getPersistentDataContainer();
                Set<NamespacedKey> keys = pdc.getKeys();
                if (!keys.isEmpty()) {
                    List<String> rawKeys = new ArrayList<>(keys.size());
                    Map<String, String> strMap = new LinkedHashMap<>();
                    Map<String, Long> numMap = readNumericPdc ? new LinkedHashMap<>() : null;
                    for (NamespacedKey nk : keys) {
                        String full = nk.getNamespace().toLowerCase(Locale.ROOT) + ":" + nk.getKey().toLowerCase(Locale.ROOT);
                        rawKeys.add(full);
                        if (isRelevantStringValueKey(full) && pdc.has(nk, PersistentDataType.STRING)) {
                            String val = pdc.get(nk, PersistentDataType.STRING);
                            if (val != null && !val.isBlank()) {
                                strMap.put(full, val.trim());
                            }
                        }
                        if (numMap != null && isGearNumericPdcKey(nk.getKey())) {
                            Number num = readNumericPdcValue(pdc, nk);
                            if (num != null) {
                                long v = num.longValue();
                                if (v > 0L && v < 1_000_000_000L) {
                                    numMap.put(full, v);
                                }
                            }
                        }
                    }
                    keyStrings = rawKeys;
                    pdcStrings = strMap;
                    if (numMap != null) {
                        pdcNumbers = numMap;
                    }
                }
            }
        }
        if (enchants.isEmpty() && !item.getEnchantments().isEmpty()) {
            enchants = formatEnchants(item.getEnchantments());
        }
        return new ExtractedItemData(plainName, legacyColoredName, loreLines, enchants, customModelData, keyStrings, pdcStrings, pdcNumbers);
    }

    private static boolean isGearNumericPdcKey(String keyName) {
        if (keyName == null || keyName.isBlank()) {
            return false;
        }
        String k = keyName.toLowerCase(Locale.ROOT);
        return k.contains("level")
                || k.contains("lvl")
                || k.contains("tier")
                || k.contains("star")
                || k.contains("upgrade")
                || k.contains("enhance")
                || k.contains("refine")
                || k.contains("quality")
                || k.equals("soul_size_pct")
                || k.equals("compression_ratio")
                || k.equals("heart_amount")
                || k.equals("ward_tier")
                || k.equals("explode_level");
    }

    private static InspectedGear modifierGearForCode(String code) {
        if (code == null) return null;
        return switch (code) {
            case "recombobulated" -> new InspectedGear("equip:mod:recombobulated", "Trang bị đã Recombobulate");
            case "runed" -> new InspectedGear("equip:mod:runed", "Trang bị đã gắn Rune");
            case "upgraded" -> new InspectedGear("equip:mod:upgraded", "Trang bị đã cường hóa");
            case "soulbound" -> new InspectedGear("equip:mod:soulbound", "Trang bị đã Khóa linh hồn");
            case "starred" -> new InspectedGear("equip:mod:starred", "Trang bị đã Đột phá Sao");
            case "charmed" -> new InspectedGear("equip:mod:charmed", "Trang bị gắn Charm / Linh hồn");
            case "custom_enchanted" -> new InspectedGear("equip:mod:custom_enchanted", "Trang bị có Phù phép Đặc biệt");
            case "legendary_tier" -> new InspectedGear("equip:mod:legendary_tier", "Vũ khí Huyền Thoại có Bậc/Cấp");
            case "locked" -> new InspectedGear("equip:mod:locked", "Trang bị đã Khóa bảo vệ");
            case "masterwork" -> new InspectedGear("equip:mod:masterwork", "Trang bị Masterwork / Cổ đại");
            default -> null;
        };
    }

    /**
     * Scans the player's root {@link PersistentDataContainer} keys to detect active progression systems
     * and bucketed numeric progression tiers (1 scan per session on the entity thread).
     */
    public static List<InspectedGear> inspectPlayerPdcSignals(Player player) {
        if (player == null) {
            return List.of();
        }
        PersistentDataContainer pdc = player.getPersistentDataContainer();
        Set<NamespacedKey> keys = pdc.getKeys();
        if (keys.isEmpty()) {
            return List.of();
        }
        Map<String, Object> entries = new LinkedHashMap<>(keys.size());
        for (NamespacedKey k : keys) {
            String ns = k.getNamespace().toLowerCase(Locale.ROOT);
            if (!isTrackedEcosystemNamespace(ns)) {
                continue;
            }
            String fullKey = ns + ":" + k.getKey().toLowerCase(Locale.ROOT);
            Object val = null;
            if (isProgressionKeyName(k.getKey())) {
                val = readNumericPdcValue(pdc, k);
            }
            entries.put(fullKey, val != null ? val : Boolean.TRUE);
        }
        return inspectPlayerPdcEntries(entries);
    }

    /**
     * Pure testable version of {@link #inspectPlayerPdcSignals(Player)} operating on namespaces only.
     */
    public static List<InspectedGear> inspectPlayerPdcNamespaces(Collection<String> namespaces) {
        if (namespaces == null || namespaces.isEmpty()) {
            return List.of();
        }
        Map<String, Object> map = new LinkedHashMap<>(namespaces.size());
        for (String ns : namespaces) {
            if (ns != null && !ns.isBlank()) {
                map.putIfAbsent(ns.trim().toLowerCase(Locale.ROOT) + ":active", Boolean.TRUE);
            }
        }
        return inspectPlayerPdcEntries(map);
    }

    /**
     * Pure testable PDC entry analyzer: emits both active system markers ({@code pdc_active:*})
     * and bounded numeric tier buckets ({@code pdc_prog:*}) for level/stage/realm/rebirth/haki/cultivation keys.
     */
    public static List<InspectedGear> inspectPlayerPdcEntries(Map<String, Object> pdcEntries) {
        if (pdcEntries == null || pdcEntries.isEmpty()) {
            return List.of();
        }
        Map<String, InspectedGear> out = new LinkedHashMap<>();
        int progCount = 0;

        for (Map.Entry<String, Object> entry : pdcEntries.entrySet()) {
            String rawFull = entry.getKey();
            if (rawFull == null || rawFull.isBlank()) {
                continue;
            }
            int colon = rawFull.indexOf(':');
            String ns = (colon > 0 ? rawFull.substring(0, colon) : rawFull).trim().toLowerCase(Locale.ROOT);
            String keyPart = (colon > 0 && colon + 1 < rawFull.length() ? rawFull.substring(colon + 1) : "")
                    .trim().toLowerCase(Locale.ROOT);
            if (!isTrackedEcosystemNamespace(ns)) {
                continue;
            }
            if (IGNORED_PLAYER_PDC_KEY_PARTS.contains(keyPart)) {
                continue;
            }
            String canonNs = canonicalNamespace(ns);
            String baseLabel = resolveEcosystemLabel(ns, canonNs);

            String activeKey = FeatureRegistry.sanitizeKey("pdc_active:" + canonNs);
            out.putIfAbsent(activeKey, new InspectedGear(activeKey, "PDC: " + baseLabel));

            if (progCount < MAX_PDC_PROG_SIGNALS && entry.getValue() instanceof Number num && isProgressionKeyName(keyPart)) {
                long v = num.longValue();
                if (v > 0L && v < 1_000_000_000L) {
                    String[] bucket = classifyProgressionBucket(keyPart, v);
                    String progKey = FeatureRegistry.sanitizeKey("pdc_prog:" + canonNs + ":" + bucket[0]);
                    if (!out.containsKey(progKey)) {
                        out.put(progKey, new InspectedGear(progKey, baseLabel + ": " + bucket[1]));
                        progCount++;
                    }
                }
            }
        }
        return List.copyOf(out.values());
    }

    static boolean isTrackedEcosystemNamespace(String rawNs) {
        if (rawNs == null || rawNs.isBlank()) {
            return false;
        }
        String ns = rawNs.trim().toLowerCase(Locale.ROOT);
        if (IGNORED_PDC_NAMESPACES.contains(ns)) {
            return false;
        }
        if (PLAYER_PDC_LABELS.containsKey(ns)) {
            return true;
        }
        for (String prefix : TRUSTED_ECOSYSTEM_PREFIXES) {
            if (ns.startsWith(prefix)) {
                return true;
            }
        }
        return false;
    }

    private static String canonicalNamespace(String ns) {
        if ("ledatrecombobulator".equals(ns)) {
            return "recombobulator";
        }
        if ("tutien_core".equals(ns) || "tutiencore".equals(ns)) {
            return "tutien";
        }
        if ("turtlebattlepass".equals(ns)) {
            return "turtlepass";
        }
        return ns.replace('-', '_');
    }

    private static String resolveEcosystemLabel(String rawNs, String canonNs) {
        String explicit = PLAYER_PDC_LABELS.get(rawNs);
        if (explicit != null) {
            return explicit;
        }
        String byCanon = PLAYER_PDC_LABELS.get(canonNs);
        if (byCanon != null) {
            return byCanon;
        }
        return "Hệ thống " + prettifySnakeCase(canonNs);
    }

    private static boolean isProgressionKeyName(String keyName) {
        if (keyName == null || keyName.isBlank()) {
            return false;
        }
        String k = keyName.toLowerCase(Locale.ROOT);
        return k.contains("level")
                || k.contains("lvl")
                || k.contains("stage")
                || k.contains("tier")
                || k.contains("rebirth")
                || k.contains("prestige")
                || k.contains("realm")
                || k.contains("canh_gioi")
                || k.contains("canhgioi")
                || k.contains("tu_vi")
                || k.contains("tuvi")
                || k.contains("cultivation")
                || k.contains("haki")
                || k.contains("bounty")
                || k.contains("mastery")
                || k.contains("power")
                || k.contains("rank")
                || k.contains("floor")
                || k.contains("wave")
                || k.contains("streak")
                || k.contains("auto_total_purchases")
                || k.contains("auto_total_spent_xu")
                || k.contains("auto_lvl_")
                || k.equals("soul_level")
                || k.equals("wand_tier")
                || k.equals("explode_level")
                || k.equals("forged_quality_pct")
                || k.equals("ward_tier");
    }

    private static Number readNumericPdcValue(PersistentDataContainer pdc, NamespacedKey nk) {
        if (pdc.has(nk, PersistentDataType.INTEGER)) {
            return pdc.get(nk, PersistentDataType.INTEGER);
        }
        if (pdc.has(nk, PersistentDataType.LONG)) {
            return pdc.get(nk, PersistentDataType.LONG);
        }
        if (pdc.has(nk, PersistentDataType.SHORT)) {
            return pdc.get(nk, PersistentDataType.SHORT);
        }
        if (pdc.has(nk, PersistentDataType.DOUBLE)) {
            Double d = pdc.get(nk, PersistentDataType.DOUBLE);
            return d != null && Double.isFinite(d) ? Math.round(d) : null;
        }
        return null;
    }

    private static String[] classifyProgressionBucket(String keyLower, long value) {
        boolean tierStyle = keyLower.contains("stage")
                || keyLower.contains("tier")
                || keyLower.contains("rebirth")
                || keyLower.contains("prestige")
                || keyLower.contains("realm")
                || keyLower.contains("canh_gioi")
                || keyLower.contains("canhgioi");
        if (tierStyle) {
            if (value <= 3L) return new String[]{"tier_1_3", "Bậc 1–3"};
            if (value <= 6L) return new String[]{"tier_4_6", "Bậc 4–6"};
            if (value <= 10L) return new String[]{"tier_7_10", "Bậc 7–10"};
            return new String[]{"tier_11p", "Bậc 11+"};
        }
        if (value <= 9L) return new String[]{"lv_1_9", "Cấp 1–9"};
        if (value <= 24L) return new String[]{"lv_10_24", "Cấp 10–24"};
        if (value <= 49L) return new String[]{"lv_25_49", "Cấp 25–49"};
        if (value <= 99L) return new String[]{"lv_50_99", "Cấp 50–99"};
        return new String[]{"lv_100p", "Cấp 100+"};
    }

    private static void collectFromItem(
            ItemStack item,
            String slotGroup,
            Map<String, InspectedGear> gears,
            Map<String, InspectedGear> modifiers
    ) {
        if (item == null) {
            return;
        }
        Material mat = item.getType();
        if (mat == null || mat.isAir()) {
            return;
        }
        ExtractedItemData data = extractItemData(item, false);
        EquipmentSnapshot snap = inspectRawItem(
                mat.name(),
                data.plainName(),
                data.legacyColoredName(),
                data.loreLines(),
                data.enchants(),
                data.customModelData(),
                data.keyStrings(),
                data.pdcStrings(),
                slotGroup
        );
        for (InspectedGear g : snap.gears()) {
            gears.merge(g.key(), g, EquipmentPdcInspector::preferRicherGear);
        }
        for (InspectedGear m : snap.modifiers()) {
            modifiers.putIfAbsent(m.key(), m);
        }
    }

    private static InspectedGear preferRicherGear(InspectedGear existing, InspectedGear incoming) {
        if (existing == null) {
            return incoming;
        }
        if (incoming == null) {
            return existing;
        }
        String em = existing.metaJson() == null ? "" : existing.metaJson();
        String im = incoming.metaJson() == null ? "" : incoming.metaJson();
        return im.length() > em.length() ? incoming : existing;
    }

    private static String serializeLegacyColored(Component component) {
        if (component == null) {
            return "";
        }
        return AMPERSAND_HEX_SERIALIZER.serialize(component);
    }

    @SuppressWarnings("deprecation")
    private static int readCustomModelData(ItemMeta meta) {
        if (meta != null && meta.hasCustomModelData()) {
            return meta.getCustomModelData();
        }
        return 0;
    }

    private static List<String> formatEnchants(Map<Enchantment, Integer> enchMap) {
        List<String> list = new ArrayList<>(enchMap.size());
        for (Map.Entry<Enchantment, Integer> e : enchMap.entrySet()) {
            if (e.getKey() == null) {
                continue;
            }
            String keyName = e.getKey().getKey().getKey();
            String pretty = prettifySnakeCase(keyName);
            int lvl = e.getValue() == null ? 1 : e.getValue();
            list.add(lvl > 0 ? pretty + " " + toRoman(lvl) : pretty);
        }
        Collections.sort(list);
        if (list.size() > MAX_ENCHANTS) {
            return List.copyOf(list.subList(0, MAX_ENCHANTS));
        }
        return List.copyOf(list);
    }

    private static String prettifySnakeCase(String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        String[] parts = raw.trim().toLowerCase(Locale.ROOT).split("[_-]+");
        StringBuilder sb = new StringBuilder();
        for (String p : parts) {
            if (p.isEmpty()) continue;
            if (!sb.isEmpty()) sb.append(' ');
            sb.append(Character.toUpperCase(p.charAt(0)));
            if (p.length() > 1) sb.append(p.substring(1));
        }
        return sb.toString();
    }

    private static String toRoman(int n) {
        return switch (n) {
            case 1 -> "I";
            case 2 -> "II";
            case 3 -> "III";
            case 4 -> "IV";
            case 5 -> "V";
            case 6 -> "VI";
            case 7 -> "VII";
            case 8 -> "VIII";
            case 9 -> "IX";
            case 10 -> "X";
            default -> String.valueOf(n);
        };
    }

    private static boolean isRelevantStringValueKey(String fullKeyLower) {
        return fullKeyLower.contains("mmoitems_item_id")
                || fullKeyLower.contains("mmoitems_item_type")
                || fullKeyLower.endsWith(":item-id")
                || fullKeyLower.endsWith(":item_id")
                || fullKeyLower.endsWith(":id")
                || fullKeyLower.endsWith(":ei-id")
                || fullKeyLower.endsWith(":pickaxe_id")
                || fullKeyLower.endsWith(":bundle_id")
                || fullKeyLower.endsWith(":mythic_type")
                || fullKeyLower.endsWith(":mythic_tool_type")
                || fullKeyLower.endsWith(":slimefun_item")
                || fullKeyLower.endsWith(":template")
                || fullKeyLower.endsWith(":forged_template_id")
                || fullKeyLower.endsWith(":soul_item_id")
                || fullKeyLower.endsWith(":miner_type")
                || fullKeyLower.endsWith(":material_id")
                || fullKeyLower.endsWith(":chip_id")
                || fullKeyLower.endsWith(":wand_kind")
                || fullKeyLower.endsWith(":hoe_id")
                || fullKeyLower.endsWith(":ability_id")
                || fullKeyLower.endsWith(":charge_id")
                || fullKeyLower.endsWith(":ledathorse_horse_id")
                || fullKeyLower.endsWith(":egg_id")
                || fullKeyLower.endsWith(":block_id")
                || fullKeyLower.endsWith(":defense_structure_type")
                || fullKeyLower.endsWith(":herb_id")
                || fullKeyLower.endsWith(":crate_key.id")
                || fullKeyLower.endsWith(":charm_id")
                || fullKeyLower.endsWith(":fruit_id")
                || fullKeyLower.endsWith(":fruit")
                || fullKeyLower.endsWith(":pet_id")
                || fullKeyLower.endsWith(":weapon_id")
                || fullKeyLower.endsWith(":armor_id")
                || fullKeyLower.endsWith(":artifact_id")
                || fullKeyLower.endsWith(":museum_artifact")
                || fullKeyLower.endsWith(":rod_id")
                || fullKeyLower.endsWith(":custom_id")
                || fullKeyLower.endsWith(":minion_type")
                || fullKeyLower.endsWith(":weapon_type")
                || fullKeyLower.endsWith(":type");
    }

    /**
     * Backward-compatible 5-arg pure equipment + modifier classifier.
     */
    public static EquipmentSnapshot inspectRawItem(
            String materialName,
            String rawDisplayName,
            Collection<String> pdcKeysLower,
            Map<String, String> pdcStringsLower,
            String slotGroup
    ) {
        return inspectRawItem(
                materialName,
                rawDisplayName,
                rawDisplayName,
                List.of(),
                List.of(),
                0,
                pdcKeysLower,
                pdcStringsLower,
                slotGroup
        );
    }

    /**
     * Full pure equipment + modifier classifier producing both clean feature labels
     * and compact deterministic JSON metadata (lore, enchants, material, CMD, modifiers) for {@code fn_dict.meta}.
     */
    public static EquipmentSnapshot inspectRawItem(
            String materialName,
            String rawDisplayName,
            String legacyColoredName,
            List<String> legacyLoreLines,
            List<String> enchants,
            int customModelData,
            Collection<String> pdcKeysLower,
            Map<String, String> pdcStringsLower,
            String slotGroup
    ) {
        String mat = materialName == null ? "" : materialName.trim().toUpperCase(Locale.ROOT);
        if (mat.isEmpty() || "AIR".equals(mat)) {
            return new EquipmentSnapshot(List.of(), List.of());
        }
        List<InspectedGear> gears = new ArrayList<>(2);
        List<InspectedGear> modifiers = new ArrayList<>(5);

        String cleanName = sanitizeDisplayLabel(rawDisplayName);
        Collection<String> keys = pdcKeysLower == null ? List.of() : pdcKeysLower;
        Map<String, String> strings = pdcStringsLower == null ? Map.of() : pdcStringsLower;

        boolean hasCustomGearPdc = false;
        boolean hasLedatPickaxe = false;
        boolean hasLegendaryTier = false;
        boolean recombobulated = false;
        boolean runed = false;
        boolean upgraded = false;
        boolean soulbound = false;
        boolean starred = false;
        boolean charmed = false;
        boolean customEnchanted = false;
        boolean locked = false;
        boolean masterwork = false;
        boolean hasCupNo = false;
        boolean hasBuilderWand = false;
        boolean hasHeartItem = false;
        boolean hasRecombItem = false;
        boolean hasHorseVoucher = false;

        String mmoItemId = null;
        String legendaryWeaponId = null;
        String mythicToolId = null;
        String abilityId = null;
        String crateKeyId = null;
        String sellwandKind = null;
        String scytherHoeId = null;
        String fishingRodId = null;
        String customPluginId = null;
        String detectedSource = "vanilla";
        String firstCustomNamespace = null;

        for (String fullKey : keys) {
            if (fullKey == null || fullKey.isBlank()) {
                continue;
            }
            String k = fullKey.toLowerCase(Locale.ROOT);
            int colon = k.indexOf(':');
            if (colon <= 0) {
                continue;
            }
            String ns = k.substring(0, colon);
            String keyPart = k.substring(colon + 1);
            if (IGNORED_ITEM_PDC_KEY_PARTS.contains(keyPart)) {
                continue;
            }

            if (ns.equals("mmoitems")) {
                hasCustomGearPdc = true;
                if ("vanilla".equals(detectedSource)) {
                    detectedSource = "mmoitems";
                }
                if ("mmoitems_item_id".equals(keyPart) || "item-id".equals(keyPart)
                        || "item_id".equals(keyPart) || "id".equals(keyPart)) {
                    String candidate = strings.get(k);
                    if (candidate != null && !candidate.isBlank()) {
                        mmoItemId = candidate;
                    }
                }
                if ("mmoitems_upgrade_level".equals(keyPart)) {
                    upgraded = true;
                }
            } else if (ns.equals("ledatlegendaryweapons") || ns.equals("legendaryweapons")) {
                hasCustomGearPdc = true;
                detectedSource = "legendary";
                if ("weapon_type".equals(keyPart) || "weapon_id".equals(keyPart) || "id".equals(keyPart)) {
                    String candidate = strings.get(k);
                    if (candidate != null && !candidate.isBlank()) {
                        legendaryWeaponId = candidate;
                    }
                }
                if ("tier".equals(keyPart) || "upgrade_level".equals(keyPart)) {
                    hasLegendaryTier = true;
                }
            } else if (ns.equals("ledatmythictools") || ns.equals("mythictools")) {
                hasCustomGearPdc = true;
                detectedSource = "mythictools";
                if ("mythic_tool_type".equals(keyPart) || "tool_id".equals(keyPart)
                        || "id".equals(keyPart) || "type".equals(keyPart)) {
                    String candidate = strings.get(k);
                    if (candidate != null && !candidate.isBlank()) {
                        mythicToolId = candidate;
                    }
                }
            } else if (ns.equals("ledatpickaxe")) {
                hasCustomGearPdc = true;
                hasLedatPickaxe = true;
                detectedSource = "ledatpickaxe";
            } else if (ns.equals("ledatabilities")) {
                hasCustomGearPdc = true;
                detectedSource = "ledatabilities";
                if ("ability_id".equals(keyPart)) {
                    String candidate = strings.get(k);
                    if (candidate != null && !candidate.isBlank()) {
                        abilityId = candidate;
                    }
                }
            } else if (ns.equals("excellentcrates")) {
                hasCustomGearPdc = true;
                detectedSource = "excellentcrates";
                if ("crate_key.id".equals(keyPart)) {
                    String candidate = strings.get(k);
                    if (candidate != null && !candidate.isBlank()) {
                        crateKeyId = candidate;
                    }
                }
            } else if (ns.equals("ledatsellwands")) {
                hasCustomGearPdc = true;
                detectedSource = "ledatsellwands";
                if ("wand_kind".equals(keyPart)) {
                    String candidate = strings.get(k);
                    if (candidate != null && !candidate.isBlank()) {
                        sellwandKind = candidate;
                    }
                }
                if (keyPart.startsWith("wand_ench_")) {
                    customEnchanted = true;
                }
            } else if (ns.equals("ledatscyther")) {
                hasCustomGearPdc = true;
                detectedSource = "ledatscyther";
                if ("hoe_id".equals(keyPart)) {
                    String candidate = strings.get(k);
                    if (candidate != null && !candidate.isBlank()) {
                        scytherHoeId = candidate;
                    }
                }
            } else if (ns.equals("ledatfishing")) {
                hasCustomGearPdc = true;
                detectedSource = "ledatfishing";
                if ("rod_id".equals(keyPart)) {
                    String candidate = strings.get(k);
                    if (candidate != null && !candidate.isBlank()) {
                        fishingRodId = candidate;
                    }
                }
            } else if (ns.equals("ledatcupno")) {
                hasCustomGearPdc = true;
                detectedSource = "ledatcupno";
                if ("explode_level".equals(keyPart)) {
                    hasCupNo = true;
                    upgraded = true;
                }
            } else if (ns.equals("ledatbuilderwand")) {
                hasCustomGearPdc = true;
                detectedSource = "ledatbuilderwand";
                if ("builder_wand".equals(keyPart)) {
                    hasBuilderWand = true;
                }
            } else if (ns.equals("ledatlifesteal")) {
                hasCustomGearPdc = true;
                detectedSource = "ledatlifesteal";
                if ("heart_item".equals(keyPart)) {
                    hasHeartItem = true;
                }
            } else if (ns.equals("ledathorse")) {
                hasCustomGearPdc = true;
                detectedSource = "ledathorse";
                if ("ledathorse_horse_id".equals(keyPart)) {
                    String candidate = strings.get(k);
                    if (candidate != null && !candidate.isBlank()) {
                        customPluginId = "horse_" + candidate;
                    }
                } else if ("horse_voucher".equals(keyPart)) {
                    hasHorseVoucher = true;
                }
            } else if (ns.equals("nexo") || ns.equals("oraxen") || ns.equals("itemsadder")
                    || ns.equals("executableitems") || ns.equals("craftengine")
                    || ns.equals("mythicmobs") || ns.equals("crucible") || ns.equals("mythiccrucible")
                    || ns.equals("slimefun") || ns.equals("ledattheforge")
                    || ns.equals("evenmorefish") || ns.equals("survivalworldcontent")
                    || isTrackedEcosystemNamespace(ns)) {
                hasCustomGearPdc = true;
                String canonNs = canonicalNamespace(ns);
                if (firstCustomNamespace == null) {
                    firstCustomNamespace = canonNs;
                }
                if ("vanilla".equals(detectedSource)) {
                    detectedSource = canonNs;
                }
                if ("evenmorefish".equals(ns) && keyPart.startsWith("customrod-")) {
                    customPluginId = "rod_" + keyPart.substring("customrod-".length());
                } else if (isCustomItemIdSuffix(keyPart)) {
                    String candidate = strings.get(k);
                    if (candidate != null && !candidate.isBlank()) {
                        customPluginId = candidate;
                    }
                }
            }

            if ("recombobulated".equals(keyPart) || (ns.contains("recomb") && !keyPart.equals("recombobulator_item"))) {
                recombobulated = true;
            }
            if ("recombobulator_item".equals(keyPart)) {
                hasRecombItem = true;
            }
            if (k.contains("rune_id") || ns.equals("ledatrunes") || keyPart.startsWith("rune_socket_")) {
                runed = true;
            }
            if (k.contains("mmoupgrade") || k.contains("upgrade_level") || k.contains("enhance_level")
                    || k.contains("refine_level") || k.contains("temper_level")
                    || "ledattheforge:quality".equals(k) || "ledattheforge:forged_avg_multiplier".equals(k)
                    || "ledattheforge:forged_quality_pct".equals(k) || "ledattheforge:ward_tier".equals(k)
                    || "ledattheforge:ae_armor_roll".equals(k)
                    || "ledatboxupgrades:base_levels".equals(k)
                    || ns.equals("bm-enchant") || ns.equals("bmenchant") || ns.equals("ledatbm-enchant")) {
                upgraded = true;
            }
            if ("masterwork-item-instance".equals(keyPart) || "forge-state".equals(keyPart) || "forge-profile".equals(keyPart)) {
                masterwork = true;
                upgraded = true;
            }
            if (k.contains("soulbound")) {
                soulbound = true;
            }
            if (ns.equals("ledatlockitems") && "locked".equals(keyPart)) {
                locked = true;
            }
            if (k.contains("dungeon_stars") || keyPart.equals("star") || keyPart.equals("stars")
                    || k.contains("awaken") || k.contains("ascend")) {
                starred = true;
            }
            if (ns.equals("bm-charms") || ns.equals("bmcharms") || k.contains("charm_id")
                    || ns.equals("bm-bosssoul") || ns.equals("bmbosssoul") || ns.equals("ledatbm-bosssoul")
                    || ns.equals("bmsoul") || k.contains("bosssoul") || "soul_item_id".equals(keyPart)) {
                charmed = true;
            }
            if (ns.equals("ecoenchants") || ns.equals("excellentenchants")
                    || ns.equals("advancedenchantments") || ns.equals("crazyenchantments")
                    || ns.equals("bm-enchant") || ns.equals("bmenchant") || ns.equals("ledatbm-enchant")
                    || "bm_enchants".equals(keyPart) || "bm_tomes".equals(keyPart)
                    || "venchants-key".equals(keyPart)) {
                customEnchanted = true;
            }
        }

        List<String> modList = new ArrayList<>(10);
        if (recombobulated) modList.add("recombobulated");
        if (masterwork) modList.add("masterwork");
        if (runed) modList.add("runed");
        if (upgraded) modList.add("upgraded");
        if (soulbound) modList.add("soulbound");
        if (locked) modList.add("locked");
        if (starred) modList.add("starred");
        if (charmed) modList.add("charmed");
        if (customEnchanted) modList.add("custom_enchanted");
        if (hasLegendaryTier) modList.add("legendary_tier");

        String gearKey = null;
        String gearLabel = null;
        String resolvedCustomId = "";

        if (mmoItemId != null && !mmoItemId.isBlank()) {
            resolvedCustomId = mmoItemId.trim();
            String idSlug = MenuEconCatalog.buildItemSlug(resolvedCustomId);
            gearKey = FeatureRegistry.sanitizeKey("equip:mmo:" + idSlug);
            String label = !cleanName.isBlank()
                    ? "Trang bị MMO: " + cleanName
                    : "Trang bị MMO: " + resolvedCustomId;
            gearLabel = truncateLabel(label, 56);
        } else if (legendaryWeaponId != null && !legendaryWeaponId.isBlank()) {
            resolvedCustomId = legendaryWeaponId.trim();
            String idSlug = MenuEconCatalog.buildItemSlug(resolvedCustomId);
            gearKey = FeatureRegistry.sanitizeKey("equip:legendary:" + idSlug);
            String label = !cleanName.isBlank()
                    ? "Vũ khí Huyền Thoại: " + cleanName
                    : "Vũ khí Huyền Thoại: " + prettifySnakeCase(resolvedCustomId);
            gearLabel = truncateLabel(label, 56);
        } else if (mythicToolId != null && !mythicToolId.isBlank()) {
            resolvedCustomId = mythicToolId.trim();
            String idSlug = MenuEconCatalog.buildItemSlug(resolvedCustomId);
            gearKey = FeatureRegistry.sanitizeKey("equip:tool:" + idSlug);
            String label = !cleanName.isBlank()
                    ? "Công cụ Mythic: " + cleanName
                    : "Công cụ Mythic: " + prettifySnakeCase(resolvedCustomId);
            gearLabel = truncateLabel(label, 56);
        } else if (abilityId != null && !abilityId.isBlank()) {
            resolvedCustomId = abilityId.trim();
            String idSlug = MenuEconCatalog.buildItemSlug(resolvedCustomId);
            gearKey = FeatureRegistry.sanitizeKey("equip:ability:" + idSlug);
            String label = !cleanName.isBlank()
                    ? "Kỹ năng BoxPvP: " + cleanName
                    : "Kỹ năng BoxPvP: " + prettifySnakeCase(resolvedCustomId);
            gearLabel = truncateLabel(label, 56);
        } else if (crateKeyId != null && !crateKeyId.isBlank()) {
            resolvedCustomId = crateKeyId.trim();
            String idSlug = MenuEconCatalog.buildItemSlug(resolvedCustomId);
            gearKey = FeatureRegistry.sanitizeKey("equip:key:" + idSlug);
            String label = !cleanName.isBlank()
                    ? "Chìa khóa Hòm: " + cleanName
                    : "Chìa khóa Hòm: " + prettifySnakeCase(resolvedCustomId);
            gearLabel = truncateLabel(label, 56);
        } else if (sellwandKind != null && !sellwandKind.isBlank()) {
            resolvedCustomId = sellwandKind.trim();
            String idSlug = MenuEconCatalog.buildItemSlug(resolvedCustomId);
            gearKey = FeatureRegistry.sanitizeKey("equip:tool:sellwand_" + idSlug);
            String label = !cleanName.isBlank()
                    ? "Gậy Bán Đồ: " + cleanName
                    : "Gậy Bán Đồ: " + prettifySnakeCase(resolvedCustomId);
            gearLabel = truncateLabel(label, 56);
        } else if (scytherHoeId != null && !scytherHoeId.isBlank()) {
            resolvedCustomId = scytherHoeId.trim();
            String idSlug = MenuEconCatalog.buildItemSlug(resolvedCustomId);
            gearKey = FeatureRegistry.sanitizeKey("equip:tool:scyther_" + idSlug);
            String label = !cleanName.isBlank()
                    ? "Lưỡi Hái: " + cleanName
                    : "Lưỡi Hái: " + prettifySnakeCase(resolvedCustomId);
            gearLabel = truncateLabel(label, 56);
        } else if (fishingRodId != null && !fishingRodId.isBlank()) {
            resolvedCustomId = fishingRodId.trim();
            String idSlug = MenuEconCatalog.buildItemSlug(resolvedCustomId);
            gearKey = FeatureRegistry.sanitizeKey("equip:tool:rod_" + idSlug);
            String label = !cleanName.isBlank()
                    ? "Cần Câu: " + cleanName
                    : "Cần Câu: " + prettifySnakeCase(resolvedCustomId);
            gearLabel = truncateLabel(label, 56);
        } else if (hasCupNo) {
            gearKey = "equip:tool:cupno";
            gearLabel = !cleanName.isBlank() ? truncateLabel("Cúp Nổ: " + cleanName, 56) : "Cúp Nổ (LeDatCupNo)";
        } else if (hasBuilderWand) {
            gearKey = "equip:tool:builder_wand";
            gearLabel = !cleanName.isBlank() ? truncateLabel("Gậy Xây Dựng: " + cleanName, 56) : "Gậy Xây Dựng";
        } else if (hasHeartItem) {
            gearKey = "equip:custom:lifesteal_heart";
            gearLabel = !cleanName.isBlank() ? truncateLabel("Tim LifeSteal: " + cleanName, 56) : "Tim LifeSteal";
        } else if (hasRecombItem) {
            gearKey = "equip:custom:recombobulator_stone";
            gearLabel = !cleanName.isBlank() ? truncateLabel("Đá Recomb: " + cleanName, 56) : "Đá Recombobulator";
        } else if (hasHorseVoucher) {
            gearKey = "equip:custom:horse_voucher";
            gearLabel = !cleanName.isBlank() ? truncateLabel("Thẻ Thú cưỡi: " + cleanName, 56) : "Thẻ Thú cưỡi";
        } else if (customPluginId != null && !customPluginId.isBlank()) {
            resolvedCustomId = customPluginId.trim();
            String idSlug = MenuEconCatalog.buildItemSlug(resolvedCustomId);
            gearKey = FeatureRegistry.sanitizeKey("equip:custom:" + idSlug);
            String label = !cleanName.isBlank()
                    ? "Trang bị Custom: " + cleanName
                    : "Trang bị Custom: " + resolvedCustomId;
            gearLabel = truncateLabel(label, 56);
        } else if (hasLedatPickaxe) {
            gearKey = "equip:tool:ledat_pickaxe";
            gearLabel = !cleanName.isBlank() ? truncateLabel("Cúp: " + cleanName, 56) : "Cúp LeDatPickaxe";
        } else if (hasCustomGearPdc && !cleanName.isBlank() && firstCustomNamespace != null) {
            String slug = MenuEconCatalog.buildItemSlug(cleanName);
            if (!slug.isBlank()) {
                gearKey = FeatureRegistry.sanitizeKey("equip:" + firstCustomNamespace + ":" + slug);
                gearLabel = truncateLabel("Trang bị " + prettifySnakeCase(firstCustomNamespace) + ": " + cleanName, 56);
            }
        }

        if (gearKey == null) {
            InspectedGear vanilla = classifyVanillaGear(mat, slotGroup, hasCustomGearPdc);
            if (vanilla != null) {
                gearKey = vanilla.key();
                gearLabel = vanilla.displayName();
            }
        }

        if (gearKey != null && gearLabel != null) {
            String metaJson = buildEquipmentMetaJson(
                    gearLabel,
                    legacyColoredName,
                    mat,
                    slotGroup,
                    detectedSource,
                    resolvedCustomId,
                    customModelData,
                    enchants,
                    modList,
                    legacyLoreLines
            );
            gears.add(new InspectedGear(gearKey, gearLabel, metaJson));
        }

        boolean relevantForModifiers = !gears.isEmpty() || "armor".equals(slotGroup) || isTrackedWeaponOrTool(mat);
        if (relevantForModifiers) {
            if (recombobulated) {
                modifiers.add(new InspectedGear("equip:mod:recombobulated", "Trang bị đã Recombobulate"));
            }
            if (runed) {
                modifiers.add(new InspectedGear("equip:mod:runed", "Trang bị đã gắn Rune"));
            }
            if (upgraded) {
                modifiers.add(new InspectedGear("equip:mod:upgraded", "Trang bị đã cường hóa"));
            }
            if (soulbound) {
                modifiers.add(new InspectedGear("equip:mod:soulbound", "Trang bị đã Khóa linh hồn"));
            }
            if (starred) {
                modifiers.add(new InspectedGear("equip:mod:starred", "Trang bị đã Đột phá Sao"));
            }
            if (charmed) {
                modifiers.add(new InspectedGear("equip:mod:charmed", "Trang bị gắn Charm / Linh hồn"));
            }
            if (customEnchanted) {
                modifiers.add(new InspectedGear("equip:mod:custom_enchanted", "Trang bị có Phù phép Đặc biệt"));
            }
            if (hasLegendaryTier) {
                modifiers.add(new InspectedGear("equip:mod:legendary_tier", "Vũ khí Huyền Thoại có Bậc/Cấp"));
            }
            if (locked) {
                modifiers.add(new InspectedGear("equip:mod:locked", "Trang bị đã Khóa bảo vệ"));
            }
            if (masterwork) {
                modifiers.add(new InspectedGear("equip:mod:masterwork", "Trang bị Masterwork / Cổ đại"));
            }
        }

        return new EquipmentSnapshot(List.copyOf(gears), List.copyOf(modifiers));
    }

    /**
     * Pure item-quality scorer returning a deterministic score (0..160) and rarity tier (1..4).
     */
    public static ScoredGearItem scoreRawItem(
            String materialName,
            String rawDisplayName,
            String legacyColoredName,
            List<String> legacyLoreLines,
            List<String> enchants,
            int customModelData,
            Collection<String> pdcKeysLower,
            Map<String, String> pdcStringsLower,
            Map<String, Long> pdcNumbersLower,
            String slotGroup
    ) {
        EquipmentSnapshot snap = inspectRawItem(
                materialName,
                rawDisplayName,
                legacyColoredName,
                legacyLoreLines,
                enchants,
                customModelData,
                pdcKeysLower,
                pdcStringsLower,
                slotGroup
        );
        if (snap.gears().isEmpty()) {
            return null;
        }
        InspectedGear primaryGear = snap.gears().get(0);
        String key = primaryGear.key();
        String mat = materialName == null ? "" : materialName.trim().toUpperCase(Locale.ROOT);

        int baseScore = computeBaseGearScore(key, mat, pdcKeysLower);
        int rarityKeywordBonus = computeRarityKeywordBonus(rawDisplayName, legacyLoreLines);
        List<String> modCodes = extractModifierCodes(snap.modifiers());
        int modifierBonus = computeModifierScore(modCodes);
        int pdcNumBonus = computeNumericPdcBonus(pdcNumbersLower);
        int enchantBonus = computeEnchantBonus(enchants);

        int runeSocketCount = 0;
        if (pdcKeysLower != null) {
            for (String k : pdcKeysLower) {
                if (k != null && k.toLowerCase(Locale.ROOT).contains("rune_socket_")) {
                    runeSocketCount++;
                }
            }
        }
        int runeSocketBonus = runeSocketCount > 1 ? Math.min(12, (runeSocketCount - 1) * 4) : 0;

        int itemScore = Math.max(1, Math.min(160,
                baseScore + rarityKeywordBonus + modifierBonus + pdcNumBonus + enchantBonus + runeSocketBonus));
        int rarityTier = itemScore >= LEGENDARY_SCORE_THRESHOLD ? 4
                : itemScore >= HIGH_TIER_SCORE_THRESHOLD ? 3
                : itemScore >= 24 ? 2 : 1;

        String cleanSlot = normalizeSlotGroup(slotGroup);
        return new ScoredGearItem(primaryGear, itemScore, rarityTier, cleanSlot, 1, modCodes);
    }

    /**
     * Pure profile aggregator: deduplicates items by key, merges quantities, ranks top items,
     * and computes total gear power + high-tier / legendary counts.
     */
    public static PlayerGearProfile buildGearProfile(
            List<ScoredGearItem> rawItems,
            List<InspectedGear> extraModifiers
    ) {
        if ((rawItems == null || rawItems.isEmpty()) && (extraModifiers == null || extraModifiers.isEmpty())) {
            return PlayerGearProfile.empty();
        }
        Map<String, ScoredGearItem> merged = new LinkedHashMap<>();
        Map<String, InspectedGear> uniqueMods = new LinkedHashMap<>();
        if (extraModifiers != null) {
            for (InspectedGear m : extraModifiers) {
                if (m != null && m.key() != null && !m.key().isBlank()) {
                    uniqueMods.putIfAbsent(m.key(), m);
                }
            }
        }
        if (rawItems != null) {
            for (ScoredGearItem item : rawItems) {
                if (item == null || item.gear() == null || item.gear().key() == null) {
                    continue;
                }
                for (String code : item.modifiers()) {
                    InspectedGear mg = modifierGearForCode(code);
                    if (mg != null) {
                        uniqueMods.putIfAbsent(mg.key(), mg);
                    }
                }
                merged.compute(item.gear().key(), (ignored, prev) -> {
                    if (prev == null) {
                        return new ScoredGearItem(
                                item.gear(),
                                item.itemScore(),
                                item.rarityTier(),
                                normalizeSlotGroup(item.slotGroup()),
                                Math.max(1, Math.min(99, item.quantity())),
                                item.modifiers()
                        );
                    }
                    int nextQty = Math.min(99, prev.quantity() + Math.max(1, item.quantity()));
                    ScoredGearItem best = item.itemScore() > prev.itemScore() ? item : prev;
                    String preferredSlot = !"inventory".equals(prev.slotGroup()) ? prev.slotGroup() : item.slotGroup();
                    InspectedGear richerGear = preferRicherGear(prev.gear(), item.gear());
                    return new ScoredGearItem(
                            richerGear,
                            best.itemScore(),
                            Math.max(prev.rarityTier(), item.rarityTier()),
                            normalizeSlotGroup(preferredSlot),
                            nextQty,
                            best.modifiers().size() >= prev.modifiers().size() ? best.modifiers() : prev.modifiers()
                    );
                });
            }
        }

        if (merged.isEmpty()) {
            return new PlayerGearProfile(
                    0, 0, 0, 0, 0, List.of(),
                    new EquipmentSnapshot(List.of(), List.copyOf(uniqueMods.values()))
            );
        }

        long totalScoreLong = 0L;
        int highTierCount = 0;
        int legendaryCount = 0;
        int modifiedCount = 0;
        int trackedItemCount = 0;

        for (ScoredGearItem item : merged.values()) {
            int qty = Math.max(1, item.quantity());
            trackedItemCount += qty;
            int duplicateBonus = qty > 1 ? Math.min(30, (int) Math.round((qty - 1) * item.itemScore() * 0.35)) : 0;
            totalScoreLong += item.itemScore() + duplicateBonus;
            if (item.rarityTier() >= 3) {
                highTierCount += qty;
            }
            if (item.rarityTier() >= 4) {
                legendaryCount += qty;
            }
            if (!item.modifiers().isEmpty()) {
                modifiedCount += qty;
            }
        }

        int totalScore = (int) Math.min(99_999L, totalScoreLong);
        List<ScoredGearItem> sorted = new ArrayList<>(merged.values());
        sorted.sort((a, b) -> {
            int cmp = Integer.compare(b.itemScore(), a.itemScore());
            if (cmp != 0) return cmp;
            cmp = Integer.compare(b.rarityTier(), a.rarityTier());
            if (cmp != 0) return cmp;
            return Integer.compare(b.quantity(), a.quantity());
        });

        List<ScoredGearItem> topItems = sorted.size() > MAX_PROFILE_TOP_ITEMS
                ? List.copyOf(sorted.subList(0, MAX_PROFILE_TOP_ITEMS))
                : List.copyOf(sorted);

        List<InspectedGear> allGears = new ArrayList<>(merged.size());
        for (ScoredGearItem item : sorted) {
            allGears.add(item.gear());
        }
        return new PlayerGearProfile(
                totalScore,
                highTierCount,
                legendaryCount,
                modifiedCount,
                trackedItemCount,
                topItems,
                new EquipmentSnapshot(List.copyOf(allGears), List.copyOf(uniqueMods.values()))
        );
    }

    /**
     * Serializes a player's gear profile + rank/economy hints into a compact JSON string strictly bounded at
     * {@value #MAX_GEAR_SUMMARY_LEN} chars for {@code fn_player_snapshot.gear_summary}.
     */
    public static String encodePlayerGearSummary(
            PlayerGearProfile profile,
            String rankGroup,
            long pointsBalance,
            long chuyenXuApplied
    ) {
        if (profile == null || (profile.totalScore() <= 0 && profile.topItems().isEmpty())) {
            return "";
        }
        List<ScoredGearItem> top = profile.topItems();
        for (int limit = top.size(); limit >= 0; limit--) {
            String candidate = serializeGearSummaryJson(
                    profile,
                    rankGroup,
                    pointsBalance,
                    chuyenXuApplied,
                    limit == 0 ? List.of() : top.subList(0, limit)
            );
            if (candidate.length() <= MAX_GEAR_SUMMARY_LEN) {
                return candidate;
            }
        }
        String minimal = serializeGearSummaryJson(profile, "", -1L, -1L, List.of());
        return minimal.length() <= MAX_GEAR_SUMMARY_LEN ? minimal : "";
    }

    private static String serializeGearSummaryJson(
            PlayerGearProfile profile,
            String rankGroup,
            long pointsBalance,
            long chuyenXuApplied,
            List<ScoredGearItem> items
    ) {
        StringBuilder sb = new StringBuilder(256);
        sb.append("{\"v\":1");
        if (rankGroup != null && !rankGroup.isBlank()) {
            sb.append(",\"rk\":");
            appendJsonString(sb, truncateLabel(rankGroup.trim().toLowerCase(Locale.ROOT), 24));
        }
        if (pointsBalance >= 0L) {
            sb.append(",\"pts\":").append(pointsBalance);
        }
        if (chuyenXuApplied >= 0L) {
            sb.append(",\"cx\":").append(chuyenXuApplied);
        }
        sb.append(",\"ic\":").append(Math.max(0, profile.trackedItemCount()));
        sb.append(",\"leg\":").append(Math.max(0, profile.legendaryCount()));
        sb.append(",\"mod\":").append(Math.max(0, profile.modifiedCount()));
        sb.append(",\"it\":[");
        for (int i = 0; i < items.size(); i++) {
            ScoredGearItem it = items.get(i);
            if (i > 0) sb.append(',');
            sb.append("{\"k\":");
            appendJsonString(sb, truncateLabel(it.gear().key(), 64));
            sb.append(",\"s\":").append(Math.max(0, it.itemScore()));
            sb.append(",\"r\":").append(Math.max(1, Math.min(4, it.rarityTier())));
            if (it.quantity() > 1) {
                sb.append(",\"q\":").append(Math.min(99, it.quantity()));
            }
            String sl = shortSlotCode(it.slotGroup());
            if (!sl.isEmpty()) {
                sb.append(",\"sl\":");
                appendJsonString(sb, sl);
            }
            sb.append('}');
        }
        sb.append("]}");
        return sb.toString();
    }

    private static String shortSlotCode(String slotGroup) {
        if (slotGroup == null) return "";
        return switch (slotGroup) {
            case "armor" -> "a";
            case "weapon" -> "w";
            case "offhand" -> "o";
            case "inventory" -> "i";
            default -> "";
        };
    }

    private static String normalizeSlotGroup(String slotGroup) {
        if (slotGroup == null || slotGroup.isBlank()) {
            return "inventory";
        }
        return switch (slotGroup) {
            case "armor", "weapon", "offhand", "inventory" -> slotGroup;
            default -> "inventory";
        };
    }

    private static int computeBaseGearScore(String key, String mat, Collection<String> pdcKeysLower) {
        if (key.startsWith("equip:legendary:") || (key.startsWith("equip:tool:") && !"equip:tool:ledat_pickaxe".equals(key)
                && !key.startsWith("equip:tool:scyther_") && !key.startsWith("equip:tool:sellwand_")
                && !key.startsWith("equip:tool:rod_") && !"equip:tool:cupno".equals(key)
                && !"equip:tool:builder_wand".equals(key)
                && !"equip:tool:netherite_pickaxe".equals(key) && !"equip:tool:diamond_pickaxe".equals(key)
                && !"equip:tool:iron_pickaxe".equals(key) && !"equip:tool:fishing_rod".equals(key))) {
            return 42;
        }
        if (key.startsWith("equip:mmo:")) {
            return 34;
        }
        if (key.startsWith("equip:ability:")) {
            return 32;
        }
        if (key.startsWith("equip:key:") || key.startsWith("equip:tool:scyther_")
                || key.startsWith("equip:tool:sellwand_") || "equip:tool:cupno".equals(key)) {
            return 28;
        }
        if ("equip:tool:ledat_pickaxe".equals(key)) {
            return 26;
        }
        if (key.startsWith("equip:custom:") || (pdcKeysLower != null && !pdcKeysLower.isEmpty() && !key.startsWith("equip:armor:")
                && !key.startsWith("equip:weapon:") && !key.startsWith("equip:offhand:"))) {
            return 28;
        }
        if (mat.startsWith("NETHERITE_") || "ELYTRA".equals(mat) || "MACE".equals(mat)
                || "TRIDENT".equals(mat) || "TOTEM_OF_UNDYING".equals(mat)) {
            return 16;
        }
        if (mat.startsWith("DIAMOND_")) {
            return 10;
        }
        return 5;
    }

    private static int computeRarityKeywordBonus(String rawDisplayName, List<String> legacyLoreLines) {
        StringBuilder combined = new StringBuilder();
        if (rawDisplayName != null) {
            combined.append(MenuEconCatalog.stripColors(rawDisplayName)).append(' ');
        }
        if (legacyLoreLines != null) {
            for (String line : legacyLoreLines) {
                if (line != null && !line.isBlank()) {
                    combined.append(MenuEconCatalog.stripColors(line)).append(' ');
                }
            }
        }
        String text = combined.toString().toLowerCase(Locale.ROOT);
        if (text.isBlank()) {
            return 0;
        }
        if (containsAnyToken(text, "thần thoại", "mythic", "tối thượng", "vô cực", "huyền thoại", "legendary",
                "chí tôn", "đế vương", "tiên phẩm", "thần phẩm", "immortal", "divine", "exotic", "relic")) {
            return 32;
        }
        if (containsAnyToken(text, "sử thi", "epic", "cao cấp", "cực phẩm", "thánh phẩm", "tuyệt phẩm", "ultra", "unique")) {
            return 18;
        }
        if (containsAnyToken(text, "hiếm", "rare", "quý", "tinh xảo", "đặc biệt", "special")) {
            return 8;
        }
        return 0;
    }

    private static boolean containsAnyToken(String text, String... tokens) {
        for (String t : tokens) {
            if (text.contains(t)) {
                return true;
            }
        }
        return false;
    }

    private static List<String> extractModifierCodes(List<InspectedGear> modifierGears) {
        if (modifierGears == null || modifierGears.isEmpty()) {
            return List.of();
        }
        List<String> out = new ArrayList<>(modifierGears.size());
        for (InspectedGear mg : modifierGears) {
            if (mg != null && mg.key() != null && mg.key().startsWith("equip:mod:")) {
                out.add(mg.key().substring("equip:mod:".length()));
            }
        }
        return List.copyOf(out);
    }

    private static int computeModifierScore(List<String> modCodes) {
        if (modCodes == null || modCodes.isEmpty()) {
            return 0;
        }
        int score = 0;
        for (String c : modCodes) {
            score += switch (c) {
                case "recombobulated" -> 18;
                case "masterwork" -> 16;
                case "starred" -> 15;
                case "legendary_tier" -> 14;
                case "runed", "charmed" -> 12;
                case "upgraded", "custom_enchanted" -> 10;
                case "locked" -> 6;
                case "soulbound" -> 5;
                default -> 0;
            };
        }
        return score;
    }

    private static int computeNumericPdcBonus(Map<String, Long> pdcNumbersLower) {
        if (pdcNumbersLower == null || pdcNumbersLower.isEmpty()) {
            return 0;
        }
        int best = 0;
        for (Map.Entry<String, Long> e : pdcNumbersLower.entrySet()) {
            if (e.getValue() == null || e.getValue() <= 0L) {
                continue;
            }
            long clamped = Math.min(100L, e.getValue());
            String k = e.getKey() == null ? "" : e.getKey().toLowerCase(Locale.ROOT);
            int weight = (k.contains("tier") || k.contains("star")) ? 4 : 2;
            best = Math.max(best, (int) Math.min(24L, clamped * weight));
        }
        return best;
    }

    private static int computeEnchantBonus(List<String> enchants) {
        if (enchants == null || enchants.isEmpty()) {
            return 0;
        }
        int highBonus = 0;
        for (String e : enchants) {
            if (e == null || e.isBlank()) continue;
            if (isHighLevelEnchant(e)) {
                highBonus += 2;
            }
        }
        return Math.min(18, enchants.size() * 3 + highBonus);
    }

    private static boolean isHighLevelEnchant(String formattedEnchant) {
        int space = formattedEnchant.lastIndexOf(' ');
        if (space < 0 || space + 1 >= formattedEnchant.length()) {
            return false;
        }
        String suffix = formattedEnchant.substring(space + 1).trim();
        if ("V".equals(suffix) || "VI".equals(suffix) || "VII".equals(suffix)
                || "VIII".equals(suffix) || "IX".equals(suffix) || "X".equals(suffix)) {
            return true;
        }
        try {
            return Integer.parseInt(suffix) >= 5;
        } catch (NumberFormatException ignored) {
            return false;
        }
    }

    private static boolean isCustomItemIdSuffix(String keyPart) {
        return "id".equals(keyPart)
                || "item-id".equals(keyPart)
                || "item_id".equals(keyPart)
                || "ei-id".equals(keyPart)
                || "pickaxe_id".equals(keyPart)
                || "bundle_id".equals(keyPart)
                || "mythic_type".equals(keyPart)
                || "mythic_tool_type".equals(keyPart)
                || "slimefun_item".equals(keyPart)
                || "template".equals(keyPart)
                || "forged_template_id".equals(keyPart)
                || "soul_item_id".equals(keyPart)
                || "miner_type".equals(keyPart)
                || "material_id".equals(keyPart)
                || "chip_id".equals(keyPart)
                || "charge_id".equals(keyPart)
                || "egg_id".equals(keyPart)
                || "block_id".equals(keyPart)
                || "defense_structure_type".equals(keyPart)
                || "herb_id".equals(keyPart)
                || "charm_id".equals(keyPart)
                || "fruit_id".equals(keyPart)
                || "fruit".equals(keyPart)
                || "pet_id".equals(keyPart)
                || "weapon_id".equals(keyPart)
                || "armor_id".equals(keyPart)
                || "artifact_id".equals(keyPart)
                || "museum_artifact".equals(keyPart)
                || "rod_id".equals(keyPart)
                || "custom_id".equals(keyPart)
                || "minion_type".equals(keyPart);
    }

    /**
     * Builds deterministic compact JSON storing item texture material, colored name, enchants, modifiers, and lore.
     * Drops trailing lore lines cleanly if needed so length never exceeds {@value #MAX_META_JSON_LEN}.
     */
    static String buildEquipmentMetaJson(
            String cleanLabel,
            String coloredName,
            String material,
            String slotGroup,
            String source,
            String customId,
            int customModelData,
            List<String> enchants,
            List<String> modifiers,
            List<String> loreLines
    ) {
        List<String> safeLore = loreLines == null ? List.of() : loreLines;
        int maxLines = Math.min(MAX_LORE_LINES, safeLore.size());
        for (int limit = maxLines; limit >= 0; limit--) {
            String candidate = serializeMetaJson(
                    cleanLabel,
                    coloredName,
                    material,
                    slotGroup,
                    source,
                    customId,
                    customModelData,
                    enchants,
                    modifiers,
                    limit == 0 ? List.of() : safeLore.subList(0, limit)
            );
            if (candidate.length() <= MAX_META_JSON_LEN) {
                return candidate;
            }
        }
        return serializeMetaJson(cleanLabel, "", material, slotGroup, source, customId, 0, List.of(), List.of(), List.of());
    }

    private static String serializeMetaJson(
            String cleanLabel,
            String coloredName,
            String material,
            String slotGroup,
            String source,
            String customId,
            int customModelData,
            List<String> enchants,
            List<String> modifiers,
            List<String> loreLines
    ) {
        StringBuilder sb = new StringBuilder(256);
        sb.append("{\"v\":1");
        sb.append(",\"n\":");
        appendJsonString(sb, cleanLabel == null ? "" : cleanLabel);
        if (coloredName != null && !coloredName.isBlank()) {
            sb.append(",\"dn\":");
            appendJsonString(sb, coloredName.trim());
        }
        if (material != null && !material.isBlank()) {
            sb.append(",\"m\":");
            appendJsonString(sb, material);
        }
        if (slotGroup != null && !slotGroup.isBlank()) {
            sb.append(",\"slot\":");
            appendJsonString(sb, slotGroup);
        }
        if (source != null && !source.isBlank() && !"vanilla".equals(source)) {
            sb.append(",\"s\":");
            appendJsonString(sb, source);
        }
        if (customId != null && !customId.isBlank()) {
            sb.append(",\"id\":");
            appendJsonString(sb, truncateLabel(customId, 64));
        }
        if (customModelData > 0) {
            sb.append(",\"cmd\":").append(customModelData);
        }
        if (enchants != null && !enchants.isEmpty()) {
            sb.append(",\"e\":");
            appendJsonStringArray(sb, enchants);
        }
        if (modifiers != null && !modifiers.isEmpty()) {
            sb.append(",\"md\":");
            appendJsonStringArray(sb, modifiers);
        }
        if (loreLines != null && !loreLines.isEmpty()) {
            sb.append(",\"l\":");
            appendJsonStringArray(sb, loreLines);
        }
        sb.append('}');
        return sb.toString();
    }

    private static void appendJsonStringArray(StringBuilder sb, List<String> items) {
        sb.append('[');
        for (int i = 0; i < items.size(); i++) {
            if (i > 0) sb.append(',');
            appendJsonString(sb, items.get(i));
        }
        sb.append(']');
    }

    private static void appendJsonString(StringBuilder sb, String raw) {
        sb.append('"');
        if (raw != null) {
            for (int i = 0; i < raw.length(); i++) {
                char c = raw.charAt(i);
                switch (c) {
                    case '"' -> sb.append("\\\"");
                    case '\\' -> sb.append("\\\\");
                    case '\b' -> sb.append("\\b");
                    case '\f' -> sb.append("\\f");
                    case '\n' -> sb.append("\\n");
                    case '\r' -> sb.append("\\r");
                    case '\t' -> sb.append("\\t");
                    default -> {
                        if (c < 0x20) {
                            sb.append(String.format(Locale.ROOT, "\\u%04x", (int) c));
                        } else {
                            sb.append(c);
                        }
                    }
                }
            }
        }
        sb.append('"');
    }

    private static InspectedGear classifyVanillaGear(String mat, String slotGroup, boolean hasCustomGearPdc) {
        if ("armor".equals(slotGroup)) {
            if (mat.equals("ELYTRA")) {
                return new InspectedGear("equip:armor:elytra", "Giáp: Cánh Elytra");
            }
            if (mat.equals("TURTLE_HELMET")) {
                return new InspectedGear("equip:armor:turtle", "Giáp: Mũ Rùa");
            }
            if (mat.startsWith("NETHERITE_") && isArmorPiece(mat)) {
                return new InspectedGear("equip:armor:netherite", "Giáp: Netherite");
            }
            if (mat.startsWith("DIAMOND_") && isArmorPiece(mat)) {
                return new InspectedGear("equip:armor:diamond", "Giáp: Kim Cương");
            }
            if (mat.startsWith("IRON_") && isArmorPiece(mat)) {
                return new InspectedGear("equip:armor:iron", "Giáp: Sắt");
            }
            if (mat.startsWith("GOLDEN_") && isArmorPiece(mat)) {
                return new InspectedGear("equip:armor:gold", "Giáp: Vàng");
            }
            if (mat.startsWith("CHAINMAIL_") && isArmorPiece(mat)) {
                return new InspectedGear("equip:armor:chainmail", "Giáp: Xích");
            }
            if (mat.startsWith("LEATHER_") && isArmorPiece(mat)) {
                return new InspectedGear("equip:armor:leather", "Giáp: Da");
            }
            return null;
        }
        if ("offhand".equals(slotGroup)) {
            if ("TOTEM_OF_UNDYING".equals(mat)) {
                return new InspectedGear("equip:offhand:totem", "Tay phụ: Totem Bất Tử");
            }
            if ("SHIELD".equals(mat)) {
                return new InspectedGear("equip:offhand:shield", "Tay phụ: Khiên");
            }
            return null;
        }
        return switch (mat) {
            case "NETHERITE_SWORD" -> new InspectedGear("equip:weapon:netherite_sword", "Vũ khí: Kiếm Netherite");
            case "DIAMOND_SWORD" -> new InspectedGear("equip:weapon:diamond_sword", "Vũ khí: Kiếm Kim Cương");
            case "IRON_SWORD" -> new InspectedGear("equip:weapon:iron_sword", "Vũ khí: Kiếm Sắt");
            case "NETHERITE_AXE" -> new InspectedGear("equip:weapon:netherite_axe", "Vũ khí: Rìu Netherite");
            case "DIAMOND_AXE" -> new InspectedGear("equip:weapon:diamond_axe", "Vũ khí: Rìu Kim Cương");
            case "MACE" -> new InspectedGear("equip:weapon:mace", "Vũ khí: Chùy Mace");
            case "TRIDENT" -> new InspectedGear("equip:weapon:trident", "Vũ khí: Đinh Ba");
            case "BOW" -> new InspectedGear("equip:weapon:bow", "Vũ khí: Cung");
            case "CROSSBOW" -> new InspectedGear("equip:weapon:crossbow", "Vũ khí: Nỏ");
            case "NETHERITE_PICKAXE" -> new InspectedGear("equip:tool:netherite_pickaxe", "Công cụ: Cúp Netherite");
            case "DIAMOND_PICKAXE" -> new InspectedGear("equip:tool:diamond_pickaxe", "Công cụ: Cúp Kim Cương");
            case "IRON_PICKAXE" -> new InspectedGear("equip:tool:iron_pickaxe", "Công cụ: Cúp Sắt");
            case "FISHING_ROD" -> new InspectedGear("equip:tool:fishing_rod", "Công cụ: Cần Câu");
            default -> hasCustomGearPdc
                    ? new InspectedGear("equip:custom:" + mat.toLowerCase(Locale.ROOT), "Trang bị Custom (" + mat.toLowerCase(Locale.ROOT) + ")")
                    : null;
        };
    }

    private static boolean isArmorPiece(String mat) {
        return mat.endsWith("_HELMET")
                || mat.endsWith("_CHESTPLATE")
                || mat.endsWith("_LEGGINGS")
                || mat.endsWith("_BOOTS");
    }

    private static boolean isTrackedWeaponOrTool(String mat) {
        return mat.endsWith("_SWORD")
                || mat.endsWith("_AXE")
                || mat.endsWith("_PICKAXE")
                || "BOW".equals(mat)
                || "CROSSBOW".equals(mat)
                || "TRIDENT".equals(mat)
                || "MACE".equals(mat)
                || "SHIELD".equals(mat)
                || "FISHING_ROD".equals(mat);
    }

    private static String sanitizeDisplayLabel(String rawDisplayName) {
        String stripped = MenuEconCatalog.stripColors(rawDisplayName);
        if (stripped.isBlank()) {
            return "";
        }
        String collapsed = stripped
                .replaceAll("\\s*\\[[^\\]]*\\]\\s*", " ")
                .replaceAll("\\s+", " ")
                .trim();
        return truncateLabel(collapsed, 40);
    }

    private static String truncateLabel(String s, int maxLen) {
        if (s == null) {
            return "";
        }
        return s.length() <= maxLen ? s : s.substring(0, maxLen).trim();
    }
}
