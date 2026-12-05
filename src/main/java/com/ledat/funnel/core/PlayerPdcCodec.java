package com.ledat.funnel.core;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Compact binary codec for storing player retention, onboarding funnel progress,
 * and daily feature-dedup bitmask inside Paper PDC.
 *
 * <p>Layout (version 1):
 * {@code [1B version=1][4B firstDay][1B retentionMask][2B funnelCount][4B reserved=0]}
 * </p>
 * <p>Layout (version 2):
 * {@code [1B version=2][4B firstDay][1B retentionMask][2B funnelCount][4B featureDay][8B featureMask]}
 * followed by {@code funnelCount} entries:
 * {@code [2B keyLen][keyLen UTF-8 bytes][4B startDay][1B maxStep][4B lastStepEpoch][1B flags]}.
 * </p>
 */
public final class PlayerPdcCodec {

    public static final byte VERSION_1 = 1;
    public static final byte VERSION = 2;
    public static final int LEGACY_VETERAN_DAY = -1;
    public static final int MAX_FUNNELS = 64;
    private static final int HEADER_V1_BYTES = 12;
    private static final int HEADER_V2_BYTES = 20;

    private PlayerPdcCodec() {
    }

    public record FunnelProgress(int startDay, int maxStep, long lastStepEpoch, boolean completed) {
    }

    public record PdcState(
            int firstDay,
            int retentionMask,
            Map<String, FunnelProgress> funnels,
            int featureDay,
            long featureMask
    ) {
        public PdcState(int firstDay, int retentionMask, Map<String, FunnelProgress> funnels) {
            this(firstDay, retentionMask, funnels, 0, 0L);
        }

        public PdcState {
            funnels = funnels == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(funnels));
        }

        public static PdcState empty() {
            return new PdcState(0, 0, Map.of(), 0, 0L);
        }

        public boolean isLegacyVeteran() {
            return firstDay == LEGACY_VETERAN_DAY;
        }

        public boolean isNewPlayerRecorded() {
            return firstDay > 0;
        }

        public PdcState withRetention(int newFirstDay, int newMask) {
            return new PdcState(newFirstDay, newMask, funnels, featureDay, featureMask);
        }

        public PdcState withFeatureMask(int newFeatureDay, long newFeatureMask) {
            return new PdcState(firstDay, retentionMask, funnels, newFeatureDay, newFeatureMask);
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
            return new PdcState(firstDay, retentionMask, copy, featureDay, featureMask);
        }
    }

    public record DecodeResult(PdcState state, boolean corrupted) {
    }

    public static DecodeResult decode(byte[] bytes) {
        if (bytes == null || bytes.length == 0) {
            return new DecodeResult(PdcState.empty(), false);
        }
        if (bytes.length < HEADER_V1_BYTES) {
            return new DecodeResult(PdcState.empty(), true);
        }
        try {
            ByteBuffer buf = ByteBuffer.wrap(bytes);
            byte version = buf.get();
            if (version != VERSION_1 && version != VERSION) {
                return new DecodeResult(PdcState.empty(), true);
            }
            if (version == VERSION && bytes.length < HEADER_V2_BYTES) {
                return new DecodeResult(PdcState.empty(), true);
            }
            int firstDay = buf.getInt();
            int retentionMask = Byte.toUnsignedInt(buf.get());
            int count = Short.toUnsignedInt(buf.getShort());
            int featureDay = 0;
            long featureMask = 0L;
            if (version == VERSION_1) {
                buf.getInt(); // reserved in v1
            } else {
                featureDay = buf.getInt();
                featureMask = buf.getLong();
            }
            if (count > MAX_FUNNELS) {
                return new DecodeResult(PdcState.empty(), true);
            }
            LinkedHashMap<String, FunnelProgress> funnels = new LinkedHashMap<>(count);
            for (int i = 0; i < count; i++) {
                if (buf.remaining() < 2) {
                    return new DecodeResult(PdcState.empty(), true);
                }
                int keyLen = Short.toUnsignedInt(buf.getShort());
                if (keyLen == 0 || keyLen > 256 || buf.remaining() < keyLen + 10) {
                    return new DecodeResult(PdcState.empty(), true);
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
            return new DecodeResult(new PdcState(firstDay, retentionMask, funnels, featureDay, featureMask), false);
        } catch (RuntimeException error) {
            return new DecodeResult(PdcState.empty(), true);
        }
    }

    public static byte[] encode(PdcState state) {
        if (state == null) {
            return new byte[0];
        }
        Map<String, FunnelProgress> map = state.funnels();
        int count = Math.min(MAX_FUNNELS, map.size());
        int totalSize = HEADER_V2_BYTES;
        byte[][] encodedKeys = new byte[count][];
        FunnelProgress[] entries = new FunnelProgress[count];
        int idx = 0;
        for (Map.Entry<String, FunnelProgress> entry : map.entrySet()) {
            if (idx >= count) {
                break;
            }
            byte[] keyBytes = entry.getKey().getBytes(StandardCharsets.UTF_8);
            if (keyBytes.length == 0 || keyBytes.length > 256) {
                continue;
            }
            encodedKeys[idx] = keyBytes;
            entries[idx] = entry.getValue();
            totalSize += 2 + keyBytes.length + 10;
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
        for (int i = 0; i < actualCount; i++) {
            buf.putShort((short) encodedKeys[i].length);
            buf.put(encodedKeys[i]);
            FunnelProgress p = entries[i];
            buf.putInt(p.startDay());
            buf.put((byte) (p.maxStep() & 0xFF));
            buf.putInt((int) p.lastStepEpoch());
            buf.put((byte) (p.completed() ? 1 : 0));
        }
        byte[] out = new byte[buf.position()];
        buf.flip();
        buf.get(out);
        return out;
    }
}
