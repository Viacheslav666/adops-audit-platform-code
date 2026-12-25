"""Synthetic in-memory fixtures only; not captured browser evidence."""
import io
import json
import unittest
from unittest.mock import patch
import normalize_browser_comparison_report as m

FIXTURE = "{\"schema\":\"browser-comparison-file-v1\",\"capturedStartAt\":\"2026-01-01T00:00:00Z\",\"capturedEndAt\":\"2026-01-01T00:00:00Z\",\"browserFamily\":\"CHROMIUM\",\"browserVersion\":\"132.0.1\",\"runSha256\":\"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa\",\"releaseSha256\":\"bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb\",\"locale\":\"ru-RU\",\"region\":\"RU\",\"contextSha256\":\"cccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccc\",\"groups\":[{\"targetUrl\":\"https://audit.example.com/\",\"mainSelectorSha256\":\"dddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddd\",\"profiles\":[{\"profile\":\"DESKTOP_JS_ON\",\"state\":\"CAPTURED\",\"capturedAt\":\"2026-01-01T00:00:00Z\",\"finalUrl\":\"https://audit.example.com/\",\"httpStatus\":200,\"userAgentSha256\":\"9999999999999999999999999999999999999999999999999999999999999999\",\"documentClientWidthCssPx\":1280,\"documentScrollWidthCssPx\":1280,\"title\":{\"state\":\"MEASURED_NONEMPTY\",\"codePointCount\":3,\"sha256\":\"7777777777777777777777777777777777777777777777777777777777777777\"},\"mainText\":{\"state\":\"MEASURED_NONEMPTY\",\"codePointCount\":10,\"sha256\":\"6666666666666666666666666666666666666666666666666666666666666666\"},\"h1Count\":1,\"canonical\":{\"state\":\"SINGLE\",\"hrefSha256\":\"5555555555555555555555555555555555555555555555555555555555555555\"}},{\"profile\":\"MOBILE_360_JS_ON\",\"state\":\"CAPTURED\",\"capturedAt\":\"2026-01-01T00:00:00Z\",\"finalUrl\":\"https://audit.example.com/\",\"httpStatus\":200,\"userAgentSha256\":\"eeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeee\",\"documentClientWidthCssPx\":360,\"documentScrollWidthCssPx\":365,\"title\":{\"state\":\"MEASURED_NONEMPTY\",\"codePointCount\":3,\"sha256\":\"8888888888888888888888888888888888888888888888888888888888888888\"},\"mainText\":{\"state\":\"MEASURED_NONEMPTY\",\"codePointCount\":10,\"sha256\":\"6666666666666666666666666666666666666666666666666666666666666666\"},\"h1Count\":1,\"canonical\":{\"state\":\"SINGLE\",\"hrefSha256\":\"5555555555555555555555555555555555555555555555555555555555555555\"}},{\"profile\":\"MOBILE_390_JS_ON\",\"state\":\"CAPTURED\",\"capturedAt\":\"2026-01-01T00:00:00Z\",\"finalUrl\":\"https://audit.example.com/\",\"httpStatus\":200,\"userAgentSha256\":\"ffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffff\",\"documentClientWidthCssPx\":390,\"documentScrollWidthCssPx\":390,\"title\":{\"state\":\"MEASURED_NONEMPTY\",\"codePointCount\":3,\"sha256\":\"7777777777777777777777777777777777777777777777777777777777777777\"},\"mainText\":{\"state\":\"MEASURED_NONEMPTY\",\"codePointCount\":10,\"sha256\":\"6666666666666666666666666666666666666666666666666666666666666666\"},\"h1Count\":1,\"canonical\":{\"state\":\"SINGLE\",\"hrefSha256\":\"5555555555555555555555555555555555555555555555555555555555555555\"}},{\"profile\":\"DESKTOP_JS_OFF\",\"state\":\"CAPTURED\",\"capturedAt\":\"2026-01-01T00:00:00Z\",\"finalUrl\":\"https://audit.example.com/\",\"httpStatus\":200,\"userAgentSha256\":\"9999999999999999999999999999999999999999999999999999999999999999\",\"documentClientWidthCssPx\":1280,\"documentScrollWidthCssPx\":1280,\"title\":{\"state\":\"MEASURED_NONEMPTY\",\"codePointCount\":3,\"sha256\":\"7777777777777777777777777777777777777777777777777777777777777777\"},\"mainText\":{\"state\":\"MEASURED_EMPTY\",\"codePointCount\":0,\"sha256\":\"e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855\"},\"h1Count\":1,\"canonical\":{\"state\":\"SINGLE\",\"hrefSha256\":\"5555555555555555555555555555555555555555555555555555555555555555\"}}]}]}".encode("ascii")


class ValidatorTests(unittest.TestCase):
    def fixture(self):
        return json.loads(FIXTURE)

    def rejected(self, value):
        raw = json.dumps(value, separators=(",", ":")).encode() if isinstance(value, dict) else value
        with self.assertRaises(m.InvalidReport):
            m.normalize_bytes(raw)

    def test_valid_typed_export_and_canonical_storage(self):
        result = json.loads(m.normalize_bytes(FIXTURE))
        self.assertEqual("2026-01-01T00:00:00.000000Z", result["capturedStartAt"])
        self.assertEqual("MEASURED_EMPTY", result["groups"][0]["profiles"][3]["mainText"]["state"])
        self.assertNotIn("rawText", result["groups"][0]["profiles"][0])
        self.assertEqual(m.normalize_bytes(FIXTURE), m.normalize_bytes(m.normalize_bytes(FIXTURE)))
        self.assertEqual(249, len(m.REGIONS))
        self.assertNotIn("ZZ", m.REGIONS)
        self.assertNotIn("XK", m.REGIONS)

    def test_unknown_and_failed_states_preserved(self):
        n = self.fixture()
        n["contextSha256"] = None
        row = n["groups"][0]["profiles"][1]
        row["state"] = "TIMEOUT"
        for k in m.PROFILE - {"profile", "state", "capturedAt", "httpStatus"}:
            row[k] = None
        row["httpStatus"] = None
        out = json.loads(m.normalize_bytes(json.dumps(n).encode()))
        self.assertIsNone(out["contextSha256"])
        self.assertIsNone(out["groups"][0]["profiles"][1]["mainText"])

    def test_no_raw_capture_or_synthetic_example(self):
        for key in ("rawHtml", "trace", "screenshots", "rawText", "cookies"):
            n = self.fixture()
            n[key] = "not accepted"
            self.rejected(n)
        n = self.fixture()
        n["schema"] = "browser-comparison-synthetic-example-v1"
        self.rejected(n)
        self.rejected(b"PK\x03\x04")

    def test_strict_scope_and_url_syntax(self):
        for target in ("https://audit.example.com", "https://AUDIT.example.com/", "http://audit.example.com/", "https://audit.example.com:443/",
                       "https://audit.example.com/a%2f", "https://audit.example.com/a/../b", "https://audit.example.com/admin/page", "https://audit.example.com/a?secret=1",
                       "https://audit.example.com/a;b", "https://127.0.0.1/"):
            n = self.fixture()
            n["groups"][0]["targetUrl"] = target
            self.rejected(n)
        n = self.fixture()
        n["groups"][0]["profiles"][0]["finalUrl"] = "https://other.example.com/"
        self.rejected(n)

    def test_strict_encoding_duplicate_shape_and_bounds(self):
        self.rejected(b"\xef\xbb\xbf" + FIXTURE)
        self.rejected(b"\xff")
        self.rejected(FIXTURE[:-1] + b',"schema":"browser-comparison-file-v1"}')
        self.rejected(FIXTURE + b"{}")
        self.rejected(FIXTURE.replace(b'"132.0.1"', b'"\\ud800"'))
        self.rejected(FIXTURE + b" " * (m.MAX_FILE + 1 - len(FIXTURE)))
        self.assertTrue(m.normalize_bytes(FIXTURE + b" " * (m.MAX_FILE - len(FIXTURE))))
        n = self.fixture()
        n["groups"][0]["profiles"][0]["httpStatus"] = 200.0
        self.rejected(n)

    def test_measurement_and_time_invariants(self):
        n = self.fixture()
        n["groups"][0]["profiles"][0]["title"]["sha256"] = m.EMPTY_SHA
        self.rejected(n)
        n = self.fixture()
        n["groups"][0]["profiles"][0]["documentScrollWidthCssPx"] = 1
        self.rejected(n)
        n = self.fixture()
        n["capturedStartAt"] = "2025-12-31T23:59:59Z"
        self.rejected(n)
        n = self.fixture()
        n["capturedEndAt"] = "2026-01-01T00:00:60Z"
        self.rejected(n)

    def test_cli_reads_only_explicit_input_and_exclusive_output(self):
        source = io.BytesIO(FIXTURE)
        output = io.BytesIO()
        # Prevent closing the test buffers to inspect their content.
        source.close = lambda: None
        output.close = lambda: None
        with patch("builtins.open", side_effect=[source, output]) as opened:
            self.assertEqual(0, m.main(["--input", "explicit-safe-metrics.json", "--output", "new-output.json"]))
            self.assertEqual([("explicit-safe-metrics.json", "rb"), ("new-output.json", "xb")],
                             [call.args for call in opened.call_args_list])
            self.assertEqual(m.normalize_bytes(FIXTURE), output.getvalue())
        with patch("builtins.open", side_effect=[io.BytesIO(b"{}")]) as opened, patch("sys.stderr", new_callable=io.StringIO):
            self.assertEqual(1, m.main(["--input", "bad.json", "--output", "unused.json"]))
            self.assertEqual(1, opened.call_count)


if __name__ == "__main__":
    unittest.main()
