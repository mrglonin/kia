#!/usr/bin/env python3
"""Validate KJX1 binaries, build results and sample coverage. Standard library only."""
import argparse
from collections import Counter
import hashlib
import json
import math
from pathlib import Path
import struct

# Interior points used for smoke tests. Counts are within 10 km, not city totals.
SAMPLES = {
    "kz": [("Атырау", 47.11, 51.89), ("Астана", 51.16, 71.43),
           ("Алматы", 43.25, 76.92), ("Актобе", 50.28, 57.17)],
    "ru-central": [("Москва", 55.75, 37.62)],
    "ru-south": [("Астрахань", 46.35, 48.04), ("Ростов-на-Дону", 47.23, 39.72),
                 ("Симферополь", 44.95, 34.10)],
    "ru-volga": [("Казань", 55.79, 49.11), ("Самара", 53.20, 50.15)],
    "ru-ural": [("Екатеринбург", 56.84, 60.61)],
    "ru-siberia": [("Новосибирск", 55.03, 82.92)],
    "ru-northwest": [("Санкт-Петербург", 59.94, 30.32), ("Калининград", 54.71, 20.51)],
    "ru-caucasus": [("Пятигорск", 44.04, 43.06)],
    "ru-fareast": [("Владивосток", 43.12, 131.89)],
}


def require(condition, message):
    if not condition:
        raise ValueError(message)


def coordinate_key(lat, lon):
    return (lat << 29) | (lon + 180000000)


def records(blob):
    require(len(blob) >= 16, "truncated KJX1 header")
    magic, step, cells, total = struct.unpack_from("<4sIII", blob)
    require(magic == b"KJX1" and step == 50000 and 0 < cells <= total, "invalid KJX1 header")
    start = 16 + 12 * cells
    require(len(blob) == start + 10 * total, "invalid file length")
    cursor, prev_cell = 0, None
    for i in range(cells):
        y, x, first, count = struct.unpack_from("<hhII", blob, 16 + 12 * i)
        require(-1800 <= y < 1800 and -3600 <= x < 3600, "cell outside Earth")
        require(prev_cell is None or prev_cell < (y, x), "cell order or duplicate")
        require(first == cursor and 0 < count <= total - first, "bad index")
        prev_cell = y, x
        cursor += count
        prev = None
        for j in range(first, cursor):
            pos = start + 10 * j
            dy, dx, raw = struct.unpack_from("<HH6s", blob, pos)
            require(dy < step and dx < step, "record outside cell")
            require(prev is None or prev < (dy, dx), "record order or duplicate")
            prev = dy, dx
            bits = int.from_bytes(raw, "little")
            arms = tuple((bits >> (12 * k)) & 4095 for k in range(4))
            if arms[-1] == 4095:
                arms = arms[:3]
            require(arms[-1] < 3600 and tuple(sorted(set(arms))) == arms, "bad bearings")
            opposite = 0
            for k, angle in enumerate(arms):
                for other in arms[k + 1:]:
                    diff = min(other - angle, 3600 - other + angle)
                    if diff >= 1580:
                        opposite += 1
                    else:
                        require(600 <= diff <= 1200, "ambiguous angle")
            require(opposite == len(arms) - 2, "ambiguous topology")
            yield y * step + dy, x * step + dx, arms, bits
    require(cursor == total, "index does not cover entire payload")


def baseline():
    tsv = Path(__file__).resolve().parents[2] / "app/src/main/assets/atyrau_junctions.tsv"
    nodes = {}
    for line in tsv.read_text(encoding="utf-8").splitlines():
        if not line or line.startswith("#"):
            continue
        lat, lon, *arms = map(float, line.split())
        nodes[round(lat * 1e6), round(lon * 1e6)] = tuple(sorted(round(a * 10) for a in arms))
    return nodes


def check(folder, names, *, conflict_keys=None, strict=False):
    """Run all existing checks and optionally collect coordinates with conflicting bearings."""
    seen, overlaps, conflicts = {}, 0, 0
    totals, results = Counter(), []
    for name in names:
        blob = (folder / (name + ".bin")).read_bytes()
        meta = json.loads((folder / (name + ".json")).read_text(encoding="utf-8"))
        require(meta["id"] == name and meta["format"] == "KJX1", f"{name} metadata mismatch")
        require(hashlib.sha256(blob).hexdigest() == meta["sha256"], f"{name} SHA-256 mismatch")
        require(len(blob) == meta["size"], f"{name} size mismatch")
        counts, samples, nearest = Counter(), Counter(), {}
        ref = baseline() if name == "kz" else {}
        original, hits = len(ref), 0
        for lat, lon, arms, bits in records(blob):
            key = coordinate_key(lat, lon)
            if key in seen:
                overlaps += 1
                if seen[key] != bits:
                    conflicts += 1
                    if conflict_keys is not None:
                        conflict_keys.add(key)
            else:
                seen[key] = bits
            counts[len(arms)] += 1
            if ref and ref.get((lat, lon)) == arms:
                hits += 1
            a, b = lat / 1e6, lon / 1e6
            for city, cy, cx in SAMPLES[name]:
                if abs(a - cy) > .1 or abs(b - cx) > .2:
                    continue
                m = math.hypot((a - cy) * 111180, (b - cx) * 111320 * math.cos(math.radians(cy)))
                if m <= 10000:
                    samples[city] += 1
                    if city not in nearest or m < nearest[city][0]:
                        nearest[city] = (m, a, b, arms)
        require(meta["t"] == counts[3] and meta["x"] == counts[4], f"{name} T/X mismatch")
        require(meta["cells"] == struct.unpack_from("<I", blob, 8)[0], f"{name} cell mismatch")
        require(meta["junctions"] == sum(counts.values()), f"{name} count mismatch")
        for city, _, _ in SAMPLES[name]:
            require(samples[city] > 0, f"{name} missing coverage sample {city}")
            _, lat, lon, arms = nearest[city]
            results.append(dict(package=name, city=city, lat=lat, lon=lon, bearings=[a / 10 for a in arms],
                                within_10km=samples[city]))
        totals.update(counts)
        print(name, meta["junctions"], "junctions,", len(blob), "bytes,", dict(samples))
        if original:
            print("Atyrau 417 reference matches", hits, "/", original)
    print("Rows", sum(totals.values()), "T", totals[3], "X", totals[4], "unique", len(seen),
          "overlaps", overlaps, "conflicting geometry", conflicts)
    if strict:
        require(not conflicts, "conflicting geometry in cleaned packages")
    return results


if __name__ == "__main__":
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("folder", type=Path)
    cli.add_argument("--id", choices=SAMPLES, action="append")
    cli.add_argument("--samples", type=Path)
    args = cli.parse_args()
    checked = check(args.folder, args.id or SAMPLES)
    if args.samples:
        args.samples.write_text(json.dumps(checked, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
