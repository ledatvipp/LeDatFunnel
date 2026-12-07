package com.ledat.funnel.model;

import java.util.Locale;

/**
 * Built-in trigger types supported in {@code config.yml} for funnel steps.
 */
public enum TriggerType {
    FIRST_JOIN,
    JOIN,
    WORLD_ENTER,
    COMMAND,
    EXTERNAL,
    BLOCK_BREAK,
    MOB_KILL,
    PLAYER_KILL,
    DEATH,
    PLAYTIME_REACHED,
    NPC_INTERACT,
    MENU_OPEN,
    CRAFT_ITEM,
    CHAT,
    LEVEL_UP;

    public static TriggerType fromConfig(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException("Trigger cannot be blank");
        }
        return switch (raw.trim().toLowerCase(Locale.ROOT)) {
            case "first-join" -> FIRST_JOIN;
            case "join" -> JOIN;
            case "world-enter" -> WORLD_ENTER;
            case "command" -> COMMAND;
            case "external" -> EXTERNAL;
            case "block-break" -> BLOCK_BREAK;
            case "mob-kill" -> MOB_KILL;
            case "player-kill" -> PLAYER_KILL;
            case "death" -> DEATH;
            case "playtime-reached" -> PLAYTIME_REACHED;
            case "npc-interact" -> NPC_INTERACT;
            case "menu-open" -> MENU_OPEN;
            case "craft-item" -> CRAFT_ITEM;
            case "chat" -> CHAT;
            case "level-up" -> LEVEL_UP;
            default -> throw new IllegalArgumentException("Unknown trigger: " + raw);
        };
    }
}
