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
 * Pure YAML catalog indexing {@code DeluxeMenus} and {@code zMenu} item prices,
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
            String prefix = "zmenu".equals(menuType) ? "zmenu:" : "dm:";
            if (lpGroup != null && !lpGroup.isBlank()) {
                return FeatureRegistry.sanitizeKey("lp_" + (isEarn ? "gift:" : "rank:") + lpGroup);
            }
            return FeatureRegistry.sanitizeKey(prefix + buildMenuItemKeySuffix(menuName, itemKey));
        }

        public String formattedLabel() {
            String cleanName = (displayName != null && !displayName.isBlank()) ? displayName : itemKey;
            if (lpGroup != null && !lpGroup.isBlank()) {
                return "[Rank LP: " + lpGroup + "] " + cleanName + " (" + menuType + ":" + menuName + ")";
            }
            String tag = "zmenu".equals(menuType) ? "[zMenu] " : "[DeluxeMenus] ";
            return tag + menuName + " - " + cleanName + " (" + menuType + ":" + menuName + ")";
        }
    }

    private final Map<String, List<CatalogEntry>> byMenu = new ConcurrentHashMap<>();
    private final Map<String, CatalogEntry> byLpGroup = new ConcurrentHashMap<>();

    public void reloadFromPluginsDir(File pluginsDir) {
        byMenu.clear();
        byLpGroup.clear();
        if (pluginsDir == null || !pluginsDir.isDirectory()) {
            return;
        }
        scanFolder(new File(pluginsDir, "DeluxeMenus/gui_menus"), "", "dm");
        scanDeluxeMenusConfig(new File(pluginsDir, "DeluxeMenus"));
        scanFolder(new File(pluginsDir, "zMenu/inventories"), "", "zmenu");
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
        String cleanType = "zmenu".equalsIgnoreCase(menuType) ? "zmenu" : "dm";
        String cleanMenu = FeatureRegistry.sanitizeKey(menuName);
        List<CatalogEntry> entries = new ArrayList<>();

        ConfigurationSection items = root.getConfigurationSection("items");
        if (items != null) {
            for (String itemKey : items.getKeys(false)) {
                ConfigurationSection sec = items.getConfigurationSection(itemKey);
                if (sec == null) {
                    continue;
                }
                parseItemSection(cleanType, cleanMenu, itemKey, sec, entries);
            }
        }
        if (!entries.isEmpty()) {
            byMenu.put(cleanType + ":" + cleanMenu, List.copyOf(entries));
        }
    }

    private void parseItemSection(
            String menuType,
            String menuName,
            String itemKey,
            ConfigurationSection sec,
            List<CatalogEntry> out
    ) {
        String rawName = sec.getString("display_name");
        if (rawName == null || rawName.isBlank()) {
            rawName = sec.getString("name");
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
        String cleanDisplay = stripColors(rawName);
        Set<Integer> slots = parseSlots(sec);

        List<String> allCmds = new ArrayList<>();
        collectCommands(sec, allCmds);

        long spendAmt = 0L;
        long earnAmt = 0L;
        String lpGroup = null;

        for (String cmd : allCmds) {
            String trimmed = cmd.trim();
            if (trimmed.isEmpty()) {
                continue;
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
            if (stripped.startsWith("[") && stripped.contains("]")) {
                int end = stripped.indexOf(']');
                stripped = stripped.substring(end + 1).trim();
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
            if (lpGroup != null && !lpGroup.isBlank() && amt > 0L) {
                byLpGroup.putIfAbsent(lpGroup, entry);
            }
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
                "shift_left_click_commands", "shift_right_click_commands",
                "middle_click_commands", "drop_commands",
                "success_commands", "deny_commands", "commands"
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

        for (String clickKey : new String[] { "left_click", "right_click", "shift_left_click", "shift_right_click", "middle_click" }) {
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

    public CatalogEntry lookupClick(String menuType, String menuName, String clickedItemDisplay) {
        return lookupClick(menuType, menuName, -1, clickedItemDisplay);
    }

    public CatalogEntry lookupClick(String menuType, String menuName, int rawSlot, String clickedItemDisplay) {
        if (menuName == null || menuName.isBlank()) {
            return null;
        }
        String key = ("zmenu".equalsIgnoreCase(menuType) ? "zmenu:" : "dm:") + FeatureRegistry.sanitizeKey(menuName);
        List<CatalogEntry> list = byMenu.get(key);
        if (list == null || list.isEmpty()) {
            return null;
        }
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
        String key = ("zmenu".equalsIgnoreCase(menuType) ? "zmenu:" : "dm:") + FeatureRegistry.sanitizeKey(menuName);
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

    public int entryCount() {
        int sum = 0;
        for (List<CatalogEntry> list : byMenu.values()) {
            sum += list.size();
        }
        return sum;
    }

    public static CatalogEntry synthesizeClickEntry(
            String menuType,
            String menuName,
            String itemDisplayName,
            long amount,
            boolean isEarn
    ) {
        String cleanType = "zmenu".equalsIgnoreCase(menuType) ? "zmenu" : "dm";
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
