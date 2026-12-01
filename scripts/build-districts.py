#!/usr/bin/env python3
"""Builds launcher/app/src/main/assets/districts.txt: every Indonesian kecamatan,
for the prayer-zone and weather-place pickers (search by district name, regency/city
name, or postal code).

Data (open, attributed in the generated file's header):
  - Region codes and names: Kepmendagri 300.2.2-2138/2025, as amended by
    300.2.2-2430/2025, via the Indonesia Region API
    (https://indonesia-region.caturseptian.site/api/v1/{provinces,regencies,districts,villages}.json).
  - Coordinates: the representative point of each region's BIG (Badan Informasi
    Geospasial) boundary polygon, as published by that API.
  - Postal codes: Pos Indonesia (kodepos.posindonesia.co.id), matched to villages
    by the API project (86% of villages; a district with no matched village simply
    has an empty postal list).

Format (one record per line, districts sorted by code):
  P|<province code>|<province name>                     (38 lines)
  R|<regency code>|<kind>|<name without its prefix>     (514 lines; kind:
        0 Kabupaten, 1 Kota, 2 Kabupaten Administrasi, 3 Kota Administrasi)
  D|<representative adm4>|<district name>|<regency index>|<lat x1e5>|<lon x1e5>|<postal codes, comma separated>
The representative adm4 is the district's smallest village code: the BMKG forecast
id the app uses for that district (BMKG forecasts are per kelurahan/adm4).

Usage: download the four JSON files into a folder, then
  python3 scripts/build-districts.py <folder> [output]
"""
import json
import sys
from pathlib import Path

# Province names as the app already writes them (places.json / zones.xml).
PROVINCE_ALIASES = {
    "Daerah Khusus Ibukota Jakarta": "DKI Jakarta",
    "Daerah Istimewa Yogyakarta": "DI Yogyakarta",
}

REGENCY_PREFIXES = [
    ("Kabupaten Administrasi ", 2),
    ("Kota Administrasi ", 3),
    ("Kabupaten ", 0),
    ("Kota ", 1),
]


def main():
    src = Path(sys.argv[1])
    out = Path(sys.argv[2]) if len(sys.argv) > 2 else Path(
        "launcher/app/src/main/assets/districts.txt")
    provinces = json.loads((src / "provinces.json").read_text())
    regencies = json.loads((src / "regencies.json").read_text())
    districts = json.loads((src / "districts.json").read_text())
    villages = json.loads((src / "villages.json").read_text())

    prov_name = {p["code"]: PROVINCE_ALIASES.get(p["name"], p["name"]) for p in provinces}

    reg_lines = []
    reg_index = {}
    reg_centroid = {}
    for r in regencies:
        name = r["name"]
        for prefix, kind in REGENCY_PREFIXES:
            if name.startswith(prefix):
                short = name[len(prefix):]
                break
        else:
            sys.exit(f"Regency name without a known prefix: {name}")
        reg_index[r["code"]] = len(reg_lines)
        reg_lines.append((r["code"], kind, short))
        reg_centroid[r["code"]] = (r.get("latitude"), r.get("longitude"))

    # Per district: representative village (smallest code), postal codes, village centroid.
    rep = {}
    postals = {}
    vsum = {}
    for v in villages:
        d = v["district_code"]
        if d not in rep or v["code"] < rep[d]:
            rep[d] = v["code"]
        if v.get("postal_code"):
            postals.setdefault(d, set()).add(v["postal_code"])
        if v.get("latitude") is not None:
            s = vsum.setdefault(d, [0.0, 0.0, 0])
            s[0] += v["latitude"]
            s[1] += v["longitude"]
            s[2] += 1

    lines = [
        "# Kecamatan se-Indonesia untuk pemilih zona salat dan lokasi cuaca SwadayaTV.",
        "# Data: Kepmendagri 300.2.2-2138/2025 (diubah 300.2.2-2430/2025), via Indonesia",
        "# Region API (indonesia-region.caturseptian.site); titik koordinat dari poligon",
        "# batas wilayah BIG; kode pos dari Pos Indonesia. Dibangkitkan oleh",
        "# scripts/build-districts.py - jangan disunting dengan tangan.",
        "# Format: P|<kode>|<provinsi>  R|<kode>|<jenis>|<kabupaten/kota tanpa awalan>",
        "#         D|<adm4 perwakilan>|<kecamatan>|<indeks R>|<lat x1e5>|<lon x1e5>|<kode pos>",
    ]
    for p in provinces:
        lines.append(f"P|{p['code']}|{prov_name[p['code']]}")
    for code, kind, short in reg_lines:
        lines.append(f"R|{code}|{kind}|{short}")
    missing_rep = 0
    missing_pos = 0
    for d in sorted(districts, key=lambda x: x["code"]):
        code = d["code"]
        lat, lon = d.get("latitude"), d.get("longitude")
        if lat is None and code in vsum:
            s = vsum[code]
            lat, lon = s[0] / s[2], s[1] / s[2]
        if lat is None:
            lat, lon = reg_centroid[d["regency_code"]]
        adm4 = rep.get(code)
        if adm4 is None:
            adm4 = code + ".1001"
            missing_rep += 1
        pos = ",".join(sorted(postals.get(code, ())))
        if not pos:
            missing_pos += 1
        lines.append("|".join([
            "D", adm4, d["name"], str(reg_index[d["regency_code"]]),
            str(round(lat * 100000)), str(round(lon * 100000)), pos,
        ]))
    out.write_text("\n".join(lines) + "\n", encoding="utf-8")
    print(f"{len(districts)} kecamatan, {len(reg_lines)} kabupaten/kota, "
          f"{len(provinces)} provinsi -> {out}")
    print(f"kecamatan tanpa desa perwakilan: {missing_rep}; tanpa kode pos: {missing_pos}")


if __name__ == "__main__":
    main()
