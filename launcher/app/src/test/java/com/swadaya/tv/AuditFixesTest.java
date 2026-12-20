package com.swadaya.tv;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.nio.charset.StandardCharsets;

/** Regression tests for security, concurrency, bounds, and i18n fixes from the Round 1 audit. */
public class AuditFixesTest {

    @Test
    public void ipHostValidatesIpv4OctetsAndIpv6Ports() {
        assertTrue(RemoteWallpaperActivity.WebServer.isIpHost("192.168.1.25"));
        assertTrue(RemoteWallpaperActivity.WebServer.isIpHost("192.168.1.25:8486"));
        assertTrue(RemoteWallpaperActivity.WebServer.isIpHost("[::1]:8080"));
        assertTrue(RemoteWallpaperActivity.WebServer.isIpHost("[fe80::1234:abcd]"));

        assertFalse(RemoteWallpaperActivity.WebServer.isIpHost(null));
        assertFalse(RemoteWallpaperActivity.WebServer.isIpHost(""));
        assertFalse(RemoteWallpaperActivity.WebServer.isIpHost("tv.local:8486"));
        assertFalse(RemoteWallpaperActivity.WebServer.isIpHost("256.1.1.1:8486"));
        assertFalse(RemoteWallpaperActivity.WebServer.isIpHost("999.999.999.999"));
        assertFalse(RemoteWallpaperActivity.WebServer.isIpHost("192.168.1.25:0"));
        assertFalse(RemoteWallpaperActivity.WebServer.isIpHost("192.168.1.25:70000"));
        assertFalse(RemoteWallpaperActivity.WebServer.isIpHost("[::1]:abc"));
        assertFalse(RemoteWallpaperActivity.WebServer.isIpHost("[::1]:0"));
        assertFalse(RemoteWallpaperActivity.WebServer.isIpHost("[::1]:99999"));
    }

    @Test
    public void csrfGateRejectsCrossSiteCrossPortAndForeignIpOrigins() {
        String host = "192.168.1.40:8486";
        // Direct navigation / same-origin XHR from the phone remote UI.
        assertTrue(RemoteServer.allowedBrowserRequest(host, null, "none"));
        assertTrue(RemoteServer.allowedBrowserRequest(host, null, "same-origin"));
        assertTrue(RemoteServer.allowedBrowserRequest(host, "http://192.168.1.40:8486", "same-origin"));
        assertTrue(RemoteServer.allowedBrowserRequest(host, null, null));

        // Same-IP different port sends Sec-Fetch-Site: same-site and a different Origin port.
        assertFalse(RemoteServer.allowedBrowserRequest(host, "http://192.168.1.40:8080", "same-site"));
        assertFalse(RemoteServer.allowedBrowserRequest(host, null, "same-site"));
        assertFalse(RemoteServer.allowedBrowserRequest(host, "http://192.168.1.40:8080", null));

        // External IP or HTTPS site must be refused even without Sec-Fetch-Site.
        assertFalse(RemoteServer.allowedBrowserRequest(host, "http://203.0.113.5", null));
        assertFalse(RemoteServer.allowedBrowserRequest(host, "https://192.168.1.40:8486", null));
        assertFalse(RemoteServer.allowedBrowserRequest(host, "https://evil.example", "cross-site"));
        assertFalse(RemoteServer.allowedBrowserRequest("evil.example:8486", null, null));
    }

    @Test
    public void httpQueryNullSafeAndMethodErrorInIndonesian() throws Exception {
        assertTrue(Http.parseQuery(null).isEmpty());
        assertTrue(Http.parseQuery("").isEmpty());
        assertEquals("1", Http.parseQuery("a=1&b=2").get("a"));

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        assertFalse(Http.post("GET", out));
        String reply = new String(out.toByteArray(), StandardCharsets.UTF_8);
        assertTrue(reply, reply.contains("405 Method Not Allowed"));
        assertTrue(reply, reply.contains("Gunakan POST."));
    }

    @Test
    public void playUpdatesParseHandlesNullAndEmpty() {
        assertTrue(PlayUpdates.parse(null).isEmpty());
        assertTrue(PlayUpdates.parse("").isEmpty());
    }

    @Test
    public void prayerDayMatcherSupportsPaddedAndSingleDigitDates() {
        assertTrue(PrayerPanel.matchesDay("01-10-2026", 1));
        assertTrue(PrayerPanel.matchesDay("1-10-2026", 1));
        assertTrue(PrayerPanel.matchesDay("9-10-2026", 9));
        assertTrue(PrayerPanel.matchesDay("20-10-2026", 20));
        assertFalse(PrayerPanel.matchesDay("10-10-2026", 1));
        assertFalse(PrayerPanel.matchesDay("", 1));
        assertFalse(PrayerPanel.matchesDay(null, 1));
        assertEquals("", PrayerPanel.hijri(null));
        assertEquals("19 Jumadil Awal 1448H", PrayerPanel.hijri("1448-05-19"));
    }

    @Test
    public void corruptShapesAndGribHeadersDoNotAllocateUnboundedArrays() throws Exception {
        assertTrue(Countries.shapesFromBytes(null).isEmpty());
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        DataOutputStream dos = new DataOutputStream(bos);
        dos.writeInt(1);
        dos.writeUTF("Test");
        dos.writeInt(Integer.MAX_VALUE); // corrupt ring count
        dos.flush();
        assertTrue(Countries.shapesFromBytes(bos.toByteArray()).isEmpty());

        assertTrue(Grib.read(null).isEmpty());
        // GRIB header claiming 40 bytes total with huge nx/ny in a truncated section 3.
        byte[] badGrib = new byte[40];
        badGrib[0] = 'G'; badGrib[1] = 'R'; badGrib[2] = 'I'; badGrib[3] = 'B';
        badGrib[15] = 40;
        badGrib[19] = 10; badGrib[20] = 3; // section 3 with length 10 (< 38 required)
        assertTrue(Grib.read(badGrib).isEmpty());
    }

    @Test
    public void updateCheckValidatesReleaseTagsAndGlobeHandlesNullZones() {
        assertTrue(UpdateCheck.validTag("v1.2.30-build41"));
        assertFalse(UpdateCheck.validTag(null));
        assertFalse(UpdateCheck.validTag(""));
        assertFalse(UpdateCheck.validTag("1.2.30"));
        assertFalse(UpdateCheck.validTag("v1.2.30/../../evil"));
        assertFalse(UpdateCheck.validTag("v1.2.30?foo=bar"));

        assertFalse(Globe.knowsZone(null));
        Globe.registerZone(null, 0, 0);
        assertEquals(-6.17638, Globe.zonePlace(null)[0], 1e-4);
    }

    private static SoccerParse.Row makeRow(int rank, String name, int played, int points) {
        SoccerParse.Row r = new SoccerParse.Row();
        r.rank = rank;
        r.name = name;
        r.played = played;
        r.points = points;
        return r;
    }

    @Test
    public void compactFavoriteStandingsKeepsLeaderAndOutOfTopFavorite() {
        SoccerParse.Data data = new SoccerParse.Data();
        data.table.add(makeRow(1, "Persib Bandung", 20, 45));
        data.table.add(makeRow(2, "Persebaya Surabaya", 20, 41));
        data.table.add(makeRow(3, "Dewa United", 20, 38));
        data.table.add(makeRow(4, "Persija Jakarta", 20, 37));
        data.table.add(makeRow(9, "PSM Makassar", 20, 29));

        // No favorite selected: full 4-row top standings preserved.
        java.util.List<SoccerParse.Baris> top4 = SoccerParse.barisKlasemen(data, "");
        assertEquals(4, top4.size());
        assertEquals("Persija Jakarta", top4.get(3).row.name);

        // Favorite ranked #9: compact favorite view keeps #1 leader + #9 favorite (2 rows).
        java.util.List<SoccerParse.Baris> withFav = SoccerParse.barisKlasemen(data, "PSM Makassar");
        java.util.List<SoccerParse.Baris> compactFav = SoccerPanel.barisFavoritRingkas(withFav);
        assertEquals(2, compactFav.size());
        assertEquals("Persib Bandung", compactFav.get(0).row.name);
        assertEquals("PSM Makassar", compactFav.get(1).row.name);
        assertTrue(compactFav.get(1).favorit);
        assertEquals(2, LauncherSettings.CLOCK_24);
    }
}
