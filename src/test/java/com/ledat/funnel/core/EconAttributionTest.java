package com.ledat.funnel.core;

import com.ledat.funnel.core.EconAttribution.ResolvedEcon;
import com.ledat.funnel.model.EconFlowKind;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class EconAttributionTest {

    private static final Set<String> PAID = Set.of("topup:chuyenxu", "topup:banking", "store:tebex");

    @Test
    void classifiesStackClassesCleanly() {
        assertEquals("topup:chuyenxu",
                EconAttribution.classifyStackClass("org.ledat.leDatChuyenXuBackend.service.RewardService"));
        assertEquals("topup:chuyenxu",
                EconAttribution.classifyStackClass("org.ledat.leDatChuyenXuLobby.ChuyenXuCommand"));
        assertEquals("crates",
                EconAttribution.classifyStackClass("su.nightexpress.excellentcrates.opening.OpeningManager"));
        assertEquals("zmenu",
                EconAttribution.classifyStackClass("fr.maxlego08.menu.button.actions.PlayerCommandAction"));
        assertEquals("order:ledatorder",
                EconAttribution.classifyStackClass("org.nexus.leDatOrder.managers.OrderManager"));
        assertEquals("crates",
                EconAttribution.classifyStackClass("org.ledat.leDatCrates.CrateManager"));
        assertEquals("battlepass",
                EconAttribution.classifyStackClass("com.turtle.battlepass.TurtleBattlePassPlugin"));
        assertEquals("topup:mocnap",
                EconAttribution.classifyStackClass("com.boxmine.mocnap.ClaimService"));
        assertEquals("shop:genshop",
                EconAttribution.classifyStackClass("com.dex.genshop.ShopService"));
        assertEquals("pickaxe",
                EconAttribution.classifyStackClass("vn.ledat.pickaxe.LeDatPickaxePlugin"));
        assertEquals("theforge",
                EconAttribution.classifyStackClass("vn.ledat.theforge.LeDatTheForgePlugin"));
        assertEquals("vylongen",
                EconAttribution.classifyStackClass("org.ledat.vyLonGen.personal.PersonalGeneratorManager"));
        assertEquals("practice",
                EconAttribution.classifyStackClass("org.ledat.plugin.practice.features.match.MatchService"));
        assertEquals("kamenu",
                EconAttribution.classifyStackClass("io.github.katacr.kamenu.MenuManager"));
        assertNull(EconAttribution.classifyStackClass("org.bukkit.craftbukkit.CraftServer"));
    }

    @Test
    void correlatesConsolePointsCommandsWithRecentContextAndPaidSources() {
        EconAttribution attr = new EconAttribution();
        long now = 1_000_000L;

        // Crates console /p give -> attributed to caller/recent context crates (FREE)
        attr.recordCommandHint("p give Steve 50", null, player -> "crates:legendary", now);
        ResolvedEcon crateEarn = attr.resolve("steve", 50, "OFFSET", null, "crates:legendary", PAID, now + 50);
        assertEquals(EconFlowKind.EARN_FREE, crateEarn.kind());
        assertEquals("crates:legendary", crateEarn.sourceKey());

        // Topup Banking direct API or command -> PAID
        attr.recordCommandHint("playerpoints:p give Alex 500", "topup:banking", player -> "zmenu:shop", now + 100);
        ResolvedEcon paidEarn = attr.resolve("alex", 500, "OFFSET", null, "zmenu:shop", PAID, now + 120);
        assertEquals(EconFlowKind.EARN_PAID, paidEarn.kind());
        assertEquals("topup:banking", paidEarn.sourceKey());

        // Stale hint expires after TTL -> falls back to stack / recent menu context
        attr.recordCommandHint("p give Bob 20", "crates", player -> null, now);
        ResolvedEcon expired = attr.resolve("bob", -100, "OFFSET", "zmenu", "zmenu:upgrade_gui", PAID, now + 5_000L);
        assertEquals(EconFlowKind.SPEND, expired.kind());
        assertEquals("zmenu:upgrade_gui", expired.sourceKey());
    }

    @Test
    void separatesP2pTransfersAndEnrichesMenuContext() {
        EconAttribution attr = new EconAttribution();
        long now = 2_000_000L;

        ResolvedEcon send = attr.resolve("alice", -250, "PAY_SENDER", null, null, PAID, now);
        assertEquals(EconFlowKind.P2P_TRANSFER, send.kind());
        assertEquals("p2p:send", send.sourceKey());

        ResolvedEcon recv = attr.resolve("bob", 250, "PAY_RECEIVER", null, null, PAID, now);
        assertEquals(EconFlowKind.P2P_TRANSFER, recv.kind());
        assertEquals("p2p:receive", recv.sourceKey());

        ResolvedEcon dmSpend = attr.resolve("alice", -75, "TAKE", "deluxemenus", "dm:pet_shop", PAID, now);
        assertEquals(EconFlowKind.SPEND, dmSpend.kind());
        assertEquals("dm:pet_shop", dmSpend.sourceKey());

        ResolvedEcon kaSpend = attr.resolve("alice", -300, "TAKE", "kamenu", "kamenu:vip_upgrade", PAID, now);
        assertEquals(EconFlowKind.SPEND, kaSpend.kind());
        assertEquals("kamenu:vip_upgrade", kaSpend.sourceKey());
        assertEquals("[KAMenu] vip_upgrade", kaSpend.displayName());

        // Technical friction/stall/world contexts must never pollute economy sources
        assertEquals("cosmetics",
                EconAttribution.classifyStackClass("org.ledat.plugin.cosmetic.gui.PurchaseHelper"));
        assertEquals("lottery",
                EconAttribution.classifyStackClass("org.sieunhanngao.leDatLottery.engine.TicketService"));
        assertEquals("recombobulator",
                EconAttribution.classifyStackClass("vn.ledat.recombobulator.listener.UxGuiListener"));

        attr.recordCommandHint("p give Steve 10", null, player -> "stalled_ssb2_island_b1", now);
        ResolvedEcon safeCmd = attr.resolve("steve", 10, "OFFSET", null, "world:superiorworld", PAID, now + 10);
        assertEquals("console:p_give", safeCmd.sourceKey());

        ResolvedEcon safeFallback = attr.resolve("steve", 25, "OFFSET", null, "world:superiorworld", PAID, now + 100);
        assertEquals("plugin:other_earn", safeFallback.sourceKey());
    }
}
