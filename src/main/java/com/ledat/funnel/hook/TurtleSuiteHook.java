package com.ledat.funnel.hook;

import com.ledat.funnel.core.FeatureRegistry;
import com.ledat.funnel.model.FeatureKind;
import com.ledat.funnel.model.HookStatus;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.plugin.Plugin;

import java.lang.invoke.MethodHandle;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Hooks MineRua Turtle ecosystem addons ({@code TurtleGamble}, {@code TurtleLands}, {@code TurtleGarden},
 * {@code TurtlePremiumShop}, {@code TurtleHeritage}, {@code TurtleBooster}, {@code TurtleEvent}).
 */
public final class TurtleSuiteHook implements PluginHook {

    private final AtomicLong triggers = new AtomicLong();
    private final ConcurrentHashMap<UUID, Boolean> landedCache = new ConcurrentHashMap<>();

    private Class<?> gambleHolderClass;
    private Object claimProvider;
    private MethodHandle landOfMethod;

    @Override
    public String id() {
        return "turtle-suite";
    }

    @Override
    public String pluginName() {
        return "TurtleGamble/Lands/Garden/Event";
    }

    @Override
    public HookStatus install(HookContext ctx) {
        int wired = 0;

        Plugin gamble = Bukkit.getPluginManager().getPlugin("TurtleGamble");
        if (gamble != null && gamble.isEnabled()) {
            gambleHolderClass = DynamicEventBridge.loadClass(
                    gamble.getClass().getClassLoader(), "com.turtle.gamble.GambleInventoryHolder");
            if (gambleHolderClass != null) {
                wired++;
            }
        }

        Plugin lands = Bukkit.getPluginManager().getPlugin("TurtleLands");
        if (lands != null && lands.isEnabled()) {
            Class<?> apiClass = DynamicEventBridge.loadClass(
                    lands.getClass().getClassLoader(), "com.turtle.turtlelands.api.ClaimProvider");
            if (apiClass != null) {
                Object reg = Bukkit.getServicesManager().load(apiClass);
                if (reg != null) {
                    MethodHandle landOf = DynamicEventBridge.findVirtual(apiClass, "landOf", Optional.class, UUID.class);
                    if (landOf != null) {
                        claimProvider = reg;
                        landOfMethod = landOf;
                    }
                }
            }
            wired++;
        }

        boolean hasGarden = isEnabled("TurtleGarden");
        boolean hasPremShop = isEnabled("TurtlePremiumShop");
        boolean hasHeritage = isEnabled("TurtleHeritage");
        boolean hasBooster = isEnabled("TurtleBooster");
        boolean hasEvent = isEnabled("TurtleEvent");
        if (hasGarden) wired++;
        if (hasPremShop) wired++;
        if (hasHeritage) wired++;
        if (hasBooster) wired++;
        if (hasEvent) wired++;

        if (wired == 0) {
            return new HookStatus(id(), pluginName(), HookStatus.State.NOT_INSTALLED, "not enabled", 0L);
        }

        if (gambleHolderClass != null) {
            Bukkit.getPluginManager().registerEvent(
                    InventoryOpenEvent.class,
                    new Listener() {
                    },
                    EventPriority.MONITOR,
                    (listener, raw) -> {
                        if (!(raw instanceof InventoryOpenEvent ev) || !(ev.getPlayer() instanceof Player player)) {
                            return;
                        }
                        Object holder = ev.getInventory().getHolder();
                        if (holder != null && gambleHolderClass.isInstance(holder)) {
                            trackAdoption(ctx, player, "turtle_gamble");
                        }
                    },
                    ctx.plugin(),
                    true
            );
        }

        ctx.tracking().registerCommandObserver((player, label) -> {
            switch (label) {
                case "gamble", "coinflip", "cf", "taixiu", "mines", "slot" -> {
                    if (gambleHolderClass != null) trackAdoption(ctx, player, "turtle_gamble");
                }
                case "land", "lands" -> {
                    if (lands != null && lands.isEnabled()) trackAdoption(ctx, player, "turtle_lands");
                }
                case "garden", "vuon" -> {
                    if (hasGarden) trackAdoption(ctx, player, "turtle_garden");
                }
                case "preshop", "premiumshop" -> {
                    if (hasPremShop) trackAdoption(ctx, player, "turtle_premium_shop");
                }
                case "heritage", "dichchuyen" -> {
                    if (hasHeritage) trackAdoption(ctx, player, "turtle_heritage");
                }
                case "booster", "boosters" -> {
                    if (hasBooster) trackAdoption(ctx, player, "turtle_booster");
                }
                case "event", "events" -> {
                    if (hasEvent) trackAdoption(ctx, player, "turtle_event");
                }
                default -> {
                }
            }
        });

        return new HookStatus(id(), pluginName(), HookStatus.State.ACTIVE, wired + " Turtle modules", 0L);
    }

    @Override
    public void pollOnline(Player player, HookContext ctx) {
        if (claimProvider == null || landOfMethod == null) {
            return;
        }
        try {
            UUID uuid = player.getUniqueId();
            Optional<?> opt = (Optional<?>) landOfMethod.invoke(claimProvider, uuid);
            boolean owns = opt != null && opt.isPresent();
            Boolean prev = landedCache.put(uuid, owns);
            if (owns && prev == null) {
                ctx.tracking().recordFeature(player, "turtle_lands", FeatureKind.ADOPTION,
                        FeatureRegistry.defaultDisplayName("turtle_lands"));
                triggers.incrementAndGet();
            }
        } catch (Throwable t) {
            ctx.bridge().warnThrottled(id(), t);
        }
    }

    @Override
    public void onPlayerQuit(Player player, HookContext ctx) {
        if (player != null) {
            landedCache.remove(player.getUniqueId());
        }
    }

    private void trackAdoption(HookContext ctx, Player player, String key) {
        ctx.runOnPlayerMain(player, p -> {
            ctx.tracking().setPlayerContext(p, key);
            ctx.tracking().recordFeature(p, key, FeatureKind.ADOPTION, FeatureRegistry.defaultDisplayName(key));
            ctx.tracking().markUsedMenuOrCmd(p);
            triggers.incrementAndGet();
        });
    }

    private static boolean isEnabled(String name) {
        Plugin p = Bukkit.getPluginManager().getPlugin(name);
        return p != null && p.isEnabled();
    }

    @Override
    public long triggerCount() {
        return triggers.get();
    }
}
