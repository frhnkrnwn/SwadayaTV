package com.swadaya.tv;

import android.Manifest;
import android.content.ContentResolver;
import android.content.Context;
import android.content.pm.PackageManager;
import android.provider.Settings;

import java.io.DataInputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.Collections;

import javax.net.ssl.SNIHostName;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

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

    // ------------------------------------------------------------------ probe first

    static final int APPLY_OK = 0;
    static final int APPLY_NO_PERMISSION = 1;
    static final int APPLY_PROBE_FAILED = 2;
    static final int APPLY_BAD_INDEX = 3;

    /** System choices need no probe; a provider hostname must prove itself first. */
    static boolean needsProbe(int index) {
        return index > OFF && index < NAMES.length;
    }

    /**
     * Applies a choice only after its DoT endpoint proves reachable from this network:
     * strict hostname mode has no fallback, so writing a hostname whose addresses the
     * network blocks (seen live: 1.1.1.1/1.0.0.1 unreachable on the owner's LAN while
     * other providers answer) kills all DNS and looks like "no internet". On probe
     * failure nothing is written — the previous, working setting stays.
     * Blocking (network): call off the main thread. AUTO/OFF apply at once, so they
     * remain the escape hatch when DNS is already broken.
     */
    static int applyChecked(Context ctx, int index) {
        if (index < 0 || index >= NAMES.length) return APPLY_BAD_INDEX;
        if (!canWrite(ctx)) return APPLY_NO_PERMISSION;
        if (needsProbe(index) && !probeDot(HOSTS[index])) return APPLY_PROBE_FAILED;
        return apply(ctx, index) ? APPLY_OK : APPLY_NO_PERMISSION;
    }

    /**
     * One real DoT exchange with {@code host}: resolve it, TLS handshake on port 853
     * with SNI + hostname verification, then a length-prefixed DNS query and a matching
     * response. True only if some resolved address answers end to end.
     */
    static boolean probeDot(String host) {
        InetAddress[] addresses;
        try {
            addresses = InetAddress.getAllByName(host);
        } catch (Exception e) {
            return false;
        }
        // IPv4 first: a TV without global IPv6 would otherwise burn a timeout per
        // IPv6 address before reaching an answer that works.
        java.util.Arrays.sort(addresses, (a, b) ->
                Boolean.compare(a instanceof java.net.Inet6Address,
                        b instanceof java.net.Inet6Address));
        for (InetAddress address : addresses) {
            if (probeDotAddress(host, address)) return true;
        }
        return false;
    }

    private static boolean probeDotAddress(String host, InetAddress address) {
        try (SSLSocket socket = (SSLSocket) SSLSocketFactory.getDefault().createSocket()) {
            socket.connect(new InetSocketAddress(address, 853), 3000);
            socket.setSoTimeout(3000);
            SSLParameters params = socket.getSSLParameters();
            params.setServerNames(Collections.singletonList(new SNIHostName(host)));
            params.setEndpointIdentificationAlgorithm("HTTPS");
            if (android.os.Build.VERSION.SDK_INT >= 29) {
                params.setApplicationProtocols(new String[]{"dot"});
            }
            socket.setSSLParameters(params);
            socket.startHandshake();
            byte[] query = dnsQuery(host);
            OutputStream out = socket.getOutputStream();
            out.write((query.length >>> 8) & 0xff);
            out.write(query.length & 0xff);
            out.write(query);
            out.flush();
            DataInputStream in = new DataInputStream(socket.getInputStream());
            int len = in.readUnsignedShort();
            if (len < 12 || len > 4096) return false;
            byte[] response = new byte[len];
            in.readFully(response);
            // Same transaction id, QR bit set: a real answer, not just an open port.
            return response[0] == query[0] && response[1] == query[1]
                    && (response[2] & 0x80) != 0;
        } catch (Exception e) {
            return false;
        }
    }

    /** Minimal DNS query: id 0x5357, recursion desired, one A question for {@code host}. */
    static byte[] dnsQuery(String host) {
        String[] labels = host.split("\\.");
        int size = 12 + 1 + 4;
        for (String label : labels) size += 1 + label.length();
        byte[] q = new byte[size];
        q[0] = 0x53;
        q[1] = 0x57;
        q[2] = 0x01; // RD
        q[5] = 0x01; // QDCOUNT = 1
        int at = 12;
        for (String label : labels) {
            q[at++] = (byte) label.length();
            for (int i = 0; i < label.length(); i++) q[at++] = (byte) label.charAt(i);
        }
        q[at++] = 0;
        q[at++] = 0;
        q[at++] = 1; // QTYPE A
        q[at++] = 0;
        q[at] = 1;   // QCLASS IN
        return q;
    }

    /**
     * Sets Android's Private DNS to a choice, the same write Android Settings makes.
     * False when the choice is unknown or the write is refused (no grant).
     * Raw write: provider choices must go through {@link #applyChecked} instead.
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
