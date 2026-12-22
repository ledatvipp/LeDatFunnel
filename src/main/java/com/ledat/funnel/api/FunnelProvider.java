package com.ledat.funnel.api;

import org.bukkit.Bukkit;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.server.ServiceRegisterEvent;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.RegisteredServiceProvider;

import java.util.Objects;
import java.util.Optional;
import java.util.function.Consumer;

/**
 * Entry point for obtaining {@link FunnelApi}.
 *
 * <p>With a {@code softdepend}, only touch this class after checking that the LeDatFunnel plugin is
 * present, otherwise the JVM throws {@link NoClassDefFoundError}.</p>
 */
public final class FunnelProvider {

    private FunnelProvider() {
    }

    /** Returns the live API, or empty while LeDatFunnel is not enabled. */
    public static Optional<FunnelApi> find() {
        RegisteredServiceProvider<FunnelApi> registration =
                Bukkit.getServicesManager().getRegistration(FunnelApi.class);
        return registration == null ? Optional.empty() : Optional.of(registration.getProvider());
    }

    /**
     * Runs {@code action} now if the API is available, otherwise as soon as LeDatFunnel registers it.
     * Use this when load order is not guaranteed, for example when LeDatFunnel soft-depends on your plugin.
     * The subscription ends when {@code plugin} is disabled. Call from {@code onEnable}.
     */
    public static void whenAvailable(Plugin plugin, Consumer<FunnelApi> action) {
        Objects.requireNonNull(plugin, "plugin");
        Objects.requireNonNull(action, "action");
        Bukkit.getPluginManager().registerEvents(new RegistrationListener(action), plugin);
        find().ifPresent(action);
    }

    private record RegistrationListener(Consumer<FunnelApi> action) implements Listener {

        @EventHandler
        public void onServiceRegister(ServiceRegisterEvent event) {
            if (event.getProvider().getProvider() instanceof FunnelApi api
                    && event.getProvider().getService() == FunnelApi.class) {
                action.accept(api);
            }
        }
    }
}
