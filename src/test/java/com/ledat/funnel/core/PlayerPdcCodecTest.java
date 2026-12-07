package com.ledat.funnel.core;

import com.ledat.funnel.core.PlayerPdcCodec.DecodeResult;
import com.ledat.funnel.core.PlayerPdcCodec.FunnelProgress;
import com.ledat.funnel.core.PlayerPdcCodec.PdcState;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PlayerPdcCodecTest {

    @Test
    void roundTripEncodesAndDecodesCleanly() {
        Map<String, FunnelProgress> funnels = new LinkedHashMap<>();
        funnels.put("survival_onboard", new FunnelProgress(20791, 3, 1_796_000_000L, false));
        funnels.put("tt_intro", new FunnelProgress(20790, 5, 1_796_000_500L, true));

        PdcState input = new PdcState(20790, 0b0000_0111, funnels, 20791, 0b10101L, 0b110011L);
        byte[] bytes = PlayerPdcCodec.encode(input);
        DecodeResult result = PlayerPdcCodec.decode(bytes);

        assertFalse(result.corrupted());
        assertEquals(20790, result.state().firstDay());
        assertEquals(0b0000_0111, result.state().retentionMask());
        assertEquals(20791, result.state().featureDay());
        assertEquals(0b10101L, result.state().featureMask());
        assertEquals(0b110011L, result.state().econMask());
        assertEquals(2, result.state().funnels().size());
        assertEquals(3, result.state().funnels().get("survival_onboard").maxStep());
        assertFalse(result.state().funnels().get("survival_onboard").completed());
        assertTrue(result.state().funnels().get("tt_intro").completed());
    }

    @Test
    void decodesLegacyVersion1BytesBackwardCompatibly() {
        java.nio.ByteBuffer v1 = java.nio.ByteBuffer.allocate(12);
        v1.put((byte) 1);
        v1.putInt(20780);
        v1.put((byte) 0b11);
        v1.putShort((short) 0);
        v1.putInt(0);
        DecodeResult result = PlayerPdcCodec.decode(v1.array());

        assertFalse(result.corrupted());
        assertEquals(20780, result.state().firstDay());
        assertEquals(0b11, result.state().retentionMask());
        assertEquals(0, result.state().featureDay());
        assertEquals(0L, result.state().featureMask());
        assertEquals(0L, result.state().econMask());
    }

    @Test
    void decodesVersion2BytesBackwardCompatibly() {
        java.nio.ByteBuffer v2 = java.nio.ByteBuffer.allocate(20);
        v2.put((byte) 2);
        v2.putInt(20785);
        v2.put((byte) 0b101);
        v2.putShort((short) 0);
        v2.putInt(20789);
        v2.putLong(0x0FL);
        DecodeResult result = PlayerPdcCodec.decode(v2.array());

        assertFalse(result.corrupted());
        assertEquals(20785, result.state().firstDay());
        assertEquals(0b101, result.state().retentionMask());
        assertEquals(20789, result.state().featureDay());
        assertEquals(0x0FL, result.state().featureMask());
        assertEquals(0L, result.state().econMask());
    }

    @Test
    void legacyVeteranSentinelRoundTrips() {
        PdcState veteran = PdcState.empty().withRetention(PlayerPdcCodec.LEGACY_VETERAN_DAY, 0);
        DecodeResult result = PlayerPdcCodec.decode(PlayerPdcCodec.encode(veteran));
        assertFalse(result.corrupted());
        assertTrue(result.state().isLegacyVeteran());
        assertFalse(result.state().isNewPlayerRecorded());
    }

    @Test
    void corruptedOrTruncatedBytesResetSafely() {
        DecodeResult empty = PlayerPdcCodec.decode(null);
        assertFalse(empty.corrupted());
        assertEquals(0, empty.state().firstDay());

        DecodeResult truncated = PlayerPdcCodec.decode(new byte[]{1, 2, 3});
        assertTrue(truncated.corrupted());
        assertTrue(truncated.state().funnels().isEmpty());

        DecodeResult wrongVersion = PlayerPdcCodec.decode(new byte[]{99, 0, 0, 0, 1, 0, 0, 0, 0, 0, 0, 0});
        assertTrue(wrongVersion.corrupted());
    }

    @Test
    void enforcesMax64FunnelsCap() {
        PdcState state = new PdcState(20790, 1, Map.of());
        for (int i = 0; i < 70; i++) {
            state = state.withFunnel("f_" + i, new FunnelProgress(20790, 2, 1000L + i, i % 2 == 0));
        }
        assertEquals(PlayerPdcCodec.MAX_FUNNELS, state.funnels().size());
    }

    @Test
    void v5RoundTripsCrossSessionMetricsAndDetectsBitFlipCorruption() {
        Map<String, FunnelProgress> funnels = new LinkedHashMap<>();
        funnels.put("onboarding", new FunnelProgress(20790, 6, 1_796_010_000L, true));
        int flags = PlayerPdcCodec.BIT_BEDROCK
                | PlayerPdcCodec.BIT_TUTORIAL_DONE
                | PlayerPdcCodec.BIT_DUNGEON_PLAYER
                | PlayerPdcCodec.BIT_PVP_PLAYER
                | PlayerPdcCodec.BIT_VIP_RANK;

        PdcState input = new PdcState(
                20790, 0b0000_1111, funnels, 20797, 0xABCDEFL, 0x12345L, 0b1011, flags,
                42, 315, 20797, 7, 1_796_010_000L
        );
        byte[] encoded = PlayerPdcCodec.encode(input);
        DecodeResult result = PlayerPdcCodec.decode(encoded);

        assertFalse(result.corrupted());
        assertEquals(PlayerPdcCodec.VERSION, result.sourceVersion());
        assertEquals(42, result.state().totalSessions());
        assertEquals(315, result.state().totalPlaytimeMins());
        assertEquals(20797, result.state().lastSeenDay());
        assertEquals(7, result.state().playStreak());
        assertEquals(1_796_010_000L, result.state().tutorialDoneEpoch());
        assertEquals(flags, result.state().profileFlags());
        assertEquals(0b1011, result.state().segmentDayMask());
        assertEquals(1, result.state().funnels().size());

        // Corrupt a single payload byte and ensure CRC-32 catches it
        byte[] tampered = encoded.clone();
        tampered[12] ^= 0x01;
        DecodeResult corrupted = PlayerPdcCodec.decode(tampered);
        assertTrue(corrupted.corrupted());
        assertTrue(corrupted.state().funnels().isEmpty());
    }

    @Test
    void decodesLegacyVersion4BytesBackwardCompatibly() {
        byte[] key = "tt_intro".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        java.nio.ByteBuffer v4 = java.nio.ByteBuffer.allocate(34 + 2 + key.length + 10);
        v4.put((byte) 4);
        v4.putInt(20780);
        v4.put((byte) 0b111);
        v4.putShort((short) 1);
        v4.putInt(20790);
        v4.putLong(0x0FFL);
        v4.putLong(0x011L);
        v4.putShort((short) 5);
        v4.putInt(PlayerPdcCodec.BIT_PAYER | PlayerPdcCodec.BIT_DISCORD_LINKED);
        v4.putShort((short) key.length);
        v4.put(key);
        v4.putInt(20780);
        v4.put((byte) 4);
        v4.putInt(1_796_000_000);
        v4.put((byte) 1);

        DecodeResult res = PlayerPdcCodec.decode(v4.array());
        assertFalse(res.corrupted());
        assertEquals(PlayerPdcCodec.VERSION_4, res.sourceVersion());
        assertEquals(20780, res.state().firstDay());
        assertEquals(PlayerPdcCodec.BIT_PAYER | PlayerPdcCodec.BIT_DISCORD_LINKED, res.state().profileFlags());
        assertEquals(0, res.state().totalSessions());
        assertEquals(0, res.state().playStreak());
        assertTrue(res.state().funnels().get("tt_intro").completed());
    }
}
