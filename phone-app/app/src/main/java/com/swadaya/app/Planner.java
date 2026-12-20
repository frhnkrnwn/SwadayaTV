package com.swadaya.app;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * The plan: what is installed, known and safe to switch off, grouped by category. Everything the
 * app refuses to touch (Home's owner, the keyboard, TV inputs, Android's own parts) is listed as
 * kept, with the reason, so nothing disappears silently.
 */
final class Planner {

    static final class Item {
        final String pkg;
        final String name;
        final String group;

        Item(String pkg, String name, String group) {
            this.pkg = pkg;
            this.name = name;
            this.group = group;
        }
    }

    static final class Kept {
        final String pkg;
        final String name;
        final String why;

        Kept(String pkg, String name, String why) {
            this.pkg = pkg;
            this.name = name;
            this.why = why;
        }
    }

    final List<Item> items = new ArrayList<>();
    final List<Kept> kept = new ArrayList<>();
    final Map<String, List<Item>> byGroup = new LinkedHashMap<>();
    final Set<String> groups = new LinkedHashSet<>();

    List<Item> itemsIn(Set<String> selected) {
        List<Item> out = new ArrayList<>();
        for (Item i : items) {
            if (selected.contains(i.group)) {
                out.add(i);
            }
        }
        return out;
    }

    /** The items whose package the user picked one by one on the Analisa screen. */
    List<Item> itemsForPkgs(Set<String> selectedPkgs) {
        List<Item> out = new ArrayList<>();
        for (Item i : items) {
            if (selectedPkgs.contains(i.pkg)) {
                out.add(i);
            }
        }
        return out;
    }

    /** Packages never switched off, whatever a list says (aligned with tools/disable.sh CORE_RE). */
    private static final String[] PROTECTED = {
            "android",
            "android.ext.services",
            "android.ext.shared",
            "com.android.ext.services",
            "com.android.ext.shared",
            "com.google.android.ext.services",
            "com.google.android.ext.shared",
            "com.android.modulemetadata",
            "com.google.android.modulemetadata",
            "com.android.systemui",
            "com.android.shell",
            "com.android.phone",
            "com.android.provision",
            "com.android.settings",
            "com.android.tv.settings",
            "com.android.permissioncontroller",
            "com.google.android.permissioncontroller",
            "com.android.packageinstaller",
            "com.google.android.packageinstaller",
            "com.android.providers.settings",
            "com.android.providers.media",
            "com.android.providers.downloads",
            "com.android.providers.contacts",
            "com.android.location.fused",
            "com.android.sdksandbox",
            "com.google.android.gms",
            "com.google.android.gsf",
            "com.android.vending",
            "com.google.android.webview",
            "com.google.android.tts",
            "com.android.inputmethod.latin",
            "com.google.android.inputmethod.latin",
            "com.google.android.tungsten.setupwraith",
            "com.android.tv.frameworkpackagestubs",
            "com.cltv.mal",
            "com.mediatek.tis",
            "com.mediatek.tv.service",
            "com.mediatek.tv.agent",
            "com.mediatek.tvinput",
            "com.mediatek.wwtv.tvcenter",
            "mitv.service",
    };

    static Planner build(Catalog cat, List<String> enabled, List<String> disabled,
                          String brand, String homeOwner, List<String> homeClaims, String keyboard) {
        Planner p = new Planner();
        Set<String> on = new LinkedHashSet<>(enabled);
        Set<String> off = new LinkedHashSet<>(disabled);
        String brandText = brand == null ? "" : brand.toLowerCase(Locale.ROOT);
        String rawHome = homeOwner == null ? "" : homeOwner.trim();
        // "android" is ResolverActivity (chooser when no default Home is set), not a real launcher.
        String home = Tv.isUsableHomePackage(rawHome) ? rawHome : "";
        String kb = keyboard == null ? "" : keyboard.trim();

        Set<String> usableHomes = new LinkedHashSet<>();
        for (String h : Tv.filterUsableHomePackages(homeClaims)) {
            if (on.contains(h)) {
                usableHomes.add(h);
            }
        }
        if (!home.isEmpty() && on.contains(home)) {
            usableHomes.add(home);
        }

        // First pass: collect all matching catalog entries and every candidate target (including
        // stock launchers) so we can verify at least one real enabled Home launcher survives outside
        // the plan before letting ANY stock launcher be disabled.
        List<Catalog.App> matches = new ArrayList<>();
        Set<String> potentialTargets = new LinkedHashSet<>();
        for (Catalog.App a : cat.apps) {
            if (!on.contains(a.pkg) && !off.contains(a.pkg)) {
                continue;
            }
            if (!brandMatches(a, brandText)) {
                continue;
            }
            matches.add(a);
            if (off.contains(a.pkg) || a.keep || isProtected(a.pkg) || a.pkg.equals(kb)) {
                continue;
            }
            potentialTargets.add(a.pkg);
        }

        // Count real enabled Home launchers that will remain active if all potentialTargets go.
        // Fake/stub HOME activities (FallbackHome, setupwraith, tv.settings) were already stripped
        // by Tv.filterUsableHomePackages, so they can never trick us into disabling the sole launcher.
        boolean hasSurvivingHome = false;
        for (String h : usableHomes) {
            if (!potentialTargets.contains(h)) {
                hasSurvivingHome = true;
                break;
            }
        }

        // If disabling all targeted stock launchers would leave ZERO real Home launchers (whether
        // homeOwner is set to a stock launcher OR is "" / "android" chooser), keep the active Home
        // owner (or the first enabled real Home launcher) so the TV is never left without a Home.
        String protectedHome = "";
        if (!hasSurvivingHome && !usableHomes.isEmpty()) {
            if (!home.isEmpty() && usableHomes.contains(home)) {
                protectedHome = home;
            } else {
                protectedHome = usableHomes.iterator().next();
            }
        }

        for (Catalog.App a : matches) {
            if (off.contains(a.pkg)) {
                p.kept.add(new Kept(a.pkg, a.name, "sudah nonaktif"));
                continue;
            }
            if (a.keep || isProtected(a.pkg)) {
                p.kept.add(new Kept(a.pkg, a.name, "dilindungi"));
                continue;
            }
            if (a.pkg.equals(kb)) {
                p.kept.add(new Kept(a.pkg, a.name, "papan ketik aktif"));
                continue;
            }
            if (a.pkg.equals(protectedHome)) {
                p.kept.add(new Kept(a.pkg, a.name, "satu-satunya Beranda aktif; pasang SwadayaTV dulu"));
                continue;
            }
            p.items.add(new Item(a.pkg, a.name, a.group));
        }

        for (Catalog.Group g : cat.groups) {
            List<Item> list = new ArrayList<>();
            for (Item i : p.items) {
                if (i.group.equals(g.id)) {
                    list.add(i);
                }
            }
            if (!list.isEmpty()) {
                p.byGroup.put(g.id, list);
                p.groups.add(g.id);
            }
        }
        return p;
    }

    private static boolean brandMatches(Catalog.App a, String brandText) {
        if (a.brands == null) {
            return true;
        }
        for (String b : a.brands) {
            if (brandText.contains(b)) {
                return true;
            }
        }
        return false;
    }

    static boolean isProtected(String pkg) {
        for (String s : PROTECTED) {
            if (s.equals(pkg)) {
                return true;
            }
        }
        return false;
    }
}
