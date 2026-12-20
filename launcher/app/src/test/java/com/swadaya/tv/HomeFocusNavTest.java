package com.swadaya.tv;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** Verifies 2D spatial D-pad routing across the two Home card columns, Now Playing, dock, and grid. */
public class HomeFocusNavTest {
    private static final List<Integer> ALL_CARDS = Arrays.asList(
            HomeFocusNav.CARD_PRAYER,
            HomeFocusNav.CARD_WEATHER,
            HomeFocusNav.CARD_SOCCER,
            HomeFocusNav.CARD_SYSTEM,
            HomeFocusNav.CARD_DAILY);

    @Test
    public void leftRightCrossesBetweenLeftAndRightCardColumns() {
        // Prayer (top-left, idx 0) -> Right -> System (top-right, idx 3)
        HomeFocusNav.Target t1 = HomeFocusNav.sideFromCard(0, 1, ALL_CARDS, false, 2);
        assertNotNull(t1);
        assertEquals(HomeFocusNav.CARD, t1.section);
        assertEquals(3, t1.index);

        // System (top-right, idx 3) -> Left -> Prayer (top-left, idx 0)
        HomeFocusNav.Target t2 = HomeFocusNav.sideFromCard(3, -1, ALL_CARDS, false, 2);
        assertNotNull(t2);
        assertEquals(HomeFocusNav.CARD, t2.section);
        assertEquals(0, t2.index);

        // Weather (mid-left, idx 1) -> Right with Now Playing active -> NOW (focusTarget 2)
        List<Integer> cardsWhilePlaying = Arrays.asList(
                HomeFocusNav.CARD_PRAYER, HomeFocusNav.CARD_WEATHER,
                HomeFocusNav.CARD_SOCCER, HomeFocusNav.CARD_SYSTEM);
        HomeFocusNav.Target t3 = HomeFocusNav.sideFromCard(1, 1, cardsWhilePlaying, true, 2);
        assertNotNull(t3);
        assertEquals(HomeFocusNav.NOW, t3.section);
        assertEquals(2, t3.index);

        // Prayer (left column) -> Left -> stops at screen edge (null)
        assertNull(HomeFocusNav.sideFromCard(0, -1, ALL_CARDS, false, 2));
    }

    @Test
    public void upFromTopOfRightColumnReachesTopBarDirectly() {
        // System card is idx 3 (top of right column): UP must go directly to TOP, not Soccer (idx 2).
        HomeFocusNav.Target up = HomeFocusNav.upFromCard(3, ALL_CARDS, false, 2, 3);
        assertEquals(HomeFocusNav.TOP, up.section);
        assertEquals(3, up.index);

        // Daily card is idx 4 (under System): UP goes to System (idx 3).
        HomeFocusNav.Target upDaily = HomeFocusNav.upFromCard(4, ALL_CARDS, false, 2, 3);
        assertEquals(HomeFocusNav.CARD, upDaily.section);
        assertEquals(3, upDaily.index);
    }

    @Test
    public void downFromBottomOfLeftColumnGoesToDockOrGridInsteadOfRightColumn() {
        // Soccer is idx 2 (bottom of left column): DOWN goes to DOCK when dock has apps.
        HomeFocusNav.Target toDock = HomeFocusNav.downFromCard(2, ALL_CARDS, false, 2, 4, 1, 20);
        assertNotNull(toDock);
        assertEquals(HomeFocusNav.DOCK, toDock.section);
        assertEquals(1, toDock.index);

        // Fresh install (empty dock): DOWN from Soccer goes straight to GRID(0).
        HomeFocusNav.Target toGrid = HomeFocusNav.downFromCard(2, ALL_CARDS, false, 2, 0, 0, 20);
        assertNotNull(toGrid);
        assertEquals(HomeFocusNav.GRID, toGrid.section);
        assertEquals(0, toGrid.index);
    }

    @Test
    public void nowPlayingNeverTrapsFocusWhenDockAndCardsAreEmpty() {
        // Empty dock + all cards hidden + Now Playing shown:
        // TOP -> DOWN -> NOW -> DOWN -> GRID(0) (previously trapped on NOW!).
        HomeFocusNav.Target fromTop = HomeFocusNav.downFromTop(
                3, Collections.emptyList(), true, 2, 0, 0, 15);
        assertNotNull(fromTop);
        assertEquals(HomeFocusNav.NOW, fromTop.section);
        assertEquals(2, fromTop.index);

        HomeFocusNav.Target fromNowDown = HomeFocusNav.downFromNow(0, 0, 15);
        assertNotNull(fromNowDown);
        assertEquals(HomeFocusNav.GRID, fromNowDown.section);
        assertEquals(0, fromNowDown.index);

        HomeFocusNav.Target fromNowUp = HomeFocusNav.upFromNow(Collections.emptyList(), 3);
        assertEquals(HomeFocusNav.TOP, fromNowUp.section);
        assertEquals(3, fromNowUp.index);
    }

    @Test
    public void nowPlayingLeftEdgeCrossesToLeftColumn() {
        List<Integer> cardsWhilePlaying = Arrays.asList(
                HomeFocusNav.CARD_PRAYER, HomeFocusNav.CARD_WEATHER, HomeFocusNav.CARD_SYSTEM);
        HomeFocusNav.Target left = HomeFocusNav.leftFromNowEdge(cardsWhilePlaying, 2);
        assertNotNull(left);
        assertEquals(HomeFocusNav.CARD, left.section);
        assertEquals(1, left.index); // Weather sits opposite Now Playing (row 1)
    }
}
