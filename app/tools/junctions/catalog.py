#!/usr/bin/env python3
"""Stage verified, content-addressed map files and the catalog for the Kia downloader."""
import argparse
from datetime import date
import json
from pathlib import Path
import shutil

from check import SAMPLES, check


def publish(source, dest, names):
    if len(set(names)) != len(names):
        raise ValueError("Duplicate package")
    check(source, names)
    packages = []
    dest.mkdir(exist_ok=True, parents=True)
    for name in names:
        meta = json.loads((source / (name + ".json")).read_text(encoding="utf-8"))
        stamp = min(date.fromisoformat(s["timestamp"][:10]) for s in meta["sources"])
        filename = name + "-" + meta["sha256"][:16] + ".bin"
        if not 0 < meta["size"] <= 64 * 1024 * 1024:
            raise ValueError("Unexpected size for " + name)
        temp = dest / (filename + ".part")
        shutil.copyfile(source / (name + ".bin"), temp)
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


if __name__ == "__main__":
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("source", type=Path)
    cli.add_argument("dest", type=Path)
    cli.add_argument("--id", choices=SAMPLES, action="append", help="Test only selected regions")
    args = cli.parse_args()
    publish(args.source, args.dest, args.id or list(SAMPLES))
