package com.swadaya.tv;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.List;

public class LiveWallpapersTest {

    private static final String KATALOG = "{\"versi\":1,\"video\":["
            + "{\"id\":\"hujan-kaca\",\"judul\":\"Hujan di Kaca\",\"file\":\"hujan-kaca.mp4\","
            + "\"thumb\":\"hujan-kaca.jpg\",\"ukuran\":3000000,"
            + "\"kondisi\":[\"hujan\"],\"fase\":[\"siang\",\"malam\"]},"
            + "{\"id\":\"hujan-malam-kota\",\"judul\":\"Kota Hujan Malam\",\"file\":\"kota.mp4\","
            + "\"thumb\":\"kota.jpg\",\"ukuran\":2000000,"
            + "\"kondisi\":[\"Hujan\"],\"fase\":[\"malam\"]},"
            + "{\"id\":\"laut-pagi\",\"judul\":\"Laut Pagi\",\"file\":\"laut.mp4\","
            + "\"thumb\":\"\",\"ukuran\":0,\"kondisi\":[\"cerah\"],\"fase\":[\"pagi\"]},"
            + "{\"id\":\"rusak\",\"judul\":\"Tanpa berkas\"},"
            + "{\"id\":\"jalan/lurus\",\"judul\":\"Id miring\",\"file\":\"x.mp4\"}"
            + "]}";

    // ---------------------------------------------------------------- catalogue parsing

    @Test
    public void parseKeepsUsableEntriesAndFields() {
        List<LiveWallpapers.Entry> all = LiveWallpapers.parseCatalog(KATALOG);
        assertEquals(3, all.size()); // no file, and an id with a slash, are dropped
        LiveWallpapers.Entry e = all.get(0);
        assertEquals("hujan-kaca", e.id);
        assertEquals("Hujan di Kaca", e.title);
        assertEquals("hujan-kaca.mp4", e.file);
        assertEquals("hujan-kaca.jpg", e.thumb);
        assertEquals(3000000L, e.size);
        assertEquals(List.of("hujan"), e.kondisi);
        assertEquals(List.of("siang", "malam"), e.fase);
        // Tags are lower-cased, so "Hujan" in the document matches the "hujan" pick.
        assertEquals(List.of("hujan"), all.get(1).kondisi);
        assertEquals("", all.get(2).thumb);
        assertEquals(0L, all.get(2).size);
    }

    @Test
    public void parseOfBrokenDocumentsIsEmpty() {
        assertTrue(LiveWallpapers.parseCatalog(null).isEmpty());
        assertTrue(LiveWallpapers.parseCatalog("").isEmpty());
        assertTrue(LiveWallpapers.parseCatalog("bukan json").isEmpty());
        assertTrue(LiveWallpapers.parseCatalog("{}").isEmpty());
        assertTrue(LiveWallpapers.parseCatalog("{\"video\":[]}").isEmpty());
    }

    @Test
    public void parseDropsPathTraversalInIdFileOrThumb() {
        String evil = "{\"versi\":1,\"video\":["
                + "{\"id\":\"ok\",\"judul\":\"Aman\",\"file\":\"aman.mp4\",\"thumb\":\"../../evil.jpg\"},"
                + "{\"id\":\"..\",\"judul\":\"DotDot\",\"file\":\"aman.mp4\",\"thumb\":\"\"},"
                + "{\"id\":\"ok2\",\"judul\":\"Backslash\",\"file\":\"sub\\\\aman.mp4\",\"thumb\":\"\"},"
                + "{\"id\":\"ok3\",\"judul\":\"ThumbSlash\",\"file\":\"aman.mp4\",\"thumb\":\"sub/t.jpg\"},"
                + "{\"id\":\"aman\",\"judul\":\"Bersih\",\"file\":\"aman.mp4\",\"thumb\":\"aman.jpg\"}"
                + "]}";
        List<LiveWallpapers.Entry> parsed = LiveWallpapers.parseCatalog(evil);
        assertEquals(1, parsed.size());
        assertEquals("aman", parsed.get(0).id);
        assertFalse(LiveWallpapers.safeFlatName(".."));
        assertFalse(LiveWallpapers.safeFlatName("."));
        assertFalse(LiveWallpapers.safeFlatName("../x.mp4"));
        assertFalse(LiveWallpapers.safeFlatName("a\\b.mp4"));
        assertTrue(LiveWallpapers.safeFlatName("liburan-keluarga.mp4"));
    }

    @Test
    public void entryFindsById() {
        List<LiveWallpapers.Entry> all = LiveWallpapers.parseCatalog(KATALOG);
        assertEquals("Laut Pagi", LiveWallpapers.entry(all, "laut-pagi").title);
        assertNull(LiveWallpapers.entry(all, "tidak-ada"));
        assertNull(LiveWallpapers.entry(all, null));
    }

    // ---------------------------------------------------------------- choices

    @Test
    public void choiceKinds() {
        assertTrue(LiveWallpapers.isVideo("live:hujan-kaca"));
        assertTrue(LiveWallpapers.isVideo("livefile:liburan.mp4"));
        assertTrue(LiveWallpapers.isVideo(LiveWallpapers.AUTO));
        assertFalse(LiveWallpapers.isVideo("bing"));
        assertFalse(LiveWallpapers.isVideo("file:foto.jpg"));
        assertFalse(LiveWallpapers.isVideo(null));
        assertTrue(LiveWallpapers.isOwn("livefile:liburan.mp4"));
        assertFalse(LiveWallpapers.isOwn("live:hujan-kaca"));
        assertFalse(LiveWallpapers.isOwn(LiveWallpapers.AUTO));
        assertEquals("hujan-kaca", LiveWallpapers.liveId("live:hujan-kaca"));
        assertNull(LiveWallpapers.liveId("livefile:liburan.mp4"));
        assertEquals("liburan.mp4", LiveWallpapers.fileName("livefile:liburan.mp4"));
        assertNull(LiveWallpapers.fileName("live:hujan-kaca"));
    }

    // ---------------------------------------------------------------- weather and time tags

    @Test
    public void kondisiFollowsBmkgCodes() {
        assertEquals("cerah", LiveWallpapers.kondisiUntukKode(0));
        assertEquals("cerah", LiveWallpapers.kondisiUntukKode(1));
        assertEquals("berawan", LiveWallpapers.kondisiUntukKode(2));
        assertEquals("mendung", LiveWallpapers.kondisiUntukKode(3));
        assertEquals("mendung", LiveWallpapers.kondisiUntukKode(45)); // fog
        assertEquals("hujan", LiveWallpapers.kondisiUntukKode(51));  // drizzle
        assertEquals("hujan", LiveWallpapers.kondisiUntukKode(61));
        assertEquals("hujan", LiveWallpapers.kondisiUntukKode(82));
        assertEquals("petir", LiveWallpapers.kondisiUntukKode(95));
        assertEquals("petir", LiveWallpapers.kondisiUntukKode(96));
        assertEquals("petir", LiveWallpapers.kondisiUntukKode(99));
        assertNull(LiveWallpapers.kondisiUntukKode(-1)); // no reading: fase alone decides
        assertNull(LiveWallpapers.kondisiUntukKode(71)); // snow says nothing here
    }

    @Test
    public void faseFollowsTheClock() {
        assertEquals("malam", LiveWallpapers.faseUntukJam(0));
        assertEquals("malam", LiveWallpapers.faseUntukJam(4));
        assertEquals("pagi", LiveWallpapers.faseUntukJam(5));
        assertEquals("pagi", LiveWallpapers.faseUntukJam(10));
        assertEquals("siang", LiveWallpapers.faseUntukJam(11));
        assertEquals("siang", LiveWallpapers.faseUntukJam(14));
        assertEquals("sore", LiveWallpapers.faseUntukJam(15));
        assertEquals("sore", LiveWallpapers.faseUntukJam(17));
        assertEquals("malam", LiveWallpapers.faseUntukJam(18));
        assertEquals("malam", LiveWallpapers.faseUntukJam(23));
        assertEquals("siang", LiveWallpapers.faseBerikut("pagi"));
        assertEquals("sore", LiveWallpapers.faseBerikut("siang"));
        assertEquals("malam", LiveWallpapers.faseBerikut("sore"));
        assertEquals("pagi", LiveWallpapers.faseBerikut("malam"));
    }

    // ---------------------------------------------------------------- the auto pick

    @Test
    public void pilihMatchesKondisiAndFase() {
        List<LiveWallpapers.Entry> all = LiveWallpapers.parseCatalog(KATALOG);
        assertEquals("hujan-kaca", LiveWallpapers.pilih(all, "hujan", "siang", 0).id);
        assertEquals("laut-pagi", LiveWallpapers.pilih(all, "cerah", "pagi", 0).id);
    }

    @Test
    public void pilihRotatesAmongMatchesBySeed() {
        List<LiveWallpapers.Entry> all = LiveWallpapers.parseCatalog(KATALOG);
        // Two entries match hujan + malam; the day seed walks through them fairly.
        assertEquals("hujan-kaca", LiveWallpapers.pilih(all, "hujan", "malam", 0).id);
        assertEquals("hujan-malam-kota", LiveWallpapers.pilih(all, "hujan", "malam", 1).id);
        assertEquals("hujan-kaca", LiveWallpapers.pilih(all, "hujan", "malam", 2).id);
        assertEquals("hujan-malam-kota", LiveWallpapers.pilih(all, "hujan", "malam", -1).id);
    }

    @Test
    public void pilihFallsBackToFaseAlone() {
        List<LiveWallpapers.Entry> all = LiveWallpapers.parseCatalog(KATALOG);
        // No weather (null) and a kondisi with no video both end up picking by fase alone.
        assertEquals("hujan-kaca", LiveWallpapers.pilih(all, null, "siang", 0).id);
        assertEquals("laut-pagi", LiveWallpapers.pilih(all, "petir", "pagi", 0).id);
    }

    @Test
    public void pilihWithoutAnyMatchKeepsTheScreen() {
        List<LiveWallpapers.Entry> all = LiveWallpapers.parseCatalog(KATALOG);
        assertNull(LiveWallpapers.pilih(List.of(), "hujan", "malam", 0));
        assertNull(LiveWallpapers.pilih(all, "cerah", "sore", 0)); // no sore video at all
    }
}
