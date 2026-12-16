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

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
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
            "LeDatAFKZone"
    };

    private final AtomicLong triggers = new AtomicLong();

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

        return new HookStatus(id(), pluginName(), HookStatus.State.ACTIVE,
                present.size() + " plugins (" + String.join(", ", present.subList(0, Math.min(5, present.size())))
                        + (present.size() > 5 ? ", ..." : "") + ")",
                0L);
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
