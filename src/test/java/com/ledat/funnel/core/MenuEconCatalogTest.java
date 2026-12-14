package com.ledat.funnel.core;

import com.ledat.funnel.core.MenuEconCatalog.CatalogEntry;
import com.ledat.funnel.core.MenuEconCatalog.ClusterSwitchEntry;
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

    @Test
    void indexesLobbyClusterSwitchesFromZMenuDeluxeMenusAndFancyNpcs(@TempDir Path tmp) throws Exception {
        Path zmDir = tmp.resolve("zMenu/inventories");
        Path dmDir = tmp.resolve("DeluxeMenus/gui_menus");
        Path npcDir = tmp.resolve("FancyNpcs");
        Files.createDirectories(zmDir);
        Files.createDirectories(dmDir);
        Files.createDirectories(npcDir);

        Files.writeString(zmDir.resolve("choncum.yml"), """
                name: '&bChọn Cụm Chơi'
                items:
                  skyblock_slot:
                    slot: 11
                    item:
                      material: GRASS_BLOCK
                      name: '&#62D9FF&lSkyBlock &7(120 người)'
                    actions:
                      - type: connect
                        server: skyblock
                  boxmine_slot:
                    slot: 13
                    name: '<yellow>BoxMine [Click]</yellow>'
                    commands:
                      - '[player] server boxmine'
                """, StandardCharsets.UTF_8);

        Files.writeString(dmDir.resolve("servers.yml"), """
                menu_title: '&6Máy Chủ Đấu Trường'
                items:
                  tutien:
                    slot: 15
                    display_name: '&dSkyTuTien &8(Online)'
                    left_click_commands:
                      - '[connect] skytutien'
                """, StandardCharsets.UTF_8);

        Files.writeString(npcDir.resolve("npcs.yml"), """
                npcs:
                  11111111-1111-1111-1111-111111111111:
                    name: npc_genpvp
                    displayName: '<red>GenPvP</red>'
                    actions:
                      ANY_CLICK:
                        '0':
                          action: send_to_server
                          value: genpvp
                  22222222-2222-2222-2222-222222222222:
                    name: npc_skyrng
                    displayName: '<gold>SkyRNG</gold>'
                    actions:
                      ANY_CLICK:
                        '0':
                          action: player_command
                          value: server skyrng
                """, StandardCharsets.UTF_8);

        MenuEconCatalog catalog = new MenuEconCatalog();
        catalog.reloadFromPluginsDir(tmp.toFile());

        assertTrue(catalog.isSelectorMenu("zmenu", "choncum"));
        assertTrue(catalog.isSelectorMenu("dm", "servers"));

        ClusterSwitchEntry sb = catalog.lookupClusterSwitch("zmenu", "choncum", 11, "SkyBlock (120 người)");
        assertNotNull(sb);
        assertEquals("skyblock", sb.resolvedTargetKey());
        assertEquals("SkyBlock", sb.resolvedLabel());

        ClusterSwitchEntry bm = catalog.lookupClusterSwitch("zmenu", "choncum", 13, "");
        assertNotNull(bm);
        assertEquals("boxmine", bm.resolvedTargetKey());

        ClusterSwitchEntry tt = catalog.lookupClusterSwitchByTitle("Máy Chủ Đấu Trường", 15, "");
        assertNotNull(tt);
        assertEquals("skytutien", tt.resolvedTargetKey());

        ClusterSwitchEntry npcGen = catalog.lookupNpcSwitch("npc_genpvp");
        assertNotNull(npcGen);
        assertEquals("genpvp", npcGen.resolvedTargetKey());

        ClusterSwitchEntry npcRng = catalog.lookupNpcSwitch("SkyRNG");
        assertNotNull(npcRng);
        assertEquals("skyrng", npcRng.resolvedTargetKey());

        assertEquals("send_target", MenuEconCatalog.extractServerTargetFromAction("send_to_server", "send-target".replace('-', '_')));
        assertEquals("boxpvp", MenuEconCatalog.extractServerTargetFromLine("[console] ajqueue send %player% boxpvp"));
        assertEquals("blockfruit2", MenuEconCatalog.inferClusterSlug("&#55FF55BlockFruit2 &7(Bấm để vào)", "slot_10"));
        assertEquals("SMP", MenuEconCatalog.cleanClusterLabel("> SMP", "smp"));
    }

    @Test
    void indexesZMenuV3ClickRequirementPlaceholdersAndSuccessCommands(@TempDir Path tmp) throws Exception {
        Path zmDir = tmp.resolve("zMenu/inventories");
        Files.createDirectories(zmDir);
        Files.writeString(zmDir.resolve("shopkey.yml"), """
                name: 'Cua hang Rank'
                items:
                  rank1:
                    slot: 11
                    item:
                      material: GOLD_INGOT
                      name: '<gold>Mua Rank VIP 1</gold>'
                    click-requirement:
                      left-click:
                        clicks:
                          - ALL
                        requirements:
                          - type: placeholder
                            placeholder: '%playerpoints_points%'
                            value: '50'
                            action: SUPERIOR_OR_EQUAL
                            success:
                              - type: close
                              - type: console_command
                                commands:
                                  - 'points take %player% 50'
                                  - 'lp user %player% parent add vip1'
                """, StandardCharsets.UTF_8);

        MenuEconCatalog catalog = new MenuEconCatalog();
        catalog.reloadFromPluginsDir(tmp.toFile());
        CatalogEntry entry = catalog.lookupClick("zmenu", "shopkey", 11, "Mua Rank VIP 1");
        assertNotNull(entry);
        assertEquals(50L, entry.amount());
        assertEquals("vip1", entry.lpGroup());
        assertEquals("lp_rank:vip1", entry.econKey());
        assertFalse(entry.isEarn());
    }
}
