package com.ledat.funnel.core;

import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Pure, zero-dependency Paper PDC inspector that identifies equipped gear tiers,
 * custom MMO/Nexo/LeDat items, item modifiers (Recombobulator/Runes/Upgrades),
 * and active gameplay PDC namespaces on a {@link Player} without touching TPS.
 */
public final class EquipmentPdcInspector {

    public record InspectedGear(String key, String displayName) {
    }

    public record EquipmentSnapshot(List<InspectedGear> gears, List<InspectedGear> modifiers) {
    }

    private static final Set<String> PLAYER_PDC_NAMESPACES = Set.of(
            "ledatpickaxe",
            "ledatquests",
            "ledatstages",
            "ledatcosmetics",
            "recombobulator",
            "ledatrecombobulator",
            "mmoitems",
            "auraskills",
            "tutien",
            "tutien_core",
            "tutiencore",
            "ledatrunes",
            "ledatbattlepass"
    );

    private static final Map<String, String> PLAYER_PDC_LABELS = Map.ofEntries(
            Map.entry("ledatpickaxe", "PDC: Tiến trình Cúp LeDatPickaxe"),
            Map.entry("ledatquests", "PDC: Tiến trình Nhiệm vụ (LeDatQuests)"),
            Map.entry("ledatstages", "PDC: Tiến trình Ải (LeDatStages)"),
            Map.entry("ledatcosmetics", "PDC: Bộ sưu tập Mỹ phẩm"),
            Map.entry("recombobulator", "PDC: Hệ thống Recombobulator"),
            Map.entry("ledatrecombobulator", "PDC: Hệ thống Recombobulator"),
            Map.entry("mmoitems", "PDC: Dữ liệu MMOItems"),
            Map.entry("auraskills", "PDC: Chỉ số AuraSkills"),
            Map.entry("tutien", "PDC: Cảnh giới Tu Tiên"),
            Map.entry("tutien_core", "PDC: Cảnh giới Tu Tiên"),
            Map.entry("tutiencore", "PDC: Cảnh giới Tu Tiên"),
            Map.entry("ledatrunes", "PDC: Cổ ngữ LeDatRunes"),
            Map.entry("ledatbattlepass", "PDC: Dữ liệu BattlePass")
    );

    private EquipmentPdcInspector() {
    }

    /**
     * Inspects a player's currently equipped armor (4 slots), main hand, and off-hand.
     * Results are deduplicated by canonical key (e.g. 4 pieces of Diamond Armor emit 1 entry).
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
        collectFromItem(eq.getItemInMainHand(), "weapon", gears, modifiers);
        collectFromItem(eq.getItemInOffHand(), "offhand", gears, modifiers);

        return new EquipmentSnapshot(List.copyOf(gears.values()), List.copyOf(modifiers.values()));
    }

    /**
     * Scans the player's root {@link PersistentDataContainer} keys to detect active progression systems.
     */
    public static List<InspectedGear> inspectPlayerPdcSignals(Player player) {
        if (player == null) {
            return List.of();
        }
        Set<NamespacedKey> keys = player.getPersistentDataContainer().getKeys();
        if (keys.isEmpty()) {
            return List.of();
        }
        List<String> namespaces = new ArrayList<>(keys.size());
        for (NamespacedKey k : keys) {
            namespaces.add(k.getNamespace());
        }
        return inspectPlayerPdcNamespaces(namespaces);
    }

    /**
     * Pure testable version of {@link #inspectPlayerPdcSignals(Player)}.
     */
    public static List<InspectedGear> inspectPlayerPdcNamespaces(Collection<String> namespaces) {
        if (namespaces == null || namespaces.isEmpty()) {
            return List.of();
        }
        Map<String, InspectedGear> out = new LinkedHashMap<>();
        for (String rawNs : namespaces) {
            if (rawNs == null || rawNs.isBlank()) {
                continue;
            }
            String ns = rawNs.trim().toLowerCase(Locale.ROOT);
            if (!PLAYER_PDC_NAMESPACES.contains(ns)) {
                continue;
            }
            String canonNs = "ledatrecombobulator".equals(ns) ? "recombobulator"
                    : ("tutien_core".equals(ns) || "tutiencore".equals(ns)) ? "tutien" : ns;
            String featKey = FeatureRegistry.sanitizeKey("pdc_active:" + canonNs);
            String label = PLAYER_PDC_LABELS.getOrDefault(ns, "PDC: " + canonNs);
            out.putIfAbsent(featKey, new InspectedGear(featKey, label));
        }
        return List.copyOf(out.values());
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
        String displayName = "";
        List<String> keyStrings = List.of();
        Map<String, String> pdcStrings = Map.of();

        if (item.hasItemMeta()) {
            ItemMeta meta = item.getItemMeta();
            if (meta != null) {
                if (meta.hasDisplayName() && meta.displayName() != null) {
                    displayName = PlainTextComponentSerializer.plainText().serialize(meta.displayName());
                }
                PersistentDataContainer pdc = meta.getPersistentDataContainer();
                Set<NamespacedKey> keys = pdc.getKeys();
                if (!keys.isEmpty()) {
                    List<String> rawKeys = new ArrayList<>(keys.size());
                    Map<String, String> strMap = new LinkedHashMap<>();
                    for (NamespacedKey nk : keys) {
                        String full = nk.getNamespace().toLowerCase(Locale.ROOT) + ":" + nk.getKey().toLowerCase(Locale.ROOT);
                        rawKeys.add(full);
                        if (isRelevantStringValueKey(full) && pdc.has(nk, PersistentDataType.STRING)) {
                            String val = pdc.get(nk, PersistentDataType.STRING);
                            if (val != null && !val.isBlank()) {
                                strMap.put(full, val.trim());
                            }
                        }
                    }
                    keyStrings = rawKeys;
                    pdcStrings = strMap;
                }
            }
        }

        EquipmentSnapshot snap = inspectRawItem(mat.name(), displayName, keyStrings, pdcStrings, slotGroup);
        for (InspectedGear g : snap.gears()) {
            gears.putIfAbsent(g.key(), g);
        }
        for (InspectedGear m : snap.modifiers()) {
            modifiers.putIfAbsent(m.key(), m);
        }
    }

    private static boolean isRelevantStringValueKey(String fullKeyLower) {
        return fullKeyLower.contains("mmoitems_item_id")
                || fullKeyLower.endsWith(":id")
                || fullKeyLower.endsWith(":ei-id")
                || fullKeyLower.endsWith(":pickaxe_id")
                || fullKeyLower.endsWith(":bundle_id");
    }

    /**
     * Pure testable equipment + modifier classifier operating on extracted material/display/PDC maps.
     */
    public static EquipmentSnapshot inspectRawItem(
            String materialName,
            String rawDisplayName,
            Collection<String> pdcKeysLower,
            Map<String, String> pdcStringsLower,
            String slotGroup
    ) {
        String mat = materialName == null ? "" : materialName.trim().toUpperCase(Locale.ROOT);
        if (mat.isEmpty() || "AIR".equals(mat)) {
            return new EquipmentSnapshot(List.of(), List.of());
        }
        List<InspectedGear> gears = new ArrayList<>(2);
        List<InspectedGear> modifiers = new ArrayList<>(3);

        String cleanName = sanitizeDisplayLabel(rawDisplayName);
        Collection<String> keys = pdcKeysLower == null ? List.of() : pdcKeysLower;
        Map<String, String> strings = pdcStringsLower == null ? Map.of() : pdcStringsLower;

        boolean hasCustomGearPdc = false;
        boolean hasLedatPickaxe = false;
        boolean recombobulated = false;
        boolean runed = false;
        boolean upgraded = false;

        String mmoItemId = null;
        String customPluginId = null;

        for (String fullKey : keys) {
            if (fullKey == null || fullKey.isBlank()) {
                continue;
            }
            String k = fullKey.toLowerCase(Locale.ROOT);
            if (k.startsWith("mmoitems:")) {
                hasCustomGearPdc = true;
                if (k.endsWith(":mmoitems_item_id")) {
                    mmoItemId = strings.get(k);
                }
            } else if (k.startsWith("nexo:") || k.startsWith("oraxen:") || k.startsWith("itemsadder:") || k.startsWith("executableitems:")) {
                hasCustomGearPdc = true;
                if (k.endsWith(":id") || k.endsWith(":ei-id")) {
                    customPluginId = strings.get(k);
                }
            } else if (k.startsWith("ledatpickaxe:")) {
                hasCustomGearPdc = true;
                hasLedatPickaxe = true;
            }
            if (k.contains("recomb")) {
                recombobulated = true;
            }
            if (k.contains("rune_id") || k.startsWith("ledatrunes:")) {
                runed = true;
            }
            if (k.contains("mmoupgrade") || k.contains("upgrade_level") || k.contains("enhance_level")) {
                upgraded = true;
            }
        }

        if (mmoItemId != null && !mmoItemId.isBlank()) {
            String idSlug = MenuEconCatalog.buildItemSlug(mmoItemId);
            String key = FeatureRegistry.sanitizeKey("equip:mmo:" + idSlug);
            String label = !cleanName.isBlank()
                    ? "Trang bị MMO: " + cleanName
                    : "Trang bị MMO: " + mmoItemId.trim();
            gears.add(new InspectedGear(key, truncateLabel(label, 56)));
        } else if (customPluginId != null && !customPluginId.isBlank()) {
            String idSlug = MenuEconCatalog.buildItemSlug(customPluginId);
            String key = FeatureRegistry.sanitizeKey("equip:custom:" + idSlug);
            String label = !cleanName.isBlank()
                    ? "Trang bị Custom: " + cleanName
                    : "Trang bị Custom: " + customPluginId.trim();
            gears.add(new InspectedGear(key, truncateLabel(label, 56)));
        } else if (hasLedatPickaxe) {
            gears.add(new InspectedGear("equip:tool:ledat_pickaxe", "Cúp LeDatPickaxe"));
        } else {
            InspectedGear vanilla = classifyVanillaGear(mat, slotGroup, hasCustomGearPdc);
            if (vanilla != null) {
                gears.add(vanilla);
            }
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
        }

        return new EquipmentSnapshot(List.copyOf(gears), List.copyOf(modifiers));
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
        // Main hand ("weapon")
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
                || "SHIELD".equals(mat);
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
