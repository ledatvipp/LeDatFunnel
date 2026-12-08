package com.ledat.funnel.core;

import com.ledat.funnel.core.MenuEconCatalog.CatalogEntry;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MenuEconCatalogTest {

    @Test
    void indexesDeluxeMenusAndZMenuPricesAndLuckPermsRanks(@TempDir Path tmp) throws Exception {
        Path dmDir = tmp.resolve("DeluxeMenus/gui_menus");
        Path zmDir = tmp.resolve("zMenu/inventories");
        Files.createDirectories(dmDir);
        Files.createDirectories(zmDir);

        Files.writeString(dmDir.resolve("rankshop.yml"), """
                menu_title: '&8Rank Shop'
                items:
                  vip1:
                    display_name: '&#62D9FF&lMua Rank VIP 1'
                    left_click_commands:
                      - '[console] points take %player_name% 150'
                      - '[console] lp user %player_name% parent add vip1'
                  daily_gift:
                    display_name: '&aQua Mien Phi'
                    click_commands:
                      - '[console] p give %player_name% 25'
                """, StandardCharsets.UTF_8);

        Files.writeString(zmDir.resolve("vip-confirm.yml"), """
                name: 'Confirm'
                items:
                  confirm_btn:
                    name: '<#63FF87><b>XÁC NHẬN MUA ĐẠI CHÙY</b></#63FF87>'
                    commands:
                      - 'points take %player_name% 120'
                """, StandardCharsets.UTF_8);

        MenuEconCatalog catalog = new MenuEconCatalog();
        catalog.reloadFromPluginsDir(tmp.toFile());

        assertEquals(3, catalog.entryCount());

        CatalogEntry vip = catalog.lookupClick("dm", "rankshop", "Mua Rank VIP 1");
        assertNotNull(vip);
        assertEquals(150L, vip.amount());
        assertFalse(vip.isEarn());
        assertEquals("vip1", vip.lpGroup());
        assertEquals("lp_rank:vip1", vip.econKey());

        CatalogEntry lpLookup = catalog.lookupByLpGroup("vip1");
        assertNotNull(lpLookup);
        assertEquals(150L, lpLookup.amount());

        CatalogEntry gift = catalog.lookupByAmount("dm", "rankshop", 25L, true);
        assertNotNull(gift);
        assertTrue(gift.isEarn());

        CatalogEntry zItem = catalog.lookupClick("zmenu", "vip-confirm", "XÁC NHẬN MUA ĐẠI CHÙY");
        assertNotNull(zItem);
        assertEquals(120L, zItem.amount());
        assertTrue(zItem.formattedLabel().startsWith("[zMenu]"));
    }

    @Test
    void indexesDeluxeMenusRequirementsTagsZMenuActionListsAndSlots(@TempDir Path tmp) throws Exception {
        Path dmDir = tmp.resolve("DeluxeMenus/gui_menus");
        Path zmDir = tmp.resolve("zMenu/inventories");
        Files.createDirectories(dmDir);
        Files.createDirectories(zmDir);

        Files.writeString(dmDir.resolve("skills.yml"), """
                menu_title: '&8Ky Nang'
                items:
                  upgrade_pick:
                    slot: 22
                    display_name: '&eNâng Cấp Cuốc (Cấp %level%)'
                    left_click_requirement:
                      requirements:
                        pts:
                          type: has points
                          amount: 10300
                    left_click_commands:
                      - '[takepoints] 10300'
                      - '[sound] ENTITY_PLAYER_LEVELUP'
                """, StandardCharsets.UTF_8);

        Files.writeString(zmDir.resolve("crates-shop.yml"), """
                name: 'Shop Ruong'
                items:
                  key_x10:
                    slot: 14
                    item:
                      material: TRIPWIRE_HOOK
                      name: '<gold>Chìa Khóa Thần Bí x10</gold>'
                    actions:
                      - type: player_points
                        action: take
                        amount: 850
                      - type: console_command
                        commands:
                          - 'crate key give %player% mythic 10'
                """, StandardCharsets.UTF_8);

        MenuEconCatalog catalog = new MenuEconCatalog();
        catalog.reloadFromPluginsDir(tmp.toFile());

        CatalogEntry dmTemplated = catalog.lookupClick("dm", "skills", 22, "Nâng Cấp Cuốc (Cấp 12)");
        assertNotNull(dmTemplated);
        assertEquals(10300L, dmTemplated.amount());
        assertFalse(dmTemplated.isEarn());
        assertEquals("dm:skills_upgrade_pick", dmTemplated.econKey());

        CatalogEntry dmBySlotOnly = catalog.lookupClick("dm", "skills", 22, "");
        assertNotNull(dmBySlotOnly);
        assertEquals(10300L, dmBySlotOnly.amount());

        CatalogEntry zmList = catalog.lookupClick("zmenu", "crates-shop", 14, "Chìa Khóa Thần Bí x10");
        assertNotNull(zmList);
        assertEquals(850L, zmList.amount());
        assertFalse(zmList.isEarn());

        CatalogEntry synth = MenuEconCatalog.synthesizeClickEntry("dm", "custom_shop", "Kiếm Rồng VIP", 500L, false);
        assertEquals("dm:custom_shop_kiem_rong_vip", synth.econKey());
        assertTrue(synth.formattedLabel().contains("[DeluxeMenus]"));
        assertTrue(synth.formattedLabel().contains("(dm:custom_shop)"));
    }

    @Test
    void stripsColorTagsCleanly() {
        assertEquals("Mua VIP 2", MenuEconCatalog.stripColors("&#FFAA00<#112233>&lMua &fVIP 2</#112233>"));
    }

    @Test
    void indexesKaMenuFoldersButtonsAndMatchesByInventoryTitle(@TempDir Path tmp) throws Exception {
        Path kaDir = tmp.resolve("KAMenu/menus");
        Files.createDirectories(kaDir);

        Files.writeString(kaDir.resolve("vip-upgrade.yml"), """
                title: '&#FF9900&lCửa Hàng Nâng Cấp'
                buttons:
                  sword_tier1:
                    slot: '10-12'
                    title: '<yellow>Nâng Kiếm Ánh Sáng</yellow>'
                    click-commands:
                      - 'console: p take %player% 450'
                  daily_bonus:
                    slot: 16
                    name: '&aNhận Quà KAMenu'
                    on-click:
                      - '[givepoints] 35'
                """, StandardCharsets.UTF_8);

        MenuEconCatalog catalog = new MenuEconCatalog();
        catalog.reloadFromPluginsDir(tmp.toFile());

        assertEquals(2, catalog.entryCount());

        CatalogEntry sword = catalog.lookupClick("kamenu", "vip-upgrade", 11, "Nâng Kiếm Ánh Sáng");
        assertNotNull(sword);
        assertEquals(450L, sword.amount());
        assertFalse(sword.isEarn());
        assertEquals("kamenu:vip-upgrade_sword_tier1", sword.econKey());
        assertTrue(sword.formattedLabel().startsWith("[KAMenu]"));

        CatalogEntry byTitle = catalog.lookupByInventoryTitle("Cửa Hàng Nâng Cấp", 11, "", 450L, false);
        assertNotNull(byTitle);
        assertEquals(450L, byTitle.amount());

        CatalogEntry bonus = catalog.lookupByAmount("kamenu", "vip-upgrade", 35L, true);
        assertNotNull(bonus);
        assertTrue(bonus.isEarn());
    }
}
