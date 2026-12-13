#!/usr/bin/env python3
"""Create the optional map suggestion index from a complete published KJX1 catalog.

Run: python3 coverage_index.py /path/to/published [--out /tmp/junction_coverage.bin]
The directory must contain latest.json and every referenced binary. Input order
and local timestamps do not affect the output. Data © OpenStreetMap contributors,
https://www.openstreetmap.org/copyright, ODbL 1.0.

KCV1, big endian: magic, CRC32 of the rest, two length-prefixed UTF-8 strings
(credits, sorted region IDs), then sorted unsigned 32-bit entries. The low four
bits select a region. The remaining bits encode a 0.025° cell in row-major order.
"""
import argparse
from collections import Counter
import hashlib
import json
from pathlib import Path
import struct
import zlib

from check import SAMPLES, records, require

TARGET = Path(__file__).resolve().parents[2] / "app/src/main/assets/junction_coverage.bin"
CREDITS = ("© OpenStreetMap contributors https://www.openstreetmap.org/copyright "
           "ODbL 1.0 https://opendatacommons.org/licenses/odbl/1-0/")
STEP = 25_000  # microdegrees
WIDTH = 360_000_000 // STEP
HEIGHT = 180_000_000 // STEP


def eligible(counts, owners):
    """Reject mixed cells and even a single competing junction in any touching cell."""
    for y, x in sorted(counts):
        owner = owners[y, x]
        if owner < 0 or counts[y, x] < 3:
            continue
        if all(owners.get((y + dy, (x + dx) % WIDTH), owner) == owner
               for dy in (-1, 0, 1) for dx in (-1, 0, 1)):
            yield ((y * WIDTH + x) << 4) | owner


def generate(directory):
    catalog = json.loads((directory / "latest.json").read_text(encoding="utf-8"))
    require(catalog["format"] == 1, "Unsupported map catalog")
    packages = sorted(catalog["packages"], key=lambda row: row["id"])
    names = [row["id"] for row in packages]
    require(names == sorted(SAMPLES) and len(names) <= 16, "A complete, unique set of maps is required")
    counts = Counter()
    owners = {}
    for index, package in enumerate(packages):
        name, sha = package["id"], package["sha256"]
        require(package["file"] == f"{name}-{sha[:16]}.bin", "Unexpected filename for " + name)
        data = (directory / package["file"]).read_bytes()
        require(len(data) == package["size"] and hashlib.sha256(data).hexdigest() == sha,
                "Size or SHA-256 mismatch for " + name)
        total = 0
        for lat, lon, _, _ in records(data):
            key = (lat // STEP + HEIGHT // 2, lon // STEP + WIDTH // 2)
            if owners.setdefault(key, index) != index:
                owners[key] = -1
            counts[key] += 1
            total += 1
        require(total == package["count"] and total > 0, "Junction count mismatch for " + name)

    body = bytearray()
    for text in (CREDITS, ",".join(names)):
        raw = text.encode("utf-8")
        body.extend(struct.pack(">H", len(raw)) + raw)
    by_region = Counter()
    for entry in eligible(counts, owners):
        by_region[names[entry & 15]] += 1
        body.extend(struct.pack(">I", entry))
    require(set(by_region) == set(names), "A region has no suitable cells")
    print(sum(by_region.values()), "cells", dict(sorted(by_region.items())))
    return struct.pack(">4sI", b"KCV1", zlib.crc32(body)) + body


if __name__ == "__main__":
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("published", type=Path)
    cli.add_argument("--out", type=Path, default=TARGET)
    args = cli.parse_args()
    blob = generate(args.published)
    args.out.write_bytes(blob)
    print(len(blob), "bytes", hashlib.sha256(blob).hexdigest(), args.out)
