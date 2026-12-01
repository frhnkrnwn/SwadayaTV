package com.swadaya.tv;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.nio.charset.StandardCharsets;

public class AktivasiTest {

    // A throwaway key pair made only for these fixtures (generator_aktivasi.py init in a temp
    // folder, private key deleted afterwards). It signs nothing real: production tokens use
    // the public key compiled into Aktivasi, not this one.
    private static final String KUNCI_UJI =
            "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAED6Yi0x3k3hWvbIE2cqRJvgna3Ni3fNjgLG/q5lcdoMLYh9Qxha5W9lmHhzW5DUrY5zBHeVu1PBCS6wLeAnpSYg==";
    // Payload SWTV1|K7X9MP2Q8R|0|PRO (permanent), signed with the throwaway key.
    private static final String TOKEN_PERMANEN =
            "KNLVIVRRPRFTOWBZJVIDEUJYKJ6DA7CQKJHQ.GBCAEIBO4F2EBENFTQFH33RVA5TNGMJWY6DD3VW6X22XQHIH6Z6U6VUKWYBCALFTXLKTC2XFIH7IPKRX6LQTMYDXKHYJEXDOHYL2Q4XA35VILC7S";
    // Payload SWTV1|K7X9MP2Q8R|20200101|PRO (expired 1 Jan 2020), same throwaway key.
    private static final String TOKEN_KEDALUWARSA =
            "KNLVIVRRPRFTOWBZJVIDEUJYKJ6DEMBSGAYDCMBRPRIFETY.GBCAEIC4XJ7YADMWZ2GLNP5AGWR53VXGSR4FGOPLIMMPLGRPIZJPNBDY5MBCAPNYI2WG32XF4VDPCHCMGJKWMZZ3HKRCHVXMHERHREXHH35ADA4C";
    private static final String PERANGKAT = "K7X9MP2Q8R";

    @Test public void base32MatchesRfc4648Vectors() {
        // RFC 4648 test vectors, padding dropped (the form the tokens use).
        String[][] v = {
                {"", ""}, {"f", "MY"}, {"fo", "MZXQ"}, {"foo", "MZXW6"},
                {"foob", "MZXW6YQ"}, {"fooba", "MZXW6YTB"}, {"foobar", "MZXW6YTBOI"},
        };
        for (String[] pair : v) {
            byte[] mentah = pair[0].getBytes(StandardCharsets.UTF_8);
            assertEquals(pair[1], Aktivasi.base32Encode(mentah));
            assertArrayEquals(mentah, Aktivasi.base32Decode(pair[1]));
        }
    }

    @Test public void permanentTokenActivatesItsOwnDevice() {
        assertEquals(Aktivasi.Status.AKTIF,
                Aktivasi.verifikasiToken(TOKEN_PERMANEN, PERANGKAT, "20261201", KUNCI_UJI));
    }

    @Test public void tokenForAnotherDeviceIsRejected() {
        assertEquals(Aktivasi.Status.TOKEN_TIDAK_VALID,
                Aktivasi.verifikasiToken(TOKEN_PERMANEN, "AAAAABBBBB", "20261201", KUNCI_UJI));
    }

    @Test public void expiryIsCheckedAgainstToday() {
        assertEquals(Aktivasi.Status.AKTIF,
                Aktivasi.verifikasiToken(TOKEN_KEDALUWARSA, PERANGKAT, "20191231", KUNCI_UJI));
        assertEquals(Aktivasi.Status.KEDALUWARSA,
                Aktivasi.verifikasiToken(TOKEN_KEDALUWARSA, PERANGKAT, "20261201", KUNCI_UJI));
    }

    @Test public void tamperedAndGarbageTokensAreRejected() {
        int tengah = TOKEN_PERMANEN.indexOf('.') + 10;
        char c = TOKEN_PERMANEN.charAt(tengah) == 'A' ? 'B' : 'A';
        String diubah = TOKEN_PERMANEN.substring(0, tengah) + c + TOKEN_PERMANEN.substring(tengah + 1);
        assertEquals(Aktivasi.Status.TOKEN_TIDAK_VALID,
                Aktivasi.verifikasiToken(diubah, PERANGKAT, "20261201", KUNCI_UJI));
        assertEquals(Aktivasi.Status.TOKEN_TIDAK_VALID,
                Aktivasi.verifikasiToken("bukan-token", PERANGKAT, "20261201", KUNCI_UJI));
        assertEquals(Aktivasi.Status.TOKEN_TIDAK_VALID,
                Aktivasi.verifikasiToken("", PERANGKAT, "20261201", KUNCI_UJI));
    }

    @Test public void productionKeyRejectsTheTestTokens() {
        // The fixtures are signed by the throwaway key, so the key compiled into the app
        // must refuse them - the same refusal a forged token gets.
        assertEquals(Aktivasi.Status.TOKEN_TIDAK_VALID, Aktivasi.verifikasiToken(
                TOKEN_PERMANEN, PERANGKAT, "20261201",
                "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAE9wBCmMo75+4Bj/OxdBGnaCnfxPhFCqAV0LNbGZXq/QzS74wauyGHbRnHzjwgd+XJQBSwaWyiTSH/Q/oVdudJog=="));
    }

    // ------------------------------------------------------------- short codes (1.2.2)

    private static final String RAHASIA_UJI = "rahasia-uji-bukan-produksi-0123456789";

    @Test public void shortCodeActivatesItsOwnDevice() {
        String kode = Aktivasi.buatKodePendek(PERANGKAT, RAHASIA_UJI);
        assertEquals(8, kode.length());
        assertEquals(Aktivasi.Status.AKTIF,
                Aktivasi.verifikasiKodePendek(kode, PERANGKAT, RAHASIA_UJI));
    }

    @Test public void shortCodeAcceptsDashedAndLowercaseInput() {
        String kode = Aktivasi.buatKodePendek(PERANGKAT, RAHASIA_UJI);
        String diketik = (kode.substring(0, 4) + "-" + kode.substring(4))
                .toLowerCase(java.util.Locale.US);
        assertEquals(Aktivasi.Status.AKTIF,
                Aktivasi.verifikasiKodePendek(diketik, PERANGKAT, RAHASIA_UJI));
    }

    @Test public void shortCodeRejectsAnotherDevice() {
        String kode = Aktivasi.buatKodePendek(PERANGKAT, RAHASIA_UJI);
        assertEquals(Aktivasi.Status.TOKEN_TIDAK_VALID,
                Aktivasi.verifikasiKodePendek(kode, "AAAAABBBBB", RAHASIA_UJI));
    }

    @Test public void shortCodeRejectsTamperingWrongAndEmptySecret() {
        String kode = Aktivasi.buatKodePendek(PERANGKAT, RAHASIA_UJI);
        String diubah = (kode.charAt(0) == 'A' ? 'B' : 'A') + kode.substring(1);
        assertEquals(Aktivasi.Status.TOKEN_TIDAK_VALID,
                Aktivasi.verifikasiKodePendek(diubah, PERANGKAT, RAHASIA_UJI));
        assertEquals(Aktivasi.Status.TOKEN_TIDAK_VALID,
                Aktivasi.verifikasiKodePendek(kode, PERANGKAT, "rahasia-lain"));
        assertEquals(Aktivasi.Status.TOKEN_TIDAK_VALID,
                Aktivasi.verifikasiKodePendek(kode, PERANGKAT, ""));
    }

    // ------------------------------------------------------------- chosen-word codes (1.2.6)

    @Test public void chosenWordCodeActivatesItsOwnDevice() {
        String kode = Aktivasi.buatKodePilihan(PERANGKAT, "Sesuai123", RAHASIA_UJI);
        // Fixed vector: the seller's Python generator produces this exact string for the
        // same device, word and secret, so the two implementations cannot drift apart.
        assertEquals("SESUAI123-7J2G2B", kode);
        assertEquals(Aktivasi.Status.AKTIF,
                Aktivasi.verifikasiKodePilihan(kode, PERANGKAT, RAHASIA_UJI));
    }

    @Test public void chosenWordCodeAcceptsLowercaseInput() {
        String kode = Aktivasi.buatKodePilihan(PERANGKAT, "babeh", RAHASIA_UJI);
        assertEquals("BABEH-BM5Y35", kode);
        assertEquals(Aktivasi.Status.AKTIF, Aktivasi.verifikasiKodePilihan(
                kode.toLowerCase(java.util.Locale.US), PERANGKAT, RAHASIA_UJI));
    }

    @Test public void chosenWordCodeRejectsAnotherDeviceAndWrongWord() {
        String kode = Aktivasi.buatKodePilihan(PERANGKAT, "babeh", RAHASIA_UJI);
        assertEquals(Aktivasi.Status.TOKEN_TIDAK_VALID,
                Aktivasi.verifikasiKodePilihan(kode, "AAAAABBBBB", RAHASIA_UJI));
        String kataLain = "PASAR" + kode.substring(kode.indexOf('-'));
        assertEquals(Aktivasi.Status.TOKEN_TIDAK_VALID,
                Aktivasi.verifikasiKodePilihan(kataLain, PERANGKAT, RAHASIA_UJI));
    }

    @Test public void chosenWordCodeRejectsTamperingWrongAndEmptySecret() {
        String kode = Aktivasi.buatKodePilihan(PERANGKAT, "babeh", RAHASIA_UJI);
        String diubah = kode.substring(0, kode.length() - 1)
                + (kode.endsWith("A") ? "B" : "A");
        assertEquals(Aktivasi.Status.TOKEN_TIDAK_VALID,
                Aktivasi.verifikasiKodePilihan(diubah, PERANGKAT, RAHASIA_UJI));
        assertEquals(Aktivasi.Status.TOKEN_TIDAK_VALID,
                Aktivasi.verifikasiKodePilihan(kode, PERANGKAT, "rahasia-lain"));
        assertEquals(Aktivasi.Status.TOKEN_TIDAK_VALID,
                Aktivasi.verifikasiKodePilihan(kode, PERANGKAT, ""));
    }

    @Test public void chosenWordRejectsBadWords() {
        assertNull(Aktivasi.buatKodePilihan(PERANGKAT, "ab", RAHASIA_UJI));
        assertNull(Aktivasi.buatKodePilihan(PERANGKAT, "kata yang terlalu panjang sekali", RAHASIA_UJI));
        assertNull(Aktivasi.buatKodePilihan(PERANGKAT, "!!!", RAHASIA_UJI));
    }

    @Test public void chosenWordShapeIsRecognisedAndShortCodeShapeIsNot() {
        String kode = Aktivasi.buatKodePilihan(PERANGKAT, "babeh", RAHASIA_UJI);
        assertTrue(Aktivasi.adalahKodePilihan(kode));
        String pendek = Aktivasi.buatKodePendek(PERANGKAT, RAHASIA_UJI);
        assertFalse(Aktivasi.adalahKodePilihan(pendek));
        assertFalse(Aktivasi.adalahKodePilihan(
                pendek.substring(0, 4) + "-" + pendek.substring(4)));
    }

    @Test public void uniqueSuffixesAreStableInRangeAndNormalized() {
        // The price suffix (Aktivasi.akhiranUnik): the seller's generator derives the same
        // number from the same device code, so it must never drift between calls or spellings.
        for (String code : new String[] {"ABCDE-FGHIJ", "KLMNO-PQRST", "UVWXY-Z2345", "23456-789AB"}) {
            int a = Aktivasi.akhiranUnik(code);
            assertTrue(a >= 1 && a <= 999);
            assertEquals(a, Aktivasi.akhiranUnik(code));
            assertEquals(a, Aktivasi.akhiranUnik(code.replace("-", "").toLowerCase(java.util.Locale.US)));
        }
    }

    @Test public void qrisPayloadIsIntactAndFitsTheAppsQr() {
        // The payload's own EMV checksum (CRC-16/CCITT-FALSE over everything before it) must
        // still match: one mistyped character would send buyers to a broken or wrong code.
        String p = Aktivasi.QRIS_PAYLOAD;
        int crc = 0xFFFF;
        for (int i = 0; i < p.length() - 4; i++) {
            crc ^= p.charAt(i) << 8;
            for (int b = 0; b < 8; b++) crc = (crc & 0x8000) != 0 ? (crc << 1) ^ 0x1021 : crc << 1;
        }
        assertEquals(p.substring(p.length() - 4), String.format("%04X", crc & 0xFFFF));
        assertNotNull(Qr.encode(p)); // and the TV can actually draw it
    }
}
