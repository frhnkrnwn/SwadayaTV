package com.swadaya.tv;

import java.util.ArrayList;
import java.util.List;

/**
 * Daftar tim dari snapshot satu liga, untuk pemilih tim favorit (TV dan remote HP):
 * semua tim klasemen urut peringkat, lengkap dengan logo — tidak perlu mengetik nama.
 * Murni Java (tanpa API Android) supaya mudah diuji; sumbernya {@link SoccerParse.Data}.
 */
final class SoccerTeams {
    private SoccerTeams() {}

    static final class Team {
        final String name;   // nama persis seperti di snapshot (ini yang disimpan sebagai favorit)
        final String logo;   // URL crest, "" bila penyedia data tidak punya
        final int rank;
        final int points;
        final String group;  // grup (mis. fase grup UCL), "" bila liga biasa

        Team(String name, String logo, int rank, int points, String group) {
            this.name = name;
            this.logo = logo;
            this.rank = rank;
            this.points = points;
            this.group = group;
        }
    }

    /**
     * Semua tim liga dari snapshot, urut peringkat. Baris klasemen yang menyebut tim yang
     * sama dua kali (snapshot gabungan beberapa grup bisa tumpang tindih) dilipat jadi satu —
     * yang pertama (peringkat terbaik) yang dipakai.
     */
    static List<Team> daftar(SoccerParse.Data d) {
        List<Team> out = new ArrayList<>();
        if (d == null) return out;
        for (SoccerParse.Row r : SoccerParse.urutPeringkat(d)) {
            if (r.name == null || r.name.isEmpty()) continue;
            if (cari(out, r.name) != null) continue;
            out.add(new Team(r.name, r.logo == null ? "" : r.logo, r.rank, r.points,
                    r.group == null ? "" : r.group));
        }
        return out;
    }

    /** Tim yang namanya cocok (longgar, seperti pencocokan kartu) dengan {@code nama}, atau null. */
    static Team cari(List<Team> teams, String nama) {
        if (teams == null || nama == null || nama.isEmpty()) return null;
        for (Team t : teams) if (SoccerParse.samaTim(nama, t.name)) return t;
        return null;
    }

    /**
     * Nama kanonik (persis ejaan snapshot) untuk favorit yang tersimpan/dikirim remote,
     * atau null bila tim itu bukan tim liga ini. Yang disimpan selalu nama kanonik ini,
     * supaya logika kartu tidak pernah berubah formatnya.
     */
    static String namaKanonik(List<Team> teams, String nama) {
        Team t = cari(teams, nama);
        return t == null ? null : t.name;
    }

    /** Indeks tim favorit di daftar (untuk fokus awal pemilih), -1 bila tidak ada. */
    static int indeks(List<Team> teams, String nama) {
        if (teams == null || nama == null || nama.isEmpty()) return -1;
        for (int i = 0; i < teams.size(); i++) if (SoccerParse.samaTim(nama, teams.get(i).name)) return i;
        return -1;
    }
}
