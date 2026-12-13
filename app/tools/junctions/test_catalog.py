"""Coverage for catalog staging. Synthetic KJX1 data only, no osmium dependency."""
from collections import defaultdict
from contextlib import redirect_stdout
import hashlib
import io
import json
from pathlib import Path
import struct
import tempfile
import unittest
from unittest.mock import patch

from catalog import publish
from check import SAMPLES, check, records


T = (0, 900, 1800)
X = (0, 900, 1800, 2700)
Y = (0, 1800, 2700)


def fixture(folder, name, rows):
    """Small independent KJX1 writer that can also produce malformed duplicate rows."""
    cells = defaultdict(list)
    for lat, lon, directions in rows:
        cy, dy = divmod(lat, 50000)
        cx, dx = divmod(lon, 50000)
        angles = directions if len(directions) == 4 else directions + (4095,)
        encoded = sum(a << (i * 12) for i, a in enumerate(angles))
        cells[cy, cx].append((dy, dx, encoded))
    index = bytearray(struct.pack("<4sIII", b"KJX1", 50000, len(cells), len(rows)))
    payload = bytearray()
    for (y, x), entries in sorted(cells.items()):
        index += struct.pack("<hhII", y, x, len(payload) // 10, len(entries))
        for dy, dx, bits in sorted(entries):
            payload += struct.pack("<HH", dy, dx) + bits.to_bytes(6, "little")
    blob = index + payload
    t = sum(len(d) == 3 for _, _, d in rows)
    meta = dict(id=name, format="KJX1", cells=len(cells), junctions=len(rows), t=t, x=len(rows) - t,
                size=len(blob), sha256=hashlib.sha256(blob).hexdigest(),
                sources=[dict(timestamp="2026-12-12T22:00:00Z"), dict(timestamp="2026-12-11T18:00:00Z")])
    (folder / (name + ".bin")).write_bytes(blob)
    (folder / (name + ".json")).write_text(json.dumps(meta), encoding="utf-8")


class CatalogTests(unittest.TestCase):
    def setUp(self):
        scratch = tempfile.TemporaryDirectory()
        self.addCleanup(scratch.cleanup)
        root = Path(scratch.name)
        self.raw, self.clean, self.out = root / "raw", root / "clean", root / "out"
        self.raw.mkdir()
        regions = patch.dict(SAMPLES, {"a": [], "b": [], "c": []}, clear=True)
        regions.start()
        self.addCleanup(regions.stop)
        logs = redirect_stdout(io.StringIO())
        logs.__enter__()
        self.addCleanup(logs.__exit__, None, None, None)

    def snapshot(self):
        return {f.name: f.read_bytes() for f in self.raw.iterdir()}

    def catalog(self):
        return json.loads((self.out / "latest.json").read_text(encoding="utf-8"))["packages"]

    def test_three_regions_remove_every_variant_but_keep_matching_overlap(self):
        # Same coordinate with T, X and T. Both matching T copies must also disappear.
        shared = (0, 49999, X)
        fixture(self.raw, "a", [(-1, -180000000, T), (0, 0, X), shared, (50000, 50000, T)])
        fixture(self.raw, "b", [(-1, -180000000, X), (0, 0, Y), shared])
        fixture(self.raw, "c", [(-1, -180000000, T), shared, (1, 179999999, T)])
        original = self.snapshot()
        with self.assertRaisesRegex(ValueError, "conflicting geometry"):
            check(self.raw, ["a", "b", "c"], strict=True)
        publish(self.raw, self.out, ["a", "b", "c"], self.clean)
        self.assertEqual(self.snapshot(), original)
        self.assertEqual(check(self.clean, ["a", "b", "c"], strict=True), [])
        expected = {"a": [shared, (50000, 50000, T)], "b": [shared], "c": [shared, (1, 179999999, T)]}
        for item in self.catalog():
            name = item["id"]
            clean = (self.clean / (name + ".bin")).read_bytes()
            meta = json.loads((self.clean / (name + ".json")).read_text(encoding="utf-8"))
            self.assertEqual([(y, x, arms) for y, x, arms, _ in records(clean)], expected[name])
            self.assertEqual(meta["cells"], len(expected[name]))
            self.assertEqual(meta["x"], 1)
            self.assertEqual(meta["t"], len(expected[name]) - 1)
            digest = hashlib.sha256(clean).hexdigest()
            self.assertEqual(item["count"], len(expected[name]))
            self.assertEqual(item["size"], len(clean))
            self.assertEqual(item["sha256"], digest)
            self.assertEqual(item["file"], name + "-" + digest[:16] + ".bin")
            self.assertEqual(item["date"], "2026-12-11")
            self.assertEqual((self.out / item["file"]).read_bytes(), clean)
        first = self.catalog()
        publish(self.raw, self.out, ["c", "b", "a"])
        self.assertEqual(self.catalog(), first[::-1])

    def test_selected_package_also_uses_neighbor_conflicts(self):
        fixture(self.raw, "a", [(0, 0, T), (1, 2, X), (3, 4, T)])
        fixture(self.raw, "b", [(1, 2, Y), (3, 4, T)])
        publish(self.raw, self.out, ["a"])
        item, = self.catalog()
        self.assertEqual(item["count"], 2)
        self.assertEqual([(y, x, a) for y, x, a, _ in records((self.out / item["file"]).read_bytes())],
                         [(0, 0, T), (3, 4, T)])

    def test_equal_border_rows_leave_binaries_unchanged(self):
        for name in ("a", "b"):
            fixture(self.raw, name, [(1, 2, T)])
        publish(self.raw, self.out, ["a", "b"], self.clean)
        for name in ("a", "b"):
            self.assertEqual((self.clean / (name + ".bin")).read_bytes(),
                             (self.raw / (name + ".bin")).read_bytes())

    def test_reject_duplicates_and_corrupt_inputs(self):
        fixture(self.raw, "a", [(0, 0, T), (0, 0, T)])
        with self.assertRaisesRegex(ValueError, "duplicate"):
            publish(self.raw, self.out, ["a"])
        with self.assertRaisesRegex(ValueError, "Duplicate package"):
            publish(self.raw, self.out, ["a", "a"])
        (self.raw / "a.bin").write_bytes(b"corrupt")
        with self.assertRaisesRegex(ValueError, "SHA-256"):
            publish(self.raw, self.out, ["a"])
        self.assertFalse((self.out / "latest.json").exists())

    def test_empty_after_filter_does_not_replace_catalog(self):
        fixture(self.raw, "a", [(100, 200, X)])
        publish(self.raw, self.out, ["a"])
        old = self.catalog()
        fixture(self.raw, "b", [(100, 200, T)])
        with self.assertRaisesRegex(ValueError, "all junctions conflict"):
            publish(self.raw, self.out, ["a", "b"])
        self.assertEqual(self.catalog(), old)

    def test_sample_coverage_rechecked_after_cleaning(self):
        SAMPLES["a"] = [("Border", 0, 0)]
        fixture(self.raw, "a", [(0, 0, T), (1000000, 1000000, X)])
        fixture(self.raw, "b", [(0, 0, Y), (2000000, 2000000, X)])
        with self.assertRaisesRegex(ValueError, "missing coverage"):
            publish(self.raw, self.out, ["a", "b"])
        self.assertFalse((self.out / "latest.json").exists())

    def test_input_directory_cannot_be_used_for_cleaned_files(self):
        fixture(self.raw, "a", [(1, 2, T)])
        before = self.snapshot()
        with self.assertRaises(ValueError):
            publish(self.raw, self.out, ["a"], self.raw)
        self.assertEqual(self.snapshot(), before)


if __name__ == "__main__":
    unittest.main()
