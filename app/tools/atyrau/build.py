#!/usr/bin/env python3
"""Build a conservative, offline junction index from a Geofabrik OSM PBF."""
import argparse
from collections import defaultdict
import math
from pathlib import Path

import osmium

# South, west, north, east. Include the outskirts on both banks of the Ural.
BOUNDS = (46.85, 51.50, 47.40, 52.34)
RADIUS = 6371008.8
RAY_M = 16.0
SEPARATION_M = 30.0
ROADS = {"trunk", "primary", "secondary", "tertiary", "residential", "unclassified"}
EXCLUDED = {"motorway", "road", "construction", "living_street"} | {
    kind + "_link" for kind in ("motorway", "trunk", "primary", "secondary", "tertiary")
}
ACCESS = ("access", "vehicle", "motor_vehicle", "motorcar")
TARGET = Path(__file__).resolve().parents[2] / "app/src/main/assets/atyrau_junctions.tsv"


def inside(point, margin=0.0):
    lat, lon = point
    south, west, north, east = BOUNDS
    return south - margin <= lat <= north + margin and west - margin <= lon <= east + margin


def restricted(tags):
    return (tags.get("oneway", "no") not in ("no", "0", "false")
            or any(tags.get(k, "yes") not in ("yes", "permissive", "designated") for k in ACCESS)
            or any(k in tags for k in ("junction", "barrier", "ford", "construction"))
            or any(tags.get(k, "no") not in ("no", "0", "false") for k in ("area", "bridge", "tunnel"))
            or tags.get("layer", "0") != "0"
            or any("conditional" in k or k.startswith(("oneway:", "access:", "vehicle:",
                                                       "motorcar:", "motor_vehicle:")) for k in tags))


def read_graph(pbf):
    # Read restrictions first so a via-way blocks every point of that way.
    blocked, via_ways = set(), set()
    for rel in osmium.FileProcessor(pbf, osmium.osm.RELATION):
        if rel.tags.get("type", "").startswith("restriction"):
            for member in rel.members:
                if member.role == "via":
                    if member.type == "n":
                        blocked.add(member.ref)
                    elif member.type == "w":
                        via_ways.add(member.ref)

    coords, edges = {}, defaultdict(set)
    stream = osmium.FileProcessor(pbf, osmium.osm.NODE | osmium.osm.WAY).with_locations()
    keys = ("highway", "barrier", "junction", "ford", "oneway", *ACCESS)
    keys += tuple(k + ":conditional" for k in ("oneway", *ACCESS))
    for obj in stream.with_filter(osmium.filter.KeyFilter(*keys)):
        if obj.is_node():
            if inside((obj.lat, obj.lon), 0.01) and (
                    obj.tags.get("highway") in ("mini_roundabout", "turning_circle", "motorway_junction")
                    or restricted(dict(obj.tags))):
                blocked.add(obj.id)
            continue
        kind = obj.tags.get("highway")
        if kind not in ROADS and kind not in EXCLUDED and obj.id not in via_ways:
            continue
        # Keep a halo to check nearby junctions and measure every ray at the boundary.
        refs = [(n.ref, (n.lat, n.lon)) for n in obj.nodes if n.location.valid()]
        if not any(inside(ll, 0.01) for _, ll in refs):
            continue
        coords.update(refs)
        ids = [n for n, _ in refs]
        if (kind not in ROADS or obj.id in via_ways or restricted(dict(obj.tags))
                or len(ids) != len(obj.nodes) or len(ids) != len(set(ids))):
            blocked.update(ids)
        if len(ids) != len(obj.nodes):
            continue
        # Keep ineligible roads in the graph. Dropping a branch could invent a T junction.
        for a, b in zip(ids, ids[1:]):
            if a == b or b in edges[a]:
                blocked.update((a, b))
                continue
            edges[a].add(b)
            edges[b].add(a)
    return coords, edges, blocked


def offset(origin, point):
    lat, lon = origin
    return (RADIUS * math.radians(point[1] - lon) * math.cos(math.radians(lat)),
            RADIUS * math.radians(point[0] - lat))


def ray(coords, edges, blocked, node, neighbor):
    """Walk across shape points, interpolating a point exactly RAY_M along the road."""
    prev, cur = node, neighbor
    remaining = RAY_M
    while True:
        start, end = coords[prev], coords[cur]
        length = math.hypot(*offset(start, end))
        if length < 0.01:
            return None
        if length >= remaining:
            f = remaining / length
            target = tuple(a + (b - a) * f for a, b in zip(start, end))
            east, north = offset(coords[node], target)
            if math.hypot(east, north) < 0.95 * RAY_M:
                return None
            return round(math.degrees(math.atan2(east, north)) % 360, 1) % 360
        if cur in blocked or cur == node or len(edges[cur]) != 2:
            return None
        remaining -= length
        prev, cur = cur, next(v for v in edges[cur] if v != prev)


def simple(angles):
    # T has one opposite pair, X has two. Every other pair must be a clear side arm.
    opposite = 0
    for i, first in enumerate(angles):
        for other in angles[i + 1:]:
            delta = abs((first - other + 180) % 360 - 180)
            if delta >= 158:
                opposite += 1
            elif not 60 <= delta <= 120:
                return False
    return opposite == len(angles) - 2


def junctions(coords, edges, blocked):
    # Suppress both ends of a short offset crossing, including blocked junctions.
    # A slightly larger cell covers the projection scale variation across the box.
    cell_size = SEPARATION_M + 1
    bins = defaultdict(list)
    close = set()
    for node, neighbors in edges.items():
        if len(neighbors) < 3:
            continue
        east, north = offset((47.1, 51.9), coords[node])
        x, y = math.floor(east / cell_size), math.floor(north / cell_size)
        for i in range(x - 1, x + 2):
            for j in range(y - 1, y + 2):
                for other in bins.get((i, j), ()):
                    if math.hypot(*offset(coords[node], coords[other])) < SEPARATION_M:
                        close.update((node, other))
        bins[x, y].append(node)

    for node, neighbors in edges.items():
        if (len(neighbors) not in (3, 4) or node in blocked or node in close
                or not inside(coords[node])):
            continue
        angles = [ray(coords, edges, blocked, node, n) for n in neighbors]
        if None not in angles and simple(angles):
            yield node, sorted(angles)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("pbf", type=Path)
    parser.add_argument("--out", type=Path, default=TARGET)
    args = parser.parse_args()
    header = osmium.FileProcessor(args.pbf).header
    timestamp = header.get("osmosis_replication_timestamp")
    if not timestamp:
        parser.error("No replication timestamp in PBF header")
    coords, edges, blocked = read_graph(args.pbf)
    rows = sorted((coords[node], angles) for node, angles in junctions(coords, edges, blocked))
    if not rows:
        parser.error("No Atyrau junctions in input")
    with args.out.open("w", encoding="utf-8", newline="\n") as out:
        print("# © OpenStreetMap contributors https://www.openstreetmap.org/copyright", file=out)
        print("# ODbL 1.0 https://opendatacommons.org/licenses/odbl/1-0/", file=out)
        print("# Geofabrik https://download.geofabrik.de/asia/kazakhstan/ " + timestamp, file=out)
        print("# latitude longitude bearings (degrees clockwise from north)", file=out)
        for (lat, lon), angles in rows:
            print(f"{lat:.7f}", f"{lon:.7f}", *(f"{v:.1f}" for v in angles), sep="\t", file=out)
    print(f"{timestamp}  {len(rows)} junctions  {args.out}")


if __name__ == "__main__":
    main()
