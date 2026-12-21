package com.ledat.funnel.hook;

import com.ledat.funnel.core.EconAttribution;
import com.ledat.funnel.core.EconAttribution.ResolvedEcon;
import com.ledat.funnel.core.FeatureRegistry;
import com.ledat.funnel.core.MenuEconCatalog;
import com.ledat.funnel.core.MenuEconCatalog.CatalogEntry;
import com.ledat.funnel.core.PlayerPdcCodec;
import com.ledat.funnel.model.EconFlowKind;
import com.ledat.funnel.model.FeatureKind;
import com.ledat.funnel.model.HookStatus;
import com.ledat.funnel.service.TrackingService;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.server.ServerCommandEvent;
import org.bukkit.inventory.BlockInventoryHolder;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.Plugin;

import java.lang.invoke.MethodHandle;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Hooks {@code PlayerPoints} via {@code PlayerPointsChangeEvent} and console {@code ServerCommandEvent}
 * to quantify free earn sources, paid topup sources, spending sinks, and PP/hour velocity.
 */
public final class PlayerPointsHook implements PluginHook {

    private static final StackWalker STACK_WALKER = StackWalker.getInstance();
    private static final ClassValue<Boolean> DEDICATED_MENU_HOLDER_CACHE = new ClassValue<>() {
        @Override
        protected Boolean computeValue(Class<?> type) {
            String holderName = type.getName().toLowerCase(Locale.ROOT);
            return holderName.contains("deluxemenus")
                    || holderName.contains("maxlego08")
                    || holderName.contains("kamenu")
                    || holderName.contains("katacr");
        }
    };

    private final AtomicLong triggers = new AtomicLong();
    private final EconAttribution attribution = new EconAttribution();
    private volatile TrackingService registeredTracking;

    @Override
    public String id() {
        return "player-points";
    }

    @Override
    public String pluginName() {
        return "PlayerPoints";
    }

    @Override
    public HookStatus install(HookContext ctx) {
        Plugin target = Bukkit.getPluginManager().getPlugin(pluginName());
        if (target == null || !target.isEnabled()) {
            return new HookStatus(id(), pluginName(), HookStatus.State.NOT_INSTALLED, "not enabled", 0L);
        }
        ClassLoader cl = target.getClass().getClassLoader();
        DynamicEventBridge bridge = ctx.bridge();

        Class<?> changeClass = DynamicEventBridge.loadClass(cl, "org.black_ixx.playerpoints.event.PlayerPointsChangeEvent");
        Class<?> txTypeClass = DynamicEventBridge.loadClass(cl, "org.black_ixx.playerpoints.models.TransactionType");
        MethodHandle getPlayerId = DynamicEventBridge.findAnyVirtual(changeClass, "getPlayerId", UUID.class);
        MethodHandle getChange = DynamicEventBridge.findAnyVirtual(changeClass, "getChange", int.class);
        MethodHandle getTxType = DynamicEventBridge.findVirtual(changeClass, "getTransactionType", txTypeClass);

        // Register O(1) RAM PlayerPoints balance lookup for Rank purchase affordability diagnosis
        try {
            Class<?> ppMain = DynamicEventBridge.loadClass(cl, "org.black_ixx.playerpoints.PlayerPoints");
            Class<?> ppApi = DynamicEventBridge.loadClass(cl, "org.black_ixx.playerpoints.PlayerPointsAPI");
            MethodHandle getApi = DynamicEventBridge.findStatic(ppMain, "getInstance", ppMain);
            MethodHandle getApiObj = DynamicEventBridge.findVirtual(ppMain, "getAPI", ppApi);
            MethodHandle look = DynamicEventBridge.findVirtual(ppApi, "look", int.class, UUID.class);
            if (getApi != null && getApiObj != null && look != null) {
                Object pluginObj = getApi.invoke();
                Object apiObj = pluginObj != null ? getApiObj.invoke(pluginObj) : null;
                if (apiObj != null) {
                    registeredTracking = ctx.tracking();
                    ctx.tracking().registerPointsBalanceSupplier(uuid -> {
                        if (uuid == null) return -1L;
                        try {
                            return (long) ((int) look.invoke(apiObj, uuid));
                        } catch (Throwable ignored) {
                            return -1L;
                        }
                    });
                }
            }
        } catch (Throwable ignored) {
        }

        if (getPlayerId == null || getChange == null) {
            return new HookStatus(id(), pluginName(), HookStatus.State.FAILED, "PlayerPointsChangeEvent mismatch", 0L);
        }

        // Capture console /p give|take|set hints cleanly before PlayerPoints processes the command
        Bukkit.getPluginManager().registerEvent(
                ServerCommandEvent.class,
                new Listener() {
                },
                EventPriority.MONITOR,
                (listener, rawEvent) -> {
                    if (!(rawEvent instanceof ServerCommandEvent ev)) {
                        return;
                    }
                    String cmd = ev.getCommand();
                    if (!looksLikePointsCommand(cmd)) {
                        return;
                    }
                    String stackTag = detectCallerPluginTag();
                    attribution.recordCommandHint(
                            cmd,
                            stackTag,
                            targetLower -> ctx.tracking().recentContextByName(targetLower, 30),
                            System.currentTimeMillis()
                    );
                },
                ctx.plugin(),
                true
        );

        // Capture player-dispatched points commands (/p pay, /p take, etc.) BEFORE execution
        Bukkit.getPluginManager().registerEvent(
                PlayerCommandPreprocessEvent.class,
                new Listener() {
                },
                EventPriority.LOWEST,
                (listener, rawEvent) -> {
                    if (!(rawEvent instanceof PlayerCommandPreprocessEvent ev)) {
                        return;
                    }
                    String rawMsg = ev.getMessage();
                    if (rawMsg == null || rawMsg.length() < 2 || rawMsg.charAt(0) != '/') {
                        return;
                    }
                    String cmd = rawMsg.substring(1).trim();
                    if (looksLikePointsCommand(cmd)) {
                        String playerCtx = ctx.tracking().recentContext(ev.getPlayer().getUniqueId(), 30);
                        attribution.recordCommandHint(
                                cmd,
                                playerCtx,
                                targetLower -> ctx.tracking().recentContextByName(targetLower, 30),
                                System.currentTimeMillis()
                        );
                    }
                },
                ctx.plugin(),
                false
        );

        // Capture opens & clicks in custom plugin GUIs (ShopGUIPlus, LeDatPickaxe, LeDatShop, custom menus, etc.)
        Bukkit.getPluginManager().registerEvent(
                InventoryOpenEvent.class,
                new Listener() {
                },
                EventPriority.MONITOR,
                (listener, rawEvent) -> {
                    if (!(rawEvent instanceof InventoryOpenEvent ev) || !(ev.getPlayer() instanceof Player player)) {
                        return;
                    }
                    var top = ev.getInventory();
                    if (top == null || !isTrackableCustomGuiType(top.getType())) {
                        return;
                    }
                    InventoryHolder holder = top.getHolder(false);
                    if (holder instanceof Player || holder instanceof BlockInventoryHolder) {
                        return;
                    }
                    if (isDedicatedMenuHolder(holder)) {
                        return;
                    }
                    String rawTitle = PlainTextComponentSerializer.plainText().serialize(ev.getView().title());
                    String cleanTitle = MenuEconCatalog.stripColors(rawTitle);
                    if (isVanillaContainerTitle(cleanTitle)) {
                        return;
                    }
                    String guiMenuKey = !cleanTitle.isBlank()
                            ? MenuEconCatalog.buildItemSlug(cleanTitle)
                            : (holder != null ? holder.getClass().getSimpleName() : "");
                    if (!guiMenuKey.isBlank() && !"item".equals(guiMenuKey)) {
                        ctx.runOnPlayerMain(player, p -> ctx.tracking().handleMenuOpen(p, "gui", guiMenuKey));
                    }
                },
                ctx.plugin(),
                true
        );

        Bukkit.getPluginManager().registerEvent(
                InventoryClickEvent.class,
                new Listener() {
                },
                EventPriority.LOWEST,
                (listener, rawEvent) -> {
                    if (!(rawEvent instanceof InventoryClickEvent ev) || !(ev.getWhoClicked() instanceof Player player)) {
                        return;
                    }
                    var top = ev.getView().getTopInventory();
                    if (top == null || ev.getClickedInventory() != top || !isTrackableCustomGuiType(top.getType())) {
                        return;
                    }
                    InventoryHolder holder = top.getHolder(false);
                    if (holder instanceof Player || holder instanceof BlockInventoryHolder) {
                        return;
                    }
                    if (isDedicatedMenuHolder(holder)) {
                        return;
                    }
                    ItemStack clicked = ev.getCurrentItem();
                    if (clicked == null || clicked.getType().isAir()) {
                        return;
                    }
                    String rawTitle = PlainTextComponentSerializer.plainText().serialize(ev.getView().title());
                    String guiTitle = MenuEconCatalog.stripColors(rawTitle);
                    if (guiTitle.isBlank() || isVanillaContainerTitle(guiTitle)) {
                        guiTitle = holder != null ? holder.getClass().getSimpleName() : "custom_gui";
                    }
                    String itemTitle = "";
                    if (clicked.hasItemMeta()) {
                        ItemMeta meta = clicked.getItemMeta();
                        if (meta != null && meta.hasDisplayName() && meta.displayName() != null) {
                            itemTitle = PlainTextComponentSerializer.plainText().serialize(meta.displayName());
                        }
                    }
                    if (!itemTitle.isBlank() || !"custom_gui".equals(guiTitle)) {
                        ctx.tracking().recordGenericGuiClick(player, guiTitle, ev.getRawSlot(), itemTitle);
                    }
                },
                ctx.plugin(),
                false
        );

        boolean ok = bridge.registerEvent(
                id(), cl, "org.black_ixx.playerpoints.event.PlayerPointsChangeEvent", true, ev -> {
                    try {
                        UUID uuid = (UUID) getPlayerId.invoke(ev);
                        int change = (int) getChange.invoke(ev);
                        if (uuid == null || change == 0) {
                            return;
                        }
                        Player player = Bukkit.getPlayer(uuid);
                        if (player == null || !player.isOnline()) {
                            return;
                        }
                        Enum<?> txType = getTxType != null ? (Enum<?>) getTxType.invoke(ev) : null;
                        String txName = txType != null ? txType.name() : "OFFSET";
                        String stackTag = detectCallerPluginTag();
                        String recentCtx = ctx.tracking().recentContext(uuid, 120);
                        Set<String> paidSources = ctx.tracking().config().paidEconSources();
                        ResolvedEcon resolved = attribution.resolve(
                                player.getName().toLowerCase(Locale.ROOT),
                                change,
                                txName,
                                stackTag,
                                recentCtx,
                                paidSources,
                                System.currentTimeMillis()
                        );
                        long amount = Math.abs((long) change);
                        boolean allowMenuOverride = resolved.kind() != EconFlowKind.EARN_PAID
                                && resolved.kind() != EconFlowKind.P2P_TRANSFER
                                && (stackTag == null
                                || "deluxemenus".equals(stackTag)
                                || "zmenu".equals(stackTag)
                                || "kamenu".equals(stackTag)
                                || "gui".equals(stackTag)
                                || stackTag.startsWith("console:")
                                || stackTag.startsWith("plugin:"));
                        CatalogEntry menuMatch = allowMenuOverride
                                ? ctx.tracking().resolveRecentMenuEcon(uuid, amount, change >= 0)
                                : null;
                        if (menuMatch == null && allowMenuOverride) {
                            menuMatch = ctx.tracking().resolveRecentGenericCatalogEntry(uuid, amount, change >= 0);
                        }
                        String finalKey = menuMatch != null ? menuMatch.econKey() : resolved.sourceKey();
                        String finalLabel = menuMatch != null ? menuMatch.formattedLabel() : resolved.displayName();
                        EconFlowKind finalKind = resolved.kind();

                        if (menuMatch == null
                                && finalKind != EconFlowKind.EARN_PAID
                                && finalKind != EconFlowKind.P2P_TRANSFER) {
                            String[] genericGui = ctx.tracking().resolveRecentGenericGui(uuid);
                            if (genericGui != null) {
                                String guiTitle = genericGui[0];
                                String guiItem = genericGui[1];
                                String lowGuiTitle = guiTitle.toLowerCase(Locale.ROOT);
                                boolean isAuctionGui = lowGuiTitle.contains("auction")
                                        || lowGuiTitle.contains("dau gia")
                                        || lowGuiTitle.contains("đấu giá")
                                        || lowGuiTitle.contains("auctionmenuholder");
                                if (isAuctionGui && (finalKey.startsWith("plugin:other")
                                        || "unknown".equals(finalKey)
                                        || "plugin:unknown".equals(finalKey)
                                        || finalKey.startsWith("console:")
                                        || finalKey.startsWith("gui:"))) {
                                    finalKey = change < 0 ? "p2p:axauctions_buy" : "p2p:axauctions_sell";
                                    finalLabel = EconAttribution.defaultDisplayName(finalKey);
                                    finalKind = EconFlowKind.P2P_TRANSFER;
                                } else if (finalKey.startsWith("plugin:other")
                                        || "unknown".equals(finalKey)
                                        || "plugin:unknown".equals(finalKey)
                                        || finalKey.startsWith("console:")) {
                                    String titlePart = guiTitle.isBlank() ? "custom_gui" : MenuEconCatalog.buildItemSlug(guiTitle);
                                    finalKey = FeatureRegistry.sanitizeKey(
                                            "gui:" + MenuEconCatalog.buildMenuItemKeySuffix(titlePart, guiItem));
                                    finalLabel = "[GUI] " + (guiTitle.isBlank() ? "Menu" : guiTitle)
                                            + (guiItem.isBlank() ? "" : " - " + guiItem);
                                } else if (!guiItem.isBlank() && (finalKey.startsWith("shop:")
                                        || "pickaxe".equals(finalKey)
                                        || "theforge".equals(finalKey)
                                        || finalKey.startsWith("order:"))) {
                                    String itemSlug = MenuEconCatalog.buildItemSlug(guiItem);
                                    if (!itemSlug.isBlank() && !"item".equals(itemSlug)) {
                                        finalKey = FeatureRegistry.sanitizeKey(finalKey + ":" + itemSlug);
                                        finalLabel = resolved.displayName() + " - " + guiItem;
                                    }
                                }
                            }
                        }

                        final String p2pFinalKey = EconAttribution.normalizeP2pKey(finalKey, change);
                        final String resolvedKey = p2pFinalKey != null ? p2pFinalKey : finalKey;
                        final String resolvedLabel = p2pFinalKey != null
                                ? EconAttribution.defaultDisplayName(p2pFinalKey)
                                : finalLabel;
                        final EconFlowKind resolvedKind = p2pFinalKey != null ? EconFlowKind.P2P_TRANSFER : finalKind;
                        boolean isPayer = (menuMatch != null && menuMatch.lpGroup() != null && !menuMatch.isEarn())
                                || resolvedKind == EconFlowKind.EARN_PAID;
                        boolean isChuyenXu = "topup:chuyenxu".equals(resolvedKey);
                        ctx.runOnPlayerMain(player, p -> {
                            if (ctx.tracking().recordEcon(p, resolvedKey, resolvedKind, resolvedLabel, amount)) {
                                triggers.incrementAndGet();
                            }
                            if (isPayer) {
                                ctx.tracking().updatePlayerProfile(p, PlayerPdcCodec.BIT_PAYER, 0);
                            }
                            if (isChuyenXu) {
                                ctx.tracking().recordFeature(
                                        p,
                                        "chuyenxu_received",
                                        FeatureKind.ADOPTION,
                                        "Nhận Chuyển Xu vào cụm"
                                );
                                if (ctx.tracking().isTrackedFunnel(LeDatTopupHook.FUNNEL_KEY)) {
                                    ctx.tracking().recordStep(p, LeDatTopupHook.FUNNEL_KEY, 5, null);
                                }
                            }
                        });
                    } catch (Throwable t) {
                        bridge.warnThrottled(id(), t);
                    }
                }
        );

        return ok
                ? new HookStatus(id(), pluginName(), HookStatus.State.ACTIVE, "PlayerPointsChangeEvent + console hints", 0L)
                : new HookStatus(id(), pluginName(), HookStatus.State.FAILED, "register failed", 0L);
    }

    @Override
    public void uninstall() {
        TrackingService ts = this.registeredTracking;
        this.registeredTracking = null;
        if (ts != null) {
            ts.registerPointsBalanceSupplier(null);
        }
    }

    @Override
    public long triggerCount() {
        return triggers.get();
    }

    private static boolean looksLikePointsCommand(String cmd) {
        if (cmd == null) {
            return false;
        }
        int len = cmd.length();
        int idx = 0;
        while (idx < len && Character.isWhitespace(cmd.charAt(idx))) {
            idx++;
        }
        if (idx < len && cmd.charAt(idx) == '/') {
            idx++;
        }
        if (idx >= len) {
            return false;
        }
        char first = cmd.charAt(idx);
        if (first != 'p' && first != 'P') {
            return false;
        }
        String c = cmd.substring(idx).toLowerCase(Locale.ROOT);
        if (c.startsWith("playerpoints:")) {
            c = c.substring("playerpoints:".length());
        }
        return c.startsWith("p ") || c.startsWith("pp ") || c.startsWith("points ") || c.startsWith("playerpoints ");
    }

    private static boolean isDedicatedMenuHolder(InventoryHolder holder) {
        return holder != null && DEDICATED_MENU_HOLDER_CACHE.get(holder.getClass());
    }

    private static boolean isTrackableCustomGuiType(InventoryType type) {
        return type == InventoryType.CHEST
                || type == InventoryType.HOPPER
                || type == InventoryType.DISPENSER
                || type == InventoryType.DROPPER;
    }

    private static boolean isVanillaContainerTitle(String cleanTitle) {
        if (cleanTitle == null || cleanTitle.isBlank()) {
            return true;
        }
        String low = cleanTitle.trim().toLowerCase(Locale.ROOT);
        return "chest".equals(low)
                || "large chest".equals(low)
                || "ender chest".equals(low)
                || "barrel".equals(low)
                || "hopper".equals(low)
                || "dispenser".equals(low)
                || "dropper".equals(low)
                || "shulker box".equals(low);
    }

    private static String detectCallerPluginTag() {
        return STACK_WALKER.walk(frames -> frames
                .limit(28)
                .map(StackWalker.StackFrame::getClassName)
                .filter(cls -> !cls.startsWith("com.ledat.funnel.")
                        && !cls.startsWith("org.black_ixx.playerpoints."))
                .map(EconAttribution::classifyStackClass)
                .filter(tag -> tag != null && !tag.isBlank())
                .findFirst()
                .orElse(null));
    }
}
