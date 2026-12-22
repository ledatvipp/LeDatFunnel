package com.ledat.funnel.service;

import com.ledat.funnel.api.EconomyFlow;
import com.ledat.funnel.api.FunnelApi;
import com.ledat.funnel.api.FunnelProvider;
import com.ledat.funnel.api.FunnelSpec;
import com.ledat.funnel.api.FunnelType;
import com.ledat.funnel.api.RegisterResult;
import com.ledat.funnel.api.TrackResult;
import com.ledat.funnel.core.Counters;
import com.ledat.funnel.core.FunnelConfig;
import com.ledat.funnel.core.FunnelConfig.CompiledConfig;
import com.ledat.funnel.model.FunnelDef;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.RegisteredServiceProvider;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.ServicesManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FunnelApiImplTest {

    /** Owning-thread stand-in whose queue is drained by hand. */
    private static final class FakeDispatcher implements FunnelApiImpl.EntityDispatcher {
        final Deque<Runnable[]> queue = new ArrayDeque<>();
        boolean owned = true;
        boolean refuse;

        @Override
        public boolean isOwned(Player player) {
            return owned;
        }

        @Override
        public void dispatch(Player player, Runnable task, Runnable retired) {
            if (refuse) {
                throw new IllegalStateException("plugin disabled");
            }
            queue.add(new Runnable[]{task, retired});
        }

        void drain(boolean retired) {
            while (!queue.isEmpty()) {
                queue.poll()[retired ? 1 : 0].run();
            }
        }
    }

    private final Plugin funnelPlugin = plugin("LeDatFunnel");
    private final Plugin alpha = plugin("Alpha");
    private final Plugin beta = plugin("Beta");
    private final FakeDispatcher dispatcher = new FakeDispatcher();
    private final List<FunnelDef> persisted = new ArrayList<>();
    private boolean online = true;
    private boolean exempt;
    private Player player;
    private TrackingService tracking;
    private FunnelApiImpl api;
    private RegisteredServiceProvider<FunnelApi> service;

    @BeforeEach
    void setUp() throws ReflectiveOperationException {
        ServicesManager services = stub(ServicesManager.class, Map.of("getRegistration", () -> service));
        PluginManager plugins = stub(PluginManager.class, Map.of());
        setServer(stub(Server.class, Map.of(
                "getServicesManager", () -> services,
                "getPluginManager", () -> plugins)));
        player = player();
        tracking = new TrackingService(funnelPlugin, config(""), new Counters(4000));
        api = newApi();
    }

    @AfterEach
    void tearDown() throws ReflectiveOperationException {
        setServer(null);
    }

    @Test
    void providerFollowsTheRegisteredService() {
        List<FunnelApi> received = new ArrayList<>();
        assertTrue(FunnelProvider.find().isEmpty());
        FunnelProvider.whenAvailable(alpha, received::add);
        assertTrue(received.isEmpty());

        service = new RegisteredServiceProvider<>(FunnelApi.class, api, ServicePriority.Normal, funnelPlugin);
        assertEquals(api, FunnelProvider.find().orElseThrow());
        FunnelProvider.whenAvailable(alpha, received::add);
        assertEquals(List.of(api), received);
        assertEquals(FunnelApi.VERSION, received.get(0).apiVersion());
    }

    @Test
    void recordsStepsOfARegisteredFunnelAndNotifiesTheListener() {
        List<String> seen = new ArrayList<>();
        tracking.setStepListener((p, def, from, to) -> seen.add(def.key() + ":" + from + "-" + to));
        join();
        assertEquals(TrackResult.UNKNOWN_FUNNEL, api.trackStep(player, "run", 1).join());
        assertEquals(RegisterResult.REGISTERED, api.registerFunnel(alpha, spec("run", FunnelType.SESSION)));
        assertEquals(1, persisted.size());

        assertEquals(TrackResult.COUNTED, api.trackStep(player, "run", 1).join());
        assertEquals(TrackResult.REJECTED, api.trackStep(player, "run", 1).join());
        assertEquals(TrackResult.INVALID_ARGUMENT, api.trackStep(player, "run", 4).join());
        assertTrue(api.step(player, "run", 3));
        assertFalse(api.step(player, "run", 0));

        assertEquals(3, api.currentStep(player, "run"));
        assertEquals(3, api.stepCount("run"));
        assertEquals(List.of("run:1-1", "run:2-3"), seen);
    }

    @Test
    void offThreadCallsAreQueuedInOrder() {
        join();
        api.registerFunnel(alpha, spec("run", FunnelType.SESSION));
        dispatcher.owned = false;
        CompletableFuture<TrackResult> first = api.trackStep(player, "run", 1);
        assertTrue(api.step(player, "run", 2), "queued counts as accepted");
        assertFalse(first.isDone());
        assertThrows(IllegalStateException.class, () -> api.currentStep(player, "run"));

        dispatcher.owned = true;
        dispatcher.drain(false);
        assertEquals(TrackResult.COUNTED, first.join());
        assertEquals(2, api.currentStep(player, "run"));
    }

    @Test
    void signalsRaisedBeforeTheSessionExistsAreRetriedOnce() {
        CompletableFuture<TrackResult> early = api.trackFeature(player, "pet_open", null);
        assertFalse(early.isDone());
        join();
        dispatcher.drain(false);
        assertEquals(TrackResult.COUNTED, early.join());
    }

    @Test
    void missingSessionDoesNotRetryForever() {
        CompletableFuture<TrackResult> result = api.trackFeature(player, "pet_open", null);
        dispatcher.drain(false);
        assertEquals(TrackResult.NO_SESSION, result.join());
        assertTrue(dispatcher.queue.isEmpty());
    }

    @Test
    void everyFutureResolvesWhenThePlayerOrPluginGoesAway() {
        join();
        dispatcher.owned = false;
        CompletableFuture<TrackResult> retired = api.trackFeature(player, "a", null);
        dispatcher.drain(true);
        assertEquals(TrackResult.OFFLINE, retired.join());

        CompletableFuture<TrackResult> queued = api.trackFeature(player, "b", null);
        api.close();
        assertEquals(TrackResult.NOT_READY, queued.join());
        assertEquals(TrackResult.NOT_READY, api.trackFeature(player, "c", null).join());
        assertEquals(RegisterResult.NOT_READY, api.registerFunnel(alpha, spec("run", FunnelType.SESSION)));
        assertFalse(api.feature(player, "d"));
    }

    @Test
    void schedulerFailureIsReportedInsteadOfThrown() {
        join();
        dispatcher.owned = false;
        dispatcher.refuse = true;
        assertEquals(TrackResult.ERROR, api.trackFeature(player, "a", null).join());
    }

    @Test
    void explainsWhyASignalWasIgnored() {
        join();
        assertEquals(TrackResult.INVALID_ARGUMENT, api.trackFeature(null, "a", null).join());
        assertEquals(TrackResult.INVALID_ARGUMENT, api.trackFriction(player, " ", null).join());
        assertEquals(TrackResult.INVALID_ARGUMENT,
                api.trackEconomy(player, "shop", EconomyFlow.SPEND, 0L, null).join());
        assertEquals(TrackResult.COUNTED,
                api.trackEconomy(player, "shop", EconomyFlow.SPEND, 50L, null).join());
        exempt = true;
        assertEquals(TrackResult.EXEMPT, api.trackFeature(player, "a", null).join());
        exempt = false;
        online = false;
        assertEquals(TrackResult.OFFLINE, api.trackFeature(player, "a", null).join());
        online = true;
        tracking.updateConfig(config("features:\n  enabled: false\neconomy:\n  enabled: false\n"));
        assertEquals(TrackResult.DISABLED, api.trackFeature(player, "a", null).join());
        assertEquals(TrackResult.DISABLED,
                api.trackEconomy(player, "shop", EconomyFlow.SPEND, 50L, null).join());
    }

    @Test
    void contextIsVisibleToAttribution() {
        join();
        api.context(player, "pet:upgrade");
        assertEquals("pet:upgrade", tracking.recentContext(player.getUniqueId(), 30));
    }

    @Test
    void funnelsBelongToThePluginThatRegisteredThem() {
        assertEquals(RegisterResult.REGISTERED, api.registerFunnel(alpha, spec("run", FunnelType.SESSION)));
        assertEquals(RegisterResult.KEY_TAKEN, api.registerFunnel(beta, spec("run", FunnelType.SESSION)));
        assertFalse(api.unregisterFunnel(beta, "run"));
        // A reloaded plugin is a new instance with the same name.
        assertEquals(RegisterResult.REGISTERED, api.registerFunnel(plugin("Alpha"), spec("run", FunnelType.SESSION)));
        assertTrue(api.unregisterFunnel(alpha, "run"));
        assertFalse(api.isTracked("run"));
        assertEquals(RegisterResult.REGISTERED, api.registerFunnel(beta, spec("run", FunnelType.SESSION)));

        tracking.registerDynamicFunnel(new FunnelDef("builtin", "Hook", null, null, List.of()));
        assertEquals(RegisterResult.KEY_TAKEN, api.registerFunnel(alpha, spec("builtin", FunnelType.SESSION)));
    }

    @Test
    void configDefinitionWinsOverRegisteredOne() {
        tracking.updateConfig(config("""
                funnels:
                  run:
                    name: From Config
                    mode: session
                    steps:
                      1: { name: Only, trigger: external }
                """));
        RegisterResult result = api.registerFunnel(alpha, spec("run", FunnelType.SESSION));
        assertEquals(RegisterResult.CONFIG_OVERRIDE, result);
        assertTrue(result.usable());
        assertEquals(1, api.stepCount("run"));
        assertEquals("From Config", tracking.allKnownFunnels().get("run").name());
    }

    @Test
    void enforcesFunnelLimits() {
        for (int i = 0; i < FunnelApiImpl.MAX_FUNNELS_PER_PLUGIN; i++) {
            assertEquals(RegisterResult.REGISTERED, api.registerFunnel(alpha, spec("a" + i, FunnelType.ONBOARDING)));
        }
        assertEquals(RegisterResult.LIMIT_REACHED, api.registerFunnel(alpha, spec("extra", FunnelType.SESSION)));
        assertEquals(RegisterResult.REGISTERED, api.registerFunnel(alpha, spec("a0", FunnelType.ONBOARDING)));
        int left = FunnelApiImpl.MAX_ONBOARDING_FUNNELS_TOTAL - FunnelApiImpl.MAX_FUNNELS_PER_PLUGIN;
        for (int i = 0; i < left; i++) {
            assertEquals(RegisterResult.REGISTERED, api.registerFunnel(beta, spec("b" + i, FunnelType.ONBOARDING)));
        }
        assertEquals(RegisterResult.LIMIT_REACHED, api.registerFunnel(beta, spec("late", FunnelType.ONBOARDING)));
        assertEquals(RegisterResult.REGISTERED, api.registerFunnel(beta, spec("late", FunnelType.SESSION)));
    }

    @Test
    void validatesSpecsAndCleansLabels() {
        assertThrows(IllegalArgumentException.class, () -> FunnelSpec.builder("Bad Key"));
        assertThrows(IllegalArgumentException.class, () -> FunnelSpec.builder("empty").build());
        assertThrows(IllegalArgumentException.class, () -> FunnelSpec.builder("run").step(" "));
        assertEquals("a b", FunnelApiImpl.cleanLabel(" {a\nb "));
        assertNull(FunnelApiImpl.cleanLabel("{ "));
        assertEquals(64, FunnelApiImpl.cleanLabel("x".repeat(200)).length());
    }

    private void join() {
        tracking.handleJoin(player, false);
        assertTrue(tracking.hasSession(player.getUniqueId()));
    }

    private FunnelApiImpl newApi() {
        Logger logger = Logger.getAnonymousLogger();
        logger.setLevel(Level.OFF);
        return new FunnelApiImpl(tracking, dispatcher, persisted::add, logger);
    }

    /** Bukkit.setServer() needs a real server implementation, so the field is set directly. */
    private static void setServer(Server server) throws ReflectiveOperationException {
        Field field = Bukkit.class.getDeclaredField("server");
        field.setAccessible(true);
        field.set(null, server);
    }

    private static FunnelSpec spec(String key, FunnelType type) {
        return FunnelSpec.builder(key).type(type).step("One").step("Two").step("Three").build();
    }

    private static CompiledConfig config(String yaml) {
        YamlConfiguration cfg = new YamlConfiguration();
        try {
            cfg.loadFromString("server-id: test\n" + yaml);
        } catch (org.bukkit.configuration.InvalidConfigurationException ex) {
            throw new IllegalArgumentException(ex);
        }
        FunnelConfig.CompileResult result = FunnelConfig.compile(cfg);
        assertTrue(result.isValid(), () -> result.errors().toString());
        return result.config();
    }

    private Player player() {
        UUID id = UUID.randomUUID();
        World world = stub(World.class, Map.of("getName", () -> "world"));
        PersistentDataContainer pdc = stub(PersistentDataContainer.class, Map.of());
        return stub(Player.class, Map.of(
                "getUniqueId", () -> id,
                "getName", () -> "Tester",
                "isOnline", () -> online,
                "hasPermission", () -> exempt,
                "getWorld", () -> world,
                "getLocation", () -> new Location(world, 0, 64, 0),
                "getPersistentDataContainer", () -> pdc
        ));
    }

    private static Plugin plugin(String name) {
        return stub(Plugin.class, Map.of(
                "getName", () -> name,
                "namespace", () -> name.toLowerCase(java.util.Locale.ROOT),
                "getLogger", Logger::getAnonymousLogger));
    }

    /** Interface stub answering by method name, with zero/null defaults. */
    private static <T> T stub(Class<T> type, Map<String, Supplier<Object>> answers) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, (self, method, args) -> {
            Supplier<Object> answer = answers.get(method.getName());
            if (answer != null) {
                return answer.get();
            }
            Class<?> r = method.getReturnType();
            if (method.getName().equals("hashCode")) {
                return System.identityHashCode(self);
            }
            if (method.getName().equals("equals")) {
                return self == args[0];
            }
            if (r == boolean.class) {
                return false;
            }
            if (r == int.class) {
                return 0;
            }
            if (r == long.class) {
                return 0L;
            }
            if (r == double.class) {
                return 0.0d;
            }
            if (r == float.class) {
                return 0.0f;
            }
            return null;
        }));
    }
}
