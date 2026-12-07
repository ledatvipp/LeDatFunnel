package com.ledat.funnel.core;

import java.util.ArrayList;
import java.util.List;

/**
 * Compact ring-buffer codec for the last {@value #MAX_RECENT_QUITS} quit events stored per player
 * inside {@code fn_player_snapshot.recent_quits} (bounded at {@value #MAX_RECENT_QUITS_LEN} chars).
 */
public final class PlayerSnapshotCodec {

    public static final int MAX_RECENT_QUITS = 3;
    public static final int MAX_RECENT_QUITS_LEN = 256;

    public record RecentQuit(long epochSec, int sessionSecs, int reasonId, String world, String context) {
    }

    private PlayerSnapshotCodec() {
    }

    public static String formatEntry(RecentQuit q) {
        if (q == null || q.epochSec() <= 0L) {
            return "";
        }
        String world = cleanToken(q.world(), 28);
        String ctx = cleanToken(q.context(), 32);
        return q.epochSec() + "|" + Math.max(0, q.sessionSecs()) + "|" + Math.max(0, q.reasonId()) + "|" + world + "|" + ctx;
    }

    public static String appendRecentQuit(String existing, RecentQuit next) {
        String formatted = formatEntry(next);
        if (formatted.isEmpty()) {
            return existing == null ? "" : existing;
        }
        List<RecentQuit> parsed = parseRecentQuits(existing);
        List<String> out = new ArrayList<>(MAX_RECENT_QUITS);
        out.add(formatted);
        for (RecentQuit prev : parsed) {
            if (out.size() >= MAX_RECENT_QUITS) {
                break;
            }
            if (prev.epochSec() == next.epochSec()) {
                continue;
            }
            String entry = formatEntry(prev);
            if (!entry.isEmpty()) {
                out.add(entry);
            }
        }
        StringBuilder sb = new StringBuilder();
        for (String item : out) {
            if (sb.length() == 0) {
                if (item.length() <= MAX_RECENT_QUITS_LEN) {
                    sb.append(item);
                }
            } else if (sb.length() + 1 + item.length() <= MAX_RECENT_QUITS_LEN) {
                sb.append(';').append(item);
            }
        }
        return sb.toString();
    }

    public static List<RecentQuit> parseRecentQuits(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        String[] parts = raw.split(";");
        List<RecentQuit> list = new ArrayList<>(Math.min(MAX_RECENT_QUITS, parts.length));
        for (String part : parts) {
            if (part == null || part.isBlank()) {
                continue;
            }
            String[] fields = part.split("\\|", -1);
            if (fields.length < 3) {
                continue;
            }
            try {
                long epoch = Long.parseLong(fields[0].trim());
                int secs = Integer.parseInt(fields[1].trim());
                int reason = Integer.parseInt(fields[2].trim());
                String world = fields.length > 3 ? fields[3].trim() : "";
                String ctx = fields.length > 4 ? fields[4].trim() : "";
                if (epoch > 0L) {
                    list.add(new RecentQuit(epoch, Math.max(0, secs), Math.max(0, reason), world, ctx));
                    if (list.size() >= MAX_RECENT_QUITS) {
                        break;
                    }
                }
            } catch (NumberFormatException ignored) {
                // Safely ignore any trailing partial token after bounded SQL truncation
            }
        }
        return List.copyOf(list);
    }

    private static String cleanToken(String raw, int maxLen) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        String cleaned = raw.trim().replace('|', '/').replace(';', ',').replaceAll("[\\r\\n]+", " ");
        return cleaned.length() <= maxLen ? cleaned : cleaned.substring(0, maxLen);
    }
}
