package com.ledat.funnel.core;

import com.ledat.funnel.core.EquipmentPdcInspector.EquipmentSnapshot;
import com.ledat.funnel.core.EquipmentPdcInspector.InspectedGear;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EquipmentPdcInspectorTest {

    @Test
    void identifiesMmoItemsCustomNexoModifiersAndVanillaTiers() {
        EquipmentSnapshot mmo = EquipmentPdcInspector.inspectRawItem(
                "NETHERITE_SWORD",
                "&#FF5555&l[Thần Thoại] Kiếm Huyết Long",
                List.of("mmoitems:mmoitems_item_id", "mmoitems:mmoitems_item_type", "recombobulator:recomb", "ledatrunes:rune_id"),
                Map.of("mmoitems:mmoitems_item_id", "HUYET_LONG_SWORD"),
                "weapon"
        );
        assertEquals(1, mmo.gears().size());
        assertEquals("equip:mmo:huyet_long_sword", mmo.gears().get(0).key());
        assertEquals("Trang bị MMO: Kiếm Huyết Long", mmo.gears().get(0).displayName());
        assertEquals(2, mmo.modifiers().size());
        assertTrue(mmo.modifiers().stream().anyMatch(m -> m.key().equals("equip:mod:recombobulated")));
        assertTrue(mmo.modifiers().stream().anyMatch(m -> m.key().equals("equip:mod:runed")));

        EquipmentSnapshot nexo = EquipmentPdcInspector.inspectRawItem(
                "PAPER",
                "<gold>Áo Giáp Nexo</gold>",
                List.of("nexo:id", "ledatmmoupgrade:upgrade_level"),
                Map.of("nexo:id", "dragon_chestplate"),
                "armor"
        );
        assertEquals(1, nexo.gears().size());
        assertEquals("equip:custom:dragon_chestplate", nexo.gears().get(0).key());
        assertEquals(1, nexo.modifiers().size());
        assertEquals("equip:mod:upgraded", nexo.modifiers().get(0).key());

        EquipmentSnapshot vanillaArmor = EquipmentPdcInspector.inspectRawItem(
                "DIAMOND_CHESTPLATE",
                "",
                List.of(),
                Map.of(),
                "armor"
        );
        assertEquals("equip:armor:diamond", vanillaArmor.gears().get(0).key());

        EquipmentSnapshot ignoreBlock = EquipmentPdcInspector.inspectRawItem(
                "COBBLESTONE",
                "",
                List.of(),
                Map.of(),
                "weapon"
        );
        assertTrue(ignoreBlock.gears().isEmpty());
        assertTrue(ignoreBlock.modifiers().isEmpty());

        List<InspectedGear> pdcSignals = EquipmentPdcInspector.inspectPlayerPdcNamespaces(
                List.of("ledatpickaxe", "mmoitems", "bukkit", "unknown_noise")
        );
        assertEquals(2, pdcSignals.size());
        assertEquals("pdc_active:ledatpickaxe", pdcSignals.get(0).key());
        assertEquals("pdc_active:mmoitems", pdcSignals.get(1).key());
    }

    @Test
    void buildsRichEquipmentJsonWithinDictLimitAndBucketsPlayerProgression() {
        List<String> longLore = java.util.stream.IntStream.range(1, 25)
                .mapToObj(i -> "&#FBBF24Dòng lore #" + i + ": &7Tăng sát thương chí mạng và hiệu ứng đặc biệt " + "x".repeat(45))
                .toList();
        EquipmentSnapshot rich = EquipmentPdcInspector.inspectRawItem(
                "NETHERITE_SWORD",
                "Kiếm Huyết Long",
                "&#FF5555&l[Thần Thoại] Kiếm Huyết Long",
                longLore,
                List.of("Sharpness V", "Mending", "Unbreaking III"),
                1042,
                List.of("mmoitems:mmoitems_item_id", "recombobulator:recomb", "ledatrunes:rune_id"),
                Map.of("mmoitems:mmoitems_item_id", "HUYET_LONG_SWORD"),
                "weapon"
        );
        assertEquals(1, rich.gears().size());
        String json = rich.gears().get(0).dictMeta();
        assertTrue(json.startsWith("{"));
        assertTrue(json.length() <= 1850);
        assertTrue(json.contains("\"m\":\"NETHERITE_SWORD\""));
        assertTrue(json.contains("\"cmd\":1042"));
        assertTrue(json.contains("\"s\":\"mmoitems\""));
        assertTrue(json.contains("\"id\":\"HUYET_LONG_SWORD\""));
        assertTrue(json.contains("\"Sharpness V\""));
        assertTrue(json.contains("\"recombobulated\""));
        assertTrue(json.contains("\"l\":["));

        Map<String, Object> pdcEntries = new LinkedHashMap<>();
        pdcEntries.put("ledatpickaxe:pickaxe_level", 35);
        pdcEntries.put("tutien:canh_gioi", 5);
        pdcEntries.put("bukkit:ignore_me", 99);
        pdcEntries.put("ledatquests:daily_count", 10);

        List<InspectedGear> signals = EquipmentPdcInspector.inspectPlayerPdcEntries(pdcEntries);
        assertTrue(signals.stream().anyMatch(s -> s.key().equals("pdc_active:ledatpickaxe")));
        assertTrue(signals.stream().anyMatch(s -> s.key().equals("pdc_prog:ledatpickaxe:lv_25_49")));
        assertTrue(signals.stream().anyMatch(s -> s.key().equals("pdc_active:tutien")));
        assertTrue(signals.stream().anyMatch(s -> s.key().equals("pdc_prog:tutien:tier_4_6")));
        assertTrue(signals.stream().noneMatch(s -> s.key().contains("bukkit")));
    }

    @Test
    void detectsTurtleSkyTuTienBoxMineBlockFruitForgeAndEvenMoreFishEcosystems() {
        // 1. Turtle / MineRua dynamic ecosystem & Player PDC progression
        Map<String, Object> mineRuaPdc = new LinkedHashMap<>();
        mineRuaPdc.put("turtlepet:pet_level", 42);
        mineRuaPdc.put("turtlepass:pass_level", 18);
        mineRuaPdc.put("skytutien:canh_gioi", 7);
        mineRuaPdc.put("boxminecore:rebirth_level", 5);
        mineRuaPdc.put("bf-core:haki_level", 65);
        mineRuaPdc.put("turtlelands:active", true);
        mineRuaPdc.put("minecraft:ignore", 99);

        List<InspectedGear> signals = EquipmentPdcInspector.inspectPlayerPdcEntries(mineRuaPdc);
        assertTrue(signals.stream().anyMatch(s -> s.key().equals("pdc_active:turtlepet")));
        assertTrue(signals.stream().anyMatch(s -> s.key().equals("pdc_prog:turtlepet:lv_25_49")));
        assertTrue(signals.stream().anyMatch(s -> s.key().equals("pdc_active:skytutien")));
        assertTrue(signals.stream().anyMatch(s -> s.key().equals("pdc_prog:skytutien:tier_7_10")));
        assertTrue(signals.stream().anyMatch(s -> s.key().equals("pdc_prog:boxminecore:tier_4_6")));
        assertTrue(signals.stream().anyMatch(s -> s.key().equals("pdc_prog:bf_core:lv_50_99")));
        assertTrue(signals.stream().noneMatch(s -> s.key().contains("minecraft")));

        // 2. BoxMine item with BM-Charms + BM-Enchant modifiers
        EquipmentSnapshot bmSword = EquipmentPdcInspector.inspectRawItem(
                "NETHERITE_SWORD",
                "&6&lThanh Kiếm BoxMine",
                "&6&lThanh Kiếm BoxMine",
                List.of("&7Hấp thụ Linh Hồn Boss"),
                List.of("Sharpness VIII"),
                3102,
                List.of("bm-charms:charm_id", "bm-enchant:enchant_level", "turtleweapons:tier"),
                Map.of("bm-charms:charm_id", "soul_reaper"),
                "weapon"
        );
        assertEquals(1, bmSword.gears().size());
        assertEquals("equip:custom:soul_reaper", bmSword.gears().get(0).key());
        assertTrue(bmSword.modifiers().stream().anyMatch(m -> m.key().equals("equip:mod:charmed")));
        assertTrue(bmSword.modifiers().stream().anyMatch(m -> m.key().equals("equip:mod:custom_enchanted")));
        assertTrue(bmSword.modifiers().stream().anyMatch(m -> m.key().equals("equip:mod:upgraded")));

        // 3. SkyTuTien Pháp Bảo without explicit :id key (fallback from trusted namespace + name)
        EquipmentSnapshot tuTienWeapon = EquipmentPdcInspector.inspectRawItem(
                "BLAZE_ROD",
                "&#EC4899&lHuyền Thiên Kiếm Khí",
                List.of("tutiencore:spirit_power"),
                Map.of(),
                "weapon"
        );
        assertEquals(1, tuTienWeapon.gears().size());
        assertTrue(tuTienWeapon.gears().get(0).key().startsWith("equip:tutien:"));
        assertTrue(tuTienWeapon.gears().get(0).dictMeta().contains("\"s\":\"tutien\""));

        // 4. LeDatTheForge & EvenMoreFish CustomRod & MMOItems item_id alias
        EquipmentSnapshot forgedItem = EquipmentPdcInspector.inspectRawItem(
                "DIAMOND_CHESTPLATE",
                "Giáp Rèn Huyền Thoại",
                List.of("ledattheforge:template", "ledattheforge:quality"),
                Map.of("ledattheforge:template", "titanium_cuirass"),
                "armor"
        );
        assertEquals("equip:custom:titanium_cuirass", forgedItem.gears().get(0).key());
        assertTrue(forgedItem.modifiers().stream().anyMatch(m -> m.key().equals("equip:mod:upgraded")));

        EquipmentSnapshot fishRod = EquipmentPdcInspector.inspectRawItem(
                "FISHING_ROD",
                "&bCần Câu Hoàng Kim",
                List.of("evenmorefish:customrod-golden_rod"),
                Map.of(),
                "weapon"
        );
        assertEquals("equip:custom:rod_golden_rod", fishRod.gears().get(0).key());

        EquipmentSnapshot mmoAlias = EquipmentPdcInspector.inspectRawItem(
                "IRON_SWORD",
                "BF Cutlass",
                List.of("mmoitems:item_id"),
                Map.of("mmoitems:item_id", "DARK_BLADE"),
                "weapon"
        );
        assertEquals("equip:mmo:dark_blade", mmoAlias.gears().get(0).key());

        // 5. LeDatLegendaryWeapons & LeDatStrength Canvas PDC recognition
        EquipmentSnapshot legendary = EquipmentPdcInspector.inspectRawItem(
                "NETHERITE_SWORD",
                "&#FBBF24&lThần Kiếm Hư Không",
                List.of("ledatlegendaryweapons:weapon_type", "ledatlegendaryweapons:tier"),
                Map.of("ledatlegendaryweapons:weapon_type", "void_reaver"),
                "weapon"
        );
        assertEquals(1, legendary.gears().size());
        assertEquals("equip:legendary:void_reaver", legendary.gears().get(0).key());
        assertTrue(legendary.gears().get(0).dictMeta().contains("\"s\":\"legendary\""));
        assertTrue(legendary.modifiers().stream().anyMatch(m -> m.key().equals("equip:mod:legendary_tier")));
    }

    @Test
    void scoresHighTierGearBuildsProfileAndRespectsSummaryCharLimit() {
        EquipmentPdcInspector.ScoredGearItem vanillaIron = EquipmentPdcInspector.scoreRawItem(
                "IRON_SWORD",
                "",
                "",
                List.of(),
                List.of(),
                0,
                List.of(),
                Map.of(),
                Map.of(),
                "weapon"
        );
        EquipmentPdcInspector.ScoredGearItem mythicSword = EquipmentPdcInspector.scoreRawItem(
                "NETHERITE_SWORD",
                "[Thần Thoại] Kiếm Huyết Long",
                "&#FF5555&l[Thần Thoại] Kiếm Huyết Long",
                List.of("&6Phẩm chất: &cThần Thoại"),
                List.of("Sharpness VIII", "Unbreaking V", "Mending"),
                1088,
                List.of("ledatlegendaryweapons:weapon_type", "ledatlegendaryweapons:tier", "recombobulator:recomb", "ledatrunes:rune_id"),
                Map.of("ledatlegendaryweapons:weapon_type", "blood_dragon"),
                Map.of("ledatlegendaryweapons:tier", 6L),
                "weapon"
        );
        assertTrue(vanillaIron != null && vanillaIron.rarityTier() == 1);
        assertTrue(mythicSword != null && mythicSword.rarityTier() == 4);
        assertTrue(mythicSword.itemScore() >= EquipmentPdcInspector.LEGENDARY_SCORE_THRESHOLD);
        assertTrue(mythicSword.itemScore() > vanillaIron.itemScore() + 60);

        List<EquipmentPdcInspector.ScoredGearItem> items = new java.util.ArrayList<>();
        items.add(mythicSword);
        items.add(mythicSword);
        for (int i = 1; i <= 7; i++) {
            EquipmentPdcInspector.ScoredGearItem mmo = EquipmentPdcInspector.scoreRawItem(
                    "NETHERITE_CHESTPLATE",
                    "[Sử Thi] Giáp Long Vương " + i,
                    "&5Giáp Long Vương " + i,
                    List.of("&dCường hóa cao cấp"),
                    List.of("Protection VI"),
                    200 + i,
                    List.of("mmoitems:mmoitems_item_id", "ledatmmoupgrade:upgrade_level"),
                    Map.of("mmoitems:mmoitems_item_id", "LONG_VUONG_ARMOR_" + i),
                    Map.of("ledatmmoupgrade:upgrade_level", 2L),
                    "armor"
            );
            items.add(mmo);
        }

        EquipmentPdcInspector.PlayerGearProfile profile = EquipmentPdcInspector.buildGearProfile(items, List.of());
        assertEquals(EquipmentPdcInspector.MAX_PROFILE_TOP_ITEMS, profile.topItems().size());
        assertEquals(9, profile.trackedItemCount());
        assertEquals(2, profile.legendaryCount());
        assertTrue(profile.highTierCount() >= 9);
        assertTrue(profile.totalScore() > 400);

        String summary = EquipmentPdcInspector.encodePlayerGearSummary(profile, "vip_plus", 1250L, 0L);
        assertTrue(summary.length() > 20);
        assertTrue(summary.length() <= EquipmentPdcInspector.MAX_GEAR_SUMMARY_LEN);
        assertTrue(summary.contains("\"rk\":\"vip_plus\""));
        assertTrue(summary.contains("\"pts\":1250"));
        assertTrue(summary.contains("\"cx\":0"));
        assertTrue(summary.contains("\"leg\":2"));
        assertTrue(summary.contains("equip:legendary:blood_dragon"));
    }

    @Test
    void recognizesRealServerPluginPdcKeysAndIgnoresUiMarkerKeys() {
        // 1. MMOItems hyphenated item-id + LeDatLockItems + LeDatMMOUpgrade masterwork + LeDatRunes multi-socket
        EquipmentPdcInspector.ScoredGearItem mmoReal = EquipmentPdcInspector.scoreRawItem(
                "NETHERITE_SWORD",
                "Kiếm Cổ Đại",
                "&6Kiếm Cổ Đại",
                List.of("&7Vũ khí từ MMOItems"),
                List.of("Sharpness VI"),
                1001,
                List.of(
                        "mmoitems:item-id",
                        "ledatlockitems:locked",
                        "ledatmmoupgrade:masterwork-item-instance",
                        "ledatrunes:rune_socket_0",
                        "ledatrunes:rune_socket_1",
                        "ledatrunes:rune_socket_2"
                ),
                Map.of("mmoitems:item-id", "ANCIENT_BLADE"),
                Map.of(),
                "weapon"
        );
        assertEquals("equip:mmo:ancient_blade", mmoReal.gear().key());
        assertTrue(mmoReal.modifiers().contains("locked"));
        assertTrue(mmoReal.modifiers().contains("masterwork"));
        assertTrue(mmoReal.modifiers().contains("runed"));
        assertEquals(4, mmoReal.rarityTier());

        // 2. LeDatMythicTools actual key: mythic_tool_type
        EquipmentSnapshot mythicTool = EquipmentPdcInspector.inspectRawItem(
                "NETHERITE_PICKAXE",
                "Cúp Thạch Anh",
                List.of("ledatmythictools:mythic_tool_type"),
                Map.of("ledatmythictools:mythic_tool_type", "amethyst_pickaxe"),
                "weapon"
        );
        assertEquals("equip:tool:amethyst_pickaxe", mythicTool.gears().get(0).key());

        // 3. LeDatTheForge real keys: forged_template_id & forged_quality_pct
        EquipmentSnapshot forgedReal = EquipmentPdcInspector.inspectRawItem(
                "DIAMOND_CHESTPLATE",
                "Giáp Rèn",
                List.of("ledattheforge:forged_template_id", "ledattheforge:forged_quality_pct"),
                Map.of("ledattheforge:forged_template_id", "dragon_cuirass"),
                "armor"
        );
        assertEquals("equip:custom:dragon_cuirass", forgedReal.gears().get(0).key());
        assertTrue(forgedReal.modifiers().stream().anyMatch(m -> m.key().equals("equip:mod:upgraded")));

        // 4. LeDatBM-BossSoul + LeDatBM-Enchant
        EquipmentPdcInspector.ScoredGearItem bossSoul = EquipmentPdcInspector.scoreRawItem(
                "NETHER_STAR",
                "Linh Hồn Rồng",
                "&dLinh Hồn Rồng",
                List.of(),
                List.of(),
                0,
                List.of("ledatbm-bosssoul:soul_item_id", "ledatbm-bosssoul:soul_level", "ledatbm-enchant:bm_enchants"),
                Map.of("ledatbm-bosssoul:soul_item_id", "dragon_soul"),
                Map.of("ledatbm-bosssoul:soul_level", 10L),
                "inventory"
        );
        assertEquals("equip:custom:dragon_soul", bossSoul.gear().key());
        assertTrue(bossSoul.modifiers().contains("charmed"));
        assertTrue(bossSoul.modifiers().contains("custom_enchanted"));
        assertTrue(bossSoul.modifiers().contains("upgraded"));

        // 5. Sellwands, Scyther, Abilities, ExcellentCrates crate_key.id
        EquipmentSnapshot sellwand = EquipmentPdcInspector.inspectRawItem(
                "BLAZE_ROD",
                "Gậy Bán Đồ Mega",
                List.of("ledatsellwands:wand_kind", "ledatsellwands:wand_ench_multiplier"),
                Map.of("ledatsellwands:wand_kind", "mega"),
                "weapon"
        );
        assertEquals("equip:tool:sellwand_mega", sellwand.gears().get(0).key());
        assertTrue(sellwand.modifiers().stream().anyMatch(m -> m.key().equals("equip:mod:custom_enchanted")));

        EquipmentSnapshot scyther = EquipmentPdcInspector.inspectRawItem(
                "NETHERITE_HOE",
                "Lưỡi Hái Tử Thần",
                List.of("ledatscyther:hoe_id", "ledatscyther:level"),
                Map.of("ledatscyther:hoe_id", "reaper"),
                "weapon"
        );
        assertEquals("equip:tool:scyther_reaper", scyther.gears().get(0).key());

        EquipmentSnapshot ability = EquipmentPdcInspector.inspectRawItem(
                "ENDER_PEARL",
                "Swift Pearl",
                List.of("ledatabilities:ability_id"),
                Map.of("ledatabilities:ability_id", "swift_pearl"),
                "weapon"
        );
        assertEquals("equip:ability:swift_pearl", ability.gears().get(0).key());

        EquipmentSnapshot crateKey = EquipmentPdcInspector.inspectRawItem(
                "TRIPWIRE_HOOK",
                "Chìa Khóa Huyền Thoại",
                List.of("excellentcrates:crate_key.id"),
                Map.of("excellentcrates:crate_key.id", "mythic_key"),
                "inventory"
        );
        assertEquals("equip:key:mythic_key", crateKey.gears().get(0).key());

        // 6. UI/Cosmetic markers must NOT be falsely classified as custom gear
        EquipmentSnapshot uiNoise = EquipmentPdcInspector.inspectRawItem(
                "PAPER",
                "Nút Menu",
                List.of("ledatprettyenchants:packet_rendered", "ledatvenchants:venchants-ui", "vietcraftupgrade:recipe_cache_id"),
                Map.of(),
                "inventory"
        );
        assertTrue(uiNoise.gears().isEmpty());
        assertTrue(uiNoise.modifiers().isEmpty());

        // 7. Player setting-only PDC keys must be ignored while progression keys pass
        Map<String, Object> playerPdc = new LinkedHashMap<>();
        playerPdc.put("ledatdungeon206:fx-mode", true);
        playerPdc.put("ledathpet:cinematic_camera", true);
        playerPdc.put("ledatboxoffhand:effects_hidden", true);
        playerPdc.put("ledatbm-bosssoul:soul_level", 15);
        List<InspectedGear> signals = EquipmentPdcInspector.inspectPlayerPdcEntries(playerPdc);
        assertTrue(signals.stream().noneMatch(s -> s.key().contains("ledatdungeon206")));
        assertTrue(signals.stream().noneMatch(s -> s.key().contains("ledathpet")));
        assertTrue(signals.stream().noneMatch(s -> s.key().contains("ledatboxoffhand")));
        assertTrue(signals.stream().anyMatch(s -> s.key().equals("pdc_prog:ledatbm_bosssoul:lv_10_24")));
    }
}
