package com.swadaya.tv;

import android.content.Context;
import android.content.SharedPreferences;
import android.provider.Settings;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.text.SimpleDateFormat;
import java.util.Base64;
import java.util.Date;
import java.util.Locale;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Activation (Settings → About → Activation): an offline licence check with no server and no
 * added libraries, so the APK stays small. A token is a signed statement
 * "SWTV1|&lt;device code&gt;|&lt;expiry&gt;|&lt;tier&gt;" (expiry 0 = permanent, else yyyyMMdd),
 * Base32-encoded with its ECDSA P-256 signature: {@code <payload>.<signature>}.
 *
 * <p>This class holds only the <b>public</b> key, which can verify a token but never make one.
 * Tokens are made on the developer's computer by generator_aktivasi.py, which holds the private
 * key; decompiling the APK therefore yields nothing that can forge a token. A token is bound to
 * one TV's device code, so a shared token is useless on another TV.
 *
 * <p>Since 1.2.2 a buyer may instead get a <b>short code</b> of 8 characters
 * ({@link #verifikasiKodePendek}): an HMAC of the device code, permanent-only and typable with
 * a TV remote. Long tokens keep working alongside it; which one a stored value is shows by
 * its dot — long tokens have one, short codes never do.
 *
 * <p>Since 1.2.6 there is also a <b>chosen-word code</b> ({@link #verifikasiKodePilihan}):
 * the seller picks a memorable word and the buyer types "KATA-XXXXXX", the word plus a
 * 6-character HMAC proof that binds it to the one TV. A bare word could never be checked
 * offline — nothing would separate a bought word from a guessed one — so the word carries
 * its proof with it.
 *
 * <p>Usage: show {@link #getKodePerangkat} on the TV, store a bought token with
 * {@link #simpanToken}, and gate a Pro feature on {@code cekStatus(ctx) == Status.AKTIF}.
 */
final class Aktivasi {

    // The public half of the developer's signing key (generator_aktivasi.py init printed it).
    private static final String KUNCI_PUBLIK_BASE64 =
            "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAE9wBCmMo75+4Bj/OxdBGnaCnfxPhFCqAV0LNbGZXq/QzS74wauyGHbRnHzjwgd+XJQBSwaWyiTSH/Q/oVdudJog==";

    private static final String PREFS = "aktivasi";
    private static final String KEY_TOKEN = "token";
    private static final String ALFABET_B32 = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";

    enum Status { BELUM_AKTIVASI, AKTIF, KEDALUWARSA, TOKEN_TIDAK_VALID }

    private Aktivasi() {}

    // ------------------------------------------------------------------ device code

    /**
     * This TV's device code, 10 characters like "K7X9M-P2Q8R": the first 10 Base32 characters
     * of the SHA-256 of its ANDROID_ID. Stable across reinstalls, different on every TV, and
     * changed only by a factory reset (the buyer then asks for a fresh token).
     */
    static String getKodePerangkat(Context ctx) {
        String androidId = Settings.Secure.getString(
                ctx.getContentResolver(), Settings.Secure.ANDROID_ID);
        if (androidId == null) androidId = "tidak-ada-id";
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256")
                    .digest(androidId.getBytes(StandardCharsets.UTF_8));
            String mentah = base32Encode(hash).substring(0, 10);
            return mentah.substring(0, 5) + "-" + mentah.substring(5);
        } catch (Exception e) {
            return "ERROR-IDDEV";
        }
    }

    private static String normalisasiKode(String kode) {
        return kode.replace("-", "").replace(" ", "").trim().toUpperCase(Locale.US);
    }

    // ------------------------------------------------------------------ paying

    /**
     * The QRIS activations are paid to: a static DANA Bisnis merchant code (the account name
     * buyers see is WARUNG BABEH PASAR). It carries no amount — the buyer types this TV's exact
     * price — and the app draws it with its own Qr encoder, so paying needs no browser, no
     * account and no server on the TV's side.
     */
    static final String QRIS_PAYLOAD =
            "00020101021126570011ID.DANA.WWW011893600915324156839802092415683980303UMI51440014"
            + "ID.CO.QRIS.WWW0215ID10221566499670303UMI5204581253033605802ID5919WARUNG BABEH PASAR "
            + "6015Kota Jakarta Ba6105117306304E85E";

    /**
     * The unique suffix of a device code's price: 1..999, from the code's SHA-256. The TV and
     * the seller derive the same number from the same code, so a payment of Rp5.0xx in the
     * seller's DANA Bisnis history names the TV it belongs to. The seller's generator prints
     * it too (generator_aktivasi.py, command "jumlah") — keep the two in step.
     */
    static int akhiranUnik(String kodePerangkat) {
        try {
            byte[] h = MessageDigest.getInstance("SHA-256")
                    .digest(normalisasiKode(kodePerangkat).getBytes(StandardCharsets.UTF_8));
            return (((h[0] & 0xFF) << 8) | (h[1] & 0xFF)) % 999 + 1;
        } catch (Exception e) {
            return 1; // no SHA-256: fall back to the plain base price rather than failing
        }
    }

    /** What activating this TV costs: Rp5.000 plus its unique suffix (Rp5.001..Rp5.999). */
    static int hargaAktivasi(Context ctx) {
        return 5000 + akhiranUnik(getKodePerangkat(ctx));
    }

    /** {@link #hargaAktivasi} written the Indonesian way: "Rp5.123". */
    static String teksHarga(Context ctx) {
        int harga = hargaAktivasi(ctx);
        return "Rp" + (harga / 1000) + "." + String.format(Locale.ROOT, "%03d", harga % 1000);
    }

    // ------------------------------------------------------------------ stored token

    /** Stores a token the buyer typed or pasted, and returns what it checks out as. */
    static Status simpanToken(Context ctx, String token) {
        String bersih = token.replaceAll("\\s", "").toUpperCase(Locale.US);
        prefs(ctx).edit().putString(KEY_TOKEN, bersih).apply();
        return cekStatus(ctx);
    }

    static void hapusToken(Context ctx) {
        prefs(ctx).edit().remove(KEY_TOKEN).apply();
    }

    static boolean punyaToken(Context ctx) {
        String t = prefs(ctx).getString(KEY_TOKEN, null);
        return t != null && !t.isEmpty();
    }

    static Status cekStatus(Context ctx) {
        String token = prefs(ctx).getString(KEY_TOKEN, null);
        if (token == null || token.isEmpty()) return Status.BELUM_AKTIVASI;
        String kode = normalisasiKode(getKodePerangkat(ctx));
        if (token.indexOf('.') < 0) {
            if (adalahKodePilihan(token)) {
                return verifikasiKodePilihan(token, kode, RahasiaAktivasi.HMAC);
            }
            return verifikasiKodePendek(token, kode, RahasiaAktivasi.HMAC);
        }
        return verifikasiToken(token, kode, hariIni(), KUNCI_PUBLIK_BASE64);
    }

    /** One line for the Settings row: "Active", "Active until 31 Dec 2027", and so on. */
    static String teksStatus(Context ctx) {
        Status s = cekStatus(ctx);
        switch (s) {
            case AKTIF: {
                String sampai = bidangPayload(ctx, 2);
                if (sampai == null || "0".equals(sampai)) return "Aktif";
                try {
                    Date d = new SimpleDateFormat("yyyyMMdd", Locale.US).parse(sampai);
                    return "Aktif sampai " + new SimpleDateFormat("d MMM yyyy",
                            Locale.forLanguageTag("id")).format(d);
                } catch (Exception e) {
                    return "Aktif";
                }
            }
            case KEDALUWARSA: return "Kedaluwarsa";
            case TOKEN_TIDAK_VALID: return "Kode tidak cocok untuk TV ini";
            default: return "Belum aktivasi";
        }
    }

    /** A field of the stored token's payload, or null when there is no readable token. */
    private static String bidangPayload(Context ctx, int indeks) {
        try {
            String token = prefs(ctx).getString(KEY_TOKEN, null);
            if (token == null) return null;
            String[] bagian = token.split("\\.");
            if (bagian.length != 2) return null;
            String payload = new String(base32Decode(bagian[0]), StandardCharsets.UTF_8);
            String[] f = payload.split("\\|");
            return f.length == 4 ? f[indeks] : null;
        } catch (Exception e) {
            return null;
        }
    }

    private static String hariIni() {
        return new SimpleDateFormat("yyyyMMdd", Locale.US).format(new Date());
    }

    private static SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    // ------------------------------------------------------------------ verification

    /**
     * The whole check, free of Android calls so unit tests can drive it: split the token,
     * verify the signature against the payload, match the device code, then the expiry.
     * {@code hariIni} is yyyyMMdd; {@code kodePerangkat} is already normalised (no dashes).
     */
    static Status verifikasiToken(String token, String kodePerangkat, String hariIni,
                                  String kunciPublikBase64) {
        try {
            String[] bagian = token.split("\\.");
            if (bagian.length != 2) return Status.TOKEN_TIDAK_VALID;

            byte[] payloadBytes = base32Decode(bagian[0]);
            byte[] tandaTangan = base32Decode(bagian[1]);
            String payload = new String(payloadBytes, StandardCharsets.UTF_8);

            // java.util.Base64 (API 26+), not android.util.Base64: the Android one is a stub
            // in JVM unit tests, where it returns null and every valid token looks invalid.
            PublicKey kunciPublik = KeyFactory.getInstance("EC").generatePublic(
                    new X509EncodedKeySpec(Base64.getDecoder()
                            .decode(kunciPublikBase64.replaceAll("\\s", ""))));
            Signature sig = Signature.getInstance("SHA256withECDSA");
            sig.initVerify(kunciPublik);
            sig.update(payloadBytes);
            if (!sig.verify(tandaTangan)) return Status.TOKEN_TIDAK_VALID;

            String[] f = payload.split("\\|");
            if (f.length != 4 || !"SWTV1".equals(f[0])) return Status.TOKEN_TIDAK_VALID;
            if (!f[1].equals(kodePerangkat)) return Status.TOKEN_TIDAK_VALID; // another TV's token
            if (!"0".equals(f[2]) && hariIni.compareTo(f[2]) > 0) return Status.KEDALUWARSA;
            return Status.AKTIF;
        } catch (Exception e) {
            return Status.TOKEN_TIDAK_VALID;
        }
    }

    // ------------------------------------------------------------------ short codes

    /**
     * A short code is 8 Base32 characters, shown "XXXX-XXXX": the first 8 characters of the
     * Base32 of HMAC-SHA256(secret, "SWTV2|&lt;device code&gt;|0|PRO"). Short codes are always
     * permanent — 8 characters have no room to carry a date, so dated trials keep using the
     * long token. The secret is the same in the TV (injected at build time as
     * {@link RahasiaAktivasi}) and in the seller's tools, and it is never committed.
     *
     * <p>The trade, the developer's choice: a short code is typable with a TV remote, but its
     * strength is the secret staying out of casual reach (it sits inside the APK), where the
     * long token's is mathematical — the public key above can never make one. Both stay bound
     * to one TV's device code, so a code shared with a friend does nothing on their TV.
     */
    static String buatKodePendek(String kodePerangkat, String rahasia) {
        byte[] mac = hmacPendek(normalisasiKode(kodePerangkat), rahasia);
        if (mac == null) return null;
        return base32Encode(mac).substring(0, 8);
    }

    /** The short-code check, free of Android calls like {@link #verifikasiToken}. */
    static Status verifikasiKodePendek(String kode, String kodePerangkat, String rahasia) {
        try {
            String bersih = normalisasiKode(kode == null ? "" : kode);
            if (bersih.length() != 8) return Status.TOKEN_TIDAK_VALID;
            String seharusnya = buatKodePendek(kodePerangkat, rahasia);
            if (seharusnya == null) return Status.TOKEN_TIDAK_VALID;
            boolean sama = MessageDigest.isEqual(
                    bersih.getBytes(StandardCharsets.UTF_8),
                    seharusnya.getBytes(StandardCharsets.UTF_8));
            return sama ? Status.AKTIF : Status.TOKEN_TIDAK_VALID;
        } catch (Exception e) {
            return Status.TOKEN_TIDAK_VALID;
        }
    }

    private static byte[] hmacPendek(String kodePerangkatNormal, String rahasia) {
        try {
            if (rahasia == null || rahasia.isEmpty()) return null;
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(rahasia.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return mac.doFinal(("SWTV2|" + kodePerangkatNormal + "|0|PRO")
                    .getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            return null;
        }
    }

    // ------------------------------------------------------------------ chosen-word codes

    /**
     * A chosen-word code is "KATA-XXXXXX": a word the seller picks (3..12 letters/digits,
     * shown upper-case) plus the first 6 Base32 characters of
     * HMAC-SHA256(secret, "SWTV3|&lt;device code&gt;|&lt;KATA&gt;|PRO"). Permanent-only,
     * like the short code. The seller's tools build it with {@link #buatKodePilihan}; the TV
     * only ever checks it.
     */
    static String normalisasiKata(String kata) {
        if (kata == null) return null;
        String k = kata.toUpperCase(Locale.US).replaceAll("[^A-Z0-9]", "");
        return k.length() >= 3 && k.length() <= 12 ? k : null;
    }

    static String buatKodePilihan(String kodePerangkat, String kata, String rahasia) {
        String k = normalisasiKata(kata);
        if (k == null) return null;
        byte[] mac = hmacPilihan(normalisasiKode(kodePerangkat), k, rahasia);
        if (mac == null) return null;
        return k + "-" + base32Encode(mac).substring(0, 6);
    }

    /** Whether a typed or stored value has the chosen-word shape: a word, a dash, 6 Base32. */
    static boolean adalahKodePilihan(String kode) {
        if (kode == null) return false;
        String bersih = kode.replaceAll("\\s", "").toUpperCase(Locale.US);
        int strip = bersih.indexOf('-');
        if (strip < 0 || bersih.indexOf('-', strip + 1) >= 0) return false;
        String kata = bersih.substring(0, strip);
        if (!kata.equals(normalisasiKata(kata))) return false;
        String bukti = bersih.substring(strip + 1);
        if (bukti.length() != 6) return false;
        for (int i = 0; i < bukti.length(); i++) {
            if (ALFABET_B32.indexOf(bukti.charAt(i)) < 0) return false;
        }
        return true;
    }

    /** The chosen-word check, free of Android calls like {@link #verifikasiToken}. */
    static Status verifikasiKodePilihan(String kode, String kodePerangkat, String rahasia) {
        try {
            String bersih = kode.replaceAll("\\s", "").toUpperCase(Locale.US);
            int strip = bersih.indexOf('-');
            if (strip < 0) return Status.TOKEN_TIDAK_VALID;
            String kata = normalisasiKata(bersih.substring(0, strip));
            if (kata == null || bersih.length() - strip - 1 != 6) {
                return Status.TOKEN_TIDAK_VALID;
            }
            String seharusnya = buatKodePilihan(kodePerangkat, kata, rahasia);
            if (seharusnya == null) return Status.TOKEN_TIDAK_VALID;
            boolean sama = MessageDigest.isEqual(
                    bersih.getBytes(StandardCharsets.UTF_8),
                    seharusnya.getBytes(StandardCharsets.UTF_8));
            return sama ? Status.AKTIF : Status.TOKEN_TIDAK_VALID;
        } catch (Exception e) {
            return Status.TOKEN_TIDAK_VALID;
        }
    }

    private static byte[] hmacPilihan(String kodePerangkatNormal, String kata, String rahasia) {
        try {
            if (rahasia == null || rahasia.isEmpty()) return null;
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(rahasia.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return mac.doFinal(("SWTV3|" + kodePerangkatNormal + "|" + kata + "|PRO")
                    .getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            return null;
        }
    }

    // ------------------------------------------------------------------ Base32

    // RFC 4648 Base32 without padding. Android has Base64 but no Base32, so these two small
    // functions stand in for it; no library, no APK growth worth measuring.
    static String base32Encode(byte[] data) {
        StringBuilder sb = new StringBuilder();
        int buffer = 0, sisaBit = 0;
        for (byte b : data) {
            buffer = (buffer << 8) | (b & 0xFF);
            sisaBit += 8;
            while (sisaBit >= 5) {
                sisaBit -= 5;
                sb.append(ALFABET_B32.charAt((buffer >> sisaBit) & 31));
            }
        }
        if (sisaBit > 0) sb.append(ALFABET_B32.charAt((buffer << (5 - sisaBit)) & 31));
        return sb.toString();
    }

    static byte[] base32Decode(String teks) {
        teks = teks.toUpperCase(Locale.US);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        int buffer = 0, sisaBit = 0;
        for (int i = 0; i < teks.length(); i++) {
            int nilai = ALFABET_B32.indexOf(teks.charAt(i));
            if (nilai < 0) throw new IllegalArgumentException("bad base32 character");
            buffer = (buffer << 5) | nilai;
            sisaBit += 5;
            if (sisaBit >= 8) {
                sisaBit -= 8;
                out.write((buffer >> sisaBit) & 0xFF);
            }
        }
        return out.toByteArray();
    }
}
