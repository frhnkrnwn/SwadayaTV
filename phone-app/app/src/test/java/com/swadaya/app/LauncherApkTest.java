package com.swadaya.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** Verifies launcher tag parsing, size formatting, and Swadaya App OTA app.json version checks. */
public class LauncherApkTest {

    @Test
    public void extractsCleanVersionFromBuildTags() {
        assertEquals("1.2.30", LauncherApk.versionFromTag("v1.2.30-build83"));
        assertEquals("1.2.29", LauncherApk.versionFromTag("V1.2.29"));
        assertEquals("1.4.0", LauncherApk.versionFromTag("1.4.0"));
    }

    @Test
    public void formatsDownloadSizesClearly() {
        assertEquals("ukuran tidak diketahui", LauncherApk.sizeText(0));
        assertEquals("913 KB", LauncherApk.sizeText(935_051));
        assertEquals("1.5 MB", LauncherApk.sizeText(1572864));
    }

    @Test
    public void appUpdateCheckDetectsOnlyStrictlyNewerReleases() throws Exception {
        String json = "{\"versionName\":\"1.4.0\",\"versionCode\":5,"
                + "\"apkUrl\":\"https://frhnkrnwn.github.io/SwadayaTV/release/swadaya-app.apk\","
                + "\"apkSize\":182000}";

        AppUpdateCheck.Update newer = AppUpdateCheck.parseAndCheck(json, 4, "1.3.0");
        assertNotNull(newer);
        assertEquals("1.4.0", newer.versionName);
        assertEquals(5L, newer.versionCode);

        assertNull(AppUpdateCheck.parseAndCheck(json, 5, "1.4.0"));
        assertNull(AppUpdateCheck.parseAndCheck(json, 6, "1.5.0"));
        assertEquals(1, AppUpdateCheck.compareVersionNames("1.4.0", "1.3.9"));
        assertEquals(0, AppUpdateCheck.compareVersionNames("v1.4.0", "1.4.0"));
    }

    @Test
    public void compareVersionNamesHandlesLargeTimestampSegmentsWithoutOverflow() {
        assertTrue(AppUpdateCheck.compareVersionNames("1.4.202612201130", "1.4.202612201129") > 0);
        assertTrue(AppUpdateCheck.compareVersionNames("1.4.202612201129", "1.4.202612201130") < 0);
        assertEquals(0, AppUpdateCheck.compareVersionNames(null, ""));
    }
}
