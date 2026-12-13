#!/usr/bin/env python3
"""Remove ambiguous border junctions, verify and stage content-addressed KJX1 maps."""
import argparse
from datetime import date
import hashlib
import json
from pathlib import Path
import shutil
import struct
from tempfile import TemporaryDirectory

from check import SAMPLES, check, coordinate_key, require


def cleaned(blob, meta, conflicts):
    """Filter a validated package. Keep the original bytes of every unambiguous row."""
    if not conflicts:
        return blob, meta
    magic, step, cells, total = struct.unpack_from("<4sIII", blob)
    start = 16 + 12 * cells
    index, data = bytearray(), bytearray()
    t, x = meta["t"], meta["x"]
    for i in range(cells):
        cy, cx, first, count = struct.unpack_from("<hhII", blob, 16 + i * 12)
        begin = len(data) // 10
        pos = start + first * 10
        keep = pos
        for _ in range(count):
            dy, dx = struct.unpack_from("<HH", blob, pos)
            if coordinate_key(cy * step + dy, cx * step + dx) in conflicts:
                data.extend(blob[keep:pos])
                keep = pos + 10
                # The fourth bearing is 0xfff (unused) for a T junction.
                if struct.unpack_from("<H", blob, pos + 8)[0] >> 4 == 4095:
                    t -= 1
                else:
                    x -= 1
            pos += 10
        data.extend(blob[keep:pos])
        kept = len(data) // 10 - begin
        if kept:
            index.extend(struct.pack("<hhII", cy, cx, begin, kept))
    require(t + x > 0, "all junctions conflict for " + meta["id"])
    if total == t + x:
        return blob, meta
    cells = len(index) // 12
    binary = struct.pack("<4sIII", magic, step, cells, t + x) + index + data
    updated = dict(meta, cells=cells, junctions=t + x, t=t, x=x, size=len(binary),
                   sha256=hashlib.sha256(binary).hexdigest())
    return binary, updated


def stage(source, dest, names, clean):
    # Even when staging a single region, use all available neighbors to identify conflicts.
    neighbors = [key for key in SAMPLES if key not in names and (source / (key + ".bin")).is_file()]
    conflicts = set()
    check(source, names + neighbors, conflict_keys=conflicts)
    print("Excluding", len(conflicts), "conflicting coordinates from all packages")
    clean.mkdir(exist_ok=True, parents=True)
    for name in names:
        meta = json.loads((source / (name + ".json")).read_text(encoding="utf-8"))
        blob = (source / (name + ".bin")).read_bytes()
        require(hashlib.sha256(blob).hexdigest() == meta["sha256"], "source changed: " + name)
        binary, updated = cleaned(blob, meta, conflicts)
        (clean / (name + ".bin")).write_bytes(binary)
        (clean / (name + ".json")).write_text(json.dumps(updated, indent=2) + "\n", encoding="utf-8")
    check(clean, names, strict=True)

    packages = []
    dest.mkdir(exist_ok=True, parents=True)
    for name in names:
        meta = json.loads((clean / (name + ".json")).read_text(encoding="utf-8"))
        stamp = min(date.fromisoformat(s["timestamp"][:10]) for s in meta["sources"])
        filename = name + "-" + meta["sha256"][:16] + ".bin"
        if not 0 < meta["size"] <= 64 * 1024 * 1024:
            raise ValueError("Unexpected size for " + name)
        temp = dest / (filename + ".part")
        shutil.copyfile(clean / (name + ".bin"), temp)
        require(hashlib.sha256(temp.read_bytes()).hexdigest() == meta["sha256"], "copy mismatch: " + name)
        temp.replace(dest / filename)
        packages.append(dict(id=name, date=str(stamp), count=meta["junctions"], size=meta["size"],
                             sha256=meta["sha256"], file=filename, sources=meta["sources"]))
    catalog = dict(format=1, attribution="© OpenStreetMap contributors",
                   copyright="https://www.openstreetmap.org/copyright",
                   license="https://opendatacommons.org/licenses/odbl/1-0/",
                   packages=packages)
    temp = dest / "latest.json.part"
    temp.write_text(json.dumps(catalog, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    temp.replace(dest / "latest.json")


def publish(source, dest, names, clean_dir=None):
    names = list(names)
    require(names and len(set(names)) == len(names), "Duplicate package or empty list")
    require(all(name in SAMPLES for name in names), "Unknown package")
    if clean_dir is None:
        with TemporaryDirectory(prefix="kjx1-") as tmp:
            stage(source, dest, names, Path(tmp))
    else:
        require(clean_dir.resolve() not in (source.resolve(), dest.resolve()),
                "Use a separate directory for cleaned packages")
        for name in names:
            for extension in (".bin", ".json"):
                target = clean_dir / (name + extension)
                require(not target.is_symlink() and (not target.exists() or target.stat().st_nlink == 1),
                        "Cannot overwrite linked file " + str(target))
        stage(source, dest, names, clean_dir)


if __name__ == "__main__":
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("source", type=Path)
    cli.add_argument("dest", type=Path)
    cli.add_argument("--id", choices=SAMPLES, action="append", help="Stage only selected regions")
    cli.add_argument("--clean-dir", type=Path, help="Keep verified <id>.bin and <id>.json for testing")
    args = cli.parse_args()
    publish(args.source, args.dest, args.id or list(SAMPLES), args.clean_dir)
