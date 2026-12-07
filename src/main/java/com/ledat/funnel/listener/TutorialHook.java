package com.ledat.funnel.listener;

import com.ledat.funnel.core.FunnelConfig.CompiledConfig;
import com.ledat.funnel.model.FunnelDef;
import com.ledat.funnel.model.FunnelMode;
import com.ledat.funnel.model.StepDef;
import com.ledat.funnel.model.TriggerType;
import com.ledat.funnel.service.TrackingService;
import com.turtle.turtletutorial.api.TutorialDefinition;
import com.turtle.turtletutorial.api.TutorialTask;
import com.turtle.turtletutorial.api.event.TutorialCompleteEvent;
import com.turtle.turtletutorial.api.event.TutorialStartEvent;
import com.turtle.turtletutorial.api.event.TutorialTaskCompleteEvent;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.plugin.Plugin;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Pattern;

/**
 * Optional TurtleTutorial integration listener.
 * Loaded only when TurtleTutorial is enabled at runtime.
 */
public final class TutorialHook implements Listener {

    private static final int MAX_TUTORIAL_TASKS = 248;
    private static final long SKIP_CORRELATION_WINDOW_MS = 8_000L;
    private static final Pattern LEGACY_COLOR = Pattern.compile("(?i)(?:&|\\u00A7)#[0-9a-f]{6}|(?:&|\\u00A7)[0-9a-fk-orx]");
    private static final Pattern MINIMESSAGE_TAG = Pattern.compile("<[^>]+>");

    private record PendingCmdSkip(String tutorialId, boolean skipAll, long epochMs) {
    }

    private final Plugin plugin;
    private final TrackingService tracking;
    private final AtomicLong triggers;
    private final Set<String> warnedOversize = ConcurrentHashMap.newKeySet();
    private final Map<String, Long> recentSkippedEvents = new ConcurrentHashMap<>();
    private final Map<UUID, PendingCmdSkip> recentSkipCommands = new ConcurrentHashMap<>();

    public TutorialHook(Plugin plugin, TrackingService tracking) {
        this(plugin, tracking, new AtomicLong());
    }

    public TutorialHook(Plugin plugin, TrackingService tracking, AtomicLong triggers) {
        this.plugin = plugin;
        this.tracking = tracking;
        this.triggers = triggers;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTutorialStart(TutorialStartEvent event) {
        if (event.isReplay()) {
            return;
        }
        FunnelDef def = buildDefIfEligible(event.getTutorial());
        if (def != null && tracking.recordStep(event.getPlayer(), def.key(), 1, def)) {
            triggers.incrementAndGet();
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTaskComplete(TutorialTaskCompleteEvent event) {
        TutorialDefinition tutorial = event.getTutorial();
        if (tutorial == null || isRecentlySkipped(event.getPlayer(), tutorial.getId())) {
            return;
        }
        FunnelDef def = buildDefIfEligible(tutorial);
        if (def == null) {
            return;
        }
        List<TutorialTask> tasks = tutorial.getTasks();
        int taskId = event.getTask().getId();
        for (int i = 0; i < tasks.size(); i++) {
            if (tasks.get(i).getId() == taskId) {
                if (tracking.recordStep(event.getPlayer(), def.key(), i + 2, def)) {
                    triggers.incrementAndGet();
                }
                return;
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onTutorialComplete(TutorialCompleteEvent event) {
        if (!event.isFirstCompletion()) {
            return;
        }
        TutorialDefinition tutorial = event.getTutorial();
        if (tutorial == null) {
            return;
        }
        Player player = event.getPlayer();
        FunnelDef def = buildDefIfEligible(tutorial);
        if (def == null) {
            return;
        }
        // Guard against SKIP_ALL / force-complete backfilling intermediate steps as real 100% completions
        if (isRecentlySkipped(player, tutorial.getId())) {
            return;
        }
        PendingCmdSkip cmdSkip = recentSkipCommands.remove(player.getUniqueId());
        if (cmdSkip != null && (System.currentTimeMillis() - cmdSkip.epochMs()) <= SKIP_CORRELATION_WINDOW_MS
                && (cmdSkip.tutorialId().isEmpty() || cmdSkip.tutorialId().equalsIgnoreCase(tutorial.getId()))) {
            if (tracking.recordFunnelSkip(
                    player,
                    def.key(),
                    1,
                    def,
                    cmdSkip.skipAll() ? "skipall" : "skip",
                    def.name()
            )) {
                triggers.incrementAndGet();
            }
            return;
        }
        if (tracking.recordStep(player, def.key(), tutorial.getTasks().size() + 2, def)) {
            triggers.incrementAndGet();
        }
    }

    /**
     * Fallback listener capturing {@code /tutorial skip}, {@code /tutorial skipall}, {@code /skip}, {@code /tutskip}
     * on servers running an older TurtleTutorial build without {@code TutorialSkipEvent}.
     */
    @EventHandler(priority = EventPriority.LOWEST)
    public void onSkipCommand(PlayerCommandPreprocessEvent event) {
        String msg = event.getMessage();
        if (msg == null || msg.length() < 2 || msg.charAt(0) != '/') {
            return;
        }
        String trimmed = msg.substring(1).trim();
        String[] parts = trimmed.split("\\s+");
        if (parts.length == 0) {
            return;
        }
        String root = parts[0].toLowerCase(Locale.ROOT);
        int colon = root.indexOf(':');
        if (colon >= 0 && colon + 1 < root.length()) {
            root = root.substring(colon + 1);
        }
        boolean isSkipAll = "tutorial".equals(root) && parts.length >= 2 && "skipall".equalsIgnoreCase(parts[1]);
        boolean isSelfSkip = ("tutskip".equals(root) && parts.length == 1)
                || ("skip".equals(root) && parts.length == 1)
                || ("tutorial".equals(root) && parts.length == 2 && "skip".equalsIgnoreCase(parts[1]));
        if (!isSkipAll && !isSelfSkip) {
            return;
        }
        String targetTut = isSkipAll && parts.length >= 3 ? parts[2] : "";
        recentSkipCommands.put(event.getPlayer().getUniqueId(),
                new PendingCmdSkip(targetTut, isSkipAll, System.currentTimeMillis()));
    }

    /**
     * Called via {@code TurtleTutorialBridgeHook} when {@code TutorialSkipEvent} fires.
     */
    public void handleSkipEvent(
            Player player,
            TutorialDefinition tutorial,
            String reasonName,
            int firstIncompleteTaskIdx,
            int completedTaskCount,
            int totalTaskCount
    ) {
        if (player == null || tutorial == null) {
            return;
        }
        recentSkipCommands.remove(player.getUniqueId());
        String key = player.getUniqueId() + ":" + tutorial.getId();
        recentSkippedEvents.put(key, System.currentTimeMillis());
        if (recentSkippedEvents.size() > 2048) {
            long cutoff = System.currentTimeMillis() - SKIP_CORRELATION_WINDOW_MS;
            recentSkippedEvents.entrySet().removeIf(e -> e.getValue() < cutoff);
        }

        FunnelDef def = buildDefIfEligible(tutorial);
        if (def == null) {
            return;
        }
        int skipStep;
        if (firstIncompleteTaskIdx >= 0) {
            skipStep = firstIncompleteTaskIdx + 2;
        } else if (completedTaskCount < totalTaskCount) {
            skipStep = completedTaskCount + 2;
        } else {
            skipStep = 1;
        }
        String skipMode = "SKIP_ALL".equalsIgnoreCase(reasonName) ? "skipall" : "skip";
        if (tracking.recordFunnelSkip(player, def.key(), skipStep, def, skipMode, def.name())) {
            triggers.incrementAndGet();
        }
    }

    private boolean isRecentlySkipped(Player player, String tutorialId) {
        if (player == null || tutorialId == null) {
            return false;
        }
        Long ts = recentSkippedEvents.get(player.getUniqueId() + ":" + tutorialId);
        return ts != null && (System.currentTimeMillis() - ts) <= SKIP_CORRELATION_WINDOW_MS;
    }

    private FunnelDef buildDefIfEligible(TutorialDefinition tutorial) {
        if (tutorial == null || tutorial.getId() == null) {
            return null;
        }
        CompiledConfig cfg = tracking.config();
        if (!cfg.tutorialEnabled()) {
            return null;
        }
        if (tutorial.isQuest() && !cfg.tutorialIncludeQuests()) {
            return null;
        }
        String rawId = tutorial.getId();
        if (cfg.tutorialExclude().contains(rawId)) {
            return null;
        }
        List<String> include = cfg.tutorialInclude();
        if (!include.contains("*") && !include.contains(rawId)) {
            return null;
        }
        List<TutorialTask> tasks = tutorial.getTasks();
        if (tasks.size() > MAX_TUTORIAL_TASKS) {
            if (warnedOversize.add(rawId)) {
                plugin.getLogger().warning("TurtleTutorial '" + rawId + "' has " + tasks.size()
                        + " tasks (> 248 limit); skipping automatic funnel.");
            }
            return null;
        }

        String displayName = stripColors(tutorial.getDisplayName());
        if (displayName.isBlank()) {
            displayName = rawId;
        }
        String key = normalizeKey(rawId);
        List<StepDef> steps = new ArrayList<>(tasks.size() + 2);
        steps.add(new StepDef(1, "Bắt đầu (" + displayName + ")", TriggerType.EXTERNAL, "", List.of(), 0));
        for (int i = 0; i < tasks.size(); i++) {
            String taskName = stripColors(tasks.get(i).getDisplayName());
            if (taskName.isBlank()) {
                taskName = "Nhiệm vụ " + (i + 1);
            }
            steps.add(new StepDef(i + 2, taskName, TriggerType.EXTERNAL, "", List.of(), 0));
        }
        steps.add(new StepDef(tasks.size() + 2, "Hoàn thành thật (100%)", TriggerType.EXTERNAL, "", List.of(), 0));

        return new FunnelDef(key, displayName, FunnelMode.ONBOARDING, Material.WRITABLE_BOOK, steps);
    }

    public static String normalizeKey(String tutorialId) {
        String lower = tutorialId.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_]", "_");
        String prefixed = "tt_" + lower;
        return prefixed.length() <= 48 ? prefixed : prefixed.substring(0, 48);
    }

    public static String stripColors(String input) {
        if (input == null || input.isBlank()) {
            return "";
        }
        String noLegacy = LEGACY_COLOR.matcher(input).replaceAll("");
        return MINIMESSAGE_TAG.matcher(noLegacy).replaceAll("").trim();
    }
}
