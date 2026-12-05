package com.ledat.funnel.model;

/**
 * Runtime status snapshot for an automatic plugin hook.
 */
public record HookStatus(
        String id,
        String pluginName,
        State state,
        String detail,
        long triggers
) {
    public enum State {
        ACTIVE("hooks.state.active"),
        DISABLED_CONFIG("hooks.state.disabled"),
        NOT_INSTALLED("hooks.state.missing"),
        FAILED("hooks.state.failed");

        private final String langKey;

        State(String langKey) {
            this.langKey = langKey;
        }

        public String langKey() {
            return langKey;
        }
    }
}
