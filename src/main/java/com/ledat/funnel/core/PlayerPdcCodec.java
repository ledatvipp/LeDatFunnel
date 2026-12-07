package com.ledat.funnel.core;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.CRC32;

/**
 * Compact binary codec for storing player retention, onboarding funnel progress,
 * cross-session metrics, and daily feature/economy dedup bitmasks inside Paper PDC.
 *
 * <p>Layout (version 1):
 * {@code [1B version=1][4B firstDay][1B retentionMask][2B funnelCount][4B reserved=0]}
 * </p>
 * <p>Layout (version 2):
 * {@code [1B version=2][4B firstDay][1B retentionMask][2B funnelCount][4B featureDay][8B featureMask]}
 * </p>
 * <p>Layout (version 3):
 * {@code [1B version=3][4B firstDay][1B retentionMask][2B funnelCount][4B featureDay][8B featureMask][8B econMask]}
 * </p>
 * <p>Layout (version 4):
 * {@code [1B version=4][4B firstDay][1B retentionMask][2B funnelCount][4B featureDay][8B featureMask][8B econMask][2B segmentDayMask][4B profileFlags]}
 * followed by {@code funnelCount} entries:
 * {@code [2B keyLen][keyLen UTF-8 bytes][4B startDay][1B maxStep][4B lastStepEpoch][1B flags]}.
 * </p>
 * <p>Layout (version 5):
 * {@code [1B version=5][4B firstDay][1B retentionMask][2B funnelCount][4B featureDay][8B featureMask][8B econMask][2B segmentDayMask][4B profileFlags][2B totalSessions][4B totalPlaytimeMins][4B lastSeenDay][1B playStreak][4B tutorialDoneEpoch]}
 * followed by {@code funnelCount} entries:
 * {@code [1B keyLen (1..96)][keyLen UTF-8 bytes][4B startDay][1B maxStep][4B lastStepEpoch][1B flags]}
 * and trailing {@code [4B CRC-32]}.
 * </p>
 */
public final class PlayerPdcCodec {

    public static final byte VERSION_1 = 1;
    public static final byte VERSION_2 = 2;
    public static final byte VERSION_3 = 3;
    public static final byte VERSION_4 = 4;
    public static final byte VERSION = 5;
    public static final int LEGACY_VETERAN_DAY = -1;
    public static final int MAX_FUNNELS = 64;
    public static final int BIT_BEDROCK = 1;
    public static final int BIT_PAYER = 1 << 1;
    public static final int BIT_REPEAT_PAYER = 1 << 2;
    public static final int BIT_REFERRED = 1 << 3;
    public static final int BIT_DISCORD_LINKED = 1 << 4;
    public static final int BIT_CHECKIN_1_6 = 1 << 5;
    public static final int BIT_CHECKIN_7PLUS = 1 << 6;
    public static final int BIT_TUTORIAL_DONE = 1 << 7;
    public static final int BIT_RESURRECTED = 1 << 8;
    public static final int BIT_DUNGEON_PLAYER = 1 << 9;
    public static final int BIT_PVP_PLAYER = 1 << 10;
    public static final int BIT_VIP_RANK = 1 << 11;
    public static final int BIT_M5_COMMITTED = 1 << 12;
    public static final int BIT_SOCIAL_PLAYER = 1 << 13;

    private static final int HEADER_V1_BYTES = 12;
    private static final int HEADER_V2_BYTES = 20;
    private static final int HEADER_V3_BYTES = 28;
    private static final int HEADER_V4_BYTES = 34;
    private static final int HEADER_V5_BYTES = 49;
    private static final int CRC_BYTES = 4;

    private PlayerPdcCodec() {
    }

    public record FunnelProgress(int startDay, int maxStep, long lastStepEpoch, boolean completed) {
    }

    public record PdcState(
            int firstDay,
            int retentionMask,
            Map<String, FunnelProgress> funnels,
            int featureDay,
            long featureMask,
            long econMask,
            int segmentDayMask,
            int profileFlags,
            int totalSessions,
            int totalPlaytimeMins,
            int lastSeenDay,
            int playStreak,
            long tutorialDoneEpoch
    ) {
        public PdcState(int firstDay, int retentionMask, Map<String, FunnelProgress> funnels) {
            this(firstDay, retentionMask, funnels, 0, 0L, 0L, 0, 0, 0, 0, 0, 0, 0L);
        }

        public PdcState(int firstDay, int retentionMask, Map<String, FunnelProgress> funnels, int featureDay, long featureMask) {
            this(firstDay, retentionMask, funnels, featureDay, featureMask, 0L, 0, 0, 0, 0, 0, 0, 0L);
        }

        public PdcState(int firstDay, int retentionMask, Map<String, FunnelProgress> funnels, int featureDay, long featureMask, long econMask) {
            this(firstDay, retentionMask, funnels, featureDay, featureMask, econMask, 0, 0, 0, 0, 0, 0, 0L);
        }

        public PdcState(
                int firstDay,
                int retentionMask,
                Map<String, FunnelProgress> funnels,
                int featureDay,
                long featureMask,
                long econMask,
                int segmentDayMask,
                int profileFlags
        ) {
            this(firstDay, retentionMask, funnels, featureDay, featureMask, econMask, segmentDayMask, profileFlags, 0, 0, 0, 0, 0L);
        }

        public PdcState {
            funnels = funnels == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(funnels));
        }

        public static PdcState empty() {
            return new PdcState(0, 0, Map.of(), 0, 0L, 0L, 0, 0, 0, 0, 0, 0, 0L);
        }

        public boolean isLegacyVeteran() {
            return firstDay == LEGACY_VETERAN_DAY;
        }

        public boolean isNewPlayerRecorded() {
            return firstDay > 0;
        }

        public PdcState withRetention(int newFirstDay, int newMask) {
            return new PdcState(
                    newFirstDay, newMask, funnels, featureDay, featureMask, econMask,
                    segmentDayMask, profileFlags, totalSessions, totalPlaytimeMins, lastSeenDay, playStreak, tutorialDoneEpoch
            );
        }

        public PdcState withFeatureMask(int newFeatureDay, long newFeatureMask) {
            return new PdcState(
                    firstDay, retentionMask, funnels, newFeatureDay, newFeatureMask, econMask,
                    segmentDayMask, profileFlags, totalSessions, totalPlaytimeMins, lastSeenDay, playStreak, tutorialDoneEpoch
            );
        }

        public PdcState withMasks(int newFeatureDay, long newFeatureMask, long newEconMask) {
            return new PdcState(
                    firstDay, retentionMask, funnels, newFeatureDay, newFeatureMask, newEconMask,
                    segmentDayMask, profileFlags, totalSessions, totalPlaytimeMins, lastSeenDay, playStreak, tutorialDoneEpoch
            );
        }

        public PdcState withFunnel(String key, FunnelProgress progress) {
            LinkedHashMap<String, FunnelProgress> copy = new LinkedHashMap<>(funnels);
            if (!copy.containsKey(key) && copy.size() >= MAX_FUNNELS) {
                // Evict oldest completed entry first if full, otherwise oldest entry
                String evict = copy.entrySet().stream()
                        .filter(e -> e.getValue().completed())
                        .map(Map.Entry::getKey)
                        .findFirst()
                        .orElse(copy.keySet().iterator().next());
                copy.remove(evict);
            }
            copy.put(key, progress);
            return new PdcState(
                    firstDay, retentionMask, copy, featureDay, featureMask, econMask,
                    segmentDayMask, profileFlags, totalSessions, totalPlaytimeMins, lastSeenDay, playStreak, tutorialDoneEpoch
            );
        }
    }

    public record DecodeResult(PdcState state, boolean corrupted, int sourceVersion) {
        public DecodeResult(PdcState state, boolean corrupted) {
            this(state, corrupted, 0);
        }
    }

    public static long crc32(byte[] data) {
        return crc32Range(data, 0, data == null ? 0 : data.length);
    }

    private static long crc32Range(byte[] data, int offset, int length) {
        if (data == null || length <= 0) {
            return 0L;
        }
        CRC32 crc = new CRC32();
        crc.update(data, offset, length);
        return crc.getValue();
    }

    public static DecodeResult decode(byte[] bytes) {
        if (bytes == null || bytes.length == 0) {
            return new DecodeResult(PdcState.empty(), false, 0);
        }
        if (bytes.length < HEADER_V1_BYTES) {
            return new DecodeResult(PdcState.empty(), true, 0);
        }
        try {
            ByteBuffer buf = ByteBuffer.wrap(bytes);
            byte version = buf.get();
            if (version != VERSION_1
                    && version != VERSION_2
                    && version != VERSION_3
                    && version != VERSION_4
                    && version != VERSION) {
                return new DecodeResult(PdcState.empty(), true, version);
            }
            if (version == VERSION_2 && bytes.length < HEADER_V2_BYTES) {
                return new DecodeResult(PdcState.empty(), true, version);
            }
            if (version == VERSION_3 && bytes.length < HEADER_V3_BYTES) {
                return new DecodeResult(PdcState.empty(), true, version);
            }
            if (version == VERSION_4 && bytes.length < HEADER_V4_BYTES) {
                return new DecodeResult(PdcState.empty(), true, version);
            }
            if (version == VERSION) {
                if (bytes.length < HEADER_V5_BYTES + CRC_BYTES) {
                    return new DecodeResult(PdcState.empty(), true, version);
                }
                long expectedCrc = Integer.toUnsignedLong(buf.getInt(bytes.length - CRC_BYTES));
                long actualCrc = crc32Range(bytes, 0, bytes.length - CRC_BYTES);
                if (expectedCrc != actualCrc) {
                    return new DecodeResult(PdcState.empty(), true, version);
                }
                buf.limit(bytes.length - CRC_BYTES);
            }

            int firstDay = buf.getInt();
            int retentionMask = Byte.toUnsignedInt(buf.get());
            int count = Short.toUnsignedInt(buf.getShort());
            int featureDay = 0;
            long featureMask = 0L;
            long econMask = 0L;
            int segmentDayMask = 0;
            int profileFlags = 0;
            int totalSessions = 0;
            int totalPlaytimeMins = 0;
            int lastSeenDay = 0;
            int playStreak = 0;
            long tutorialDoneEpoch = 0L;

            if (version == VERSION_1) {
                buf.getInt(); // reserved in v1
            } else if (version == VERSION_2) {
                featureDay = buf.getInt();
                featureMask = buf.getLong();
            } else if (version == VERSION_3) {
                featureDay = buf.getInt();
                featureMask = buf.getLong();
                econMask = buf.getLong();
            } else if (version == VERSION_4) {
                featureDay = buf.getInt();
                featureMask = buf.getLong();
                econMask = buf.getLong();
                segmentDayMask = Short.toUnsignedInt(buf.getShort());
                profileFlags = buf.getInt();
            } else {
                featureDay = buf.getInt();
                featureMask = buf.getLong();
                econMask = buf.getLong();
                segmentDayMask = Short.toUnsignedInt(buf.getShort());
                profileFlags = buf.getInt();
                totalSessions = Short.toUnsignedInt(buf.getShort());
                totalPlaytimeMins = Math.max(0, buf.getInt());
                lastSeenDay = buf.getInt();
                playStreak = Byte.toUnsignedInt(buf.get());
                tutorialDoneEpoch = Integer.toUnsignedLong(buf.getInt());
            }

            if (count > MAX_FUNNELS) {
                return new DecodeResult(PdcState.empty(), true, version);
            }
            LinkedHashMap<String, FunnelProgress> funnels = new LinkedHashMap<>(count);
            for (int i = 0; i < count; i++) {
                int keyLen;
                if (version == VERSION) {
                    if (buf.remaining() < 1) {
                        return new DecodeResult(PdcState.empty(), true, version);
                    }
                    keyLen = Byte.toUnsignedInt(buf.get());
                    if (keyLen == 0 || keyLen > 96 || buf.remaining() < keyLen + 10) {
                        return new DecodeResult(PdcState.empty(), true, version);
                    }
                } else {
                    if (buf.remaining() < 2) {
                        return new DecodeResult(PdcState.empty(), true, version);
                    }
                    keyLen = Short.toUnsignedInt(buf.getShort());
                    if (keyLen == 0 || keyLen > 256 || buf.remaining() < keyLen + 10) {
                        return new DecodeResult(PdcState.empty(), true, version);
                    }
                }
                byte[] keyBytes = new byte[keyLen];
                buf.get(keyBytes);
                String key = new String(keyBytes, StandardCharsets.UTF_8);
                int startDay = buf.getInt();
                int maxStep = Byte.toUnsignedInt(buf.get());
                long lastStepEpoch = Integer.toUnsignedLong(buf.getInt());
                boolean completed = (buf.get() & 1) != 0;
                funnels.put(key, new FunnelProgress(startDay, maxStep, lastStepEpoch, completed));
            }
            return new DecodeResult(new PdcState(
                    firstDay, retentionMask, funnels, featureDay, featureMask, econMask,
                    segmentDayMask, profileFlags, totalSessions, totalPlaytimeMins, lastSeenDay, playStreak, tutorialDoneEpoch
            ), false, version);
        } catch (RuntimeException error) {
            return new DecodeResult(PdcState.empty(), true, 0);
        }
    }

    public static byte[] encode(PdcState state) {
        if (state == null) {
            return new byte[0];
        }
        Map<String, FunnelProgress> map = state.funnels();
        int count = Math.min(MAX_FUNNELS, map.size());
        int totalSize = HEADER_V5_BYTES + CRC_BYTES;
        byte[][] encodedKeys = new byte[count][];
        FunnelProgress[] entries = new FunnelProgress[count];
        int idx = 0;
        for (Map.Entry<String, FunnelProgress> entry : map.entrySet()) {
            if (idx >= count) {
                break;
            }
            byte[] keyBytes = entry.getKey().getBytes(StandardCharsets.UTF_8);
            if (keyBytes.length == 0 || keyBytes.length > 96) {
                continue;
            }
            encodedKeys[idx] = keyBytes;
            entries[idx] = entry.getValue();
            totalSize += 1 + keyBytes.length + 10;
            idx++;
        }
        int actualCount = idx;
        ByteBuffer buf = ByteBuffer.allocate(totalSize);
        buf.put(VERSION);
        buf.putInt(state.firstDay());
        buf.put((byte) (state.retentionMask() & 0xFF));
        buf.putShort((short) actualCount);
        buf.putInt(state.featureDay());
        buf.putLong(state.featureMask());
        buf.putLong(state.econMask());
        buf.putShort((short) (state.segmentDayMask() & 0xFFFF));
        buf.putInt(state.profileFlags());
        buf.putShort((short) Math.max(0, Math.min(65535, state.totalSessions())));
        buf.putInt(Math.max(0, state.totalPlaytimeMins()));
        buf.putInt(state.lastSeenDay());
        buf.put((byte) Math.max(0, Math.min(255, state.playStreak())));
        buf.putInt((int) Math.max(0L, state.tutorialDoneEpoch()));
        for (int i = 0; i < actualCount; i++) {
            buf.put((byte) encodedKeys[i].length);
            buf.put(encodedKeys[i]);
            FunnelProgress p = entries[i];
            buf.putInt(p.startDay());
            buf.put((byte) (p.maxStep() & 0xFF));
            buf.putInt((int) p.lastStepEpoch());
            buf.put((byte) (p.completed() ? 1 : 0));
        }
        byte[] raw = buf.array();
        int payloadLen = buf.position();
        long crc = crc32Range(raw, 0, payloadLen);
        buf.putInt((int) crc);
        int finalLen = buf.position();
        if (finalLen == raw.length) {
            return raw;
        }
        byte[] out = new byte[finalLen];
        System.arraycopy(raw, 0, out, 0, finalLen);
        return out;
    }
}
