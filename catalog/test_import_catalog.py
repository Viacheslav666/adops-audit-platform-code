"""Contract tests for the public synthetic CI fixture."""
from collections import Counter
import csv
import json
from pathlib import Path
import tempfile
import unittest

from import_catalog import BASE, EXPECTED_COUNTS, HEADER, VERSION, normalize
from generate_ci_fixture import CODE_IDS, FILLER_IDS, IDS, MARKER, csv_text, json_text


class CatalogTests(unittest.TestCase):
    def setUp(self):
        self.catalog = normalize(BASE / "ci-fixture.csv")

    def test_pinned_output_is_reproducible(self):
        encoded = (json.dumps(self.catalog, ensure_ascii=False, indent=2) + "\n").encode("utf-8")
        self.assertEqual((BASE / "rules.json").read_bytes(), encoded)

    def test_inventory_and_types(self):
        rules = self.catalog["rules"]
        self.assertEqual(self.catalog["version"], VERSION)
        self.assertEqual(len(rules), 184)
        self.assertEqual(len({r["id"] for r in rules}), 184)
        self.assertEqual(Counter(r["mode"] for r in rules), EXPECTED_COUNTS)
        fields = {"id", "section", "title", "level", "cadence", "source", "mode", "readiness",
                  "why", "method", "api", "apiDoc", "checkDoc", "example"}
        for r in rules:
            self.assertEqual(set(r), fields)
            self.assertEqual(r["readiness"], "UNIMPLEMENTED")
            self.assertTrue(r["example"].strip())
            self.assertFalse(any(not isinstance(value, str) for value in r.values()))
        self.assertEqual(sum(r["level"] == "" and r["cadence"] == "ежемесячно" for r in rules), 6)

    def test_prefix_rule_referencing_another_id_is_distinct(self):
        rules = {r["id"]: r for r in self.catalog["rules"]}
        self.assertIn("X-90001", rules["X-90000"]["title"])
        self.assertNotEqual(rules["X-90000"], rules["X-90001"])

    def test_malformed_header_is_rejected(self):
        with tempfile.TemporaryDirectory() as dirname:
            path = Path(dirname) / "malformed.csv"
            path.write_text("invalid\n", encoding="utf-8")
            with self.assertRaisesRegex(ValueError, "header"):
                normalize(path)

    def test_duplicate_is_rejected_even_with_different_metadata(self):
        with (BASE / "ci-fixture.csv").open(encoding="utf-8-sig", newline="") as file:
            rows = list(csv.reader(file))
        rows[3][1] = f"Different placeholder title {IDS[0]}"
        with tempfile.TemporaryDirectory() as dirname:
            path = Path(dirname) / "duplicate.csv"
            with path.open("w", encoding="utf-8", newline="") as file:
                csv.writer(file).writerows(rows)
            with self.assertRaisesRegex(ValueError, f"Duplicate parent ID: {IDS[0]}"):
                normalize(path)

    def test_fixture_has_no_real_catalog_content(self):
        self.assertEqual((BASE / "ci-fixture.csv").read_bytes(), csv_text().encode("utf-8"))
        self.assertEqual((BASE / "rules.json").read_bytes(), json_text().encode("utf-8"))
        self.assertEqual([r["id"] for r in self.catalog["rules"]], IDS)
        self.assertEqual(len(CODE_IDS), 76)
        self.assertEqual(len(FILLER_IDS), 108)
        for r in self.catalog["rules"]:
            self.assertEqual(r["section"], MARKER)
            self.assertIn(MARKER, r["title"])
            self.assertEqual(r["source"], MARKER)
            self.assertEqual(r["example"], MARKER)
            self.assertTrue(all(not r[k] for k in ("why","method","api","apiDoc","checkDoc")))


if __name__ == "__main__":
    unittest.main()
