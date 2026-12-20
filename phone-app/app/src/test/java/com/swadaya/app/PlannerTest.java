package com.swadaya.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;

/** Verifies debloat safety invariants: protected packages, Home replacement guard, keyboard guard, and non-destructive defaults. */
public class PlannerTest {

    private static Catalog sampleCatalog() {
        Catalog c = new Catalog();
        c.groups.add(new Catalog.Group("ads", "Iklan & rekomendasi", "iklan"));
        c.groups.add(new Catalog.Group("tracking", "Pelacakan", "telemetri"));
        c.groups.add(new Catalog.Group("bloat", "Aplikasi bawaan", "bawaan"));
        c.groups.add(new Catalog.Group("extra", "Tambahan pabrikan", "opsional"));

        c.apps.add(new Catalog.App("com.google.android.tvrecommendations", "Rekomendasi Google TV", "ads", new String[]{"xiaomi", "google"}, false));
        c.apps.add(new Catalog.App("com.google.android.tvlauncher", "Launcher bawaan", "bloat", null, false));
        c.apps.add(new Catalog.App("com.google.android.katniss", "Google Assistant TV", "extra", null, false));
        c.apps.add(new Catalog.App("com.mitv.tvhome.atv", "PatchWall", "bloat", new String[]{"xiaomi"}, true));
        c.apps.add(new Catalog.App("com.android.tv.settings", "Pengaturan TV", "bloat", null, false));
        c.apps.add(new Catalog.App("com.custom.keyboard", "Keyboard TV", "bloat", null, false));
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

        // Only tvrecommendations should be targeted; Home, keyboard, protected settings, and keep:true must all stay kept!
        assertEquals(1, p.items.size());
        assertEquals("com.google.android.tvrecommendations", p.items.get(0).pkg);
        assertEquals(4, p.kept.size());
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
}
