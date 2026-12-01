package com.swadaya.tv;

import static org.junit.Assert.assertArrayEquals;

import org.junit.Test;

/** The info overlay's pills: each shown or hidden on its own, each in its own slot. */
public class OverlayPillsTest {
    private static final boolean[] ALL_ON = {true, true, true};

    @Test
    public void defaultsAreSpeedLeftUptimeCentreClockRight() {
        assertArrayEquals(new int[] {OverlayPills.SPEED, OverlayPills.UPTIME, OverlayPills.CLOCK},
                OverlayPills.resolve(ALL_ON, new int[] {0, 1, 2}));
    }

    @Test
    public void aSwitchedOffPillLeavesItsSlotEmpty() {
        assertArrayEquals(new int[] {-1, OverlayPills.UPTIME, OverlayPills.CLOCK},
                OverlayPills.resolve(new boolean[] {false, true, true}, new int[] {0, 1, 2}));
        assertArrayEquals(new int[] {-1, -1, -1},
                OverlayPills.resolve(new boolean[] {false, false, false}, new int[] {0, 1, 2}));
    }

    @Test
    public void pillsFollowTheirChosenSlots() {
        assertArrayEquals(new int[] {OverlayPills.CLOCK, OverlayPills.UPTIME, OverlayPills.SPEED},
                OverlayPills.resolve(ALL_ON, new int[] {2, 1, 0}));
    }

    @Test
    public void aContestedSlotGoesToTheEarlierPill() {
        // Speed and uptime both claim the centre: speed (earlier) shows, uptime stays hidden.
        assertArrayEquals(new int[] {-1, OverlayPills.SPEED, OverlayPills.CLOCK},
                OverlayPills.resolve(ALL_ON, new int[] {1, 1, 2}));
    }

    @Test
    public void movingAPillOntoAnotherSwapsThem() {
        assertArrayEquals(new int[] {2, 1, 0},
                OverlayPills.swapped(new int[] {0, 1, 2}, OverlayPills.SPEED, 2));
        assertArrayEquals(new int[] {2, 1, 0},
                OverlayPills.swapped(new int[] {0, 1, 2}, OverlayPills.CLOCK, 0));
        assertArrayEquals(new int[] {1, 0, 2},
                OverlayPills.swapped(new int[] {0, 1, 2}, OverlayPills.UPTIME, 0));
    }

    @Test
    public void movingAPillToItsOwnSlotChangesNothing() {
        assertArrayEquals(new int[] {0, 1, 2},
                OverlayPills.swapped(new int[] {0, 1, 2}, OverlayPills.UPTIME, 1));
    }
}
