package com.swadaya.tv;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;

/**
 * The kecamatan list behind the zone and weather-place pickers: parsing, search by name,
 * regency/city and postal code, and the real districts.txt — including that every legacy
 * city's stored id (a kelurahan in places.json) still resolves to its district.
 */
public class DistrictsTest {

    private static final String FIXTURE = String.join("\n",
            "# komentar",
            "P|31|DKI Jakarta",
            "P|32|Jawa Barat",
            "R|31.73|3|Jakarta Barat",
            "R|32.73|1|Bandung",
            "R|31.71|3|Jakarta Pusat",
            "D|31.73.01.1001|Cengkareng|0|-614521|10673588|11710,11720,11730",
            "D|31.73.02.1001|Grogol Petamburan|0|-619000|10678000|11450,11460",
            "D|32.73.01.1001|Coblong|1|-687000|10761000|40135",
            "D|31.71.01.1001|Gambir|2|-617638|10682671|10110");

    @Test
    public void parsesNamesKindsAndCoordinates() {
        List<Districts.District> all = Districts.parse(FIXTURE);
        assertEquals(4, all.size());
        Districts.District c = all.get(0);
        assertEquals("31.73.01.1001", c.id);
        assertEquals("31.73.01", c.code);
        assertEquals("Cengkareng", c.name);
        assertEquals("Kota Administrasi Jakarta Barat", c.regency);
        assertEquals("DKI Jakarta", c.province);
        assertEquals(-6.14521, c.lat, 1e-9);
        assertEquals(106.73588, c.lon, 1e-9);
        assertEquals("Cengkareng, Kota Administrasi Jakarta Barat — DKI Jakarta", c.label());
        assertEquals("Cengkareng", Districts.shortName(c, c.id));
        assertEquals("Jakarta", Districts.shortName(null, "Jakarta"));
        assertEquals("Kota Bandung", all.get(2).regency);
        assertEquals("Jawa Barat", all.get(2).province);
    }

    @Test
    public void searchMatchesDistrictRegencyAndProvince() {
        List<Districts.District> all = Districts.parse(FIXTURE);
        assertEquals("Cengkareng", Districts.search(all, "cengkareng", 50).get(0).name);
        assertEquals("Cengkareng", Districts.search(all, "CENGKARENG", 50).get(0).name);
        List<Districts.District> barat = Districts.search(all, "jakarta barat", 50);
        assertEquals(2, barat.size());
        assertEquals("Cengkareng", barat.get(0).name);
        assertEquals("Coblong", Districts.search(all, "bandung", 50).get(0).name);
        assertTrue(Districts.search(all, "", 50).isEmpty());
        assertTrue(Districts.search(all, "surabaya", 50).isEmpty());
        List<Districts.District> one = Districts.search(all, "jakarta", 1);
        assertEquals(1, one.size());
        assertEquals("Cengkareng", one.get(0).name); // best score, then alphabetical
    }

    @Test
    public void searchMatchesPostalCodesByPrefix() {
        List<Districts.District> all = Districts.parse(FIXTURE);
        assertEquals("Cengkareng", Districts.search(all, "11720", 50).get(0).name);
        assertEquals("Cengkareng", Districts.search(all, "117", 50).get(0).name);
        assertEquals("Grogol Petamburan", Districts.search(all, "11450", 50).get(0).name);
        assertTrue(Districts.search(all, "99999", 50).isEmpty());
    }

    @Test
    public void byIdFindsExactAndContainingDistrict() {
        List<Districts.District> all = Districts.parse(FIXTURE);
        assertEquals("Cengkareng", Districts.byId(all, "31.73.01.1001").name);
        // Another kelurahan of the same district (what an older version may have stored).
        assertEquals("Cengkareng", Districts.byId(all, "31.73.01.2007").name);
        assertNull(Districts.byId(all, "32.73.09.1001"));
        assertNull(Districts.byId(all, null));
        assertTrue(Districts.isAdm4("31.73.01.1001"));
        assertFalse(Districts.isAdm4("Jakarta"));
        assertFalse(Districts.isAdm4("3173011001"));
        assertFalse(Districts.isAdm4(null));
    }

    @Test
    public void nearestRespectsTheCap() {
        List<Districts.District> all = Districts.parse(FIXTURE);
        assertEquals("Cengkareng", Districts.nearest(all, -6.15, 106.73, 0.5).name);
        assertNull(Districts.nearest(all, 0, 0, 0.5));
    }

    @Test
    public void legacyKelurahanIdResolvesToItsDistrictPlace() {
        List<Weather.Place> places = Arrays.asList(
                new Weather.Place("31.73.01.1001", "Cengkareng", "DKI Jakarta",
                        -6.14521, 106.73588, "Kota Administrasi Jakarta Barat", "11710,11720"),
                new Weather.Place("11.71.01.2001", "Baiturrahman", "Aceh",
                        5.54495, 95.31871, "Kota Banda Aceh", "23241"));
        assertEquals("Cengkareng", Weather.place(places, "31.73.01.2009").name);
        assertEquals("Baiturrahman", Weather.place(places, "11.71.01.2001").name);
        assertNull(Weather.place(places, "99.99.99.9999"));
        assertEquals("Cengkareng, Kota Administrasi Jakarta Barat — DKI Jakarta",
                places.get(0).label());
        assertEquals("Baiturrahman", places.get(1).name);
    }

    // ------------------------------------------------------------- the real data

    private static String asset(String name) throws Exception {
        for (String p : new String[] {
                "src/main/assets/" + name,
                "launcher/app/src/main/assets/" + name,
                "app/src/main/assets/" + name}) {
            Path f = Path.of(p);
            if (Files.isRegularFile(f)) return new String(Files.readAllBytes(f), StandardCharsets.UTF_8);
        }
        throw new IllegalStateException("asset tidak ditemukan: " + name);
    }

    @Test
    public void realDataCoversIndonesia() throws Exception {
        List<Districts.District> all = Districts.parse(asset("districts.txt"));
        assertTrue("kecamatan: " + all.size(), all.size() >= 7000);
        for (Districts.District d : all) {
            assertTrue(d.label(), Districts.isAdm4(d.id));
            assertTrue(d.label(), d.lat >= -12 && d.lat <= 7 && d.lon >= 93 && d.lon <= 143);
        }
    }

    @Test
    public void realDataFindsCengkarengByNameAndPostalCode() throws Exception {
        List<Districts.District> all = Districts.parse(asset("districts.txt"));
        List<Districts.District> byName = Districts.search(all, "cengkareng", 50);
        assertEquals("Cengkareng", byName.get(0).name);
        assertTrue(byName.get(0).regency.contains("Jakarta Barat"));
        assertTrue(byName.get(0).postals.contains("11720"));
        List<Districts.District> byPostal = Districts.search(all, "11720", 50);
        assertEquals("Cengkareng", byPostal.get(0).name);
        assertTrue(byPostal.get(0).regency.contains("Jakarta Barat"));
        List<Districts.District> byRegency = Districts.search(all, "jakarta barat", 200);
        assertTrue(byRegency.size() >= 8); // Jakarta Barat has 8 kecamatan
        for (Districts.District d : byRegency) {
            assertTrue(d.label(), d.regency.contains("Jakarta Barat"));
        }
        assertEquals("Gambir", Districts.byId(all, "31.71.01.1001").name);
    }

    @Test
    public void everyLegacyCityIdStillResolves() throws Exception {
        List<Districts.District> all = Districts.parse(asset("districts.txt"));
        List<Weather.Place> legacy = Weather.parsePlaces(asset("places.json"));
        assertEquals(58, legacy.size());
        for (Weather.Place p : legacy) {
            assertNotNull(p.id + " (" + p.name + ")", Districts.byId(all, p.id));
        }
    }

    @Test
    public void malformedRegencyOrMissingProvinceNeverDesyncsOrCrashesSearch() {
        String damaged = String.join("\n",
                "R|9|1|RusakPendek",
                "R|99.01|1|Kota Tanpa Provinsi",
                "D|99.01.01.1001|Kecamatan Uji|0|-610000|10680000|12345");
        List<Districts.District> list = Districts.parse(damaged);
        assertEquals(1, list.size());
        assertEquals("", list.get(0).province);
        assertEquals("Kecamatan Uji", Districts.search(list, "uji", 10).get(0).name);
    }
}
