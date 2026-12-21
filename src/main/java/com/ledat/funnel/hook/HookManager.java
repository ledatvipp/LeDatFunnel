package com.ledat.funnel.hook;

import com.ledat.funnel.core.FunnelConfig.CompiledConfig;
import com.ledat.funnel.model.HookStatus;
import com.ledat.funnel.service.TrackingService;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import vn.ledat.platform.api.LeDatPlatformApi;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Coordinates automatic detection, safe dynamic binding, and periodic polling for all supported server plugins.
 */
public final class HookManager {

    private final HookContext context;
    private final List<PluginHook> allHooks;
    private final List<PluginHook> activeHooks = new ArrayList<>();
    private final List<PluginHook> pollableHooks = new ArrayList<>();
    private final List<PluginHook> quitHooks = new ArrayList<>();
    private final Map<String, HookStatus> baseStatuses = new LinkedHashMap<>();

    public HookManager(Plugin plugin, LeDatPlatformApi platform, TrackingService tracking) {
        this.context = new HookContext(plugin, platform, tracking, new DynamicEventBridge(plugin));
        this.allHooks = List.of(
                new LeDatCloneHook(),
                new GenBotsHook(),
                new LuckPermsHook(),
                new PlayerPointsHook(),
                new ZMenuHook(),
                new DeluxeMenusHook(),
                new KaMenuHook(),
                new TuTienCoreHook(),
                new TurtleTutorialBridgeHook(),
                new LeDatRngHook(),
                new BoxMineOnboardingHook(),
                new MatTutorialHook(),
                new AuthMeLobbyHook(),
                new FancyNpcsHook(),
                new LeDatStagesHook(),
                new LeDatDungeon206Hook(),
                new BfDungeonHook(),
                new LeDatQuestsHook(),
                new LeDatBattlePassHook(),
                new ExcellentCratesHook(),
                new SuperiorSkyblockHook(),
                new LeDatIslandSsbHook(),
                new BoxmineCoreHook(),
                new ShopGuiPlusHook(),
                new LeDatShopHook(),
                new AxTradeHook(),
                new AxAuctionsHook(),
                new TurtleGiftCodeHook(),
                new LeDatKitsHook(),
                new LeDatTopupHook(),
                new LeDatSignLobbyHook(),
                new LeDatChuyenXuHook(),
                new LeDatIslandHook(),
                new LeDatAxKothHook(),
                new LeDatSuperAfkHook(),
                new LeDatVoteHook(),
                new LeDatStoreHook(),
                new LeDatBlackMarketHook(),
                new LeDatOrderHook(),
                new LeDatAuctionsHook(),
                new LeDatPickaxeHook(),
                new LeDatTheForgeHook(),
                new DuelsRoomHook(),
                new BlockFruitSuiteHook(),
                new VyLonGenHook(),
                new LeDatKothHook(),
                new LeDatCratesHook(),
                new LeDatDuelsHook(),
                new TurtlePassSuiteHook(),
                new BmMocNapHook(),
                new AxAfkZoneHook(),
                new LeDatPracticeHook(),
                new GenTutorialHook(),
                new GenCoreHook(),
                new TurtleTradeHook(),
                new LeDatMmoUpgradeHook(),
                new BoxMineSuiteHook(),
                new TurtleKothHook(),
                new TurtlePetHook(),
                new TurtleSuiteHook(),
                new MythicMobsHook(),
                new CrazyEnvoysHook(),
                new LeDatEcosystemExtraHook(),
                new LeDatCanvasSuiteHook(),
                new LeDatHPetHook(),
                new LeDatGardenHook(),
                new LeDatEloHook(),
                new LeDatInteractiveBoardHook()
        );
    }

    public void installAll() {
        CompiledConfig cfg = context.tracking().config();
        activeHooks.clear();
        pollableHooks.clear();
        quitHooks.clear();
        baseStatuses.clear();

        List<String> activeNames = new ArrayList<>();
        for (PluginHook hook : allHooks) {
            if (!cfg.isHookEnabled(hook.id())) {
                baseStatuses.put(hook.id(), new HookStatus(
                        hook.id(), hook.pluginName(), HookStatus.State.DISABLED_CONFIG, "disabled in config.yml", 0L));
                continue;
            }
            HookStatus status;
            try {
                status = hook.install(context);
            } catch (Throwable t) {
                status = new HookStatus(hook.id(), hook.pluginName(), HookStatus.State.FAILED,
                        t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName(), 0L);
            }
            baseStatuses.put(hook.id(), status);
            if (status.state() == HookStatus.State.ACTIVE) {
                activeHooks.add(hook);
                if (overridesMethod(hook, "pollOnline", Player.class, HookContext.class)) {
                    pollableHooks.add(hook);
                }
                if (overridesMethod(hook, "onPlayerQuit", Player.class, HookContext.class)) {
                    quitHooks.add(hook);
                }
                activeNames.add(hook.pluginName());
            } else if (status.state() == HookStatus.State.FAILED) {
                context.plugin().getLogger().warning("[hook:" + hook.id() + "] Failed to initialize: " + status.detail());
            }
        }

        if (activeNames.isEmpty()) {
            context.plugin().getLogger().info("Auto-hooks: 0/" + allHooks.size() + " external plugins active.");
        } else {
            context.plugin().getLogger().info("Auto-hooks active (" + activeNames.size() + "/" + allHooks.size()
                    + "): " + String.join(", ", activeNames));
        }
    }

    public void pollPlayer(Player player) {
        if (player == null || pollableHooks.isEmpty()) {
            return;
        }
        for (PluginHook hook : pollableHooks) {
            hook.pollOnline(player, context);
        }
    }

    public void handleQuit(Player player) {
        if (player == null) {
            return;
        }
        for (PluginHook hook : pollableHooks) {
            hook.pollOnline(player, context);
        }
        for (PluginHook hook : quitHooks) {
            hook.onPlayerQuit(player, context);
        }
    }

    public void uninstallAll() {
        for (PluginHook hook : activeHooks) {
            try {
                hook.uninstall();
            } catch (Throwable ignored) {
            }
        }
        activeHooks.clear();
        pollableHooks.clear();
        quitHooks.clear();
    }

    private static boolean overridesMethod(PluginHook hook, String name, Class<?>... params) {
        try {
            return hook.getClass().getMethod(name, params).getDeclaringClass() != PluginHook.class;
        } catch (NoSuchMethodException ignored) {
            return false;
        }
    }

    public int activeCount() {
        return activeHooks.size();
    }

    public List<HookStatus> statuses() {
        List<HookStatus> out = new ArrayList<>(allHooks.size());
        for (PluginHook hook : allHooks) {
            HookStatus base = baseStatuses.get(hook.id());
            if (base == null) {
                out.add(new HookStatus(hook.id(), hook.pluginName(), HookStatus.State.NOT_INSTALLED, "not initialized", 0L));
            } else {
                out.add(new HookStatus(base.id(), base.pluginName(), base.state(), base.detail(), hook.triggerCount()));
            }
        }
        return List.copyOf(out);
    }
}
