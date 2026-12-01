package com.swadaya.tv;

/**
 * The info overlay's three pills (Settings → Overlay info): which pill sits in which slot.
 * Pure index maths, no Android, so the rules are unit-tested. Each pill — network speed,
 * uptime, clock — has its own show switch and its own slot (left, centre, right), stored in
 * LauncherSettings. Two pills can't share a slot: moving one onto another's slot swaps them
 * ({@link #swapped}), and if a stored state ever has two on one slot anyway, the earlier
 * pill in pill order wins it and the other stays hidden until it's moved ({@link #resolve}).
 */
final class OverlayPills {
    /** The pills, in settings order (also the order that wins a contested slot). */
    static final int SPEED = 0, UPTIME = 1, CLOCK = 2, COUNT = 3;

    /** A pill's slot choices, as stored: left, centre, right. */
    static final int[] POS_VALUES = {0, 1, 2};
    static final String[] POS_NAMES = {"Kiri", "Tengah", "Kanan"};

    private OverlayPills() {}

    /**
     * Which pill each slot shows: {@code result[slot]} is a pill index, or -1 when the slot
     * is empty (its pill is switched off, or it lost its slot to an earlier pill).
     */
    static int[] resolve(boolean[] show, int[] pos) {
        int[] slots = {-1, -1, -1};
        for (int pill = 0; pill < COUNT; pill++) {
            if (!show[pill]) continue;
            int slot = clamp(pos[pill]);
            if (slots[slot] < 0) slots[slot] = pill;
        }
        return slots;
    }

    /**
     * The positions after moving one pill to a new slot: the pill that held that slot (if
     * any) takes the moved pill's old slot, so the three stay one per slot.
     */
    static int[] swapped(int[] pos, int pill, int target) {
        int[] out = new int[COUNT];
        for (int i = 0; i < COUNT; i++) out[i] = clamp(pos[i]);
        target = clamp(target);
        int old = out[pill];
        for (int i = 0; i < COUNT; i++) {
            if (i != pill && out[i] == target) out[i] = old;
        }
        out[pill] = target;
        return out;
    }

    private static int clamp(int pos) {
        return pos < 0 ? 0 : pos > 2 ? 2 : pos;
    }
}
