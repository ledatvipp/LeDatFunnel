package com.ledat.funnel.model;

/**
 * Exit context codes classified on player quit.
 */
public enum QuitReasonCode {
    NORMAL(0, "reason.normal"),
    RESOURCE_PACK_FAIL(1, "reason.resource-pack-fail"),
    KICKED_OR_TIMEOUT(2, "reason.kicked-or-timeout"),
    QUIT_AFTER_PVP_DEATH(3, "reason.quit-after-pvp-death"),
    QUIT_AFTER_PVE_DEATH(4, "reason.quit-after-pve-death"),
    ZERO_PROGRESS_IDLE(5, "reason.zero-progress-idle"),
    STUCK_IN_FUNNEL(6, "reason.stuck-in-funnel"),
    QUIT_AFTER_TUTORIAL_COMPLETE(7, "reason.quit-after-tutorial-complete");

    private final int id;
    private final String langKey;

    QuitReasonCode(int id, String langKey) {
        this.id = id;
        this.langKey = langKey;
    }

    public int id() {
        return id;
    }

    public String langKey() {
        return langKey;
    }

    public static QuitReasonCode fromId(int id) {
        for (QuitReasonCode code : values()) {
            if (code.id == id) {
                return code;
            }
        }
        return NORMAL;
    }
}
