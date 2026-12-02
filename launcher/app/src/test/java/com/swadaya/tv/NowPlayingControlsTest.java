package com.swadaya.tv;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class NowPlayingControlsTest {
    private static final long ALL_TRANSPORT = NowPlayingControls.ACTION_PLAY
            | NowPlayingControls.ACTION_PAUSE | NowPlayingControls.ACTION_SKIP_TO_PREVIOUS
            | NowPlayingControls.ACTION_SKIP_TO_NEXT;

    @Test
    public void noActionsDeclaredKeepsTransportAvailable() {
        NowPlayingControls.State s = NowPlayingControls.evaluate(0, false,
                NowPlayingControls.NOT_REPORTED, NowPlayingControls.NOT_REPORTED);
        assertTrue(s.playPause.enabled);
        assertTrue(s.prev.enabled);
        assertTrue(s.next.enabled);
    }

    @Test
    public void declaredActionsAreTakenAtTheirWord() {
        long playOnly = NowPlayingControls.ACTION_PLAY | NowPlayingControls.ACTION_PAUSE;
        NowPlayingControls.State s = NowPlayingControls.evaluate(playOnly, false,
                NowPlayingControls.NOT_REPORTED, NowPlayingControls.NOT_REPORTED);
        assertTrue(s.playPause.enabled);
        assertFalse(s.prev.enabled);
        assertFalse(s.next.enabled);
    }

    @Test
    public void playPauseBitAloneEnablesPlayPause() {
        NowPlayingControls.State s = NowPlayingControls.evaluate(
                NowPlayingControls.ACTION_PLAY_PAUSE, false,
                NowPlayingControls.NOT_REPORTED, NowPlayingControls.NOT_REPORTED);
        assertTrue(s.playPause.enabled);
    }

    @Test
    public void modesHiddenWithoutHelper() {
        // Even with real modes supplied, the dumpsys path cannot set them: no dead buttons.
        NowPlayingControls.State s = NowPlayingControls.evaluate(ALL_TRANSPORT, false,
                NowPlayingControls.SHUFFLE_ALL, NowPlayingControls.REPEAT_ONE);
        assertFalse(s.shuffle.visible);
        assertFalse(s.repeat.visible);
    }

    @Test
    public void modesHiddenWhenNotReportedOrInvalid() {
        NowPlayingControls.State s = NowPlayingControls.evaluate(ALL_TRANSPORT, true,
                NowPlayingControls.NOT_REPORTED, NowPlayingControls.NOT_REPORTED);
        assertFalse(s.shuffle.visible);
        assertFalse(s.repeat.visible);
        NowPlayingControls.State invalid = NowPlayingControls.evaluate(ALL_TRANSPORT, true, -1, -1);
        assertFalse(invalid.shuffle.visible);
        assertFalse(invalid.repeat.visible);
    }

    @Test
    public void modesVisibleAndActiveWithHelper() {
        NowPlayingControls.State off = NowPlayingControls.evaluate(ALL_TRANSPORT, true,
                NowPlayingControls.SHUFFLE_NONE, NowPlayingControls.REPEAT_NONE);
        assertTrue(off.shuffle.visible && off.shuffle.enabled && !off.shuffle.active);
        assertTrue(off.repeat.visible && off.repeat.enabled && !off.repeat.active);

        NowPlayingControls.State on = NowPlayingControls.evaluate(ALL_TRANSPORT, true,
                NowPlayingControls.SHUFFLE_ALL, NowPlayingControls.REPEAT_ONE);
        assertTrue(on.shuffle.active);
        assertTrue(on.repeat.active);

        NowPlayingControls.State group = NowPlayingControls.evaluate(ALL_TRANSPORT, true,
                NowPlayingControls.SHUFFLE_GROUP, NowPlayingControls.REPEAT_GROUP);
        assertTrue(group.shuffle.active);
        assertTrue(group.repeat.active);
    }

    @Test
    public void shufflePressToggles() {
        assertEquals(NowPlayingControls.SHUFFLE_ALL,
                NowPlayingControls.nextShuffle(NowPlayingControls.SHUFFLE_NONE));
        assertEquals(NowPlayingControls.SHUFFLE_NONE,
                NowPlayingControls.nextShuffle(NowPlayingControls.SHUFFLE_ALL));
        assertEquals(NowPlayingControls.SHUFFLE_NONE,
                NowPlayingControls.nextShuffle(NowPlayingControls.SHUFFLE_GROUP));
    }

    @Test
    public void repeatPressCyclesOffAllOneOff() {
        assertEquals(NowPlayingControls.REPEAT_ALL,
                NowPlayingControls.nextRepeat(NowPlayingControls.REPEAT_NONE));
        assertEquals(NowPlayingControls.REPEAT_ONE,
                NowPlayingControls.nextRepeat(NowPlayingControls.REPEAT_ALL));
        assertEquals(NowPlayingControls.REPEAT_NONE,
                NowPlayingControls.nextRepeat(NowPlayingControls.REPEAT_ONE));
        assertEquals(NowPlayingControls.REPEAT_NONE,
                NowPlayingControls.nextRepeat(NowPlayingControls.REPEAT_GROUP));
    }

    @Test
    public void positionAdvancesWhilePlaying() {
        // Reported 10 s at t=1000; two seconds of playback later it stands at 12 s.
        assertEquals(12_000,
                NowPlayingControls.positionAt(10_000, 1_000, 1f, true, 3_000, 60_000));
    }

    @Test
    public void positionScalesWithPlaybackSpeed() {
        assertEquals(14_000,
                NowPlayingControls.positionAt(10_000, 1_000, 2f, true, 3_000, 60_000));
        assertEquals(11_000,
                NowPlayingControls.positionAt(10_000, 1_000, 0.5f, true, 3_000, 60_000));
        // Speed 0 (some sessions report it while buffering) never moves the position.
        assertEquals(10_000,
                NowPlayingControls.positionAt(10_000, 1_000, 0f, true, 9_000, 60_000));
    }

    @Test
    public void positionFrozenWhenNotPlaying() {
        // Paused or ended: the reported position is the final one, however late it is drawn.
        assertEquals(10_000,
                NowPlayingControls.positionAt(10_000, 1_000, 1f, false, 99_000, 60_000));
    }

    @Test
    public void positionNeedsAReportTimeToAdvance() {
        // No report time (0), or a clock reading from before the report: never advance.
        assertEquals(10_000,
                NowPlayingControls.positionAt(10_000, 0, 1f, true, 99_000, 60_000));
        assertEquals(10_000,
                NowPlayingControls.positionAt(10_000, 5_000, 1f, true, 3_000, 60_000));
    }

    @Test
    public void positionClampsToTheTrack() {
        // Playback running past the end pins to the duration, not beyond it.
        assertEquals(60_000,
                NowPlayingControls.positionAt(59_000, 1_000, 1f, true, 9_000, 60_000));
        // An unknown position (-1) shows as the start.
        assertEquals(0, NowPlayingControls.positionAt(-1, 1_000, 1f, false, 3_000, 60_000));
        // Unknown duration (live streams report 0): no top clamp.
        assertEquals(3_600_000,
                NowPlayingControls.positionAt(3_599_000, 1_000, 1f, true, 2_000, 0));
    }

    @Test
    public void fractionOfKnownAndUnknownDurations() {
        assertEquals(0f, NowPlayingControls.fraction(0, 60_000), 0.001f);
        assertEquals(0.5f, NowPlayingControls.fraction(30_000, 60_000), 0.001f);
        assertEquals(1f, NowPlayingControls.fraction(60_000, 60_000), 0.001f);
        assertEquals(1f, NowPlayingControls.fraction(90_000, 60_000), 0.001f);
        assertEquals(0f, NowPlayingControls.fraction(30_000, 0), 0.001f);
        assertEquals(0f, NowPlayingControls.fraction(30_000, -1), 0.001f);
    }

    @Test
    public void clockWritesPositionsAsMss() {
        assertEquals("0:00", NowPlayingControls.clock(0));
        assertEquals("0:59", NowPlayingControls.clock(59_000));
        assertEquals("1:01", NowPlayingControls.clock(61_000));
        assertEquals("10:00", NowPlayingControls.clock(600_000));
        assertEquals("1:00:00", NowPlayingControls.clock(3_600_000));
        assertEquals("1:01:01", NowPlayingControls.clock(3_661_000));
    }
}
