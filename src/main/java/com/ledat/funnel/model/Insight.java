package com.ledat.funnel.model;

import java.util.Map;

/**
 * Diagnostic rule insight produced without calling external AI.
 */
public record Insight(
        String messageKey,
        Map<String, String> placeholders,
        Severity severity
) {
    public enum Severity {
        CRITICAL,
        WARNING,
        INFO
    }

    public Insight {
        placeholders = placeholders == null ? Map.of() : Map.copyOf(placeholders);
        severity = severity == null ? Severity.INFO : severity;
    }
}
