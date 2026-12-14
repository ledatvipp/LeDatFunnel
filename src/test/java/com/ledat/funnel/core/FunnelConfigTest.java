package com.ledat.funnel.core;

import com.ledat.funnel.core.FunnelConfig.CompileResult;
import com.ledat.funnel.model.FunnelMode;
import com.ledat.funnel.model.HeatmapScopeMode;
import com.ledat.funnel.model.TriggerType;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FunnelConfigTest {

    @Test
    void compilesValidConfig() {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.set("server-id", "boxpvp");
        yaml.set("timezone", "Asia/Ho_Chi_Minh");
        yaml.set("time-cap", "24h");
        yaml.set("session-attempt-timeout", "30m");
        yaml.set("funnels.arena_run.name", "Arena Run");
        yaml.set("funnels.arena_run.mode", "session");
        yaml.set("funnels.arena_run.icon", "IRON_SWORD");
        yaml.set("funnels.arena_run.steps.1.name", "Enter");
        yaml.set("funnels.arena_run.steps.1.trigger", "world-enter");
        yaml.set("funnels.arena_run.steps.1.world", "arena");
        yaml.set("funnels.arena_run.steps.2.name", "Shop");
        yaml.set("funnels.arena_run.steps.2.trigger", "command");
        yaml.set("funnels.arena_run.steps.2.commands", java.util.List.of("/shop"));

        CompileResult result = FunnelConfig.compile(yaml);
        assertTrue(result.isValid(), () -> String.join(", ", result.errors()));
        assertEquals(FunnelMode.SESSION, result.config().funnels().get("arena_run").mode());
        assertEquals(2, result.config().funnels().get("arena_run").stepCount());
        assertTrue(result.config().featuresEnabled());
        assertEquals(64, result.config().maxFeaturesPerDay());
        assertTrue(result.config().isHookEnabled("tutien-core"));
    }

    @Test
    void parsesV2HooksAndNpcInteractTriggers() {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.set("server-id", "lobby");
        yaml.set("features.max-per-day", 32);
        yaml.set("features.track-unknown-commands", false);
        yaml.set("hooks.authme", false);
        yaml.set("funnels.lobby_nav.name", "Lobby Nav");
        yaml.set("funnels.lobby_nav.mode", "onboarding");
        yaml.set("funnels.lobby_nav.steps.1.name", "Join");
        yaml.set("funnels.lobby_nav.steps.1.trigger", "join");
        yaml.set("funnels.lobby_nav.steps.2.name", "Talk NPC");
        yaml.set("funnels.lobby_nav.steps.2.trigger", "npc-interact");
        yaml.set("funnels.lobby_nav.steps.2.npc", "survival_portal");

        CompileResult result = FunnelConfig.compile(yaml);
        assertTrue(result.isValid(), () -> String.join(", ", result.errors()));
        assertEquals(32, result.config().maxFeaturesPerDay());
        assertFalse(result.config().trackUnknownCommands());
        assertFalse(result.config().isHookEnabled("authme"));
        assertTrue(result.config().isHookEnabled("fancy-npcs"));
        assertEquals("survival_portal", result.config().funnels().get("lobby_nav").steps().get(1).npcName());
    }

    @Test
    void reportsClearErrorsForInvalidServerIdAndNonContinuousSteps() {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.set("server-id", "BAD SERVER!");
        yaml.set("funnels.bad.steps.1.name", "One");
        yaml.set("funnels.bad.steps.1.trigger", "first-join");
        yaml.set("funnels.bad.steps.3.name", "Three");
        yaml.set("funnels.bad.steps.3.trigger", "external");

        CompileResult result = FunnelConfig.compile(yaml);
        assertFalse(result.isValid());
        assertTrue(result.errors().stream().anyMatch(e -> e.contains("config.yml > server-id")));
        assertTrue(result.errors().stream().anyMatch(e -> e.contains("missing continuous step 2")));
    }

    @Test
    void parsesDedicatedMysqlDatabaseConfigAndValidatesRequiredFields() {
        YamlConfiguration valid = new YamlConfiguration();
        valid.set("server-id", "skyrng");
        valid.set("database.enabled", true);
        valid.set("database.host", "23.111.15.73");
        valid.set("database.port", 3306);
        valid.set("database.database", "ledat_funnel");
        valid.set("database.username", "funnel_writer");
        valid.set("database.password", "secret");
        valid.set("database.pool-size", 2);

        CompileResult res = FunnelConfig.compile(valid);
        assertTrue(res.isValid(), () -> String.join(", ", res.errors()));
        assertTrue(res.config().database().enabled());
        assertEquals("23.111.15.73", res.config().database().host());
        assertEquals("ledat_funnel", res.config().database().database());

        YamlConfiguration invalid = new YamlConfiguration();
        invalid.set("server-id", "skyrng");
        invalid.set("database.enabled", true);
        invalid.set("database.host", "");
        CompileResult bad = FunnelConfig.compile(invalid);
        assertFalse(bad.isValid());
        assertTrue(bad.errors().stream().anyMatch(e -> e.contains("database.host")));
    }

    @Test
    void parsesHeatmapScopeDefaultsAndExtendedTriggersAndThresholds() {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.set("server-id", "survival");
        yaml.set("churn.high-ping-ms", 280);
        yaml.set("churn.death-loop-count", 4);
        yaml.set("churn.world-bounce-seconds", 25);
        yaml.set("funnels.milestones.name", "Milestones");
        yaml.set("funnels.milestones.mode", "onboarding");
        yaml.set("funnels.milestones.steps.1.name", "Craft");
        yaml.set("funnels.milestones.steps.1.trigger", "craft-item");
        yaml.set("funnels.milestones.steps.2.name", "Chat");
        yaml.set("funnels.milestones.steps.2.trigger", "chat");
        yaml.set("funnels.milestones.steps.3.name", "Level Up");
        yaml.set("funnels.milestones.steps.3.trigger", "level-up");

        CompileResult result = FunnelConfig.compile(yaml);
        assertTrue(result.isValid(), () -> String.join(", ", result.errors()));
        assertEquals(HeatmapScopeMode.SPAWN_AND_WARPS, result.config().heatmapScopeMode());
        assertEquals(192, result.config().heatmapSpawnRadiusBlocks());
        assertEquals(96, result.config().heatmapWarpRadiusBlocks());
        assertEquals(250, result.config().maxCellsPerWorldPerDay());
        assertTrue(result.config().maintenanceEnabled());
        assertEquals(7, result.config().keepHeatDays());
        assertEquals(180, result.config().keepCohortDays());
        assertEquals(45, result.config().keepSnapshotDays());
        assertEquals(10, result.config().snapshotMinSessionSecs());
        assertTrue(result.config().pruneOrphanDict());
        assertTrue(result.config().wildernessWorlds().contains("world"));
        assertEquals(280, result.config().highPingThresholdMs());
        assertEquals(4, result.config().deathLoopCount());
        assertEquals(25, result.config().worldBounceSeconds());
        assertEquals(TriggerType.CRAFT_ITEM, result.config().funnels().get("milestones").steps().get(0).trigger());
        assertEquals(TriggerType.CHAT, result.config().funnels().get("milestones").steps().get(1).trigger());
        assertEquals(TriggerType.LEVEL_UP, result.config().funnels().get("milestones").steps().get(2).trigger());
    }
}
