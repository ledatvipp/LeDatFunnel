package com.ledat.funnel.hook;

import com.ledat.funnel.model.HookStatus;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HookRegistryTest {

    @Test
    void all58HooksHaveUniqueIdsAndConfigToggles() throws Exception {
        HookManager manager = new HookManager(null, null, null);
        List<HookStatus> statuses = manager.statuses();
        assertEquals(59, statuses.size());

        YamlConfiguration cfg;
        try (var stream = getClass().getClassLoader().getResourceAsStream("config.yml")) {
            assertNotNull(stream, "config.yml resource missing");
            cfg = YamlConfiguration.loadConfiguration(new InputStreamReader(stream, StandardCharsets.UTF_8));
        }
        ConfigurationSection hooksSection = cfg.getConfigurationSection("hooks");
        assertNotNull(hooksSection, "hooks section missing from config.yml");

        Set<String> seenIds = new HashSet<>();
        for (HookStatus st : statuses) {
            assertTrue(st.id().matches("^[a-z0-9-]+$"), "Invalid hook id: " + st.id());
            assertFalse(st.pluginName().isBlank(), "Blank pluginName for " + st.id());
            assertTrue(seenIds.add(st.id()), "Duplicate hook id: " + st.id());
            assertTrue(hooksSection.contains(st.id()), "Missing hooks." + st.id() + " toggle in config.yml");
            assertTrue(hooksSection.getBoolean(st.id(), false), "Default hooks." + st.id() + " should be true");
        }
    }
}
