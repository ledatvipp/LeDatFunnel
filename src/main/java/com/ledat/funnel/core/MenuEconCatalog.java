package com.ledat.funnel.core;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Pure YAML catalog indexing {@code DeluxeMenus}, {@code zMenu}, and {@code KAMenu} item prices,
 * PlayerPoints rewards, click requirements, and {@code LuckPerms} group promotions for granular economic attribution.
 */
public final class MenuEconCatalog {

    private static final Pattern MINI_TAG = Pattern.compile("<[^>]{1,32}>");
    private static final Pattern HEX_LEGACY = Pattern.compile("&#[0-9a-fA-F]{6}");
    private static final Pattern LEGACY_CODE = Pattern.compile("[&\u00a7][0-9a-fA-Fk-oK-OrRxX]");
    private static final Pattern DM_POINTS_TAG = Pattern.compile(
            "^\\[(take|give)\\s*points]\\s*(\\d+)\\b",
            Pattern.CASE_INSENSITIVE
    );
    private static final Pattern POINTS_CMD = Pattern.compile(
            "(?:playerpoints:|points:|pp:|p:)?(?:points|playerpoints|pp|p)\\s+(give|take|remove)\\s+\\S+\\s+(\\d+)",
            Pattern.CASE_INSENSITIVE
    );
    private static final Pattern LP_GROUP_CMD = Pattern.compile(
            "(?:luckperms:)?(?:lp|luckperms)\\s+(?:user|u)\\s+\\S+\\s+parent\\s+(?:add|addtemp|set)\\s+([a-zA-Z0-9_.-]{1,32})",
            Pattern.CASE_INSENSITIVE
    );
    private static final Pattern CONNECT_TAG = Pattern.compile(
            "^\\[(?:connect|bungee|server|send)]\\s+([a-zA-Z0-9_.-]{1,32})\\b",
            Pattern.CASE_INSENSITIVE
    );
    private static final Pattern SERVER_CMD = Pattern.compile(
            "^(?:bungee:|velocity:|proxy:)?(?:server|connect|bungee)\\s+([a-zA-Z0-9_.-]{1,32})(?:\\s|$)",
            Pattern.CASE_INSENSITIVE
    );
    private static final Pattern SEND_CMD = Pattern.compile(
            "^(?:(?:ajqueue:)?ajqueue\\s+(?:send|queue)|(?:bungee:)?send|btp|stp|queue)\\s+(?:%[^%]+%|\\{[^}]+}|@p|\\S+)\\s+([a-zA-Z0-9_.-]{1,32})(?:\\s|$)",
            Pattern.CASE_INSENSITIVE
    );
    private static final Pattern SINGLE_QUEUE_CMD = Pattern.compile(
            "^(?:ajqueue|queue)\\s+([a-zA-Z0-9_.-]{1,32})(?:\\s|$)",
            Pattern.CASE_INSENSITIVE
    );
    private static final Set<String> NON_TARGET_SERVER_WORDS = Set.of(
            "list", "info", "help", "reload", "status", "toggle", "gui", "open", "menu",
            "leave", "exit", "cancel", "pause", "confirm", "player", "console", "true", "false"
    );

    public record ClusterSwitchEntry(
            String sourceType,
            String sourceName,
            String itemKey,
            String displayName,
            String targetServer,
            Set<Integer> slots
    ) {
        public String resolvedTargetKey() {
            String raw = (targetServer != null && !targetServer.isBlank())
                    ? targetServer
                    : inferClusterSlug(displayName, itemKey);
            return FeatureRegistry.sanitizeKey(raw);
        }

        public String resolvedLabel() {
            String clean = cleanClusterLabel(displayName, resolvedTargetKey());
            return clean.isBlank() ? resolvedTargetKey() : clean;
        }
    }

    public record CatalogEntry(
            String menuType,
            String menuName,
            String itemKey,
            String displayName,
            long amount,
            boolean isEarn,
            String lpGroup,
            Set<Integer> slots
    ) {
        public CatalogEntry(
                String menuType,
                String menuName,
                String itemKey,
                String displayName,
                long amount,
                boolean isEarn,
                String lpGroup
        ) {
            this(menuType, menuName, itemKey, displayName, amount, isEarn, lpGroup, Set.of());
        }

        public String econKey() {
            if (lpGroup != null && !lpGroup.isBlank()) {
                return FeatureRegistry.sanitizeKey("lp_" + (isEarn ? "gift:" : "rank:") + lpGroup);
            }
            String prefix = switch (normalizeMenuType(menuType)) {
                case "zmenu" -> "zmenu:";
                case "kamenu" -> "kamenu:";
                case "gui" -> "gui:";
                default -> "dm:";
            };
            return FeatureRegistry.sanitizeKey(prefix + buildMenuItemKeySuffix(menuName, itemKey));
        }

        public String formattedLabel() {
            String cleanName = (displayName != null && !displayName.isBlank()) ? displayName : itemKey;
            String normalizedType = normalizeMenuType(menuType);
            if (lpGroup != null && !lpGroup.isBlank()) {
                return "[Rank LP: " + lpGroup + "] " + cleanName + " (" + normalizedType + ":" + menuName + ")";
            }
            String tag = switch (normalizedType) {
                case "zmenu" -> "[zMenu] ";
                case "kamenu" -> "[KAMenu] ";
                case "gui" -> "[GUI] ";
                default -> "[DeluxeMenus] ";
            };
            return tag + menuName + " - " + cleanName + " (" + normalizedType + ":" + menuName + ")";
        }
    }

    private final Map<String, List<CatalogEntry>> byMenu = new ConcurrentHashMap<>();
    private final Map<String, CatalogEntry> byLpGroup = new ConcurrentHashMap<>();
    private final Map<String, List<String>> menuKeysByTitle = new ConcurrentHashMap<>();
    private final Map<String, List<ClusterSwitchEntry>> switchByMenu = new ConcurrentHashMap<>();
    private final Map<String, ClusterSwitchEntry> npcSwitchByName = new ConcurrentHashMap<>();
    private final Set<String> selectorMenus = ConcurrentHashMap.newKeySet();
    private final Set<String> rankMenus = ConcurrentHashMap.newKeySet();
    private final Map<String, List<String>> switchMenuKeysByTitle = new ConcurrentHashMap<>();

    public static String normalizeMenuType(String menuType) {
        if (menuType == null || menuType.isBlank()) {
            return "dm";
        }
        String low = menuType.trim().toLowerCase(Locale.ROOT);
        if ("zmenu".equals(low) || low.contains("zmenu")) {
            return "zmenu";
        }
        if ("kamenu".equals(low) || "ka_menu".equals(low) || low.contains("kamenu")) {
            return "kamenu";
        }
        if ("gui".equals(low) || "custom_gui".equals(low) || "custom".equals(low)) {
            return "gui";
        }
        return "dm";
    }

    public void reloadFromPluginsDir(File pluginsDir) {
        byMenu.clear();
        byLpGroup.clear();
        menuKeysByTitle.clear();
        switchByMenu.clear();
        npcSwitchByName.clear();
        selectorMenus.clear();
        rankMenus.clear();
        switchMenuKeysByTitle.clear();
        if (pluginsDir == null || !pluginsDir.isDirectory()) {
            return;
        }
        Set<String> scannedDirs = new LinkedHashSet<>();
        scanFolderOnce(new File(pluginsDir, "DeluxeMenus/gui_menus"), "", "dm", scannedDirs);
        scanDeluxeMenusConfig(new File(pluginsDir, "DeluxeMenus"));
        scanFolderOnce(new File(pluginsDir, "zMenu/inventories"), "", "zmenu", scannedDirs);
        for (String rel : new String[] {
                "KAMenu/menus", "KAMenu/inventories", "KAMenu/gui_menus",
                "KaMenu/menus", "KaMenu/inventories", "KaMenu/gui_menus"
        }) {
            scanFolderOnce(new File(pluginsDir, rel), "", "kamenu", scannedDirs);
        }
        scanFancyNpcsYaml(new File(pluginsDir, "FancyNpcs/npcs.yml"));
    }

    private void scanFancyNpcsYaml(File npcsFile) {
        if (npcsFile == null || !npcsFile.isFile()) {
            return;
        }
        try {
            YamlConfiguration yaml = YamlConfiguration.loadConfiguration(npcsFile);
            ConfigurationSection npcs = yaml.getConfigurationSection("npcs");
            if (npcs == null) {
                return;
            }
            for (String id : npcs.getKeys(false)) {
                ConfigurationSection npcSec = npcs.getConfigurationSection(id);
                if (npcSec == null) {
                    continue;
                }
                String name = npcSec.getString("name", "").trim();
                String rawDisplay = npcSec.getString("displayName", "");
                if ("<empty>".equalsIgnoreCase(rawDisplay.trim())) {
                    rawDisplay = "";
                }
                String display = stripColors(rawDisplay);
                String targetServer = null;
                ConfigurationSection actionsSec = npcSec.getConfigurationSection("actions");
                if (actionsSec != null) {
                    for (String triggerKey : actionsSec.getKeys(false)) {
                        ConfigurationSection trig = actionsSec.getConfigurationSection(triggerKey);
                        if (trig == null) {
                            continue;
                        }
                        for (String orderKey : trig.getKeys(false)) {
                            ConfigurationSection act = trig.getConfigurationSection(orderKey);
                            if (act == null) {
                                continue;
                            }
                            String actName = act.getString("action", "");
                            String actVal = act.getString("value", "");
                            String parsed = extractServerTargetFromAction(actName, actVal);
                            if (parsed != null) {
                                targetServer = parsed;
                                break;
                            }
                        }
                        if (targetServer != null) {
                            break;
                        }
                    }
                }
                if (targetServer == null || targetServer.isBlank()) {
                    continue;
                }
                ClusterSwitchEntry entry = new ClusterSwitchEntry(
                        "npc",
                        "fancy_npcs",
                        FeatureRegistry.sanitizeKey(!name.isBlank() ? name : id),
                        !display.isBlank() ? display : name,
                        targetServer,
                        Set.of()
                );
                if (!name.isBlank()) {
                    npcSwitchByName.putIfAbsent(FeatureRegistry.sanitizeKey(name), entry);
                    npcSwitchByName.putIfAbsent(name.toLowerCase(Locale.ROOT), entry);
                }
                if (!display.isBlank()) {
                    npcSwitchByName.putIfAbsent(FeatureRegistry.sanitizeKey(buildItemSlug(display)), entry);
                }
            }
        } catch (Exception ignored) {
        }
    }

    private void scanFolderOnce(File dir, String relPrefix, String menuType, Set<String> seenCanonicalDirs) {
        if (dir == null || !dir.isDirectory()) {
            return;
        }
        try {
            String canonical = dir.getCanonicalPath();
            if (!seenCanonicalDirs.add(canonical)) {
                return;
            }
        } catch (Exception ignored) {
        }
        scanFolder(dir, relPrefix, menuType);
    }

    private void scanDeluxeMenusConfig(File dmDir) {
        if (dmDir == null || !dmDir.isDirectory()) {
            return;
        }
        File cfgFile = new File(dmDir, "config.yml");
        if (!cfgFile.isFile()) {
            return;
        }
        try {
            YamlConfiguration cfg = YamlConfiguration.loadConfiguration(cfgFile);
            ConfigurationSection guiMenus = cfg.getConfigurationSection("gui_menus");
            if (guiMenus == null) {
                return;
            }
            File guiMenusDir = new File(dmDir, "gui_menus");
            for (String menuKey : guiMenus.getKeys(false)) {
                ConfigurationSection menuSec = guiMenus.getConfigurationSection(menuKey);
                if (menuSec == null) {
                    continue;
                }
                String relFile = menuSec.getString("file");
                if (relFile != null && !relFile.isBlank()) {
                    File target = new File(guiMenusDir, relFile);
                    if (!target.isFile()) {
                        target = new File(dmDir, relFile);
                    }
                    if (target.isFile()) {
                        String cleanName = FeatureRegistry.sanitizeKey(menuKey);
                        try {
                            indexMenuYaml("dm", cleanName, YamlConfiguration.loadConfiguration(target));
                        } catch (Exception ignored) {
                        }
                    }
                } else if (menuSec.isConfigurationSection("items")) {
                    indexMenuSection("dm", FeatureRegistry.sanitizeKey(menuKey), menuSec);
                }
            }
        } catch (Exception ignored) {
        }
    }

    private void scanFolder(File dir, String relPrefix, String menuType) {
        if (dir == null || !dir.isDirectory()) {
            return;
        }
        File[] files = dir.listFiles();
        if (files == null) {
            return;
        }
        for (File file : files) {
            if (file.isDirectory()) {
                String nextPrefix = relPrefix.isEmpty() ? file.getName() : relPrefix + "_" + file.getName();
                scanFolder(file, nextPrefix, menuType);
                continue;
            }
            String low = file.getName().toLowerCase(Locale.ROOT);
            if (!low.endsWith(".yml") && !low.endsWith(".yaml")) {
                continue;
            }
            String base = file.getName().replaceFirst("(?i)\\.ya?ml$", "");
            String menuName = FeatureRegistry.sanitizeKey(relPrefix.isEmpty() ? base : relPrefix + "_" + base);
            try {
                YamlConfiguration yaml = YamlConfiguration.loadConfiguration(file);
                indexMenuYaml(menuType, menuName, yaml);
            } catch (Exception ignored) {
            }
        }
    }

    public void indexMenuYaml(String menuType, String menuName, YamlConfiguration yaml) {
        if (yaml == null || menuName == null || menuName.isBlank()) {
            return;
        }
        indexMenuSection(menuType, menuName, yaml);
    }

    private void indexMenuSection(String menuType, String menuName, ConfigurationSection root) {
        String cleanType = normalizeMenuType(menuType);
        String cleanMenu = FeatureRegistry.sanitizeKey(menuName);
        String menuKey = cleanType + ":" + cleanMenu;
        List<CatalogEntry> entries = new ArrayList<>();
        List<ClusterSwitchEntry> switchEntries = new ArrayList<>();

        String[] itemContainerKeys = { "items", "buttons", "contents" };
        for (String containerKey : itemContainerKeys) {
            ConfigurationSection items = root.getConfigurationSection(containerKey);
            if (items != null) {
                for (String itemKey : items.getKeys(false)) {
                    ConfigurationSection sec = items.getConfigurationSection(itemKey);
                    if (sec == null) {
                        continue;
                    }
                    parseItemSection(cleanType, cleanMenu, itemKey, sec, entries, switchEntries);
                }
            }
        }
        if (!entries.isEmpty()) {
            byMenu.put(menuKey, List.copyOf(entries));
            registerMenuTitles(menuKey, root, menuKeysByTitle);
        }
        if (!switchEntries.isEmpty()) {
            switchByMenu.put(menuKey, List.copyOf(switchEntries));
            selectorMenus.add(menuKey);
            registerMenuTitles(menuKey, root, switchMenuKeysByTitle);
        } else if (isLikelySelectorName(cleanMenu) || isSelectorTitle(extractRawMenuTitle(root))) {
            selectorMenus.add(menuKey);
            registerMenuTitles(menuKey, root, switchMenuKeysByTitle);
        }
    }

    private static String extractRawMenuTitle(ConfigurationSection root) {
        for (String raw : new String[] {
                root.getString("menu_title"),
                root.getString("title"),
                root.getString("name"),
                root.isConfigurationSection("menu") ? root.getConfigurationSection("menu").getString("title") : null,
                root.isConfigurationSection("dialog") ? root.getConfigurationSection("dialog").getString("title") : null
        }) {
            if (raw != null && !raw.isBlank()) {
                return raw;
            }
        }
        return "";
    }

    private void registerMenuTitles(String menuKey, ConfigurationSection root, Map<String, List<String>> targetMap) {
        String[] rawCandidates = {
                root.getString("menu_title"),
                root.getString("title"),
                root.getString("name"),
                root.isConfigurationSection("menu") ? root.getConfigurationSection("menu").getString("title") : null,
                root.isConfigurationSection("dialog") ? root.getConfigurationSection("dialog").getString("title") : null
        };
        for (String raw : rawCandidates) {
            String stripped = stripColors(raw);
            if (stripped.isBlank()) {
                continue;
            }
            String titleSlug = buildItemSlug(stripped);
            if (titleSlug.isBlank() || "item".equals(titleSlug)) {
                continue;
            }
            targetMap.compute(titleSlug, (k, prev) -> {
                List<String> updated = prev == null ? new ArrayList<>() : new ArrayList<>(prev);
                if (!updated.contains(menuKey)) {
                    updated.add(menuKey);
                }
                return List.copyOf(updated);
            });
        }
    }

    private void parseItemSection(
            String menuType,
            String menuName,
            String itemKey,
            ConfigurationSection sec,
            List<CatalogEntry> out,
            List<ClusterSwitchEntry> switchOut
    ) {
        String rawName = sec.getString("display_name");
        if (rawName == null || rawName.isBlank()) {
            rawName = sec.getString("name");
        }
        if (rawName == null || rawName.isBlank()) {
            rawName = sec.getString("title");
        }
        if (rawName == null || rawName.isBlank()) {
            rawName = sec.getString("label");
        }
        if ((rawName == null || rawName.isBlank()) && sec.isConfigurationSection("item")) {
            ConfigurationSection itemSub = sec.getConfigurationSection("item");
            if (itemSub != null) {
                rawName = itemSub.getString("name");
                if (rawName == null || rawName.isBlank()) {
                    rawName = itemSub.getString("display_name");
                }
            }
        }
        if ((rawName == null || rawName.isBlank()) && sec.isConfigurationSection("display")) {
            ConfigurationSection displaySub = sec.getConfigurationSection("display");
            if (displaySub != null) {
                rawName = displaySub.getString("name");
                if (rawName == null || rawName.isBlank()) {
                    rawName = displaySub.getString("title");
                }
            }
        }
        String cleanDisplay = stripColors(rawName);
        Set<Integer> slots = parseSlots(sec);

        List<String> allCmds = new ArrayList<>();
        collectCommands(sec, allCmds);

        long spendAmt = 0L;
        long earnAmt = 0L;
        String lpGroup = null;

        String spendTargetServer = null;
        for (String cmd : allCmds) {
            String trimmed = cmd.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            String targetFromCmd = extractServerTargetFromLine(trimmed);
            if (targetFromCmd != null && spendTargetServer == null) {
                spendTargetServer = targetFromCmd;
            }
            Matcher dmTag = DM_POINTS_TAG.matcher(trimmed);
            if (dmTag.find()) {
                String action = dmTag.group(1).toLowerCase(Locale.ROOT);
                long val = safeParseLong(dmTag.group(2));
                if (val > 0L) {
                    if ("give".equals(action)) {
                        earnAmt = Math.max(earnAmt, val);
                    } else {
                        spendAmt = Math.max(spendAmt, val);
                    }
                }
                continue;
            }

            String stripped = trimmed;
            while (stripped.startsWith("[") && stripped.contains("]")) {
                int end = stripped.indexOf(']');
                stripped = stripped.substring(end + 1).trim();
            }
            if (stripped.regionMatches(true, 0, "console:", 0, 8)
                    || stripped.regionMatches(true, 0, "command:", 0, 8)) {
                stripped = stripped.substring(8).trim();
            }
            Matcher pm = POINTS_CMD.matcher(stripped);
            if (pm.find()) {
                String action = pm.group(1).toLowerCase(Locale.ROOT);
                long val = safeParseLong(pm.group(2));
                if (val > 0L) {
                    if ("give".equals(action)) {
                        earnAmt = Math.max(earnAmt, val);
                    } else {
                        spendAmt = Math.max(spendAmt, val);
                    }
                }
            }
            Matcher lm = LP_GROUP_CMD.matcher(stripped);
            if (lm.find()) {
                lpGroup = lm.group(1).toLowerCase(Locale.ROOT);
            }
        }

        if (spendAmt > 0L || earnAmt > 0L || (lpGroup != null && !lpGroup.isBlank())) {
            boolean isEarn = spendAmt == 0L && earnAmt > 0L;
            long amt = spendAmt > 0L ? spendAmt : earnAmt;
            CatalogEntry entry = new CatalogEntry(
                    menuType,
                    menuName,
                    FeatureRegistry.sanitizeKey(itemKey),
                    cleanDisplay,
                    amt,
                    isEarn,
                    lpGroup,
                    slots
            );
            out.add(entry);
            if (lpGroup != null && !lpGroup.isBlank()) {
                String cleanMenuKey = FeatureRegistry.sanitizeKey(menuName);
                rankMenus.add(normalizeMenuType(menuType) + ":" + cleanMenuKey);
                rankMenus.add(cleanMenuKey);
                if (amt > 0L) {
                    byLpGroup.putIfAbsent(lpGroup, entry);
                }
            }
        }
        if (spendTargetServer != null && !spendTargetServer.isBlank()) {
            switchOut.add(new ClusterSwitchEntry(
                    menuType,
                    menuName,
                    FeatureRegistry.sanitizeKey(itemKey),
                    cleanDisplay,
                    spendTargetServer,
                    slots
            ));
        }
    }

    private static Set<Integer> parseSlots(ConfigurationSection sec) {
        Set<Integer> slots = new LinkedHashSet<>();
        if (sec.isInt("slot")) {
            int s = sec.getInt("slot", -1);
            if (s >= 0) {
                slots.add(s);
            }
        } else if (sec.isString("slot")) {
            parseSlotToken(sec.getString("slot"), slots);
        }
        if (sec.isList("slots")) {
            for (Object obj : sec.getList("slots", List.of())) {
                if (obj instanceof Number num) {
                    int s = num.intValue();
                    if (s >= 0) {
                        slots.add(s);
                    }
                } else if (obj != null) {
                    parseSlotToken(String.valueOf(obj), slots);
                }
            }
        }
        return slots.isEmpty() ? Set.of() : Set.copyOf(slots);
    }

    private static void parseSlotToken(String token, Set<Integer> out) {
        if (token == null || token.isBlank()) {
            return;
        }
        String t = token.trim();
        if (t.contains(",")) {
            for (String part : t.split(",")) {
                parseSlotToken(part, out);
            }
            return;
        }
        int dash = t.indexOf('-');
        if (dash > 0 && dash < t.length() - 1) {
            int a = (int) safeParseLong(t.substring(0, dash).trim());
            int b = (int) safeParseLong(t.substring(dash + 1).trim());
            if (a >= 0 && b >= a && (b - a) <= 54) {
                for (int i = a; i <= b; i++) {
                    out.add(i);
                }
            }
            return;
        }
        try {
            int s = Integer.parseInt(t);
            if (s >= 0) {
                out.add(s);
            }
        } catch (NumberFormatException ignored) {
        }
    }

    private static void collectCommands(ConfigurationSection sec, List<String> dest) {
        String[] listKeys = {
                "left_click_commands", "right_click_commands", "click_commands",
                "click-commands", "left-click-commands", "right-click-commands",
                "shift_left_click_commands", "shift_right_click_commands",
                "middle_click_commands", "drop_commands",
                "success_commands", "deny_commands", "commands", "on_click", "on-click"
        };
        for (String k : listKeys) {
            if (sec.isList(k)) {
                for (String s : sec.getStringList(k)) {
                    if (s != null && !s.isBlank()) {
                        dest.add(s);
                    }
                }
            }
        }

        // DeluxeMenus click requirements (has points / success_commands)
        String[] reqKeys = {
                "left_click_requirement", "right_click_requirement", "click_requirement",
                "shift_left_click_requirement", "shift_right_click_requirement"
        };
        for (String rk : reqKeys) {
            ConfigurationSection reqParent = sec.getConfigurationSection(rk);
            if (reqParent == null) {
                continue;
            }
            collectCommands(reqParent, dest);
            ConfigurationSection reqs = reqParent.getConfigurationSection("requirements");
            if (reqs != null) {
                for (String rName : reqs.getKeys(false)) {
                    ConfigurationSection rSec = reqs.getConfigurationSection(rName);
                    if (rSec == null) {
                        continue;
                    }
                    String reqType = rSec.getString("type", "").trim().toLowerCase(Locale.ROOT);
                    if (!reqType.startsWith("!") && (reqType.equals("has points")
                            || reqType.equals("has_points")
                            || reqType.equals("points")
                            || reqType.equals("playerpoints"))) {
                        long amt = rSec.getLong("amount", 0L);
                        if (amt > 0L) {
                            dest.add("[takepoints] " + amt);
                        }
                    }
                    collectCommands(rSec, dest);
                }
            }
        }

        // zMenu v3 click-requirement / click-requirements (left-click -> requirements list + success actions)
        for (String zReqKey : new String[] { "click-requirement", "click-requirements" }) {
            ConfigurationSection zReqRoot = sec.getConfigurationSection(zReqKey);
            if (zReqRoot != null) {
                collectZMenuClickReqSection(zReqRoot, dest);
            }
        }
        if (sec.isList("requirements")) {
            collectZMenuRequirementList(sec.getList("requirements", List.of()), dest);
        }
        if (sec.isList("success")) {
            collectZMenuRequirementList(sec.getList("success", List.of()), dest);
        }

        // zMenu v3 actions (either Map<String, Section> or List<Map<?, ?>> / List<String>)
        if (sec.isList("actions")) {
            for (Object entry : sec.getList("actions", List.of())) {
                if (entry instanceof String s && !s.isBlank()) {
                    dest.add(s);
                } else if (entry instanceof Map<?, ?> map) {
                    collectFromActionMap(map, dest);
                }
            }
        } else if (sec.isConfigurationSection("actions")) {
            ConfigurationSection actions = sec.getConfigurationSection("actions");
            if (actions != null) {
                for (String ak : actions.getKeys(false)) {
                    ConfigurationSection aSec = actions.getConfigurationSection(ak);
                    if (aSec != null) {
                        collectFromActionSection(aSec, dest);
                    }
                }
            }
        }

        long directPts = Math.max(sec.getLong("points", 0L),
                Math.max(sec.getLong("point_cost", 0L), sec.getLong("points_cost", 0L)));
        if (directPts > 0L) {
            dest.add("[takepoints] " + directPts);
        }
        for (String srvKey : new String[] { "server", "connect", "bungee", "target_server", "target-server", "switch_server" }) {
            String srv = sec.getString(srvKey);
            if (srv != null && !srv.isBlank()) {
                dest.add("[connect] " + srv.trim());
            }
        }

        for (String clickKey : new String[] {
                "left_click", "right_click", "shift_left_click", "shift_right_click", "middle_click",
                "left-click", "right-click", "on_click", "on-click"
        }) {
            ConfigurationSection clickSec = sec.getConfigurationSection(clickKey);
            if (clickSec != null) {
                collectCommands(clickSec, dest);
            }
        }

        ConfigurationSection elseSec = sec.getConfigurationSection("else");
        if (elseSec != null) {
            collectCommands(elseSec, dest);
        }
    }

    private static void collectFromActionSection(ConfigurationSection aSec, List<String> dest) {
        if (aSec.isList("commands")) {
            for (String s : aSec.getStringList("commands")) {
                if (s != null && !s.isBlank()) {
                    dest.add(s);
                }
            }
        }
        String single = aSec.getString("command");
        if (single != null && !single.isBlank()) {
            dest.add(single);
        }
        String type = aSec.getString("type", "").trim().toLowerCase(Locale.ROOT);
        if ("connect".equals(type) || "bungee".equals(type) || "server".equals(type)
                || "send".equals(type) || "send_to_server".equals(type)) {
            String srv = firstNonBlank(aSec.getString("server"), aSec.getString("value"), aSec.getString("target"));
            if (srv != null) {
                dest.add("[connect] " + srv);
            }
        }
        String directSrv = firstNonBlank(aSec.getString("server"), aSec.getString("connect"));
        if (directSrv != null) {
            dest.add("[connect] " + directSrv);
        }
        long amt = aSec.getLong("amount", 0L);
        if (amt > 0L && (type.contains("point") || type.contains("take_points") || type.contains("give_points"))) {
            String action = aSec.getString("action", "");
            boolean isGive = type.contains("give") || "give".equalsIgnoreCase(action) || "add".equalsIgnoreCase(action);
            dest.add((isGive ? "[givepoints] " : "[takepoints] ") + amt);
        }
        if (aSec.isConfigurationSection("else")) {
            collectCommands(aSec.getConfigurationSection("else"), dest);
        }
    }

    private static void collectFromActionMap(Map<?, ?> map, List<String> dest) {
        Object cmds = map.get("commands");
        if (cmds instanceof List<?> list) {
            for (Object item : list) {
                if (item != null) {
                    String s = String.valueOf(item).trim();
                    if (!s.isEmpty()) {
                        dest.add(s);
                    }
                }
            }
        }
        Object single = map.get("command");
        if (single != null) {
            String s = String.valueOf(single).trim();
            if (!s.isEmpty()) {
                dest.add(s);
            }
        }
        Object rawType = map.get("type");
        if (rawType != null) {
            String type = String.valueOf(rawType).trim().toLowerCase(Locale.ROOT);
            if ("connect".equals(type) || "bungee".equals(type) || "server".equals(type)
                    || "send".equals(type) || "send_to_server".equals(type)) {
                Object srvObj = map.get("server") != null ? map.get("server")
                        : (map.get("value") != null ? map.get("value") : map.get("target"));
                if (srvObj != null) {
                    String srv = String.valueOf(srvObj).trim();
                    if (!srv.isEmpty()) {
                        dest.add("[connect] " + srv);
                    }
                }
            }
        }
        Object directMapSrv = map.get("server") != null ? map.get("server") : map.get("connect");
        if (directMapSrv != null) {
            String srv = String.valueOf(directMapSrv).trim();
            if (!srv.isEmpty()) {
                dest.add("[connect] " + srv);
            }
        }
        Object rawAmt = map.get("amount");
        if (rawType != null && rawAmt != null) {
            String type = String.valueOf(rawType).trim().toLowerCase(Locale.ROOT);
            long amt = rawAmt instanceof Number n ? n.longValue() : safeParseLong(String.valueOf(rawAmt).trim());
            if (amt > 0L && (type.contains("point") || type.contains("take_points") || type.contains("give_points"))) {
                Object rawAct = map.get("action");
                String action = rawAct == null ? "" : String.valueOf(rawAct).trim();
                boolean isGive = type.contains("give") || "give".equalsIgnoreCase(action) || "add".equalsIgnoreCase(action);
                dest.add((isGive ? "[givepoints] " : "[takepoints] ") + amt);
            }
        }
    }

    private static void collectZMenuClickReqSection(ConfigurationSection root, List<String> dest) {
        if (root.isList("requirements")) {
            collectZMenuRequirementList(root.getList("requirements", List.of()), dest);
        }
        if (root.isList("success")) {
            collectZMenuRequirementList(root.getList("success", List.of()), dest);
        }
        for (String childKey : root.getKeys(false)) {
            if (root.isConfigurationSection(childKey)) {
                ConfigurationSection child = root.getConfigurationSection(childKey);
                if (child != null) {
                    collectZMenuClickReqSection(child, dest);
                }
            }
        }
    }

    private static void collectZMenuRequirementList(List<?> list, List<String> dest) {
        for (Object item : list) {
            if (item instanceof String s && !s.isBlank()) {
                dest.add(s);
            } else if (item instanceof Map<?, ?> map) {
                collectZMenuRequirementMap(map, dest);
            }
        }
    }

    private static void collectZMenuRequirementMap(Map<?, ?> map, List<String> dest) {
        collectFromActionMap(map, dest);
        Object rawType = map.get("type");
        if (rawType != null) {
            String type = String.valueOf(rawType).trim().toLowerCase(Locale.ROOT);
            if ("placeholder".equals(type)) {
                String ph = map.get("placeholder") != null ? String.valueOf(map.get("placeholder")).toLowerCase(Locale.ROOT) : "";
                if (ph.contains("playerpoints")) {
                    Object rawVal = map.get("value");
                    long val = rawVal instanceof Number n ? n.longValue() : safeParseLong(rawVal != null ? String.valueOf(rawVal) : "");
                    if (val > 0L) {
                        dest.add("[takepoints] " + val);
                    }
                }
            }
        }
        for (String branchKey : new String[] { "success", "deny", "else", "actions" }) {
            Object branch = map.get(branchKey);
            if (branch instanceof List<?> subList) {
                collectZMenuRequirementList(subList, dest);
            } else if (branch instanceof Map<?, ?> subMap) {
                collectZMenuRequirementMap(subMap, dest);
            }
        }
    }

    public CatalogEntry lookupClick(String menuType, String menuName, String clickedItemDisplay) {
        return lookupClick(menuType, menuName, -1, clickedItemDisplay);
    }

    public CatalogEntry lookupClick(String menuType, String menuName, int rawSlot, String clickedItemDisplay) {
        if (menuName == null || menuName.isBlank()) {
            return null;
        }
        String key = normalizeMenuType(menuType) + ":" + FeatureRegistry.sanitizeKey(menuName);
        List<CatalogEntry> list = byMenu.get(key);
        if (list == null || list.isEmpty()) {
            return null;
        }
        return matchEntryInList(list, rawSlot, clickedItemDisplay);
    }

    private CatalogEntry matchEntryInList(List<CatalogEntry> list, int rawSlot, String clickedItemDisplay) {
        String needle = stripColors(clickedItemDisplay).toLowerCase(Locale.ROOT);
        if (!needle.isEmpty()) {
            for (CatalogEntry entry : list) {
                String candidate = entry.displayName().toLowerCase(Locale.ROOT);
                if (candidate.isEmpty()) {
                    continue;
                }
                if (candidate.equals(needle) || needle.contains(candidate) || candidate.contains(needle)
                        || matchesPlaceholderTemplate(candidate, needle)) {
                    if (rawSlot < 0 || entry.slots().isEmpty() || entry.slots().contains(rawSlot)) {
                        return entry;
                    }
                }
            }
            for (CatalogEntry entry : list) {
                String candidate = entry.displayName().toLowerCase(Locale.ROOT);
                if (!candidate.isEmpty() && (candidate.equals(needle) || needle.contains(candidate)
                        || candidate.contains(needle) || matchesPlaceholderTemplate(candidate, needle))) {
                    return entry;
                }
            }
        }
        if (rawSlot >= 0) {
            for (CatalogEntry entry : list) {
                if (entry.slots().contains(rawSlot)) {
                    return entry;
                }
            }
        }
        return null;
    }

    public CatalogEntry lookupByInventoryTitle(String inventoryTitle, int rawSlot, String clickedItemDisplay, long amount, boolean isEarn) {
        if (inventoryTitle == null || inventoryTitle.isBlank()) {
            return null;
        }
        String titleSlug = buildItemSlug(inventoryTitle);
        if (titleSlug.isBlank() || "item".equals(titleSlug)) {
            return null;
        }
        List<String> keys = menuKeysByTitle.get(titleSlug);
        if (keys == null || keys.isEmpty()) {
            return null;
        }
        CatalogEntry fallback = null;
        for (String menuKey : keys) {
            List<CatalogEntry> list = byMenu.get(menuKey);
            if (list == null || list.isEmpty()) {
                continue;
            }
            CatalogEntry matched = matchEntryInList(list, rawSlot, clickedItemDisplay);
            if (matched != null && matched.isEarn() == isEarn && (matched.amount() == 0L || matched.amount() == amount)) {
                return matched;
            }
            if (amount > 0L) {
                for (CatalogEntry entry : list) {
                    if (entry.amount() == amount && entry.isEarn() == isEarn) {
                        return entry;
                    }
                }
            }
            if (matched != null && matched.isEarn() == isEarn && fallback == null) {
                fallback = matched;
            }
        }
        return fallback;
    }

    private static boolean matchesPlaceholderTemplate(String templateLower, String liveLower) {
        if (!templateLower.contains("%") && !templateLower.contains("{")) {
            return false;
        }
        String[] parts = templateLower.split("(?:%[^%]{1,48}%|\\{[^}]{1,48}})+");
        int pos = 0;
        for (String part : parts) {
            String trimmed = part.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            int found = liveLower.indexOf(trimmed, pos);
            if (found < 0) {
                return false;
            }
            pos = found + trimmed.length();
        }
        return pos > 0;
    }

    public CatalogEntry lookupByAmount(String menuType, String menuName, long amount, boolean isEarn) {
        if (menuName == null || menuName.isBlank() || amount <= 0L) {
            return null;
        }
        String key = normalizeMenuType(menuType) + ":" + FeatureRegistry.sanitizeKey(menuName);
        List<CatalogEntry> list = byMenu.get(key);
        if (list == null) {
            return null;
        }
        for (CatalogEntry entry : list) {
            if (entry.amount() == amount && entry.isEarn() == isEarn) {
                return entry;
            }
        }
        return null;
    }

    public CatalogEntry lookupByLpGroup(String groupName) {
        if (groupName == null || groupName.isBlank()) {
            return null;
        }
        return byLpGroup.get(groupName.trim().toLowerCase(Locale.ROOT));
    }

    public boolean isRankMenu(String menuType, String menuName) {
        if (menuName == null || menuName.isBlank()) {
            return false;
        }
        String cleanMenu = FeatureRegistry.sanitizeKey(menuName);
        String key = normalizeMenuType(menuType) + ":" + cleanMenu;
        return rankMenus.contains(key) || rankMenus.contains(cleanMenu) || RankAnalyticsClassifier.isRankMenuName(cleanMenu);
    }

    public int entryCount() {
        int sum = 0;
        for (List<CatalogEntry> list : byMenu.values()) {
            sum += list.size();
        }
        return sum;
    }

    public ClusterSwitchEntry lookupClusterSwitch(String menuType, String menuName, int rawSlot, String clickedItemDisplay) {
        if (menuName == null || menuName.isBlank()) {
            return null;
        }
        String key = normalizeMenuType(menuType) + ":" + FeatureRegistry.sanitizeKey(menuName);
        List<ClusterSwitchEntry> list = switchByMenu.get(key);
        if (list == null || list.isEmpty()) {
            return null;
        }
        return matchSwitchEntryInList(list, rawSlot, clickedItemDisplay);
    }

    public ClusterSwitchEntry lookupClusterSwitchByTitle(String inventoryTitle, int rawSlot, String clickedItemDisplay) {
        if (inventoryTitle == null || inventoryTitle.isBlank()) {
            return null;
        }
        String titleSlug = buildItemSlug(inventoryTitle);
        if (titleSlug.isBlank() || "item".equals(titleSlug)) {
            return null;
        }
        List<String> keys = switchMenuKeysByTitle.get(titleSlug);
        if (keys == null || keys.isEmpty()) {
            return null;
        }
        for (String menuKey : keys) {
            List<ClusterSwitchEntry> list = switchByMenu.get(menuKey);
            if (list == null || list.isEmpty()) {
                continue;
            }
            ClusterSwitchEntry matched = matchSwitchEntryInList(list, rawSlot, clickedItemDisplay);
            if (matched != null) {
                return matched;
            }
        }
        return null;
    }

    private ClusterSwitchEntry matchSwitchEntryInList(List<ClusterSwitchEntry> list, int rawSlot, String clickedItemDisplay) {
        String needle = stripColors(clickedItemDisplay).toLowerCase(Locale.ROOT);
        if (!needle.isEmpty()) {
            for (ClusterSwitchEntry entry : list) {
                String candidate = entry.displayName().toLowerCase(Locale.ROOT);
                if (candidate.isEmpty()) {
                    continue;
                }
                if (candidate.equals(needle) || needle.contains(candidate) || candidate.contains(needle)
                        || matchesPlaceholderTemplate(candidate, needle)) {
                    if (rawSlot < 0 || entry.slots().isEmpty() || entry.slots().contains(rawSlot)) {
                        return entry;
                    }
                }
            }
            for (ClusterSwitchEntry entry : list) {
                String candidate = entry.displayName().toLowerCase(Locale.ROOT);
                if (!candidate.isEmpty() && (candidate.equals(needle) || needle.contains(candidate)
                        || candidate.contains(needle) || matchesPlaceholderTemplate(candidate, needle))) {
                    return entry;
                }
            }
        }
        if (rawSlot >= 0) {
            for (ClusterSwitchEntry entry : list) {
                if (entry.slots().contains(rawSlot)) {
                    return entry;
                }
            }
        }
        return null;
    }

    public ClusterSwitchEntry lookupNpcSwitch(String npcNameOrDisplay) {
        if (npcNameOrDisplay == null || npcNameOrDisplay.isBlank()) {
            return null;
        }
        ClusterSwitchEntry exact = npcSwitchByName.get(npcNameOrDisplay.trim().toLowerCase(Locale.ROOT));
        if (exact != null) {
            return exact;
        }
        ClusterSwitchEntry sanitized = npcSwitchByName.get(FeatureRegistry.sanitizeKey(npcNameOrDisplay));
        if (sanitized != null) {
            return sanitized;
        }
        return npcSwitchByName.get(buildItemSlug(npcNameOrDisplay));
    }

    public boolean isSelectorMenu(String menuType, String menuName) {
        if (menuName == null || menuName.isBlank()) {
            return false;
        }
        String cleanMenu = FeatureRegistry.sanitizeKey(menuName);
        String key = normalizeMenuType(menuType) + ":" + cleanMenu;
        return selectorMenus.contains(key) || isLikelySelectorName(cleanMenu);
    }

    public static boolean isLikelySelectorName(String cleanMenu) {
        if (cleanMenu == null || cleanMenu.isBlank()) {
            return false;
        }
        String low = cleanMenu.toLowerCase(Locale.ROOT);
        return low.contains("choncum")
                || low.contains("chon_cum")
                || low.contains("chonc")
                || low.contains("selector")
                || low.contains("server_list")
                || low.contains("servers")
                || low.contains("cluster")
                || low.contains("chedo")
                || low.contains("che_do")
                || "cum".equals(low)
                || "server".equals(low)
                || "servers".equals(low)
                || "play".equals(low)
                || "games".equals(low)
                || "menu".equals(low);
    }

    public static boolean isSelectorTitle(String rawTitle) {
        if (rawTitle == null || rawTitle.isBlank()) {
            return false;
        }
        String slug = buildItemSlug(rawTitle);
        return slug.contains("chon_cum")
                || slug.contains("choncum")
                || slug.contains("may_chu")
                || slug.contains("che_do")
                || slug.contains("selector")
                || slug.contains("server")
                || slug.contains("cluster")
                || slug.contains("cum_choi");
    }

    public static String extractServerTargetFromAction(String actionName, String actionValue) {
        if (actionValue == null || actionValue.isBlank()) {
            return null;
        }
        String actLow = actionName == null ? "" : actionName.trim().toLowerCase(Locale.ROOT);
        if ("send_to_server".equals(actLow) || "connect".equals(actLow)
                || "bungee".equals(actLow) || "server".equals(actLow)) {
            return sanitizeServerToken(actionValue);
        }
        if (actLow.contains("command") || actLow.isEmpty()) {
            return extractServerTargetFromLine(actionValue);
        }
        return null;
    }

    public static String extractServerTargetFromLine(String rawLine) {
        if (rawLine == null || rawLine.isBlank()) {
            return null;
        }
        String trimmed = rawLine.trim();
        Matcher cm = CONNECT_TAG.matcher(trimmed);
        if (cm.find()) {
            return sanitizeServerToken(cm.group(1));
        }
        String stripped = trimmed;
        while (stripped.startsWith("[") && stripped.contains("]")) {
            int end = stripped.indexOf(']');
            stripped = stripped.substring(end + 1).trim();
        }
        if (stripped.regionMatches(true, 0, "console:", 0, 8)
                || stripped.regionMatches(true, 0, "command:", 0, 8)
                || stripped.regionMatches(true, 0, "player:", 0, 7)) {
            int idx = stripped.indexOf(':');
            stripped = stripped.substring(idx + 1).trim();
        }
        if (stripped.startsWith("/")) {
            stripped = stripped.substring(1).trim();
        }
        Matcher sm = SERVER_CMD.matcher(stripped);
        if (sm.find()) {
            return sanitizeServerToken(sm.group(1));
        }
        Matcher sendM = SEND_CMD.matcher(stripped);
        if (sendM.find()) {
            return sanitizeServerToken(sendM.group(1));
        }
        Matcher singleQueue = SINGLE_QUEUE_CMD.matcher(stripped);
        if (singleQueue.find()) {
            return sanitizeServerToken(singleQueue.group(1));
        }
        return null;
    }

    private static String sanitizeServerToken(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String t = raw.trim();
        if (t.startsWith("%") || t.startsWith("{")) {
            return null;
        }
        String clean = FeatureRegistry.sanitizeKey(t);
        if (clean.isBlank() || "unknown".equals(clean) || NON_TARGET_SERVER_WORDS.contains(clean)) {
            return null;
        }
        return clean;
    }

    public static String cleanClusterLabel(String rawDisplay, String fallback) {
        String clean = stripColors(rawDisplay);
        if (clean.isBlank()) {
            return fallback == null ? "" : fallback;
        }
        String trimmed = clean
                .replaceAll("\\s*\\([^)]*\\)\\s*", " ")
                .replaceAll("\\s*\\[[^\\]]*]\\s*", " ")
                .replaceAll("(?i)\\b(?:bam de vao|click to join|click to play|nhan de vao|chon cum|may chu)\\b", " ")
                .replaceAll("[▶►»•|▸›]+", " ")
                .replaceAll("^[>\\-*~•▸›»\\s]+", "")
                .replaceAll("\\s+", " ")
                .trim();
        if (trimmed.isBlank()) {
            return clean;
        }
        return trimmed.length() > 36 ? trimmed.substring(0, 36).trim() : trimmed;
    }

    public static String inferClusterSlug(String rawDisplay, String fallback) {
        String label = cleanClusterLabel(rawDisplay, "");
        if (!label.isBlank()) {
            String slug = buildItemSlug(label);
            if (!slug.isBlank() && !"item".equals(slug) && !"unknown".equals(slug)) {
                return slug;
            }
        }
        if (fallback != null && !fallback.isBlank()) {
            String slug = buildItemSlug(fallback);
            if (!slug.isBlank() && !"item".equals(slug)) {
                return slug;
            }
        }
        return "cluster";
    }

    private static String firstNonBlank(String... values) {
        if (values == null) {
            return null;
        }
        for (String v : values) {
            if (v != null && !v.isBlank()) {
                return v.trim();
            }
        }
        return null;
    }

    public static CatalogEntry synthesizeClickEntry(
            String menuType,
            String menuName,
            String itemDisplayName,
            long amount,
            boolean isEarn
    ) {
        String cleanType = normalizeMenuType(menuType);
        String cleanMenu = FeatureRegistry.sanitizeKey(menuName);
        String cleanItem = stripColors(itemDisplayName);
        String itemSlug = cleanItem.isBlank() ? "item" : buildItemSlug(cleanItem);
        return new CatalogEntry(
                cleanType,
                cleanMenu,
                itemSlug,
                cleanItem,
                Math.max(0L, amount),
                isEarn,
                null,
                java.util.Set.of()
        );
    }

    public static String buildMenuItemKeySuffix(String menuName, String itemDisplayOrSlug) {
        String cleanMenu = FeatureRegistry.sanitizeKey(menuName);
        String itemSlug = buildItemSlug(itemDisplayOrSlug);
        if (cleanMenu.length() > 18) {
            cleanMenu = cleanMenu.substring(0, 18);
        }
        return FeatureRegistry.sanitizeKey(cleanMenu + "_" + itemSlug);
    }

    public static String buildItemSlug(String raw) {
        if (raw == null || raw.isBlank()) {
            return "item";
        }
        String clean = stripColors(raw)
                .replace('đ', 'd')
                .replace('Đ', 'D');
        String decomposed = java.text.Normalizer.normalize(clean, java.text.Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "");
        String slug = FeatureRegistry.sanitizeKey(decomposed);
        return slug.isBlank() ? "item" : slug;
    }

    public static String stripColors(String input) {
        if (input == null || input.isBlank()) {
            return "";
        }
        String s = HEX_LEGACY.matcher(input).replaceAll("");
        s = MINI_TAG.matcher(s).replaceAll("");
        s = LEGACY_CODE.matcher(s).replaceAll("");
        return s.replaceAll("\\s+", " ").trim();
    }

    private static long safeParseLong(String raw) {
        try {
            return Long.parseLong(raw);
        } catch (NumberFormatException ex) {
            return 0L;
        }
    }
}
