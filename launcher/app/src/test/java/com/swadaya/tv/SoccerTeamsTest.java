package com.swadaya.tv;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.List;

/** Daftar tim untuk pemilih tim favorit: ekstraksi dari snapshot, urutan, dan pencocokan nama. */
public class SoccerTeamsTest {

    private static SoccerParse.Row row(int rank, String name, String logo) {
        SoccerParse.Row r = new SoccerParse.Row();
        r.rank = rank;
        r.name = name;
        r.logo = logo;
        r.points = 30 - rank;
        return r;
    }

    /** Klasemen 5 tim, sengaja tidak urut; Chelsea #3 dengan logo. */
    private static SoccerParse.Data tabel5() {
        SoccerParse.Data d = new SoccerParse.Data();
        d.table.add(row(3, "Chelsea", "https://contoh/chelsea.png"));
        d.table.add(row(1, "Arsenal", "https://contoh/arsenal.png"));
        d.table.add(row(5, "Liverpool", ""));
        d.table.add(row(2, "Manchester City", "https://contoh/city.png"));
        d.table.add(row(4, "AS Roma", "https://contoh/roma.png"));
        return d;
    }

    @Test
    public void daftarUrutPeringkatDenganLogo() {
        List<SoccerTeams.Team> teams = SoccerTeams.daftar(tabel5());
        assertEquals(5, teams.size());
        assertEquals("Arsenal", teams.get(0).name);
        assertEquals("Manchester City", teams.get(1).name);
        assertEquals("Chelsea", teams.get(2).name);
        assertEquals("https://contoh/chelsea.png", teams.get(2).logo);
        assertEquals(3, teams.get(2).rank);
        assertEquals("", teams.get(4).logo); // Liverpool memang tanpa logo dari penyedia
    }

    @Test
    public void daftarMelipatTimGanda() {
        SoccerParse.Data d = tabel5();
        d.table.add(row(6, "Chelsea", "https://contoh/chelsea2.png")); // duplikat dari grup lain
        List<SoccerTeams.Team> teams = SoccerTeams.daftar(d);
        assertEquals(5, teams.size());
        assertEquals("https://contoh/chelsea.png", teams.get(2).logo); // yang pertama yang dipakai
    }

    @Test
    public void daftarKosongDanNullAman() {
        assertTrue(SoccerTeams.daftar(null).isEmpty());
        assertTrue(SoccerTeams.daftar(new SoccerParse.Data()).isEmpty());
    }

    @Test
    public void namaKanonikCocokLonggar() {
        List<SoccerTeams.Team> teams = SoccerTeams.daftar(tabel5());
        assertEquals("Chelsea", SoccerTeams.namaKanonik(teams, "chelsea"));
        assertEquals("Chelsea", SoccerTeams.namaKanonik(teams, "CHELSEA"));
        assertEquals("Manchester City", SoccerTeams.namaKanonik(teams, "Manchester City"));
        assertEquals("AS Roma", SoccerTeams.namaKanonik(teams, "AS Roma"));
    }

    @Test
    public void namaKanonikTimAsingNull() {
        List<SoccerTeams.Team> teams = SoccerTeams.daftar(tabel5());
        assertNull(SoccerTeams.namaKanonik(teams, "Persib Bandung"));
        assertNull(SoccerTeams.namaKanonik(teams, ""));
        assertNull(SoccerTeams.namaKanonik(teams, null));
    }

    @Test
    public void indeksFavorit() {
        List<SoccerTeams.Team> teams = SoccerTeams.daftar(tabel5());
        assertEquals(2, SoccerTeams.indeks(teams, "Chelsea"));
        assertEquals(0, SoccerTeams.indeks(teams, "arsenal"));
        assertEquals(-1, SoccerTeams.indeks(teams, "Persija"));
        assertEquals(-1, SoccerTeams.indeks(teams, ""));
    }
}
