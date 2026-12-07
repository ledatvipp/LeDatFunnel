package com.ledat.funnel.core;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Pure YAML catalog indexing {@code DeluxeMenus} and {@code zMenu} item prices,
 * PlayerPoints rewards, and {@code LuckPerms} group promotions for granular economic attribution.
 */
public final class MenuEconCatalog {

    private static final Pattern MINI_TAG = Pattern.compile("<[^>]{1,32}>");
    private static final Pattern HEX_LEGACY = Pattern.compile("&#[0-9a-fA-F]{6}");
    private static final Pattern LEGACY_CODE = Pattern.compile("[&\u00a7][0-9a-fA-Fk-oK-OrRxX]");
    private static final Pattern POINTS_CMD = Pattern.compile(
            "(?:playerpoints:|pp:)?(?:points|playerpoints|p)\\s+(give|take|remove)\\s+\\S+\\s+(\\d+)",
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
            String lpGroup
    ) {
        public String econKey() {
            String prefix = "zmenu".equals(menuType) ? "zmenu:" : "dm:";
            if (lpGroup != null && !lpGroup.isBlank()) {
                return FeatureRegistry.sanitizeKey("lp_" + (isEarn ? "gift:" : "rank:") + lpGroup);
            }
            return FeatureRegistry.sanitizeKey(prefix + menuName + "_" + itemKey);
        }

        public String formattedLabel() {
            String cleanName = (displayName != null && !displayName.isBlank()) ? displayName : itemKey;
            if (lpGroup != null && !lpGroup.isBlank()) {
                return "[Rank LP: " + lpGroup + "] " + cleanName + " (" + menuType + ":" + menuName + ")";
            }
            String tag = "zmenu".equals(menuType) ? "[zMenu] " : "[DeluxeMenus] ";
            return tag + menuName + " - " + cleanName;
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
        scanFolder(new File(pluginsDir, "zMenu/inventories"), "", "zmenu");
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
        String cleanType = "zmenu".equalsIgnoreCase(menuType) ? "zmenu" : "dm";
        String cleanMenu = FeatureRegistry.sanitizeKey(menuName);
        List<CatalogEntry> entries = new ArrayList<>();

        ConfigurationSection items = yaml.getConfigurationSection("items");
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
            rawName = itemSub != null ? itemSub.getString("name") : null;
        }
        String cleanDisplay = stripColors(rawName);

        List<String> allCmds = new ArrayList<>();
        collectCommands(sec, allCmds);

        long spendAmt = 0L;
        long earnAmt = 0L;
        String lpGroup = null;

        for (String cmd : allCmds) {
            String stripped = cmd.trim();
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
                    lpGroup
            );
            out.add(entry);
            if (lpGroup != null && !lpGroup.isBlank() && amt > 0L) {
                byLpGroup.putIfAbsent(lpGroup, entry);
            }
        }
    }

    private static void collectCommands(ConfigurationSection sec, List<String> dest) {
        String[] listKeys = {
                "left_click_commands", "right_click_commands", "click_commands",
                "shift_left_click_commands", "shift_right_click_commands", "commands"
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
        ConfigurationSection actions = sec.getConfigurationSection("actions");
        if (actions != null) {
            for (String ak : actions.getKeys(false)) {
                ConfigurationSection aSec = actions.getConfigurationSection(ak);
                if (aSec != null && aSec.isList("commands")) {
                    for (String s : aSec.getStringList("commands")) {
                        if (s != null && !s.isBlank()) {
                            dest.add(s);
                        }
                    }
                }
            }
        }
        ConfigurationSection elseSec = sec.getConfigurationSection("else");
        if (elseSec != null) {
            collectCommands(elseSec, dest);
        }
    }

    public CatalogEntry lookupClick(String menuType, String menuName, String clickedItemDisplay) {
        if (menuName == null || menuName.isBlank()) {
            return null;
        }
        String key = ("zmenu".equalsIgnoreCase(menuType) ? "zmenu:" : "dm:") + FeatureRegistry.sanitizeKey(menuName);
        List<CatalogEntry> list = byMenu.get(key);
        if (list == null || list.isEmpty()) {
            return null;
        }
        String needle = stripColors(clickedItemDisplay).toLowerCase(Locale.ROOT);
        if (needle.isEmpty()) {
            return null;
        }
        for (CatalogEntry entry : list) {
            String candidate = entry.displayName().toLowerCase(Locale.ROOT);
            if (!candidate.isEmpty() && (candidate.equals(needle) || needle.contains(candidate) || candidate.contains(needle))) {
                return entry;
            }
        }
        return null;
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
