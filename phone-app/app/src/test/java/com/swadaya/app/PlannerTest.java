package com.swadaya.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;

/** Verifies debloat safety invariants: protected packages, Home replacement guard, keyboard guard, and 100% Indonesian bloat.json. */
public class PlannerTest {

    private static Catalog sampleCatalog() {
        Catalog c = new Catalog();
        c.groups.add(new Catalog.Group("ads", "Iklan & rekomendasi", "iklan"));
        c.groups.add(new Catalog.Group("tracking", "Pelacakan", "telemetri"));
        c.groups.add(new Catalog.Group("bloat", "Aplikasi bawaan", "bawaan"));
        c.groups.add(new Catalog.Group("extra", "Tambahan pabrikan", "opsional"));

        c.apps.add(new Catalog.App("com.google.android.tvrecommendations", "Rekomendasi Google TV", "ads", new String[]{"xiaomi", "google"}, false));
        c.apps.add(new Catalog.App("com.google.android.tvlauncher", "Launcher bawaan", "bloat", null, false));
        c.apps.add(new Catalog.App("com.google.android.apps.tv.launcherx", "Launcher Google TV", "bloat", null, false));
        c.apps.add(new Catalog.App("com.google.android.leanbacklauncher", "Launcher lama", "bloat", null, false));
        c.apps.add(new Catalog.App("com.google.android.katniss", "Asisten Google TV", "extra", null, false));
        c.apps.add(new Catalog.App("com.mitv.tvhome.atv", "PatchWall", "bloat", new String[]{"xiaomi"}, true));
        c.apps.add(new Catalog.App("com.android.tv.settings", "Pengaturan TV", "bloat", null, false));
        c.apps.add(new Catalog.App("com.custom.keyboard", "Papan ketik TV", "bloat", null, false));
        return c;
    }

    @Test
    public void stockHomeIsNeverDisabledWithoutAnotherActiveLauncher() {
        Catalog cat = sampleCatalog();
        Planner p = Planner.build(
                cat,
                Arrays.asList("com.google.android.tvlauncher", "com.google.android.tvrecommendations",
                        "com.mitv.tvhome.atv", "com.android.tv.settings", "com.custom.keyboard"),
                Collections.emptyList(),
                "xiaomi",
                "com.google.android.tvlauncher",
                Collections.singletonList("com.google.android.tvlauncher"),
                "com.custom.keyboard"
        );

        assertEquals(1, p.items.size());
        assertEquals("com.google.android.tvrecommendations", p.items.get(0).pkg);
        assertEquals(4, p.kept.size());
    }

    @Test
    public void googleTvStubHomesNeverTrickPlannerIntoDisablingSoleStockLauncher() {
        Catalog cat = sampleCatalog();
        // On Google TV, setupwraith, tv.settings FallbackHome, and tcl FallbackHome also declare CATEGORY_HOME.
        // Without SwadayaTV installed, launcherx MUST stay protected!
        Planner p = Planner.build(
                cat,
                Arrays.asList("com.google.android.apps.tv.launcherx",
                        "com.google.android.tungsten.setupwraith",
                        "com.android.tv.settings",
                        "com.tcl.keycustomfunctionservice"),
                Collections.emptyList(),
                "google",
                "com.google.android.apps.tv.launcherx",
                Arrays.asList("com.google.android.apps.tv.launcherx",
                        "com.google.android.tungsten.setupwraith",
                        "com.android.tv.settings",
                        "com.tcl.keycustomfunctionservice"),
                ""
        );

        assertTrue("launcherx must NOT be disabled when only stub HOME activities exist", p.items.isEmpty());
        boolean keptLauncherX = false;
        for (Planner.Kept k : p.kept) {
            if ("com.google.android.apps.tv.launcherx".equals(k.pkg)) {
                keptLauncherX = true;
                assertTrue(k.why.contains("Beranda"));
            }
        }
        assertTrue(keptLauncherX);
    }

    @Test
    public void emptyOrAndroidResolverHomeOwnerStillKeepsOneWorkingLauncher() {
        Catalog cat = sampleCatalog();
        // No default Home chosen ("android" ResolverActivity), two stock launchers enabled, SwadayaTV NOT installed.
        Planner p = Planner.build(
                cat,
                Arrays.asList("com.google.android.tvlauncher", "com.google.android.leanbacklauncher"),
                Collections.emptyList(),
                "google",
                "android",
                Arrays.asList("com.google.android.tvlauncher", "com.google.android.leanbacklauncher"),
                ""
        );

        // One stock launcher may go, but at least one MUST be kept so the TV is never left with zero Homes!
        assertEquals(1, p.items.size());
        assertEquals("com.google.android.leanbacklauncher", p.items.get(0).pkg);
        assertEquals(1, p.kept.size());
        assertEquals("com.google.android.tvlauncher", p.kept.get(0).pkg);
    }

    @Test
    public void stockHomeCanBeDisabledOnceSwadayaTvIsInstalledAndEnabled() {
        Catalog cat = sampleCatalog();
        Planner p = Planner.build(
                cat,
                Arrays.asList("com.google.android.tvlauncher", "com.swadaya.tv", "com.google.android.katniss"),
                Collections.emptyList(),
                "google",
                "com.google.android.tvlauncher",
                Arrays.asList("com.google.android.tvlauncher", "com.swadaya.tv"),
                ""
        );

        assertEquals(2, p.items.size());
        assertTrue(MainActivity.isRecommendedGroup("ads"));
        assertTrue(MainActivity.isRecommendedGroup("tracking"));
        assertTrue(MainActivity.isRecommendedGroup("bloat"));
        assertFalse(MainActivity.isRecommendedGroup("extra"));
    }

    @Test
    public void expandedCoreAndMediatekPackagesAreAlwaysProtected() {
        for (String core : new String[]{
                "android.ext.services", "com.android.modulemetadata", "com.android.phone",
                "com.android.provision", "com.cltv.mal", "com.mediatek.tis",
                "com.mediatek.tv.service", "com.mediatek.tvinput",
                "com.mediatek.wwtv.tvcenter", "mitv.service"
        }) {
            assertTrue("Expected protected: " + core, Planner.isProtected(core));
        }
    }

    @Test
    public void realBloatJsonParsesCleanlyAndContainsZeroLeftoverEnglishLabels() throws Exception {
        File f = null;
        for (String cand : new String[]{
                "phone-app/app/src/main/assets/bloat.json",
                "app/src/main/assets/bloat.json",
                "src/main/assets/bloat.json",
                "../app/src/main/assets/bloat.json"}) {
            File c = new File(cand);
            if (c.isFile()) { f = c; break; }
        }
        if (f == null) {
            File dir = new File(System.getProperty("user.dir")).getAbsoluteFile();
            for (int i = 0; i < 6 && dir != null && f == null; i++, dir = dir.getParentFile()) {
                File c = new File(dir, "phone-app/app/src/main/assets/bloat.json");
                if (c.isFile()) f = c;
            }
        }
        assertTrue("bloat.json should exist", f != null && f.isFile());
        String raw = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
        Catalog cat = Catalog.parse(raw);
        assertEquals(4, cat.groups.size());
        assertTrue(cat.apps.size() >= 80);
        for (String english : new String[]{
                "Partner setup Google", "Android TV Remote Service", "Blackbird metrics",
                "Remote device management", "Setup wizard Google TV", "di Home", "app bawaan"
        }) {
            assertFalse("Leftover English in bloat.json: " + english, raw.contains(english));
        }
    }
}
