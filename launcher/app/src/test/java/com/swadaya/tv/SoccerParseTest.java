package com.swadaya.tv;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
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

    /** Klasemen 12 tim; Chelsea di peringkat 11 (jauh di luar 4 besar). */
    private static SoccerParse.Data tabel12() {
        SoccerParse.Data d = new SoccerParse.Data();
        d.table.add(row(1, "Arsenal", 12, 29));
        d.table.add(row(2, "Manchester City", 12, 23));
        d.table.add(row(3, "Brighton & Hove Albion", 12, 22));
        d.table.add(row(4, "Liverpool", 12, 22));
        d.table.add(row(5, "AFC Bournemouth", 12, 21));
        d.table.add(row(6, "Brentford", 12, 20));
        d.table.add(row(7, "Tottenham Hotspur", 12, 19));
        d.table.add(row(8, "Newcastle United", 12, 18));
        d.table.add(row(9, "Aston Villa", 12, 17));
        d.table.add(row(10, "Fulham", 12, 16));
        d.table.add(row(11, "Chelsea", 12, 15));
        d.table.add(row(12, "Everton", 12, 12));
        return d;
    }

    private static void tanpaPemisah(List<SoccerParse.Baris> b) {
        for (SoccerParse.Baris x : b) assertFalse(x.pemisah);
    }

    @Test
    public void favoritDiLuarEmpatBesarTetapTampilTerpisah() {
        List<SoccerParse.Baris> b = SoccerParse.barisKlasemen(tabel8(), "Chelsea");
        assertEquals(5, b.size()); // 3 besar + pemisah + baris favorit
        assertTrue(b.get(3).pemisah);
        assertTrue(b.get(4).favorit);
        assertEquals("Chelsea", b.get(4).row.name);
        assertEquals(7, b.get(4).row.rank);
        for (int i = 0; i < 3; i++) assertFalse(b.get(i).favorit);
    }

    @Test
    public void favoritPeringkatSatuDiJendelaLimaBesar() {
        List<SoccerParse.Baris> b = SoccerParse.barisKlasemen(tabel12(), "Arsenal");
        assertEquals(5, b.size());
        tanpaPemisah(b);
        assertTrue(b.get(0).favorit);
        assertEquals(1, b.get(0).row.rank);
        for (int i = 1; i < 5; i++) assertFalse(b.get(i).favorit);
    }

    @Test
    public void favoritPeringkatEmpatDiJendelaLimaBesar() {
        List<SoccerParse.Baris> b = SoccerParse.barisKlasemen(tabel8(), "Liverpool");
        assertEquals(5, b.size());
        tanpaPemisah(b);
        assertTrue(b.get(3).favorit);
        assertEquals(4, b.get(3).row.rank);
    }

    @Test
    public void favoritPeringkatLimaTampilTerpisah() {
        List<SoccerParse.Baris> b = SoccerParse.barisKlasemen(tabel12(), "AFC Bournemouth");
        assertEquals(5, b.size()); // 3 besar + pemisah + baris favorit
        assertTrue(b.get(3).pemisah);
        assertTrue(b.get(4).favorit);
        assertEquals(5, b.get(4).row.rank);
        for (int i = 0; i < 3; i++) assertFalse(b.get(i).favorit);
    }

    @Test
    public void favoritPeringkatSebelasTampilTerpisah() {
        List<SoccerParse.Baris> b = SoccerParse.barisKlasemen(tabel12(), "Chelsea");
        assertEquals(5, b.size()); // 3 besar + pemisah + baris favorit
        assertTrue(b.get(3).pemisah);
        assertTrue(b.get(4).favorit);
        assertEquals("Chelsea", b.get(4).row.name);
        assertEquals(11, b.get(4).row.rank);
        for (int i = 0; i < 3; i++) assertFalse(b.get(i).favorit);
    }

    @Test
    public void tanpaFavoritHanyaEmpatBesar() {
        List<SoccerParse.Baris> b = SoccerParse.barisKlasemen(tabel8(), "");
        assertEquals(4, b.size());
        tanpaPemisah(b);
        for (SoccerParse.Baris x : b) assertFalse(x.favorit);
    }

    @Test
    public void favoritTidakDitemukanTidakMengarangBaris() {
        List<SoccerParse.Baris> b = SoccerParse.barisKlasemen(tabel8(), "Persib Bandung");
        assertEquals(4, b.size());
        tanpaPemisah(b);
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

    // ---- skor live: keputusan jendela + penggabungan polling ----

    private static final String KICKOFF_ISO = "2026-11-29T17:30Z";

    /** JSON scoreboard ESPN minimal untuk satu laga Chelsea vs Everton. */
    private static String papanEspn(String id, String state, String name, String shortDetail,
                                    String clock, String hs, String as) {
        return "{\"events\":[{\"id\":\"" + id + "\",\"date\":\"" + KICKOFF_ISO + "\","
                + "\"status\":{\"displayClock\":\"" + clock + "\",\"type\":{\"state\":\"" + state
                + "\",\"name\":\"" + name + "\",\"shortDetail\":\"" + shortDetail
                + "\",\"completed\":" + "post".equals(state) + "}},"
                + "\"competitions\":[{\"competitors\":["
                + "{\"homeAway\":\"home\",\"team\":{\"displayName\":\"Chelsea\"},\"score\":\"" + hs + "\"},"
                + "{\"homeAway\":\"away\",\"team\":{\"displayName\":\"Everton\"},\"score\":\"" + as + "\"}"
                + "]}]}]}";
    }

    private static SoccerParse.Data papan(String json) throws Exception {
        SoccerParse.Data d = new SoccerParse.Data();
        SoccerParse.parseEspnScoreboard(json, d);
        return d;
    }

    @Test
    public void jendelaLiveDariStatusLiveSinkron() {
        SoccerParse.Data d = new SoccerParse.Data();
        SoccerParse.Match m = match("Chelsea", "Everton", NOW - JAM, SoccerParse.ST_LIVE, "1", "0");
        d.matches.add(m);
        assertSame(m, SoccerParse.lagaLive(d, "Chelsea", NOW));
        assertTrue(SoccerParse.jendelaLive(d, "Chelsea", NOW));
    }

    @Test
    public void jendelaLiveDariKickoffLewatBelumSelesai() {
        SoccerParse.Data d = new SoccerParse.Data();
        d.matches.add(match("Chelsea", "Everton", NOW - 30 * 60_000L, SoccerParse.ST_SCHEDULED, "", ""));
        assertNotNull(SoccerParse.lagaLive(d, "Chelsea", NOW));
    }

    @Test
    public void jendelaLiveTertutupDiLuarRentang() {
        // belum kick-off
        SoccerParse.Data d = new SoccerParse.Data();
        d.matches.add(match("Chelsea", "Everton", NOW + JAM, SoccerParse.ST_SCHEDULED, "", ""));
        assertNull(SoccerParse.lagaLive(d, "Chelsea", NOW));
        // kick-off sudah 5 jam lalu tapi belum tercatat selesai: di luar jendela 3,5 jam
        SoccerParse.Data d2 = new SoccerParse.Data();
        d2.matches.add(match("Chelsea", "Everton", NOW - 5 * JAM, SoccerParse.ST_SCHEDULED, "", ""));
        assertNull(SoccerParse.lagaLive(d2, "Chelsea", NOW));
        // status live basi (kick-off 5 jam lalu) juga tertutup
        SoccerParse.Data d3 = new SoccerParse.Data();
        d3.matches.add(match("Chelsea", "Everton", NOW - 5 * JAM, SoccerParse.ST_LIVE, "1", "0"));
        assertNull(SoccerParse.lagaLive(d3, "Chelsea", NOW));
        // sudah selesai dan ditunda sama-sama tertutup
        SoccerParse.Data d4 = new SoccerParse.Data();
        d4.matches.add(match("Chelsea", "Everton", NOW - JAM, SoccerParse.ST_FINISHED, "2", "1"));
        d4.matches.add(match("Arsenal", "Chelsea", NOW - 30 * 60_000L, SoccerParse.ST_OFF, "", ""));
        assertNull(SoccerParse.lagaLive(d4, "Chelsea", NOW));
        // laga live tim lain tidak membuka jendela; tanpa favorit juga tidak
        SoccerParse.Data d5 = new SoccerParse.Data();
        d5.matches.add(match("Arsenal", "Everton", NOW - JAM, SoccerParse.ST_LIVE, "0", "0"));
        assertNull(SoccerParse.lagaLive(d5, "Chelsea", NOW));
        assertNull(SoccerParse.lagaLive(d5, "", NOW));
    }

    @Test
    public void gabungSkorLiveMemperbaruiFavoritSaja() throws Exception {
        long t0 = SoccerParse.parseIso(KICKOFF_ISO);
        SoccerParse.Data d = new SoccerParse.Data();
        SoccerParse.Match fav = match("Chelsea", "Everton", t0, SoccerParse.ST_SCHEDULED, "", "");
        fav.id = "401";
        SoccerParse.Match lain = match("Arsenal", "Liverpool", t0, SoccerParse.ST_SCHEDULED, "", "");
        lain.id = "402";
        d.matches.add(fav);
        d.matches.add(lain);

        SoccerParse.Data papan = papan(papanEspn("401", "in", "STATUS_IN_PROGRESS", "67'", "67'", "2", "1"));
        assertTrue(SoccerParse.gabungSkorLive(d, papan, fav));
        assertEquals(SoccerParse.ST_LIVE, fav.state);
        assertEquals("2", fav.homeScore);
        assertEquals("1", fav.awayScore);
        assertEquals("67'", fav.detail);
        // laga lain tidak disentuh
        assertEquals(SoccerParse.ST_SCHEDULED, lain.state);
        assertEquals("", lain.homeScore);
    }

    @Test
    public void gabungSkorLiveTanpaPerubahanFalse() throws Exception {
        long t0 = SoccerParse.parseIso(KICKOFF_ISO);
        SoccerParse.Data d = new SoccerParse.Data();
        SoccerParse.Match fav = match("Chelsea", "Everton", t0, SoccerParse.ST_LIVE, "2", "1");
        fav.id = "401";
        fav.detail = "67'";
        d.matches.add(fav);
        SoccerParse.Data papan = papan(papanEspn("401", "in", "STATUS_IN_PROGRESS", "67'", "67'", "2", "1"));
        assertFalse(SoccerParse.gabungSkorLive(d, papan, fav));
    }

    @Test
    public void gabungSkorLiveCocokNamaBilaIdBeda() throws Exception {
        long t0 = SoccerParse.parseIso(KICKOFF_ISO);
        SoccerParse.Data d = new SoccerParse.Data();
        SoccerParse.Match fav = match("Chelsea", "Everton", t0, SoccerParse.ST_SCHEDULED, "", "");
        fav.id = "704123"; // id versi football-data, beda dari id event ESPN
        d.matches.add(fav);
        SoccerParse.Data papan = papan(papanEspn("401", "in", "STATUS_IN_PROGRESS", "12'", "12'", "1", "0"));
        assertTrue(SoccerParse.gabungSkorLive(d, papan, fav));
        assertEquals(SoccerParse.ST_LIVE, fav.state);
        assertEquals("1", fav.homeScore);
    }

    @Test
    public void gabungSkorLiveLagaTidakAdaDiPapan() throws Exception {
        long t0 = SoccerParse.parseIso(KICKOFF_ISO);
        SoccerParse.Data d = new SoccerParse.Data();
        SoccerParse.Match fav = match("Chelsea", "Everton", t0, SoccerParse.ST_SCHEDULED, "", "");
        fav.id = "401";
        d.matches.add(fav);
        // papan berisi laga lain (tim berbeda)
        String json = papanEspn("555", "in", "STATUS_IN_PROGRESS", "30'", "30'", "0", "0")
                .replace("Chelsea", "Arsenal").replace("Everton", "Liverpool");
        assertFalse(SoccerParse.gabungSkorLive(d, papan(json), fav));
        assertEquals(SoccerParse.ST_SCHEDULED, fav.state);
    }

    @Test
    public void gabungSkorLiveEntriTerjadwalTidakMenimpa() throws Exception {
        long t0 = SoccerParse.parseIso(KICKOFF_ISO);
        SoccerParse.Data d = new SoccerParse.Data();
        SoccerParse.Match fav = match("Chelsea", "Everton", t0, SoccerParse.ST_SCHEDULED, "", "");
        fav.id = "401";
        d.matches.add(fav);
        SoccerParse.Data papan = papan(papanEspn("401", "pre", "STATUS_SCHEDULED", "", "", "0", "0"));
        assertFalse(SoccerParse.gabungSkorLive(d, papan, fav));
        assertEquals(SoccerParse.ST_SCHEDULED, fav.state);
    }

    @Test
    public void lagaSelesaiMenutupJendelaLive() throws Exception {
        long t0 = SoccerParse.parseIso(KICKOFF_ISO);
        long saatMain = t0 + 2 * JAM; // dua jam setelah kick-off: masih di jendela
        SoccerParse.Data d = new SoccerParse.Data();
        SoccerParse.Match fav = match("Chelsea", "Everton", t0, SoccerParse.ST_SCHEDULED, "", "");
        fav.id = "401";
        d.matches.add(fav);
        assertNotNull(SoccerParse.lagaLive(d, "Chelsea", saatMain));

        SoccerParse.Data papan = papan(papanEspn("401", "post", "STATUS_FULLTIME", "FT", "", "2", "1"));
        assertTrue(SoccerParse.gabungSkorLive(d, papan, fav));
        assertEquals(SoccerParse.ST_FINISHED, fav.state);
        assertEquals("2", fav.homeScore);
        assertEquals("1", fav.awayScore);
        assertEquals("FT", fav.detail);
        // mode live berhenti: jendela tertutup
        assertNull(SoccerParse.lagaLive(d, "Chelsea", saatMain));
        assertFalse(SoccerParse.jendelaLive(d, "Chelsea", saatMain));
    }

    /** JSON klasemen ESPN ringkas (bentuk children -> standings -> entries seperti API v2). */
    private static String klasemenEspn(String nama, String id, int rank, int main,
                                       int menang, int seri, int kalah, int poin, int gd) {
        return "{\"children\":[{\"name\":\"2026-27 English Premier League\",\"standings\":{"
                + "\"seasonDisplayName\":\"2026-27 English Premier League\",\"entries\":[{"
                + "\"team\":{\"id\":\"" + id + "\",\"displayName\":\"" + nama + "\","
                + "\"logos\":[{\"href\":\"https://a.espncdn.com/i/teamlogos/soccer/500/" + id + ".png\"}]},"
                + "\"note\":{\"color\":\"#81D43F\"},"
                + "\"stats\":["
                + "{\"name\":\"rank\",\"value\":" + rank + "},"
                + "{\"name\":\"gamesPlayed\",\"value\":" + main + "},"
                + "{\"name\":\"wins\",\"value\":" + menang + "},"
                + "{\"name\":\"ties\",\"value\":" + seri + "},"
                + "{\"name\":\"losses\",\"value\":" + kalah + "},"
                + "{\"name\":\"points\",\"value\":" + poin + "},"
                + "{\"name\":\"pointDifferential\",\"value\":" + gd + "}"
                + "]}]}}]}";
    }

    @Test
    public void klasemenEspnLangsungTerbacaLengkapDenganLogo() throws Exception {
        // Regresi 5 Des 2026: klasemen dari snapshot server membeku sehari penuh;
        // parser klasemen ESPN langsung harus membawa angka + id + crest yang benar.
        SoccerParse.Data d = new SoccerParse.Data();
        SoccerParse.parseEspnStandings(klasemenEspn("Chelsea", "363", 6, 14, 7, 1, 6, 22, 3), d);
        assertEquals(1, d.table.size());
        SoccerParse.Row r = d.table.get(0);
        assertEquals("Chelsea", r.name);
        assertEquals(6, r.rank);
        assertEquals(14, r.played);
        assertEquals(7, r.won);
        assertEquals(1, r.drawn);
        assertEquals(6, r.lost);
        assertEquals(22, r.points);
        assertEquals(3, r.goalDiff);
        assertEquals(363, r.teamId);
        assertEquals("https://a.espncdn.com/i/teamlogos/soccer/500/363.png", r.logo);
        assertTrue(r.qualColor != 0);
        assertEquals("2026-27 English Premier League", d.season);
    }

    @Test
    public void samaTimTidakBentrokAntarKlubSekotaAtauAwalanMirip() {
        assertTrue(SoccerParse.samaTim("Chelsea", "Chelsea FC"));
        assertTrue(SoccerParse.samaTim("Bournemouth", "AFC Bournemouth"));
        assertTrue(SoccerParse.samaTim("Persib", "Persib Bandung"));
        assertFalse(SoccerParse.samaTim("Milan", "Inter Milan"));
        assertFalse(SoccerParse.samaTim("AC Milan", "Inter Milan"));
        assertFalse(SoccerParse.samaTim("Persija Jakarta", "Persijap Jepara"));
        assertFalse(SoccerParse.samaTim("Persija", "Persijap Jepara"));
        assertFalse(SoccerParse.samaTim("Manchester City", "Manchester United"));
        assertFalse(SoccerParse.samaTim("Sporting", "Sporting CP"));
        assertFalse(SoccerParse.samaTim("Sporting CP", "Sporting Braga"));
        assertFalse(SoccerParse.samaTim("", "Chelsea"));
    }

    @Test
    public void statusEspnDiterjemahkanKeBahasaIndonesia() throws Exception {
        SoccerParse.Data tunda = papan(papanEspn("1", "pre", "STATUS_POSTPONED", "Postponed", "", "0", "0"));
        assertEquals(SoccerParse.ST_OFF, tunda.matches.get(0).state);
        assertEquals("Ditunda", tunda.matches.get(0).detail);

        SoccerParse.Data batal = papan(papanEspn("2", "post", "STATUS_CANCELED", "Canceled", "", "0", "0"));
        assertEquals(SoccerParse.ST_OFF, batal.matches.get(0).state);
        assertEquals("Dibatalkan", batal.matches.get(0).detail);

        SoccerParse.Data babak1 = papan(papanEspn("3", "in", "STATUS_FIRST_HALF", "1st Half", "0'", "1", "0"));
        assertEquals(SoccerParse.ST_LIVE, babak1.matches.get(0).state);
        assertEquals("Babak 1", babak1.matches.get(0).detail);

        SoccerParse.Data liveTanpaJam = papan(papanEspn("4", "in", "STATUS_IN_PROGRESS", "LIVE", "", "0", "0"));
        assertEquals(SoccerParse.ST_LIVE, liveTanpaJam.matches.get(0).state);
        assertEquals("", liveTanpaJam.matches.get(0).detail);
    }
}
