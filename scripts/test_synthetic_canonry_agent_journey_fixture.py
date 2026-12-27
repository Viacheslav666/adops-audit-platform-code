"""Offline exact V063 synthetic detail typed-time derivative tests."""
import copy
import datetime as dt
import json
import unittest
from unittest.mock import patch
from synthetic_canonry_agent_journey_fixture import ROOT,ORIGINAL,SEALED,sealed_native,shifted_native,masked_fixture,sha
from normalize_saved_canonry_agent_journey import normalize
ANCHOR=dt.datetime(2026,12,24,10,0,0,123000,tzinfo=dt.timezone.utc)
FIXED={
 "positive":(2463,"230ad686c9cecebd40205849c6a564695aa479b155d96406b6b413b7a60f8708","1b7b81cb1765e5c2206b8aadc8f24a74e44db1d51d85378465f21c347b75300f"),
 "ordinary":(2047,"dbf8f50a96b3ed2a8ce3646b1c19f81e09c5b5274e00df7fd5e190222e772705","e466e51191fcb00b0c54fe22c5ce4318016301d57d90bd5cb8213c090519f8e8"),
 "mixed":(2257,"6c6e8423dcceda49434cec2f38b6cdbd9b5dc28874bef540877ba0a4c53695a7","902f3ddd969e536e64e023df85f4c6e271557d77c0f93c044b92647fcf95a5eb"),
}
def at(value):return dt.datetime.fromisoformat(value.replace("Z","+00:00"))
def native_values(j):
    return [j["windowStart"],j["windowEnd"],j["journey"]["startedAt"],j["journey"]["endedAt"]]+[r["ts"] for r in j["events"]]
def without_native_times(j):
    c=copy.deepcopy(j)
    for k in ("windowStart","windowEnd"):c.pop(k)
    for k in ("startedAt","endedAt"):c["journey"].pop(k)
    for row in c["events"]:row.pop("ts")
    return c
def without_mask_times(j):
    c=copy.deepcopy(j)
    for k in ("nativeFileBytes","nativeFileSha256","windowStart","windowEnd","reportedStartedAt","reportedEndedAt"):c.pop(k)
    for row in c["rows"]:row.pop("observedAt")
    return c
class DerivativeTest(unittest.TestCase):
    def test_exact_sealed_stale(self):
        raw=sealed_native("positive");mask=masked_fixture("stale")
        self.assertEqual((len(raw),sha(raw)),tuple(SEALED["positive"][1:3]))
        self.assertEqual((len(mask),sha(mask)),tuple(SEALED["positive"][4:6]))
        self.assertEqual(mask,(ROOT/"synthetic-agent-journey-positive.masked.json").read_bytes())
        self.assertEqual(json.loads(mask)["windowStart"],"2026-01-02T10:00:00.000000Z")
        with self.assertRaises(ValueError):masked_fixture("stale",ANCHOR)
    def test_all_three_fixed_derivatives_and_native_reverse(self):
        delta=ANCHOR-ORIGINAL
        for name,(size,digest,native_digest) in FIXED.items():
            with self.subTest(name=name):
                original=sealed_native(name);shifted=shifted_native(name,ANCHOR)
                self.assertEqual((len(shifted),sha(shifted)),(len(original),native_digest))
                self.assertEqual(shifted_native(name,ORIGINAL),original)
                a,b=json.loads(original),json.loads(shifted)
                self.assertEqual(without_native_times(a),without_native_times(b))
                self.assertEqual(a["coverage"],b["coverage"]) # discarded sync prose unchanged
                self.assertTrue(all(at(new)-at(old)==delta for old,new in zip(native_values(a),native_values(b),strict=True)))
                actual=masked_fixture(name,ANCHOR)
                self.assertEqual((len(actual),sha(actual)),(size,digest))
                self.assertEqual(actual,normalize(shifted,"https://example.com","synthetic-project","synthetic-source","v7.200.0"))
                m=json.loads(actual);old=json.loads((ROOT/("synthetic-agent-journey-"+name+".masked.json")).read_bytes())
                self.assertEqual(without_mask_times(old),without_mask_times(m))
                self.assertEqual(m["nativeFileSha256"],native_digest)
                self.assertEqual(m["windowStart"],"2026-12-24T10:00:00.123000Z")
                for k in ("windowStart","windowEnd","reportedStartedAt","reportedEndedAt"):self.assertEqual(at(m[k])-at(old[k]),delta)
                for x,y in zip(old["rows"],m["rows"],strict=True):self.assertEqual(at(y["observedAt"])-at(x["observedAt"]),delta)
                self.assertNotIn(b"https://",actual);self.assertNotIn(b"synthetic-source",actual)
        p=json.loads(masked_fixture("positive",ANCHOR));o=json.loads(masked_fixture("ordinary",ANCHOR));m=json.loads(masked_fixture("mixed",ANCHOR))
        self.assertEqual([r["reportedStatus"] for r in p["rows"]],[200,404,200,500])
        self.assertEqual(min(r["ordinal"] for r in p["rows"] if 400<=r["reportedStatus"]<=599),2)
        self.assertEqual(o["reportedErrorCount"],0)
        self.assertEqual([r["reportedTrust"] for r in m["rows"]],["verified","likely_real","unknown","verified"])
        self.assertIsNone(m["rows"][-1]["verificationManifestSha256"])
    def test_explicit_anchor_only(self):
        for bad in (None,"2026-12-24T10:00:00Z",dt.datetime(2026,12,24,10),dt.datetime(2026,12,24,10,tzinfo=dt.timezone(dt.timedelta(hours=1))),ANCHOR.replace(microsecond=123001),dt.datetime(1969,1,1,tzinfo=dt.timezone.utc),dt.datetime(9999,12,31,23,59,tzinfo=dt.timezone.utc)):
            with self.subTest(anchor=bad):
                with self.assertRaises(ValueError):masked_fixture("positive",bad)
        with self.assertRaises(ValueError):masked_fixture("unknown",ANCHOR)
    def test_reject_tampered_native_and_masked_bytes(self):
        with patch("synthetic_canonry_agent_journey_fixture.Path.read_bytes",return_value=b"{}"):
            with self.assertRaises(ValueError):sealed_native("positive")
        raw=sealed_native("positive")
        def read(p):
            if p.name.endswith(".masked.json"):return b"{}"
            return raw
        with patch("synthetic_canonry_agent_journey_fixture.Path.read_bytes",read):
            with self.assertRaises(ValueError):masked_fixture("stale")
if __name__=="__main__":
    unittest.main()
