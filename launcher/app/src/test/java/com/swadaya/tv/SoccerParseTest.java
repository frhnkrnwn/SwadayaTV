package com.swadaya.tv;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.List;

/** Logika fokus tim favorit untuk kartu Sepak bola: baris klasemen, laga berikutnya, form, hitung mundur. */
public class SoccerParseTest {
    private static final long JAM = 3600_000L;
    private static final long NOW = 1_796_000_000_000L;

    private static SoccerParse.Row row(int rank, String name, int played, int points) {
        SoccerParse.Row r = new SoccerParse.Row();
        r.rank = rank;
        r.name = name;
        r.played = played;
        r.points = points;
        return r;
    }

    private static SoccerParse.Match match(String home, String away, long t, int state,
                                           String hs, String as) {
        SoccerParse.Match m = new SoccerParse.Match();
        m.home = home;
        m.away = away;
        m.utcTime = t;
        m.state = state;
        m.homeScore = hs;
        m.awayScore = as;
        return m;
    }

    /** Klasemen 8 tim; Chelsea di peringkat 7 (di luar 5 besar). */
    private static SoccerParse.Data tabel8() {
        SoccerParse.Data d = new SoccerParse.Data();
        d.table.add(row(1, "Arsenal", 13, 29));
        d.table.add(row(2, "Manchester City", 13, 23));
        d.table.add(row(3, "Brighton & Hove Albion", 13, 22));
        d.table.add(row(4, "Liverpool", 13, 22));
        d.table.add(row(5, "AFC Bournemouth", 13, 21));
        d.table.add(row(6, "Brentford", 13, 20));
        d.table.add(row(7, "Chelsea", 13, 16));
        d.table.add(row(8, "Everton", 13, 15));
        return d;
    }

    @Test
    public void favoritDiLuarLimaBesarTetapTampilTerpisah() {
        List<SoccerParse.Baris> b = SoccerParse.barisKlasemen(tabel8(), "Chelsea");
        assertEquals(7, b.size()); // 5 besar + pemisah + baris favorit
        assertTrue(b.get(5).pemisah);
        assertTrue(b.get(6).favorit);
        assertEquals("Chelsea", b.get(6).row.name);
        assertEquals(7, b.get(6).row.rank);
        for (int i = 0; i < 5; i++) assertFalse(b.get(i).favorit);
    }

    @Test
    public void favoritDiLimaBesarTerhighlightDiTempatnya() {
        List<SoccerParse.Baris> b = SoccerParse.barisKlasemen(tabel8(), "Liverpool");
        assertEquals(5, b.size());
        assertTrue(b.get(3).favorit);
        assertEquals(4, b.get(3).row.rank);
    }

    @Test
    public void tanpaFavoritHanyaLimaBesar() {
        List<SoccerParse.Baris> b = SoccerParse.barisKlasemen(tabel8(), "");
        assertEquals(5, b.size());
        for (SoccerParse.Baris x : b) assertFalse(x.favorit);
    }

    @Test
    public void favoritTidakDitemukanTidakMengarangBaris() {
        List<SoccerParse.Baris> b = SoccerParse.barisKlasemen(tabel8(), "Persib Bandung");
        assertEquals(5, b.size());
        for (SoccerParse.Baris x : b) assertFalse(x.favorit);
        assertNull(SoccerParse.barisFavorit(tabel8(), "Persib Bandung"));
    }

    @Test
    public void lagaBerikutnyaMemilihYangTerjadwalTerdekat() {
        SoccerParse.Data d = tabel8();
        d.matches.add(match("Chelsea", "Arsenal", NOW - 2 * JAM, SoccerParse.ST_FINISHED, "1", "0"));
        d.matches.add(match("Liverpool", "Chelsea", NOW + 72 * JAM, SoccerParse.ST_SCHEDULED, "", ""));
        d.matches.add(match("Crystal Palace", "Chelsea", NOW + 5 * JAM, SoccerParse.ST_SCHEDULED, "", ""));
        SoccerParse.Match next = SoccerParse.lagaBerikutnya(d, "Chelsea");
        assertNotNull(next);
        assertEquals("Crystal Palace", next.home);
        List<SoccerParse.Match> after = SoccerParse.lagaSetelahnya(d, "Chelsea", next, 2);
        assertEquals(1, after.size());
        assertEquals("Liverpool", after.get(0).home);
    }

    @Test
    public void lagaBerikutnyaMendahulukanYangSedangMain() {
        SoccerParse.Data d = tabel8();
        d.matches.add(match("Chelsea", "Arsenal", NOW + 5 * JAM, SoccerParse.ST_SCHEDULED, "", ""));
        d.matches.add(match("Everton", "Chelsea", NOW - JAM / 2, SoccerParse.ST_LIVE, "0", "1"));
        SoccerParse.Match next = SoccerParse.lagaBerikutnya(d, "Chelsea");
        assertNotNull(next);
        assertEquals(SoccerParse.ST_LIVE, next.state);
    }

    @Test
    public void formTerakhirDariSudutPandangFavorit() {
        SoccerParse.Data d = tabel8();
        // Dari yang terbaru: kalah tandang, seri kandang, menang tandang, menang kandang.
        d.matches.add(match("Arsenal", "Chelsea", NOW - 1 * JAM, SoccerParse.ST_FINISHED, "2", "0"));
        d.matches.add(match("Chelsea", "Everton", NOW - 24 * JAM, SoccerParse.ST_FINISHED, "1", "1"));
        d.matches.add(match("Brentford", "Chelsea", NOW - 48 * JAM, SoccerParse.ST_FINISHED, "0", "3"));
        d.matches.add(match("Chelsea", "Liverpool", NOW - 72 * JAM, SoccerParse.ST_FINISHED, "2", "1"));
        List<Integer> f = SoccerParse.formTerakhir(d, "Chelsea");
        assertEquals(4, f.size());
        // Kronologis (terlama dulu): menang, menang, seri, kalah.
        assertEquals(Integer.valueOf(1), f.get(0));
        assertEquals(Integer.valueOf(1), f.get(1));
        assertEquals(Integer.valueOf(0), f.get(2));
        assertEquals(Integer.valueOf(-1), f.get(3));
        SoccerParse.Match last = SoccerParse.lagaTerakhir(d, "Chelsea");
        assertNotNull(last);
        assertEquals("Arsenal", last.home);
    }

    @Test
    public void hitungMundurSesuaiFormatReferensi() {
        assertEquals("3j 49mnt", SoccerParse.hitungMundur(NOW + 3 * JAM + 49 * 60_000L, NOW));
        assertEquals("45mnt", SoccerParse.hitungMundur(NOW + 45 * 60_000L, NOW));
        assertEquals("2 hari 3j", SoccerParse.hitungMundur(NOW + 51 * JAM, NOW));
        assertEquals("sebentar lagi", SoccerParse.hitungMundur(NOW + 30_000L, NOW));
        assertEquals("", SoccerParse.hitungMundur(NOW - 1, NOW));
    }

    @Test
    public void logoIkutTersimpanDiCache() {
        SoccerParse.Data d = tabel8();
        d.table.get(6).logo = "https://a.espncdn.com/i/teamlogos/soccer/500/363.png";
        SoccerParse.Data back = SoccerParse.fromJson(SoccerParse.toJson(d));
        assertNotNull(back);
        assertEquals("https://a.espncdn.com/i/teamlogos/soccer/500/363.png", back.table.get(6).logo);
    }
}
