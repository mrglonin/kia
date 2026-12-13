#!/usr/bin/env python3
"""Build one KJX1 pack from reproducible OpenStreetMap snapshots. See README.md."""
import argparse
from array import array
from collections import Counter, defaultdict
import hashlib
import itertools
import json
import math
from pathlib import Path
import struct
import subprocess
import sys

import osmium

# Share Kia 417's eligibility rules but do not reuse its city bounds or projection.
sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from atyrau.build import ACCESS, EXCLUDED, RADIUS, RAY_M, ROADS, SEPARATION_M, restricted, simple

SNAPSHOT = "261212"
SOURCES = {
    "kz": ("kazakhstan",),
    "ru-central": ("central",),
    "ru-south": ("south", "crimean"),
    "ru-volga": ("volga",),
    "ru-ural": ("ural",),
    "ru-siberia": ("siberian",),
    "ru-northwest": ("northwestern",),
    "ru-caucasus": ("north-caucasus",),
    "ru-fareast": ("far-eastern",),
}
# Published Geofabrik checksums. Each generated file also has a SHA-256 digest.
MD5 = {
    "kazakhstan": "91391a0bbdfda0324639c85c8e3059e6",
    "central": "9e26970670c0b1096454fee6939c906c",
    "south": "c2d288b4879c02f20c3c81ad817aefc9",
    "crimean": "08d3e748a561199e3795a797b3be0dde",
    "volga": "263b19d0518bcc8597bc168583d0e162",
    "ural": "cf541eae406ac6bc77f50b3d80d08320",
    "siberian": "5bc3cdb092bd730eab983ae537f7301b",
    "northwestern": "06370de6407ea5782edd17de626fb9c7",
    "north-caucasus": "80f3790d7a8009d19b3fad9f3b31e235",
    "far-eastern": "d8f35f6f76e4080118ba55815c03a420",
}
CELL = 50000
NEIGHBORS = tuple(itertools.product((-1, 0, 1), repeat=3))


def source_url(region):
    name = region if region == "kazakhstan" else region + "-fed-district"
    parent = "asia" if region == "kazakhstan" else "russia"
    return f"https://download.geofabrik.de/{parent}/{name}/{name}-{SNAPSHOT}.osm.pbf"


def fetch(region, cache):
    url = source_url(region)
    target = cache / url.rsplit("/", 1)[1]
    partial = target.with_suffix(".part")
    if not target.exists():
        print("Downloading", url, flush=True)
        # Keep partial bytes between CI retries. A second curl invocation computes
        # the resume offset again after a transfer interrupted mid-response.
        for attempt in range(2):
            result = subprocess.run([
                "curl", "-fLsS", "--retry", "3", "--retry-all-errors", "--retry-delay", "4",
                "--connect-timeout", "25", "--speed-limit", "10000", "--speed-time", "60",
                "-C", "-", "-o", str(partial), url,
            ])
            if result.returncode == 0:
                break
            if attempt or result.returncode not in (18, 28, 52, 55, 56, 92):
                result.check_returncode()
    else:
        partial = target
    md5, sha = hashlib.md5(), hashlib.sha256()
    with partial.open("rb") as stream:
        for block in iter(lambda: stream.read(1024 * 1024), b""):
            md5.update(block)
            sha.update(block)
    if md5.hexdigest() != MD5[region]:
        raise ValueError(f"Unexpected Geofabrik hash for {partial}. Check snapshot and download.")
    if partial != target:
        partial.replace(target)
    stamp = osmium.FileProcessor(target).header.get("osmosis_replication_timestamp")
    if not stamp:
        raise ValueError(f"Missing OSM timestamp in {target}")
    return target, dict(url=url, md5=md5.hexdigest(), sha256=sha.hexdigest(), timestamp=stamp)


def offset(start, end):
    lat, lon = start
    delta = math.remainder(end[1] - lon, 360.0)
    return (RADIUS * math.radians(delta) * math.cos(math.radians(lat)),
            RADIUS * math.radians(end[0] - lat))


def bucket(point):
    # Earth-centred cubes avoid the discontinuity at ±180° and distortion in the north.
    lat, lon = map(math.radians, point)
    scale = RADIUS / (SEPARATION_M + 1)
    ring = scale * math.cos(lat)
    return (math.floor(ring * math.cos(lon)), math.floor(ring * math.sin(lon)),
            math.floor(scale * math.sin(lat)))


class Graph:
    """Store two neighbours inline. Only junctions need a Python adjacency list."""
    def __init__(self):
        self.lat, self.lon = array("i"), array("i")
        self.first, self.second = array("i"), array("i")
        self.blocked = bytearray()
        self.junctions = {}

    def add(self, y, x, blocked):
        i = len(self.lat)
        self.lat.append(y)
        self.lon.append(x)
        self.first.append(-1)
        self.second.append(-1)
        self.blocked.append(blocked)
        return i

    def point(self, i):
        return self.lat[i] / 1e7, self.lon[i] / 1e7

    def edge(self, i, j):
        if i == j or j == self.first[i] or j == self.second[i] or j in self.junctions.get(i, ()):
            self.blocked[i] = self.blocked[j] = 1
        elif self.first[i] < 0:
            self.first[i] = j
        elif self.second[i] < 0:
            self.second[i] = j
        else:
            self.junctions.setdefault(i, []).append(j)

    def nearby(self):
        bins = defaultdict(list)
        close = set()
        for i in self.junctions:
            p = self.point(i)
            x, y, z = bucket(p)
            for dx, dy, dz in NEIGHBORS:
                for j in bins.get((x + dx, y + dy, z + dz), ()):
                    if math.hypot(*offset(p, self.point(j))) < SEPARATION_M:
                        close.update((i, j))
            bins[x, y, z].append(i)
        return close

    def ray(self, node, neighbor):
        prev, cur = node, neighbor
        left = RAY_M
        while True:
            a, b = self.point(prev), self.point(cur)
            length = math.hypot(*offset(a, b))
            if length < 0.01:
                return None
            if length >= left:
                f = left / length
                target = (a[0] + f * (b[0] - a[0]), a[1] + f * math.remainder(b[1] - a[1], 360.0))
                east, north = offset(self.point(node), target)
                if math.hypot(east, north) < RAY_M * 0.95:
                    return None
                return round(math.degrees(math.atan2(east, north)) % 360, 1) % 360
            if self.blocked[cur] or self.second[cur] < 0 or cur in self.junctions:
                return None
            left -= length
            prev, cur = cur, self.second[cur] if self.first[cur] == prev else self.first[cur]

    def rows(self):
        close = self.nearby()
        for i, extras in self.junctions.items():
            if self.blocked[i] or len(extras) > 2 or i in close:
                continue
            angles = [self.ray(i, j) for j in (self.first[i], self.second[i], *extras)]
            if None not in angles and simple(angles):
                yield self.point(i), tuple(sorted(round(a * 10) for a in angles))


def read_graph(pbf):
    blocked, via = set(), set()
    for rel in osmium.FileProcessor(pbf, osmium.osm.RELATION):
        if rel.tags.get("type", "").startswith("restriction"):
            for member in rel.members:
                if member.role == "via":
                    if member.type == "n":
                        blocked.add(member.ref)
                    elif member.type == "w":
                        via.add(member.ref)
    graph = Graph()
    ids = {}
    keys = ("highway", "barrier", "junction", "ford", "oneway", *ACCESS)
    keys += tuple(k + ":conditional" for k in ("oneway", *ACCESS))
    stream = osmium.FileProcessor(pbf, osmium.osm.NODE | osmium.osm.WAY).with_locations("sparse_mem_array")
    for obj in stream.with_filter(osmium.filter.KeyFilter(*keys)):
        kind = obj.tags.get("highway")
        if obj.is_node():
            if kind in ("mini_roundabout", "turning_circle", "motorway_junction") or restricted(dict(obj.tags)):
                blocked.add(obj.id)
            continue
        if kind not in ROADS and kind not in EXCLUDED and obj.id not in via:
            continue
        path = []
        for ref in obj.nodes:
            loc = ref.location
            if not loc.valid():
                continue
            oid = ref.ref
            i = ids.get(oid)
            if i is None:
                i = graph.add(loc.y, loc.x, oid in blocked)
                ids[oid] = i
            path.append(i)
        missing = len(path) != len(obj.nodes)
        if (missing or kind not in ROADS or obj.id in via or restricted(dict(obj.tags))
                or len(path) != len(set(path))):
            for i in path:
                graph.blocked[i] = 1
        if not missing:
            for a, b in zip(path, path[1:]):
                graph.edge(a, b)
                graph.edge(b, a)
    print(pbf.name, len(ids), "road nodes,", len(graph.junctions), "junction candidates", flush=True)
    return graph


def encode(rows):
    unique = {}
    for (lat, lon), arms in rows:
        key = (round(lat * 1e6), (round(lon * 1e6) + 180000000) % 360000000 - 180000000)
        if unique.setdefault(key, arms) != arms:
            unique[key] = None
    cells = defaultdict(list)
    kinds = Counter()
    for (lat, lon), arms in unique.items():
        if arms is None:
            continue
        if len(arms) not in (3, 4) or sorted(set(arms)) != list(arms) or arms[0] < 0 or arms[-1] >= 3600:
            raise ValueError(f"Invalid arms: {arms}")
        y, dy = divmod(lat, CELL)
        x, dx = divmod(lon, CELL)
        cells[y, x].append((dy, dx, arms))
        kinds[len(arms)] += 1
    count = sum(kinds.values())
    if not count:
        raise ValueError("No eligible junctions in input")
    header = struct.pack("<4sIII", b"KJX1", CELL, len(cells), count)
    index, payload = bytearray(), bytearray()
    for (y, x), records in sorted(cells.items()):
        index.extend(struct.pack("<hhII", y, x, len(payload) // 10, len(records)))
        for dy, dx, arms in sorted(records):
            packed = sum(angle << (12*i) for i, angle in enumerate(arms))
            if len(arms) == 3:
                packed |= 4095 << 36
            payload.extend(struct.pack("<HH", dy, dx))
            payload.extend(packed.to_bytes(6, "little"))
    return header + index + payload, dict(cells=len(cells), junctions=count, t=kinds[3], x=kinds[4])


def build(name, cache, out):
    cache.mkdir(parents=True, exist_ok=True)
    out.mkdir(parents=True, exist_ok=True)
    sources = []
    def rows():
        for region in SOURCES[name]:
            source, metadata = fetch(region, cache)
            sources.append(metadata)
            yield from read_graph(source).rows()
    data, counts = encode(rows())
    meta = dict(id=name, format="KJX1", size=len(data), sha256=hashlib.sha256(data).hexdigest(),
                sources=sources, **counts)
    binary = out / (name + ".bin")
    temporary = binary.with_suffix(".tmp")
    temporary.write_bytes(data)
    temporary.replace(binary)
    (out / (name + ".json")).write_text(json.dumps(meta, indent=2) + "\n", encoding="utf-8")
    print(name, counts, len(data), meta["sha256"])


if __name__ == "__main__":
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("id", choices=SOURCES)
    cli.add_argument("--cache", type=Path, required=True)
    cli.add_argument("--out", type=Path, required=True)
    args = cli.parse_args()
    build(args.id, args.cache, args.out)
