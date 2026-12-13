"""Offline generator tests with small OSM fixtures. No country downloads."""
import math
from pathlib import Path
import struct
import tempfile
import unittest

import osmium

import build


def shifted(point, east, north):
    lat, lon = point
    return (lat + math.degrees(north / build.RADIUS),
            math.remainder(lon + math.degrees(east / (build.RADIUS * math.cos(math.radians(lat)))), 360))


class Fixture:
    def __init__(self):
        self.nodes, self.ways, self.relations = [], [], []

    def node(self, point, **tags):
        i = len(self.nodes) + 1
        lat, lon = point
        self.nodes.append(osmium.osm.mutable.Node(id=i, location=(lon, lat), tags=tags))
        return i

    def way(self, nodes, **tags):
        i = len(self.ways) + 1
        self.ways.append(osmium.osm.mutable.Way(id=i, nodes=nodes, tags={"highway": "residential", **tags}))
        return i

    def cross(self, center, east_arm=True, tags=None, node_tags=None):
        pivot = self.node(center, **(node_tags or {}))
        def at(east, north):
            return self.node(shifted(center, east, north))
        self.way([at(0, -60), pivot, at(0, 60)])
        ids = [at(-60, 0), pivot]
        if east_arm:
            ids.append(at(60, 0))
        return pivot, self.way(ids, **(tags or {}))

    def restriction(self, kind, via):
        self.relations.append(osmium.osm.mutable.Relation(
            id=len(self.relations) + 1, members=[(kind, via, "via")],
            tags={"type": "restriction", "restriction": "no_left_turn"}))

    def rows(self):
        with tempfile.TemporaryDirectory() as temporary:
            pbf = Path(temporary) / "roads.osm.pbf"
            with osmium.SimpleWriter(pbf) as writer:
                for node in self.nodes:
                    writer.add_node(node)
                for way in self.ways:
                    writer.add_way(way)
                for rel in self.relations:
                    writer.add_relation(rel)
            return list(build.read_graph(pbf).rows())


class JunctionsTest(unittest.TestCase):
    def test_t_and_cross_from_actual_pbf_reader(self):
        roads = Fixture()
        roads.cross((47.1, 51.9))
        roads.cross((47.2, 51.9), east_arm=False)
        self.assertEqual(roads.rows(), [((47.1, 51.9), (0, 900, 1800, 2700)),
                                       ((47.2, 51.9), (0, 1800, 2700))])

    def test_no_phantom_arms_from_non_road_ways_or_overpasses(self):
        roads = Fixture()
        pivot, _ = roads.cross((47.1, 51.9), east_arm=False)
        roads.way([pivot, roads.node((47.1, 51.91))], highway="service")
        roads.way([roads.node((47.1, 51.89)), roads.node((47.1, 51.91))], bridge="yes")
        self.assertEqual(roads.rows(), [((47.1, 51.9), (0, 1800, 2700))])

    def test_restrictions_on_nodes_and_ways(self):
        roads = Fixture()
        node, _ = roads.cross((47.1, 51.9))
        _, way = roads.cross((47.2, 51.9))
        roads.restriction("n", node)
        roads.restriction("w", way)
        self.assertEqual(roads.rows(), [])

    def test_ineligible_road_or_node_disqualifies_the_entire_junction(self):
        roads = Fixture()
        disallowed = [{"oneway": "yes"}, {"access": "private"}, {"motorcar": "no"}, {"bridge": "yes"},
                      {"tunnel": "yes"}, {"layer": "-1"}, {"highway": "construction"},
                      {"junction": "roundabout"}, {"highway": "trunk_link"}, {"access:conditional": "no @ (Mo)"}]
        for i, tags in enumerate(disallowed):
            roads.cross((51 + i * 0.01, 47), tags=tags)
        roads.cross((52, 48), node_tags={"barrier": "gate"})
        roads.cross((52, 49), node_tags={"highway": "mini_roundabout"})
        self.assertEqual(roads.rows(), [])

    def test_sparse_shape_points_and_unfinished_arms(self):
        roads = Fixture()
        center = (69, 33)
        pivot = roads.node(center)
        roads.way([roads.node(shifted(center, 0, n)) for n in (-50, -5)] +
                  [pivot, roads.node(shifted(center, 0, 55))])
        roads.way([pivot, roads.node(shifted(center, 4, 0)), roads.node(shifted(center, 40, 0))])
        self.assertEqual(roads.rows(), [(center, (0, 900, 1800))])
        roads.way([pivot, roads.node(shifted(center, -6, 0))])
        self.assertEqual(roads.rows(), [])

    def test_adjacent_junctions_in_the_north_and_across_date_line(self):
        for point in [(47.1, 51.9), (79, 92), (70, 179.9999)]:
            for distance, count in [(29, 0), (31, 2)]:
                with self.subTest(point=point, distance=distance):
                    roads = Fixture()
                    roads.cross(point)
                    roads.cross(shifted(point, distance, 0))
                    self.assertEqual(len(roads.rows()), count)

    def test_crossing_date_line_has_a_local_bearing(self):
        roads = Fixture()
        roads.cross((67, 179.99995))
        self.assertEqual(roads.rows(), [((67, 179.99995), (0, 900, 1800, 2700))])

    def test_acute_or_duplicate_arms_are_rejected(self):
        roads = Fixture()
        pivot, _ = roads.cross((47, 52), east_arm=False)
        roads.way([pivot, roads.node(shifted((47, 52), 4, 60))])
        duplicate, _ = roads.cross((47.1, 52))
        roads.way([duplicate, duplicate + 1])
        self.assertEqual(roads.rows(), [])


class FormatTest(unittest.TestCase):
    def test_sorted_index_and_little_endian_arm_layout(self):
        t, x = (0, 900, 2700), (0, 900, 1800, 2700)
        rows = [((51.000002, 55.000001), x), ((70, -0.000001), t), ((51.000001, 55.000002), t)]
        blob, stats = build.encode(rows)
        self.assertEqual(stats, dict(cells=2, junctions=3, t=2, x=1))
        self.assertEqual(len(blob), 16 + 12 * 2 + 10 * 3)
        self.assertEqual(struct.unpack_from("<4sIII", blob), (b"KJX1", 50000, 2, 3))
        self.assertEqual(struct.unpack_from("<hhII", blob, 16), (1020, 1100, 0, 2))
        self.assertEqual(struct.unpack_from("<hhII", blob, 28), (1400, -1, 2, 1))
        for i, expected in enumerate([(1, 2, *t, 4095), (2, 1, *x), (0, 49999, *t, 4095)]):
            start = 40 + i * 10
            bits = int.from_bytes(blob[start + 4:start + 10], "little")
            self.assertEqual((*struct.unpack_from("<HH", blob, start),
                              *(bits >> (12 * j) & 4095 for j in range(4))), expected)
        self.assertEqual(build.encode(reversed(rows))[0], blob)

    def test_duplicate_points_and_meridian(self):
        t, x = (0, 900, 2700), (0, 900, 1800, 2700)
        blob, meta = build.encode([((60, 179.9999999), t), ((60, -180), t),
                                   ((47, 50.0000001), t), ((47, 50), x), ((47, 50), t)])
        self.assertEqual(meta["junctions"], 1)
        self.assertEqual(struct.unpack_from("<hhII", blob, 16), (1200, -3600, 0, 1))

    def test_bad_or_missing_output_is_not_published(self):
        with self.assertRaises(ValueError):
            build.encode([])
        for angles in [(0, 1), (0, 900, 900), (0, 900, 3600), (1800, 900, 2700)]:
            with self.assertRaises(ValueError):
                build.encode([((47, 51), angles)])

    def test_compatibility_with_the_original_417_snapshot(self):
        tsv = Path(build.__file__).resolve().parents[2] / "app/src/main/assets/atyrau_junctions.tsv"
        rows = []
        for line in tsv.read_text(encoding="utf-8").splitlines():
            if not line or line.startswith("#"):
                continue
            lat, lon, *arms = map(float, line.split())
            rows.append(((lat, lon), tuple(round(a * 10) for a in arms)))
        blob, stats = build.encode(rows)
        self.assertEqual(stats, dict(cells=37, junctions=4659, t=3044, x=1615))
        self.assertEqual(len(blob), 47050)


if __name__ == "__main__":
    unittest.main()
