package com.swadaya.tv;

import java.util.ArrayList;
import java.util.List;

/**
 * Pure 2D spatial D-pad routing for the Home screen's middle band (two card columns + Now Playing)
 * and its entries from the top bar, dock, and app grid. Kept free of Android Context/View so every
 * transition and empty-dock edge case is deterministic and unit-tested.
 *
 * <p>Visual layout on Home:
 * <ul>
 *   <li>Left column (top to bottom): {@code CARD_PRAYER}, {@code CARD_WEATHER}, {@code CARD_SOCCER}</li>
 *   <li>Right column (top to bottom): {@code CARD_SYSTEM}, then {@code NOW} (when playing) or {@code CARD_DAILY}</li>
 * </ul>
 */
final class HomeFocusNav {
    // Sections (matching MainActivity constants).
    static final int TOP = 0, DOCK = 1, GRID = 2, NOW = 4, CARD = 7;

    // Card IDs (matching MainActivity constants).
    static final int CARD_PRAYER = 0, CARD_WEATHER = 1, CARD_SOCCER = 2, CARD_SYSTEM = 3, CARD_DAILY = 4;

    // Negative slot sentinel representing the Now Playing card in the right column.
    private static final int SLOT_NOW = -2;

    static final class Target {
        final int section;
        final int index;

        Target(int section, int index) {
            this.section = section;
            this.index = index;
        }
    }

    private HomeFocusNav() {}

    private static List<Integer> leftSlots(List<Integer> visibleCards) {
        List<Integer> out = new ArrayList<>(3);
        for (int c : visibleCards) {
            if (c == CARD_PRAYER || c == CARD_WEATHER || c == CARD_SOCCER) out.add(c);
        }
        return out;
    }

    private static List<Integer> rightSlots(List<Integer> visibleCards, boolean nowShown) {
        List<Integer> out = new ArrayList<>(2);
        for (int c : visibleCards) {
            if (c == CARD_SYSTEM) out.add(c);
        }
        if (nowShown) {
            out.add(SLOT_NOW);
        } else {
            for (int c : visibleCards) {
                if (c == CARD_DAILY) out.add(c);
            }
        }
        return out;
    }

    private static Target toTarget(int slot, List<Integer> visibleCards, int nowFocusTarget) {
        if (slot == SLOT_NOW) return new Target(NOW, nowFocusTarget);
        int idx = visibleCards.indexOf(slot);
        return idx >= 0 ? new Target(CARD, idx) : null;
    }

    private static Target belowMiddle(int dockSize, int dockIdx, int appCount) {
        if (dockSize > 0) return new Target(DOCK, clamp(dockIdx, dockSize));
        if (appCount > 0) return new Target(GRID, 0);
        return null;
    }

    /** Pressing DOWN from the top bar pills (0..1 favour left/right naturally; 2..3 sit over right column). */
    static Target downFromTop(int topIdx, List<Integer> visibleCards, boolean nowShown,
                              int nowFocusTarget, int dockSize, int dockIdx, int appCount) {
        List<Integer> left = leftSlots(visibleCards);
        List<Integer> right = rightSlots(visibleCards, nowShown);
        if (topIdx >= 1 && !right.isEmpty()) {
            return toTarget(right.get(0), visibleCards, nowFocusTarget);
        }
        if (!left.isEmpty()) return toTarget(left.get(0), visibleCards, nowFocusTarget);
        if (!right.isEmpty()) return toTarget(right.get(0), visibleCards, nowFocusTarget);
        return belowMiddle(dockSize, dockIdx, appCount);
    }

    /** Pressing UP from the dock (or from the grid's top row when the dock is empty). */
    static Target upFromBottom(int colHint, int cols, List<Integer> visibleCards, boolean nowShown,
                               int nowFocusTarget, int topIdx) {
        List<Integer> left = leftSlots(visibleCards);
        List<Integer> right = rightSlots(visibleCards, nowShown);
        boolean preferRight = cols > 0 && colHint >= (cols + 1) / 2;
        if (preferRight && !right.isEmpty()) {
            return toTarget(right.get(right.size() - 1), visibleCards, nowFocusTarget);
        }
        if (!preferRight && !left.isEmpty()) {
            return toTarget(left.get(left.size() - 1), visibleCards, nowFocusTarget);
        }
        if (!right.isEmpty()) return toTarget(right.get(right.size() - 1), visibleCards, nowFocusTarget);
        if (!left.isEmpty()) return toTarget(left.get(left.size() - 1), visibleCards, nowFocusTarget);
        return new Target(TOP, topIdx);
    }

    /** Pressing UP while a home card is focused: stays in its visual column, or exits to TOP. */
    static Target upFromCard(int cardIdx, List<Integer> visibleCards, boolean nowShown,
                             int nowFocusTarget, int topIdx) {
        if (visibleCards.isEmpty()) return new Target(TOP, topIdx);
        int card = visibleCards.get(clamp(cardIdx, visibleCards.size()));
        List<Integer> left = leftSlots(visibleCards);
        int li = left.indexOf(card);
        if (li >= 0) {
            return li > 0 ? toTarget(left.get(li - 1), visibleCards, nowFocusTarget)
                    : new Target(TOP, topIdx);
        }
        List<Integer> right = rightSlots(visibleCards, nowShown);
        int ri = right.indexOf(card);
        if (ri > 0) return toTarget(right.get(ri - 1), visibleCards, nowFocusTarget);
        return new Target(TOP, topIdx);
    }

    /** Pressing DOWN while a home card is focused: stays in its visual column, or exits to DOCK/GRID. */
    static Target downFromCard(int cardIdx, List<Integer> visibleCards, boolean nowShown,
                               int nowFocusTarget, int dockSize, int dockIdx, int appCount) {
        if (visibleCards.isEmpty()) return belowMiddle(dockSize, dockIdx, appCount);
        int card = visibleCards.get(clamp(cardIdx, visibleCards.size()));
        List<Integer> left = leftSlots(visibleCards);
        int li = left.indexOf(card);
        if (li >= 0) {
            if (li < left.size() - 1) return toTarget(left.get(li + 1), visibleCards, nowFocusTarget);
            return belowMiddle(dockSize, dockIdx, appCount);
        }
        List<Integer> right = rightSlots(visibleCards, nowShown);
        int ri = right.indexOf(card);
        if (ri >= 0 && ri < right.size() - 1) {
            return toTarget(right.get(ri + 1), visibleCards, nowFocusTarget);
        }
        return belowMiddle(dockSize, dockIdx, appCount);
    }

    /** Pressing LEFT (-1) or RIGHT (+1) while a home card is focused: crosses between columns. */
    static Target sideFromCard(int cardIdx, int dir, List<Integer> visibleCards,
                               boolean nowShown, int nowFocusTarget) {
        if (visibleCards.isEmpty()) return null;
        int card = visibleCards.get(clamp(cardIdx, visibleCards.size()));
        List<Integer> left = leftSlots(visibleCards);
        List<Integer> right = rightSlots(visibleCards, nowShown);
        int li = left.indexOf(card);
        if (li >= 0) {
            if (dir > 0 && !right.isEmpty()) {
                return toTarget(right.get(Math.min(li, right.size() - 1)), visibleCards, nowFocusTarget);
            }
            return null;
        }
        int ri = right.indexOf(card);
        if (ri >= 0 && dir < 0 && !left.isEmpty()) {
            return toTarget(left.get(Math.min(ri, left.size() - 1)), visibleCards, nowFocusTarget);
        }
        return null;
    }

    /** Pressing UP while Now Playing transport controls have focus. */
    static Target upFromNow(List<Integer> visibleCards, int topIdx) {
        if (visibleCards.contains(CARD_SYSTEM)) {
            return new Target(CARD, visibleCards.indexOf(CARD_SYSTEM));
        }
        return new Target(TOP, topIdx);
    }

    /** Pressing DOWN while Now Playing transport controls have focus (never traps when dock is empty). */
    static Target downFromNow(int dockSize, int dockIdx, int appCount) {
        return belowMiddle(dockSize, dockIdx, appCount);
    }

    /** Pressing LEFT past the leftmost usable Now Playing button: crosses to Left card column. */
    static Target leftFromNowEdge(List<Integer> visibleCards, int nowFocusTarget) {
        List<Integer> left = leftSlots(visibleCards);
        if (left.isEmpty()) return null;
        int row = visibleCards.contains(CARD_SYSTEM) ? 1 : 0;
        return toTarget(left.get(Math.min(row, left.size() - 1)), visibleCards, nowFocusTarget);
    }

    private static int clamp(int i, int size) {
        return size <= 0 ? 0 : Math.max(0, Math.min(i, size - 1));
    }
}
