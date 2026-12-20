package com.swadaya.tv;

import android.Manifest;
import android.content.ContentResolver;
import android.content.Context;
import android.content.pm.PackageManager;
import android.provider.Settings;

/**
 * Private DNS (Android's DNS-over-TLS): the providers the launcher offers, and the mapping
 * between a choice and the two Settings.Global values Android itself reads —
 * {@code private_dns_mode} ("off" / "opportunistic" / "hostname") and
 * {@code private_dns_specifier} (the DoT hostname). Those Global values are the only store:
 * nothing is kept in the app, so what Settings shows is what Android does, the choice
 * survives reboots on its own, and a hostname set outside the app (Android Settings, ADB)
 * reads back here as a custom one instead of being silently replaced.
 *
 * <p>Writing Global needs WRITE_SECURE_SETTINGS (the same grant the screen saver and the
 * accessibility keeper use); without it {@link #apply} refuses and the UI says so.
 *
 * <p>The mapping functions are pure (strings in, strings out) so unit tests can drive them.
 */
final class DnsProviders {

    /** The remote schema's key for this row; the value lives in Settings.Global, not here. */
    static final String REMOTE_KEY = "dns_provider";

    private static final String KEY_MODE = "private_dns_mode";
    private static final String KEY_SPECIFIER = "private_dns_specifier";

    static final String MODE_OFF = "off";
    static final String MODE_AUTO = "opportunistic";
    static final String MODE_HOSTNAME = "hostname";

    static final int AUTO = 0;
    static final int OFF = 1;

    /** Choice names, in the owner's order: system choices first, then the providers. */
    static final String[] NAMES = {
            "Otomatis (sistem)", "Nonaktif",
            "Google", "Cloudflare", "Quad9",
            "AdGuard", "AdGuard Tanpa Filter", "AdGuard Keluarga",
            "Cloudflare Keluarga", "Cloudflare Anti Malware",
            "Mullvad", "Mullvad Adblock", "Control D", "CleanBrowsing Keluarga"};

    /** DoT hostname per choice; null for the two system choices (no hostname involved). */
    static final String[] HOSTS = {
            null, null,
            "dns.google", "one.one.one.one", "dns.quad9.net",
            "dns.adguard-dns.com", "unfiltered.adguard-dns.com", "family.adguard-dns.com",
            "family.cloudflare-dns.com", "security.cloudflare-dns.com",
            "dns.mullvad.net", "adblock.dns.mullvad.net", "p2.freedns.controld.com",
            "family-filter-dns.cleanbrowsing.org"};

    private DnsProviders() {
    }

    static int count() {
        return NAMES.length;
    }

    /** The option values for a choice row: 0..count-1, matching {@link #NAMES} order. */
    static int[] indices() {
        int[] out = new int[NAMES.length];
        for (int i = 0; i < out.length; i++) out[i] = i;
        return out;
    }

    // ------------------------------------------------------------------ pure mapping

    static String modeFor(int index) {
        if (index == AUTO) return MODE_AUTO;
        if (index == OFF) return MODE_OFF;
        return MODE_HOSTNAME;
    }

    static String specifierFor(int index) {
        return index >= 0 && index < HOSTS.length ? HOSTS[index] : null;
    }

    /**
     * Which choice a (mode, specifier) pair is: a provider index, or -1 when it is none of
     * them — a custom hostname set elsewhere, or nothing set at all (mode null).
     */
    static int indexOf(String mode, String specifier) {
        if (MODE_AUTO.equals(mode)) return AUTO;
        if (MODE_OFF.equals(mode)) return OFF;
        if (MODE_HOSTNAME.equals(mode) && specifier != null) {
            for (int i = OFF + 1; i < HOSTS.length; i++) {
                if (specifier.equalsIgnoreCase(HOSTS[i])) return i;
            }
        }
        return -1;
    }

    /** The System card's word for a (mode, specifier) pair. */
    static String labelFor(String mode, String specifier) {
        if (MODE_OFF.equals(mode)) return "Nonaktif";
        if (MODE_AUTO.equals(mode)) return "Otomatis";
        if (MODE_HOSTNAME.equals(mode)) {
            int i = indexOf(mode, specifier);
            if (i >= 0) return NAMES[i];
            return specifier != null && !specifier.isEmpty() ? specifier : "Sistem";
        }
        return "Sistem"; // never set (or a mode from a newer Android): the system decides
    }

    // ------------------------------------------------------------------ Settings.Global

    static String mode(Context ctx) {
        return Settings.Global.getString(ctx.getContentResolver(), KEY_MODE);
    }

    static String specifier(Context ctx) {
        return Settings.Global.getString(ctx.getContentResolver(), KEY_SPECIFIER);
    }

    static int currentIndex(Context ctx) {
        return indexOf(mode(ctx), specifier(ctx));
    }

    static String currentLabel(Context ctx) {
        return labelFor(mode(ctx), specifier(ctx));
    }

    /** Whether this app may write Private DNS settings (Android 9+ with the setup grant). */
    static boolean canWrite(Context ctx) {
        return android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P
                && ctx.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS)
                == PackageManager.PERMISSION_GRANTED;
    }

    /**
     * Sets Android's Private DNS to a choice, the same write Android Settings makes.
     * False when the choice is unknown or the write is refused (no grant).
     */
    static boolean apply(Context ctx, int index) {
        if (index < 0 || index >= NAMES.length || !canWrite(ctx)) return false;
        try {
            ContentResolver cr = ctx.getContentResolver();
            boolean ok = true;
            if (index > OFF) {
                ok &= Settings.Global.putString(cr, KEY_SPECIFIER, HOSTS[index]);
            }
            ok &= Settings.Global.putString(cr, KEY_MODE, modeFor(index));
            return ok;
        } catch (SecurityException e) {
            return false;
        }
    }
}
