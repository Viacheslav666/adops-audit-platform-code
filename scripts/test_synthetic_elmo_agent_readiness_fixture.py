"""Verify the explicit test-only Elmo V055 timestamp derivative, never a new capture."""
import datetime as dt
import json
import unittest
from unittest.mock import patch
from synthetic_elmo_agent_readiness_fixture import ROOT,SEALED,ORIGINAL,sha,sealed_native,shifted_native,masked_fixture

ANCHOR=dt.datetime(2026,12,24,10,0,0,123000,dt.timezone.utc)
SHIFTED="2026-12-24T10:00:00.123Z"
VECTORS={
    "warn":("62bc7d33afdb8b4e590cee8de122b05432f71158f6466db5f402b8396df2b8de",1000,"81ef777e6dfa194a49a804ccef210fe7287022662054b80cf1c2f541a9e28bf4",2),
    "fail":("b1106b5552766f4e799c8dd40e8e6483fba150f350ff23b362c26f3bf954e45f",1000,"0ccf5c8abd2e80fa839a7276131e2554c599c91c46a9754dea80905f969580e3",2),
    "pass":("50096813d4f09ad6c5ddbc6b722e3332018fa53ef1ea9653962c51c4575799e7",807,"d79370a99923fa435a15cfa0fd1a7d1dc5d93839d0afcba6e0ba18897f7192a1",0),
    "not_checked":("f05a393740c1387320c05f0f887a8e4ab87b9b527d7100bb8486e9da8e9f4e2f",814,"9962db0b47cb6c272ef79b809dfdd8e18175918b63ba49e4b245b22f6977b0f3",0),
}

class SyntheticFixtureTest(unittest.TestCase):
    def test_exact_stale_sealed_warn(self):
        old=masked_fixture("stale")
        self.assertEqual(old,(ROOT/"synthetic-agent-readiness-warn.masked.json").read_bytes())
        self.assertEqual(sha(old),"4cd576bfc8849761c14568aaa5b52b405aae52f23d6e7198e667ea54d962a4a8")
        self.assertEqual(json.loads(old)["auditedAt"],"2026-01-02T11:00:00.000000Z")
    def test_four_exact_shifted_vectors_and_original_bytes(self):
        for label,(native_sha,masked_len,masked_sha,affected) in VECTORS.items():
            with self.subTest(label=label):
                old=sealed_native(label);new=shifted_native(label,ANCHOR)
                self.assertEqual((len(old),sha(old)),SEALED[label])
                self.assertEqual((len(new),sha(new)),(len(old),native_sha))
                self.assertEqual(new.replace(SHIFTED.encode(),ORIGINAL.encode(),1),old)
                a,b=json.loads(old),json.loads(new)
                self.assertEqual(a.pop("auditedAt"),ORIGINAL);self.assertEqual(b.pop("auditedAt"),SHIFTED);self.assertEqual(a,b)
                m=masked_fixture(label,ANCHOR);self.assertEqual((len(m),sha(m)),(masked_len,masked_sha))
                original=json.loads((ROOT/f"synthetic-agent-readiness-{label}.masked.json").read_bytes())
                mask=json.loads(m);self.assertEqual(mask.pop("auditedAt"),"2026-12-24T10:00:00.123000Z")
                self.assertEqual(mask.pop("nativeFileSha256"),native_sha);original.pop("auditedAt");original.pop("nativeFileSha256")
                self.assertEqual(mask,original)
                self.assertEqual((mask["reportedCheckStatus"],mask["sampledPageCount"],mask["affectedPageCount"]),(label,3,affected))
                self.assertEqual([x["ordinal"] for x in mask["rows"]],[2,3] if affected else [])
                self.assertNotIn(b"example.com",m);self.assertNotIn(b"JavaScript",m)
        self.assertEqual(masked_fixture("warn",ANCHOR),(ROOT/"synthetic-agent-readiness-v056-shifted-test-only.masked.json").read_bytes())
    def test_explicit_anchor_only_and_no_unsealed_input(self):
        for bad in (None,"2026-12-24",ANCHOR.replace(tzinfo=None),ANCHOR.astimezone(dt.timezone(dt.timedelta(hours=1))),
                    ANCHOR.replace(microsecond=123001),ANCHOR.replace(year=1969)):
            with self.assertRaises(ValueError):masked_fixture("warn",bad)
        with self.assertRaises(ValueError):masked_fixture("stale",ANCHOR)
        with self.assertRaises(ValueError):masked_fixture("unknown",ANCHOR)
        with self.assertRaises(ValueError):masked_fixture("../warn",ANCHOR)
        modified=sealed_native("warn")+b" "
        with patch("synthetic_elmo_agent_readiness_fixture.ROOT") as root:
            (root.__truediv__.return_value).read_bytes.return_value=modified
            with self.assertRaises(ValueError):masked_fixture("warn",ANCHOR)
    def test_elapsed_cutoff_independent_vector(self):
        # No wall-clock replay: arithmetic example only. Actual evaluator SQL/Java tests
        # independently exercise the inclusive cutoff and one microsecond beyond it.
        audited=dt.datetime.fromisoformat(json.loads(masked_fixture("warn",ANCHOR))["auditedAt"].replace("Z","+00:00"))
        cutoff=dt.timedelta(seconds=30*86400)
        plan_at=audited+cutoff
        self.assertEqual(audited,plan_at-cutoff)
        self.assertLess(audited,plan_at+dt.timedelta(microseconds=1)-cutoff)
        stale=dt.datetime.fromisoformat(json.loads(masked_fixture("stale"))["auditedAt"].replace("Z","+00:00"))
        self.assertLess(stale,ANCHOR-cutoff)

if __name__=="__main__":
    unittest.main()
