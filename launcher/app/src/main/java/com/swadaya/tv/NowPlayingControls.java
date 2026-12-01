package com.swadaya.tv;

/**
 * Pure logic for the Now Playing card's transport row: which buttons the active media session
 * supports, whether shuffle/repeat are on, and which mode a press should ask for next.
 *
 * Deliberately session-generic: everything derives from the active session's declared actions
 * and its reported shuffle/repeat modes, never from which app owns the session. No Android
 * types, so the JVM tests can pin the rules; the numbers are the framework's PlaybackState
 * action bits and repeat/shuffle mode values, which reach the card as plain ints (the media
 * helper's JSON, or the dumpsys fallback's parsed state line).
 */
final class NowPlayingControls {
    // PlaybackState action bits (framework values).
    static final long ACTION_PAUSE = 2, ACTION_PLAY = 4, ACTION_SKIP_TO_PREVIOUS = 16,
            ACTION_SKIP_TO_NEXT = 32, ACTION_PLAY_PAUSE = 512;

    // PlaybackState repeat/shuffle mode values (framework values). A session that never opted
    // into a mode reports INVALID (-1) for it; the dumpsys fallback reports nothing at all.
    static final int REPEAT_NONE = 0, REPEAT_ONE = 1, REPEAT_ALL = 2, REPEAT_GROUP = 3;
    static final int SHUFFLE_NONE = 0, SHUFFLE_ALL = 1, SHUFFLE_GROUP = 2;
    /** The session never reported a mode: the button stays out of the row. */
    static final int NOT_REPORTED = Integer.MIN_VALUE;

    /** What the card should draw for one button. */
    static final class Button {
        boolean visible = true; // in the row at all
        boolean enabled;        // pressable and focusable
        boolean active;         // the mode is on (accent tint)
    }

    static final class State {
        final Button shuffle = new Button(), prev = new Button(), playPause = new Button(),
                next = new Button(), repeat = new Button();
    }

    /**
     * @param actions PlaybackState actions of the shown session (0 when it declares none)
     * @param helper  true when the media helper feeds the card (modes can be read and set)
     * @param shuffle reported shuffle mode, or NOT_REPORTED
     * @param repeat  reported repeat mode, or NOT_REPORTED
     */
    static State evaluate(long actions, boolean helper, int shuffle, int repeat) {
        State s = new State();
        // A session that declares no actions at all usually still obeys media keys, so the plain
        // transport stays available; a session that declares some is taken at its word.
        boolean open = actions == 0;
        s.playPause.enabled = open
                || (actions & (ACTION_PLAY | ACTION_PAUSE | ACTION_PLAY_PAUSE)) != 0;
        s.prev.enabled = open || (actions & ACTION_SKIP_TO_PREVIOUS) != 0;
        s.next.enabled = open || (actions & ACTION_SKIP_TO_NEXT) != 0;
        // Shuffle/repeat can only be read and set through the helper's session controller, and
        // only when the session reports a real mode (INVALID means it never opted in).
        s.shuffle.visible = helper && shuffle >= 0;
        s.shuffle.enabled = s.shuffle.visible;
        s.shuffle.active = shuffle == SHUFFLE_ALL || shuffle == SHUFFLE_GROUP;
        s.repeat.visible = helper && repeat >= 0;
        s.repeat.enabled = s.repeat.visible;
        s.repeat.active = repeat != REPEAT_NONE;
        return s;
    }

    /** Pressing shuffle toggles between off and all (group counts as on). */
    static int nextShuffle(int current) {
        return current == SHUFFLE_ALL || current == SHUFFLE_GROUP ? SHUFFLE_NONE : SHUFFLE_ALL;
    }

    /** Pressing repeat cycles off → all → one → off (group counts as on, back to off). */
    static int nextRepeat(int current) {
        switch (current) {
            case REPEAT_NONE:
                return REPEAT_ALL;
            case REPEAT_ALL:
                return REPEAT_ONE;
            default:
                return REPEAT_NONE;
        }
    }
}
