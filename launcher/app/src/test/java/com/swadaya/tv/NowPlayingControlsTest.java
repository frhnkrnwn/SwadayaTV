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
}
