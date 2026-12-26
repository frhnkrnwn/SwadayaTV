package com.swadaya.tv;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class DnsProvidersTest {

    // The owner's list, in order: the two system choices, then the providers.
    private static final String[][] EXPECTED = {
            {"Otomatis (sistem)", null},
            {"Nonaktif", null},
            {"Google", "dns.google"},
            {"Cloudflare", "one.one.one.one"},
            {"Quad9", "dns.quad9.net"},
            {"AdGuard", "dns.adguard-dns.com"},
            {"AdGuard Tanpa Filter", "unfiltered.adguard-dns.com"},
            {"AdGuard Keluarga", "family.adguard-dns.com"},
            {"Cloudflare Keluarga", "family.cloudflare-dns.com"},
            {"Cloudflare Anti Malware", "security.cloudflare-dns.com"},
            {"Mullvad", "dns.mullvad.net"},
            {"Mullvad Adblock", "adblock.dns.mullvad.net"},
            {"Control D", "p2.freedns.controld.com"},
            {"CleanBrowsing Keluarga", "family-filter-dns.cleanbrowsing.org"},
    };

    @Test public void providerListIsExactlyTheOwnersList() {
        assertEquals(EXPECTED.length, DnsProviders.count());
        for (int i = 0; i < EXPECTED.length; i++) {
            assertEquals(EXPECTED[i][0], DnsProviders.NAMES[i]);
            assertEquals(EXPECTED[i][1], DnsProviders.HOSTS[i]);
        }
    }

    @Test public void modesAndSpecifiersPerChoice() {
        assertEquals("opportunistic", DnsProviders.modeFor(DnsProviders.AUTO));
        assertEquals("off", DnsProviders.modeFor(DnsProviders.OFF));
        assertEquals("hostname", DnsProviders.modeFor(2));
        assertEquals("hostname", DnsProviders.modeFor(DnsProviders.count() - 1));
        assertNull(DnsProviders.specifierFor(DnsProviders.AUTO));
        assertNull(DnsProviders.specifierFor(DnsProviders.OFF));
        assertEquals("one.one.one.one", DnsProviders.specifierFor(3));
        assertNull(DnsProviders.specifierFor(-1));
        assertNull(DnsProviders.specifierFor(DnsProviders.count()));
    }

    @Test public void everyChoiceRoundTrips() {
        for (int i = 0; i < DnsProviders.count(); i++) {
            assertEquals(i, DnsProviders.indexOf(
                    DnsProviders.modeFor(i), DnsProviders.specifierFor(i)));
        }
    }

    @Test public void hostnameMatchingIgnoresCase() {
        assertEquals(2, DnsProviders.indexOf("hostname", "DNS.GOOGLE"));
        assertEquals("Google", DnsProviders.labelFor("hostname", "Dns.Google"));
    }

    @Test public void customHostnameIsNoProvider() {
        assertEquals(-1, DnsProviders.indexOf("hostname", "dns.contoh.id"));
        // …but the card still names it, so a choice made elsewhere is never hidden.
        assertEquals("dns.contoh.id", DnsProviders.labelFor("hostname", "dns.contoh.id"));
    }

    @Test public void labelsForEachState() {
        assertEquals("Nonaktif", DnsProviders.labelFor("off", null));
        assertEquals("Otomatis", DnsProviders.labelFor("opportunistic", null));
        assertEquals("Cloudflare", DnsProviders.labelFor("hostname", "one.one.one.one"));
        assertEquals("AdGuard Keluarga",
                DnsProviders.labelFor("hostname", "family.adguard-dns.com"));
        assertEquals("Sistem", DnsProviders.labelFor(null, null)); // never set
        assertEquals("Sistem", DnsProviders.labelFor("hostname", null));
        assertEquals("Sistem", DnsProviders.labelFor("mode-asing", null));
    }

    @Test public void unsetHasNoChoice() {
        assertEquals(-1, DnsProviders.indexOf(null, null));
        assertEquals(-1, DnsProviders.indexOf("hostname", null));
    }

    @Test public void indicesCoverEveryChoice() {
        int[] idx = DnsProviders.indices();
        assertEquals(DnsProviders.count(), idx.length);
        for (int i = 0; i < idx.length; i++) assertEquals(i, idx[i]);
    }

    @Test public void onlyProvidersNeedProbe() {
        // System choices apply at once (escape hatch); every provider is probed first.
        assertFalse(DnsProviders.needsProbe(DnsProviders.AUTO));
        assertFalse(DnsProviders.needsProbe(DnsProviders.OFF));
        assertFalse(DnsProviders.needsProbe(-1));
        assertFalse(DnsProviders.needsProbe(DnsProviders.count()));
        for (int i = DnsProviders.OFF + 1; i < DnsProviders.count(); i++) {
            assertTrue(DnsProviders.NAMES[i], DnsProviders.needsProbe(i));
        }
    }

    @Test public void dnsQueryIsWellFormed() {
        byte[] q = DnsProviders.dnsQuery("one.one.one.one");
        assertEquals(0x53, q[0] & 0xff);
        assertEquals(0x57, q[1] & 0xff);
        assertEquals(0x01, q[2] & 0xff); // RD
        assertEquals(1, q[5] & 0xff);    // QDCOUNT
        // 12 header + (1+3)*4 labels + root 0 + type/class 4
        assertEquals(12 + 16 + 1 + 4, q.length);
        assertArrayEquals(new byte[]{0, 0, 1, 0, 1},
                java.util.Arrays.copyOfRange(q, q.length - 5, q.length));
        assertEquals(3, q[12] & 0xff);
        assertEquals('o', q[13]);
    }
}
