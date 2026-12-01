package com.swadaya.tv;

/** The loading cover only advances: late/duplicate page callbacks must not undo media progress. */
final class TvStartupProgress {
    enum Stage {
        LOADING_PAGE("Menyiapkan"),
        PAGE_VISIBLE("Halaman tampil"),
        PAGE_LOADED("Halaman termuat"),
        PLAYER_READY("Pemutar siap"),
        VIDEO_ATTACHED("Video terpasang"),
        MEDIA_METADATA_READY("Metadata media siap");

        final String label;

        Stage(String label) { this.label = label; }
    }

    private Stage stage = Stage.LOADING_PAGE;
    private String initialLabel = Stage.LOADING_PAGE.label;

    void reset(String channelName) {
        stage = Stage.LOADING_PAGE;
        initialLabel = tuningLabel(channelName);
    }

    static String tuningLabel(String channelName) { return "Membuka " + channelName; }

    String label() { return stage == Stage.LOADING_PAGE ? initialLabel : stage.label; }

    boolean advance(Stage next) {
        if (next.ordinal() <= stage.ordinal()) return false;
        stage = next;
        return true;
    }
}
