package com.swadaya.tv;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;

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
}
