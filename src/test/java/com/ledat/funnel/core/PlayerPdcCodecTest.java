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

        PdcState input = new PdcState(20790, 0b0000_0111, funnels, 20791, 0b10101L);
        byte[] bytes = PlayerPdcCodec.encode(input);
        DecodeResult result = PlayerPdcCodec.decode(bytes);

        assertFalse(result.corrupted());
        assertEquals(20790, result.state().firstDay());
        assertEquals(0b0000_0111, result.state().retentionMask());
        assertEquals(20791, result.state().featureDay());
        assertEquals(0b10101L, result.state().featureMask());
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
}
