package com.ledat.funnel.core;

import com.ledat.funnel.core.EquipmentPdcInspector.EquipmentSnapshot;
import com.ledat.funnel.core.EquipmentPdcInspector.InspectedGear;
import org.junit.jupiter.api.Test;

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
}
