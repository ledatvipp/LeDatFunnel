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
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.plugin.Plugin;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Pattern;

/**
 * Optional TurtleTutorial integration listener.
 * Loaded only when TurtleTutorial is enabled at runtime.
 */
public final class TutorialHook implements Listener {

    private static final int MAX_TUTORIAL_TASKS = 248;
    private static final Pattern LEGACY_COLOR = Pattern.compile("(?i)(?:&|\\u00A7)#[0-9a-f]{6}|(?:&|\\u00A7)[0-9a-fk-orx]");
    private static final Pattern MINIMESSAGE_TAG = Pattern.compile("<[^>]+>");

    private final Plugin plugin;
    private final TrackingService tracking;
    private final AtomicLong triggers;
    private final Set<String> warnedOversize = ConcurrentHashMap.newKeySet();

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
        FunnelDef def = buildDefIfEligible(tutorial);
        if (def != null && tracking.recordStep(event.getPlayer(), def.key(), tutorial.getTasks().size() + 2, def)) {
            triggers.incrementAndGet();
        }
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

        String key = normalizeKey(rawId);
        List<StepDef> steps = new ArrayList<>(tasks.size() + 2);
        steps.add(new StepDef(1, "Start", TriggerType.EXTERNAL, "", List.of(), 0));
        for (int i = 0; i < tasks.size(); i++) {
            String taskName = stripColors(tasks.get(i).getDisplayName());
            if (taskName.isBlank()) {
                taskName = "Task " + (i + 1);
            }
            steps.add(new StepDef(i + 2, taskName, TriggerType.EXTERNAL, "", List.of(), 0));
        }
        steps.add(new StepDef(tasks.size() + 2, "Complete", TriggerType.EXTERNAL, "", List.of(), 0));

        String displayName = stripColors(tutorial.getDisplayName());
        if (displayName.isBlank()) {
            displayName = rawId;
        }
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
