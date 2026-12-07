package com.ledat.funnel.core;

import com.ledat.funnel.core.PlayerSnapshotCodec.RecentQuit;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PlayerSnapshotCodecTest {

    @Test
    void appendsNewestQuitsCapsAtThreeEntriesAndBoundsLength() {
        String s = "";
        s = PlayerSnapshotCodec.appendRecentQuit(s, new RecentQuit(1000L, 95, 4, "world_1", "death_loop_pve"));
        s = PlayerSnapshotCodec.appendRecentQuit(s, new RecentQuit(2000L, 210, 3, "pvp_arena", "quit_pvp"));
        s = PlayerSnapshotCodec.appendRecentQuit(s, new RecentQuit(3000L, 45, 2, "spawn", "high_ping"));
        s = PlayerSnapshotCodec.appendRecentQuit(s, new RecentQuit(4000L, 620, 0, "world_2", "normal|exit;clean"));

        assertTrue(s.length() <= PlayerSnapshotCodec.MAX_RECENT_QUITS_LEN);
        List<RecentQuit> parsed = PlayerSnapshotCodec.parseRecentQuits(s);
        assertEquals(3, parsed.size());
        assertEquals(4000L, parsed.get(0).epochSec());
        assertEquals("normal/exit,clean", parsed.get(0).context());
        assertEquals(3000L, parsed.get(1).epochSec());
        assertEquals(2000L, parsed.get(2).epochSec());
    }
}
