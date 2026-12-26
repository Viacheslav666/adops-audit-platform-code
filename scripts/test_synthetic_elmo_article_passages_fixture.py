"""Verify the explicit test-only Elmo V057 timestamp derivative, never a new capture."""
import datetime as dt
import json
import unittest
from unittest.mock import patch
from synthetic_elmo_article_passages_fixture import ROOT,SEALED,ORIGINAL,sha,sealed_native,shifted_native,masked_fixture

ANCHOR=dt.datetime(2026,12,24,10,0,0,123000,dt.timezone.utc)
SHIFTED="2026-12-24T10:00:00.123Z"
VECTORS={
    "warn":("556c4aecf922699e6a02a56ee28fff4039f0a2b1e18e9619973749002b0af113",1099,"3aefe88776dfe5945e8a1f7621e89bc59b69b0188168444ba72ba5af61d74c74",2),
    "fail":("2549a63b9ea9312f91b74cf26c58ea59ed73a8aa56084949664199b8eca2bbb1",1196,"0b34a72a0c17fb3e44c05e675cea5b97404060f35f6464f2ad2a95f3b9ef41f2",3),
    "pass":("36167270e1c74386b88cbbb3c84ac4362f174c6bd910e8ed8fec573fa775cf01",906,"f6932bed4b312ba35f4ceff3ef25b7bf59d3b13dfc25e92e7422ffaf0f8740be",0),
    "not_checked":("d474c51de0789d5878d524a32bc692f3272497509d50fb74b0b60bcc0e5a302d",913,"5ddbeed8a14d160c66c6c15ed97ec550e5b68ebae1b55d1cf294f8459b3b4a72",0),
}

class SyntheticFixtureTest(unittest.TestCase):
    def test_exact_stale_sealed_warn(self):
        old=masked_fixture("stale")
        self.assertEqual(old,(ROOT/"synthetic-article-passages-warn.masked.json").read_bytes())
        self.assertEqual(sha(old),"8acb4cb791209fd5aadfda236320f349f94a6ef2058bf831d5ff46bd3ce66ad4")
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
                original=json.loads((ROOT/f"synthetic-article-passages-{label}.masked.json").read_bytes())
                mask=json.loads(m);self.assertEqual(mask.pop("auditedAt"),"2026-12-24T10:00:00.123000Z")
                self.assertEqual(mask.pop("nativeFileSha256"),native_sha);original.pop("auditedAt");original.pop("nativeFileSha256")
                self.assertEqual(mask,original)
                self.assertEqual((mask["reportedCheckStatus"],mask["sampledPageCount"],mask["affectedPageCount"]),(label,4,affected))
                self.assertEqual([x["ordinal"] for x in mask["rows"]],[2,4] if label=="warn" else [1,2,4] if label=="fail" else [])
                self.assertNotIn(b"example.com",m);self.assertNotIn(b"Quotable Passages",m)
        self.assertEqual(masked_fixture("warn",ANCHOR),(ROOT/"synthetic-article-passages-v058-shifted-test-only.masked.json").read_bytes())
    def test_explicit_anchor_only_and_no_unsealed_input(self):
        for bad in (None,"2026-12-24",ANCHOR.replace(tzinfo=None),ANCHOR.astimezone(dt.timezone(dt.timedelta(hours=1))),
                    ANCHOR.replace(microsecond=123001),ANCHOR.replace(year=1969)):
            with self.assertRaises(ValueError):masked_fixture("warn",bad)
        with self.assertRaises(ValueError):masked_fixture("stale",ANCHOR)
        with self.assertRaises(ValueError):masked_fixture("unknown",ANCHOR)
        with self.assertRaises(ValueError):masked_fixture("../warn",ANCHOR)
        modified=sealed_native("warn")+b" "
        with patch("synthetic_elmo_article_passages_fixture.ROOT") as root:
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
