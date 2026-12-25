"""V053 fixture test: independent byte-shift oracle plus actual V052 offline adapter."""
import hashlib
import json
import unittest
from datetime import datetime,timedelta,timezone
from unittest.mock import patch
import synthetic_canonry_traffic_fixture as fixture

ANCHOR=datetime(2026,12,24,10,tzinfo=timezone.utc)
def sha(raw):return hashlib.sha256(raw).hexdigest()
class SyntheticCanonryTrafficFixtureTest(unittest.TestCase):
    def test_exact_stale_and_positive_derivative_vectors(self):
        stale=fixture.sealed_fixture()
        self.assertEqual(len(stale),2433)
        self.assertEqual(sha(stale),fixture.SEALED_SHA)
        stale_masked=fixture.masked_fixture("stale")
        self.assertEqual(len(stale_masked),1251)
        self.assertEqual(sha(stale_masked),fixture.STALE_MASKED_SHA)
        self.assertEqual(fixture.native_fixture("stale"),stale)
        # Independent exact-byte oracle, no retiming helper or adapter logic.
        native=stale.replace(b"2026-01-02T10:00:00.000Z",b"2026-12-24T10:00:00.000Z").replace(b"2026-01-02T11:00:00.000Z",b"2026-12-24T11:00:00.000Z")
        self.assertEqual(fixture.native_fixture("positive",ANCHOR),native)
        self.assertEqual(len(native),2433)
        self.assertEqual(sha(native),"4f33be162054c97cd00dbc1e54910e7bf32058df49f03b4387c0a5e969b8daee")
        golden=stale_masked.replace(fixture.SEALED_SHA.encode(),sha(native).encode()).replace(b"2026-01-02T10:00:00.000000Z",b"2026-12-24T10:00:00.000000Z").replace(b"2026-01-02T11:00:00.000000Z",b"2026-12-24T11:00:00.000000Z")
        actual=fixture.masked_fixture("positive",ANCHOR)
        self.assertEqual(actual,golden)
        self.assertEqual(len(actual),1251)
        self.assertEqual(sha(actual),"1aac0a55cce9509f5998a63039b4827e50507c11f8f58779df01d6bbb9f0fdcf")
        old=json.loads(stale_masked);new=json.loads(actual)
        self.assertEqual(old["counts"],new["counts"])
        self.assertEqual(new["rows"],[dict(old["rows"][0],tsHour="2026-12-24T10:00:00.000000Z")])
        self.assertEqual(new["sourceIdSha256"],old["sourceIdSha256"])
        self.assertEqual(new["expectedOriginSha256"],old["expectedOriginSha256"])
    def test_explicit_empty_keeps_omissions_and_zero_no_synthesized_hits(self):
        empty=fixture.masked_fixture("empty",ANCHOR);e=json.loads(empty)
        self.assertEqual(sha(empty),"7ab237350e9f6bcb03c7b457304a6d1f7f2495bdb72a2ff9c694ddc04aef7b27")
        self.assertEqual(e["rows"],[])
        self.assertEqual(e["counts"]["nativeEventRowsCount"],3)
        self.assertEqual(e["counts"]["retainedCount"],0)
        self.assertEqual(e["counts"]["omittedClaimedUnverifiedCount"],1)
        self.assertEqual(e["counts"]["omittedIncompleteManifestCount"],2)
        native=json.loads(fixture.native_fixture("empty",ANCHOR))
        self.assertEqual(native["events"][1]["hits"],5)
        self.assertEqual(native["events"][1]["verificationUnattributedHits"],3)
        self.assertEqual([x["hits"] for x in native["events"][1]["verificationManifests"]],[2])
        zero=fixture.masked_fixture("zero",ANCHOR);z=json.loads(zero)
        self.assertEqual(sha(zero),"8252dc512d1142708bd9bf58b00279a98492b8d0413d7d25f619b0ea3d7d63a5")
        self.assertEqual(z["rows"],[])
        self.assertTrue(all(v==0 for v in z["counts"].values()))
        self.assertEqual(json.loads(fixture.native_fixture("zero",ANCHOR))["totals"]["crawlerHits"],10)
    def test_cutoff_derivative_does_not_move_retained_row_or_claim_freshness(self):
        raw=fixture.masked_fixture("boundary",ANCHOR);r=json.loads(raw)
        self.assertEqual(sha(raw),"88a3326c0500f11d2c90e9d0d48ed4d508cc8a1384cc7afb07e6607e92384afd")
        p=json.loads(fixture.masked_fixture("positive",ANCHOR))
        self.assertEqual(r["rows"],p["rows"]);self.assertEqual(r["counts"],p["counts"])
        self.assertEqual(r["windowStart"],"2026-12-24T09:00:00.000000Z")
        self.assertEqual(r["windowEnd"],"2026-12-24T11:00:00.000000Z")
        # At this synthetic planAt, an exact inclusive cutoff must use the
        # whole windowStart, not the more recent last retained row/end.
        plan_at=ANCHOR+timedelta(days=30)
        cutoff=plan_at-timedelta(days=min(30,90))
        parse=lambda v:datetime.fromisoformat(v.replace("Z","+00:00"))
        self.assertEqual(parse(p["windowStart"]),cutoff)
        self.assertLess(parse(r["windowStart"]),cutoff)
        self.assertEqual(parse(r["rows"][0]["tsHour"]),cutoff)
        self.assertGreater(parse(r["windowEnd"]),cutoff)
    def test_no_raw_derivative_output_and_explicit_clock_rules(self):
        for kind in ("positive","empty","boundary","zero"):
            raw=fixture.masked_fixture(kind,ANCHOR)
            for value in (b"example.com",b"synthetic-source",b"synthetic-manifest",b"synthetic-v1",b"synthetic-page",b"coverageStart",b"crawlerHits",b"operator"):
                self.assertNotIn(value,raw)
        # No local wall-clock policy: a pure future derivative may normalize;
        # actual DB preview time remains authoritative, browser uses real age.
        self.assertEqual(json.loads(fixture.masked_fixture("positive",datetime(2099,1,1,10,tzinfo=timezone.utc)))["windowStart"],"2099-01-01T10:00:00.000000Z")
        for bad in (None,datetime(2026,12,24,10),ANCHOR+timedelta(minutes=1),ANCHOR+timedelta(microseconds=1),ANCHOR.astimezone(timezone(timedelta(hours=1)))):
            with self.assertRaises(ValueError):fixture.native_fixture("positive",bad)
        with self.assertRaises(ValueError):fixture.native_fixture("stale",ANCHOR)
        with self.assertRaises(ValueError):fixture.native_fixture("native-owner",ANCHOR)
        with patch.object(fixture,"FIXTURE") as corrupt:
            corrupt.read_bytes.return_value=b'{"synthetic":"tamper"}'
            with self.assertRaisesRegex(ValueError,"seal mismatch"):fixture.sealed_fixture()
if __name__=="__main__":
    unittest.main()
