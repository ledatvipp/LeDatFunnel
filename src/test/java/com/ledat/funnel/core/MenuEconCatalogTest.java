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
    void stripsColorTagsCleanly() {
        assertEquals("Mua VIP 2", MenuEconCatalog.stripColors("&#FFAA00<#112233>&lMua &fVIP 2</#112233>"));
    }
}
