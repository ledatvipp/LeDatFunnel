package com.ledat.funnel.hook;

import com.ledat.funnel.core.FeatureRegistry;
import com.ledat.funnel.model.FeatureKind;
import com.ledat.funnel.model.HookStatus;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.plugin.Plugin;

import java.lang.invoke.MethodHandle;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Lightweight zero-BlockState-snapshot ({@code getHolder(false)}) + {@link ClassValue} GUI hook
 * and O(1) command observer covering standalone LeDat/Ax/AuraSkills/Turtle/VietCraft ecosystem plugins.
 */
public final class LeDatEcosystemExtraHook implements PluginHook {

    private static final String NONE = "";

    private static final ClassValue<String> HOLDER_FEATURE_CACHE = new ClassValue<>() {
        @Override
        protected String computeValue(Class<?> type) {
            String cls = type.getName().toLowerCase(Locale.ROOT);
            if (cls.startsWith("org.ledat.plugin.cosmetic.")) {
                return "cosmetics";
            }
            if (cls.startsWith("vn.ledat.recombobulator.")) {
                return "recombobulator";
            }
            if (cls.startsWith("org.sieunhanngao.ledatlottery.")) {
                return "lottery";
            }
            if (cls.startsWith("com.ledat.packmenu.")) {
                return "packmenu";
            }
            if (cls.startsWith("me.ledat.bundle.")) {
                return "bundle";
            }
            if (cls.startsWith("com.artillexstudios.axvaults.")) {
                return "axvaults";
            }
            if (cls.startsWith("dev.aurelium.auraskills.")) {
                return "auraskills";
            }
            if (cls.startsWith("org.ledat.ledatrunes.")) {
                return "runes";
            }
            if (cls.startsWith("org.ledat.ledatworldboss.")) {
                return "world_boss";
            }
            if (cls.startsWith("org.ledat.ledatglobalquest.")) {
                return "global_quest";
            }
            if (cls.startsWith("org.ledat.ledattindung.")) {
                return "ledat_tindung";
            }
            if (cls.startsWith("vn.ledat.itemupgrader.")) {
                return "item_upgrader";
            }
            if (cls.startsWith("vn.ledat.crops.")) {
                return "ledat_crops";
            }
            if (cls.startsWith("vn.ledat.marry.")) {
                return "ledat_marry";
            }
            if (cls.startsWith("org.sieunhanngao.ledatbattleroyale.")) {
                return "battle_royale";
            }
            if (cls.startsWith("vn.ledat.helpdesk.")) {
                return "help_desk";
            }
            if (cls.startsWith("vn.ledat.dungeons.")) {
                return "ledat_dungeons";
            }
            if (cls.startsWith("vn.ledat.autoevents.")) {
                return "auto_events";
            }
            if (cls.startsWith("vn.thanhviet.vietcraftupgrade.")) {
                return "vietcraft_upgrade";
            }
            if (cls.startsWith("vn.ledat.shulkerrooms.")) {
                return "shulker_rooms";
            }
            if (cls.startsWith("vn.ledat.warlord.")) {
                return "warlord_trades";
            }
            if (cls.startsWith("vn.ledat.scyther.")) {
                return "ledat_scyther";
            }
            if (cls.startsWith("vn.ledat.chillpets.")) {
                return "ledat_chillpets";
            }
            if (cls.startsWith("vn.ledat.classes.")) {
                return "ledat_classes";
            }
            if (cls.startsWith("vn.ledat.skills.")) {
                return "ledat_skills";
            }
            if (cls.startsWith("vn.ledat.slayer.")) {
                return "ledat_slayer";
            }
            if (cls.startsWith("vn.ledat.fishing.")) {
                return "ledat_fishing";
            }
            if (cls.startsWith("vn.ledat.boxupgrades.")) {
                return "ledat_boxupgrades";
            }
            if (cls.startsWith("vn.ledat.horse.") || cls.startsWith("org.ledat.ledathorse.")) {
                return "ledat_horse";
            }
            if (cls.startsWith("vn.ledat.factiontools.")) {
                return "ledat_faction_tools";
            }
            if (cls.startsWith("vn.ledat.vietcrates.") || cls.startsWith("vn.thanhviet.vietcrates.")) {
                return "viet_crates";
            }
            if (cls.startsWith("vn.thanhviet.vietinfinitybag.") || cls.startsWith("vn.ledat.vietinfinitybag.")) {
                return "viet_infinity_bag";
            }
            if (cls.startsWith("vn.ledat.turtleskills.") || cls.startsWith("com.turtle.skills.")) {
                return "turtle_skills";
            }
            if (cls.startsWith("vn.ledat.turtlestorage.") || cls.startsWith("com.turtle.storage.")) {
                return "turtle_storage";
            }
            return NONE;
        }
    };

    private static final String[] ECOSYSTEM_PLUGINS = {
            "LeDatCosmetics",
            "LeDatRecombobulator",
            "LeDatLottery",
            "LeDatPackMenu",
            "LeDatBundle",
            "AxVaults",
            "AuraSkills",
            "LeDatRunes",
            "LeDatWorldBoss",
            "LeDatGlobalQuest",
            "LeDatTinDung",
            "LeDatItemUpgrader",
            "LeDatCrops",
            "LeDatMarry",
            "LeDatBattleRoyale",
            "LeDatHelpDesk",
            "LeDatDungeons",
            "LeDatAutoEvents",
            "LeDatSellwands",
            "LeDatSkyFreeFishing",
            "VietCraftUpgrade",
            "LeDatAbilities",
            "LeDatShulkerRooms",
            "LeDatSoloRoom",
            "LeDatWarlordTrades",
            "LeDatAFKZone",
            "LeDatScyther",
            "LeDatChillPets",
            "LeDatClasses",
            "LeDatSkills",
            "LeDatSlayer",
            "LeDatSoul",
            "LeDatFishing",
            "LeDatBoxUpgrades",
            "LeDatWorldEvolution",
            "LeDatFactionTools",
            "LeDatFactionSiege",
            "LeDatGenBucket",
            "LeDatHorse",
            "LeDatTuTien",
            "LeDatLockItems",
            "LeDatBuilderWand",
            "LeDatLifeSteal",
            "LeDatOrigin",
            "VietCrates",
            "VietInfinityBag",
            "VietLeagues",
            "TurtleSkills",
            "TurtleStorageUltra",
            "CombatPets"
    };

    private final AtomicLong triggers = new AtomicLong();
    private final ConcurrentHashMap<UUID, Long> lastScytherHarvestMs = new ConcurrentHashMap<>();

    @Override
    public String id() {
        return "ledat-ecosystem-extra";
    }

    @Override
    public String pluginName() {
        return "LeDatEcosystemExtra";
    }

    @Override
    public HookStatus install(HookContext ctx) {
        List<String> present = new ArrayList<>();
        for (String name : ECOSYSTEM_PLUGINS) {
            Plugin target = Bukkit.getPluginManager().getPlugin(name);
            if (target != null && target.isEnabled()) {
                present.add(name);
            }
        }
        if (present.isEmpty()) {
            return new HookStatus(id(), pluginName(), HookStatus.State.NOT_INSTALLED, "not enabled", 0L);
        }

        Map<String, String> cmdMap = buildInstalledCommandMap();
        if (!cmdMap.isEmpty()) {
            Map<String, String> immutableCmdMap = Map.copyOf(cmdMap);
            ctx.tracking().registerCommandObserver((player, label) -> {
                String featureKey = immutableCmdMap.get(label);
                if (featureKey != null) {
                    ctx.tracking().setPlayerContext(player, featureKey);
                    ctx.tracking().recordFeature(player, featureKey, FeatureKind.ADOPTION,
                            FeatureRegistry.defaultDisplayName(featureKey));
                    ctx.tracking().markEngaged(player);
                    triggers.incrementAndGet();
                }
            });
        }

        Bukkit.getPluginManager().registerEvent(
                InventoryOpenEvent.class,
                new Listener() {
                },
                EventPriority.MONITOR,
                (listener, rawEvent) -> {
                    if (!(rawEvent instanceof InventoryOpenEvent ev) || !(ev.getPlayer() instanceof Player player)) {
                        return;
                    }
                    InventoryHolder holder = ev.getInventory().getHolder(false);
                    if (holder == null) {
                        return;
                    }
                    String featureKey = HOLDER_FEATURE_CACHE.get(holder.getClass());
                    if (featureKey.isEmpty()) {
                        return;
                    }
                    ctx.runOnPlayerMain(player, p -> {
                        ctx.tracking().markUsedMenuOrCmd(p);
                        ctx.tracking().setPlayerContext(p, featureKey);
                        ctx.tracking().recordFeature(
                                p,
                                featureKey,
                                FeatureKind.ADOPTION,
                                FeatureRegistry.defaultDisplayName(featureKey)
                        );
                        triggers.incrementAndGet();
                    });
                },
                ctx.plugin(),
                true
        );

        Plugin scyther = Bukkit.getPluginManager().getPlugin("LeDatScyther");
        if (scyther != null && scyther.isEnabled()) {
            wireScytherEvents(ctx, scyther.getClass().getClassLoader());
        }

        return new HookStatus(id(), pluginName(), HookStatus.State.ACTIVE,
                present.size() + " plugins (" + String.join(", ", present.subList(0, Math.min(5, present.size())))
                        + (present.size() > 5 ? ", ..." : "") + ")",
                0L);
    }

    private void wireScytherEvents(HookContext ctx, ClassLoader cl) {
        DynamicEventBridge bridge = ctx.bridge();
        Class<?> lvlEv = DynamicEventBridge.loadClass(cl, "vn.ledat.scyther.api.event.ScytherHoeLevelUpEvent");
        MethodHandle lvlPlayer = DynamicEventBridge.findAnyVirtual(lvlEv, "player", Player.class);
        if (lvlPlayer != null) {
            bridge.registerEvent(id(), cl, "vn.ledat.scyther.api.event.ScytherHoeLevelUpEvent", true, ev -> {
                try {
                    Player pl = (Player) lvlPlayer.invoke(ev);
                    ctx.runOnPlayerMain(pl != null ? pl.getUniqueId() : null, p -> {
                        ctx.tracking().recordFeature(p, "ledat_scyther_levelup", FeatureKind.ADOPTION,
                                FeatureRegistry.defaultDisplayName("ledat_scyther_levelup"));
                        ctx.tracking().markEngaged(p);
                        triggers.incrementAndGet();
                    });
                } catch (Throwable t) {
                    bridge.warnThrottled(id(), t);
                }
            });
        }

        Class<?> harvEv = DynamicEventBridge.loadClass(cl, "vn.ledat.scyther.api.event.PostScytherHarvestEvent");
        MethodHandle harvPlayer = DynamicEventBridge.findAnyVirtual(harvEv, "player", Player.class);
        if (harvPlayer != null) {
            bridge.registerEvent(id(), cl, "vn.ledat.scyther.api.event.PostScytherHarvestEvent", true, ev -> {
                try {
                    Player pl = (Player) harvPlayer.invoke(ev);
                    if (pl == null) return;
                    UUID uid = pl.getUniqueId();
                    long now = System.currentTimeMillis();
                    Long prev = lastScytherHarvestMs.get(uid);
                    if (prev != null && (now - prev) < 60_000L) {
                        return;
                    }
                    lastScytherHarvestMs.put(uid, now);
                    ctx.runOnPlayerMain(uid, p -> {
                        ctx.tracking().recordFeature(p, "ledat_scyther", FeatureKind.ADOPTION,
                                FeatureRegistry.defaultDisplayName("ledat_scyther"));
                        ctx.tracking().markEngaged(p);
                        triggers.incrementAndGet();
                    });
                } catch (Throwable t) {
                    bridge.warnThrottled(id(), t);
                }
            });
        }
    }

    @Override
    public void onPlayerQuit(UUID playerId) {
        if (playerId != null) {
            lastScytherHarvestMs.remove(playerId);
        }
    }

    private static Map<String, String> buildInstalledCommandMap() {
        Map<String, String> map = new HashMap<>();
        addCmdIfEnabled(map, "LeDatWorldBoss", "world_boss", "worldboss", "boss");
        addCmdIfEnabled(map, "LeDatGlobalQuest", "global_quest", "globalquest", "gq");
        addCmdIfEnabled(map, "LeDatTinDung", "ledat_tindung", "tindung", "bank", "vay");
        addCmdIfEnabled(map, "LeDatItemUpgrader", "item_upgrader", "upgrade", "cuonghoa");
        addCmdIfEnabled(map, "LeDatCrops", "ledat_crops", "crops", "nongtrai");
        addCmdIfEnabled(map, "LeDatMarry", "ledat_marry", "marry", "kethon");
        addCmdIfEnabled(map, "LeDatBattleRoyale", "battle_royale", "br", "battleroyale");
        addCmdIfEnabled(map, "LeDatHelpDesk", "help_desk", "helpdesk", "trogiup");
        addCmdIfEnabled(map, "LeDatDungeons", "ledat_dungeons", "dungeons", "phoban");
        addCmdIfEnabled(map, "LeDatAutoEvents", "auto_events", "autoevent", "events");
        addCmdIfEnabled(map, "LeDatSellwands", "sellwands", "sellwand");
        addCmdIfEnabled(map, "LeDatSkyFreeFishing", "skyfree_fishing", "fishing", "cauca");
        addCmdIfEnabled(map, "VietCraftUpgrade", "vietcraft_upgrade", "craftupgrade", "vcu");
        addCmdIfEnabled(map, "LeDatAbilities", "ledat_abilities", "abilities", "kynang");
        addCmdIfEnabled(map, "LeDatShulkerRooms", "shulker_rooms", "shulkerroom");
        addCmdIfEnabled(map, "LeDatSoloRoom", "solo_room", "soloroom");
        addCmdIfEnabled(map, "LeDatWarlordTrades", "warlord_trades", "warlord", "thuongnhan");
        addCmdIfEnabled(map, "LeDatAFKZone", "afk_zone", "afkzone");
        addCmdIfEnabled(map, "LeDatScyther", "ledat_scyther", "scyther", "hoe");
        addCmdIfEnabled(map, "LeDatChillPets", "ledat_chillpets", "chillpets", "pet");
        addCmdIfEnabled(map, "LeDatClasses", "ledat_classes", "classes", "class", "hephai");
        addCmdIfEnabled(map, "LeDatSkills", "ledat_skills", "skills", "skill");
        addCmdIfEnabled(map, "LeDatSlayer", "ledat_slayer", "slayer", "sannh");
        addCmdIfEnabled(map, "LeDatFishing", "ledat_fishing", "ledatfish", "fish");
        addCmdIfEnabled(map, "LeDatBoxUpgrades", "ledat_boxupgrades", "boxupgrades");
        addCmdIfEnabled(map, "LeDatFactionTools", "ledat_faction_tools", "ftools");
        addCmdIfEnabled(map, "LeDatHorse", "ledat_horse", "horse", "ngua");
        addCmdIfEnabled(map, "LeDatLockItems", "ledat_lockitems", "lockitem", "khoa");
        addCmdIfEnabled(map, "LeDatLifeSteal", "ledat_lifesteal", "lifesteal", "heart");
        addCmdIfEnabled(map, "VietCrates", "viet_crates", "vietcrates", "crates");
        addCmdIfEnabled(map, "VietInfinityBag", "viet_infinity_bag", "infinitybag", "bag");
        addCmdIfEnabled(map, "VietLeagues", "viet_leagues", "leagues", "league");
        addCmdIfEnabled(map, "TurtleSkills", "turtle_skills", "tskills");
        addCmdIfEnabled(map, "TurtleStorageUltra", "turtle_storage", "storage", "khodo");
        return map;
    }

    private static void addCmdIfEnabled(Map<String, String> map, String pluginName, String featureKey, String... cmds) {
        Plugin target = Bukkit.getPluginManager().getPlugin(pluginName);
        if (target == null || !target.isEnabled()) {
            return;
        }
        for (String c : cmds) {
            map.putIfAbsent(c.toLowerCase(Locale.ROOT), featureKey);
        }
    }

    @Override
    public long triggerCount() {
        return triggers.get();
    }
}
