package com.ledat.funnel.hook;

import org.bukkit.entity.Player;
import org.bukkit.persistence.PersistentDataContainer;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.net.InetSocketAddress;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GenBotsHookTest {

    static class MockBotManager {
        private final Set<UUID> apiBots = new HashSet<>();
        private final Map<String, Object> activeBots;

        MockBotManager(UUID apiBotId, String namedBotLower) {
            this.apiBots.add(apiBotId);
            this.activeBots = Map.of(namedBotLower, new Object());
        }

        public boolean isBot(UUID uuid) {
            return apiBots.contains(uuid);
        }
    }

    static class MockGenBotsPlugin {
        private final MockBotManager botManager;

        MockGenBotsPlugin(UUID apiBotId, String namedBotLower) {
            this.botManager = new MockBotManager(apiBotId, namedBotLower);
        }
    }

    @Test
    void detectsBotsViaReflectedApiMapMetadataAndNullAddress() {
        UUID apiBotUuid = UUID.randomUUID();
        UUID namedBotUuid = UUID.randomUUID();
        UUID metaBotUuid = UUID.randomUUID();
        UUID realPlayerUuid = UUID.randomUUID();
        UUID nullAddrUuid = UUID.randomUUID();

        GenBotsHook hook = new GenBotsHook();
        hook.installForTest(new MockGenBotsPlugin(apiBotUuid, "fakegen_01"));

        Player apiBot = mockPlayer(apiBotUuid, "SteveBot", Set.of(), new InetSocketAddress("127.0.0.1", 25565));
        Player namedBot = mockPlayer(namedBotUuid, "FakeGen_01", Set.of(), new InetSocketAddress("127.0.0.1", 25565));
        Player metaBot = mockPlayer(metaBotUuid, "MetaBot", Set.of("genbots"), new InetSocketAddress("127.0.0.1", 25565));
        Player nullAddrBot = mockPlayer(nullAddrUuid, "GhostBot", Set.of(), null);
        Player realPlayer = mockPlayer(realPlayerUuid, "RealPlayer", Set.of(), new InetSocketAddress("1.2.3.4", 51234));

        assertTrue(hook.isGenBot(apiBot));
        assertTrue(hook.isGenBot(namedBot));
        assertTrue(hook.isGenBot(metaBot));
        assertTrue(hook.isGenBot(nullAddrBot));
        assertFalse(hook.isGenBot(realPlayer));
        assertEquals(4L, hook.triggerCount());

        // Calling again for the same bot does not inflate trigger count
        assertTrue(hook.isGenBot(apiBot));
        assertEquals(4L, hook.triggerCount());
    }

    private static Player mockPlayer(UUID uuid, String name, Set<String> metaKeys, InetSocketAddress address) {
        PersistentDataContainer emptyPdc = (PersistentDataContainer) Proxy.newProxyInstance(
                GenBotsHookTest.class.getClassLoader(),
                new Class<?>[]{PersistentDataContainer.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getKeys" -> Set.of();
                    case "isEmpty" -> true;
                    default -> null;
                }
        );
        return (Player) Proxy.newProxyInstance(
                GenBotsHookTest.class.getClassLoader(),
                new Class<?>[]{Player.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getUniqueId" -> uuid;
                    case "getName" -> name;
                    case "hasMetadata" -> args != null && args.length == 1 && metaKeys.contains(String.valueOf(args[0]));
                    case "getPersistentDataContainer" -> emptyPdc;
                    case "getAddress" -> address;
                    case "equals" -> proxy == args[0];
                    case "hashCode" -> uuid.hashCode();
                    case "toString" -> name;
                    default -> null;
                }
        );
    }
}
