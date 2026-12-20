package com.swadaya.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

/** Verifies ADB output parsers, Leanback + Launcher merging, dock.txt handling, and port validation. */
public class TvParseTest {

    @Test
    public void mergesLeanbackAndPhoneLauncherActivitiesWithoutDuplicates() {
        String leanback = "priority=0 preferredOrder=0 match=0x108000 specificIndex=-1 isDefault=false\n"
                + "com.swadaya.tv/.MainActivity\n"
                + "com.google.android.youtube.tv/com.google.android.apps.youtube.tv.activity.ShellActivity\n"
                + "com.netflix.ninja/.MainActivity\n";
        String launcher = "com.google.android.youtube.tv/.PhoneStub\n"
                + "org.videolan.vlc/.StartActivity\n";

        Map<String, String> merged = Tv.mergeLauncherQueries(leanback, launcher);
        assertEquals(4, merged.size());
        // Leanback component wins over phone fallback when both exist
        assertEquals("com.google.android.youtube.tv/com.google.android.apps.youtube.tv.activity.ShellActivity",
                merged.get("com.google.android.youtube.tv"));
        assertEquals("com.netflix.ninja/.MainActivity", merged.get("com.netflix.ninja"));
        assertEquals("org.videolan.vlc/.StartActivity", merged.get("org.videolan.vlc"));
    }

    @Test
    public void dockParsingAndCleaningDropsCommentsInvalidNamesAndCapsAtSeven() {
        String raw = "# Dock apps\ncom.google.android.youtube.tv\n\ncom.netflix.ninja\n"
                + "com.netflix.ninja\n; rm -rf /\norg.videolan.vlc\n";
        List<String> parsed = Tv.parseDock(raw);
        assertEquals(Arrays.asList("com.google.android.youtube.tv", "com.netflix.ninja", "org.videolan.vlc"), parsed);

        List<String> cleaned = Tv.cleanDock(Arrays.asList(
                "a.b1", "a.b2", "a.b3", "a.b4", "a.b5", "a.b6", "a.b7", "a.b8"));
        assertEquals(7, cleaned.size());
        assertFalse(Tv.isValidPkg("bad;pkg"));
        assertTrue(Tv.isValidPkg("com.swadaya.tv"));
    }

    @Test
    public void validatesAdbPortRangeAndIndonesianFriendlyNames() {
        assertEquals(5555, Tv.parsePort(""));
        assertEquals(5555, Tv.parsePort("  "));
        assertEquals(5555, Tv.parsePort("5555"));
        assertEquals(39123, Tv.parsePort("39123"));
        assertEquals(-1, Tv.parsePort("0"));
        assertEquals(-1, Tv.parsePort("-5"));
        assertEquals(-1, Tv.parsePort("70000"));
        assertEquals(-1, Tv.parsePort("abc"));

        assertEquals("Pengaturan TV", RemoteActivity.friendlyName("com.android.tv.settings"));
        assertEquals("Netflix", RemoteActivity.friendlyName("com.netflix.ninja"));
        assertEquals("YouTube TV", RemoteActivity.friendlyName("com.google.android.youtube.tv"));

        assertEquals("Google", Tv.formatBrandDisplay("google", "Google"));
        assertEquals("Xiaomi", Tv.formatBrandDisplay("Xiaomi", "Xiaomi"));
        assertEquals("TCL", Tv.formatBrandDisplay("tcl", "TCL"));
        assertEquals("", Tv.formatBrandDisplay("", ""));
    }
}
