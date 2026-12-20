package com.swadaya.app;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

/** Verifies ADB output parsers, Home claimant filtering, shell-injection safety, volume parsers, and Indonesian device/app names. */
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
        assertEquals("com.google.android.youtube.tv/com.google.android.apps.youtube.tv.activity.ShellActivity",
                merged.get("com.google.android.youtube.tv"));
        assertEquals("com.netflix.ninja/.MainActivity", merged.get("com.netflix.ninja"));
        assertEquals("org.videolan.vlc/.StartActivity", merged.get("org.videolan.vlc"));
    }

    @Test
    public void usableHomeLaunchersStripsFallbackHomeSetupwraithSettingsAndFactoryStubs() {
        String queryOut = "priority=-1000 preferredOrder=0 match=0x108000\n"
                + "com.android.tv.settings/.system.FallbackHome\n"
                + "com.google.android.tungsten.setupwraith/.RecoveryActivity\n"
                + "com.tcl.keycustomfunctionservice/com.tcl.keycustomfunctionservice.FallbackHome\n"
                + "com.vendor.factorytest/.HomeStub\n"
                + "com.google.android.apps.tv.launcherx/com.google.android.apps.tv.launcherx.home.HomeActivity\n"
                + "com.swadaya.tv/.MainActivity\n";

        List<String> usable = Tv.usableHomeLaunchers(queryOut);
        assertEquals(Arrays.asList("com.google.android.apps.tv.launcherx", "com.swadaya.tv"), usable);
    }

    @Test
    public void formatInputTextCommandPreventsShellCommandInjection() {
        assertNull(Tv.formatInputTextCommand(null));
        assertNull(Tv.formatInputTextCommand(""));
        assertNull(Tv.formatInputTextCommand("'''\n\r"));

        assertEquals("input text 'halo%sdunia'", Tv.formatInputTextCommand("halo dunia"));
        // Dangerous sh metacharacters must stay inside single quotes with zero unescaped single quotes!
        assertEquals("input text ';reboot'", Tv.formatInputTextCommand(";reboot"));
        assertEquals("input text 'foo(1)&rm%s-rf%s*'", Tv.formatInputTextCommand("foo(1)&rm -rf *"));
        assertEquals("input text 'ab$PATH`id`'", Tv.formatInputTextCommand("a'b$PATH`id`"));
    }

    @Test
    public void formatDeviceDisplayNameHumanizesEmulatorAndRealTvModels() {
        assertEquals("TV Android (Emulator)",
                Tv.formatDeviceDisplayName("", "", "sdk_gphone64_x86_64", "Google"));
        assertEquals("TV Android (Emulator)",
                Tv.formatDeviceDisplayName("", "sdk_google_atv64_amati_x86_64", "Android SDK built for x86_64", "Google"));
        assertEquals("TV Android (Emulator)",
                Tv.formatDeviceDisplayName("", "", "AOSP TV on x86", "Android"));
        assertEquals("Xiaomi Mi TV P1 43",
                Tv.formatDeviceDisplayName("Mi TV P1 43", "", "MiTV-MOOQ0", "Xiaomi"));
        assertEquals("TCL BeyondTV",
                Tv.formatDeviceDisplayName("", "", "BeyondTV", "TCL"));

        String header = MainActivity.compactHeaderStatus("TV Android (Emulator)", "14");
        assertEquals("● TV Emulator · Android 14", header);
        assertTrue("Header status must stay concise to avoid clipping", header.length() <= 30);
    }

    @Test
    public void parseVolumeOutputSupportsMediaSessionMediaAndDumpsysAudio() {
        assertNull(Tv.parseVolumeOutput(null));
        assertNull(Tv.parseVolumeOutput(""));
        assertNull(Tv.parseVolumeOutput("/system/bin/sh: media: inaccessible or not found"));

        int[] v1 = Tv.parseVolumeOutput("[v] volume is 9 in range [0..15]");
        assertNotNull(v1);
        assertArrayEquals(new int[]{9, 15}, v1);

        String dumpsys = "- STREAM_RING:\n   Muted: false\n   Max: 7\n   streamVolume:5\n"
                + "- STREAM_MUSIC:\n   Muted: false\n   Min: 0\n   Max: 25\n   streamVolume:14\n"
                + "   Current: 2 (speaker): 14, 40000 (hdmi): 20\n"
                + "- STREAM_ALARM:\n   Max: 7\n";
        int[] v2 = Tv.parseVolumeOutput(dumpsys);
        assertNotNull(v2);
        assertArrayEquals(new int[]{14, 25}, v2);
    }

    @Test
    public void restoreScriptSanitizesHostPortModelAndPackageNames() {
        List<RestoreStore.Entry> entries = Arrays.asList(
                new RestoreStore.Entry("com.google.android.partnersetup", "Penyiapan mitra Google", "TV", 1L),
                new RestoreStore.Entry("bad;rm -rf /", "Malicious", "TV", 2L)
        );
        String malicious = RestoreStore.buildScript(entries, "192.168.1.10;reboot", -9, "TV Ruang\nrm -rf /");
        assertFalse(malicious.contains(";reboot"));
        assertFalse(malicious.contains("\nrm -rf /"));
        assertFalse(malicious.contains("bad;rm"));
        assertTrue(malicious.contains("adb shell pm enable --user 0 com.google.android.partnersetup\n"));

        String valid = RestoreStore.buildScript(entries, "192.168.1.50", 5555, "Xiaomi Mi TV");
        assertTrue(valid.contains("adb connect 192.168.1.50:5555\n"));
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
        assertEquals("Kamera", RemoteActivity.friendlyName("com.android.camera2"));
        assertEquals("Kalender", RemoteActivity.friendlyName("com.android.calendar"));
        assertEquals("Google Drive", RemoteActivity.friendlyName("com.google.android.apps.docs"));
        assertEquals("Google Foto", RemoteActivity.friendlyName("com.google.android.apps.photos"));
        assertEquals("Jam & Alarm", RemoteActivity.friendlyName("com.android.deskclock"));
        assertEquals("Pengelola Berkas", RemoteActivity.friendlyName("com.android.documentsui"));

        assertEquals("Google", Tv.formatBrandDisplay("google", "Google"));
        assertEquals("Xiaomi", Tv.formatBrandDisplay("Xiaomi", "Xiaomi"));
        assertEquals("TCL", Tv.formatBrandDisplay("tcl", "TCL"));
        assertEquals("", Tv.formatBrandDisplay("", ""));
    }
}
