"""Verify V062 explicit synthetic-only native derivatives via actual V061 adapter."""
import datetime as dt
import json
import unittest
from unittest.mock import patch
import synthetic_elmo_audit_manifest_fixture as h
from normalize_saved_elmo_audit_manifest import normalize

ANCHOR=dt.datetime(2026,12,24,10,0,0,123000,dt.timezone.utc)
NEW="2026-12-24T10:00:00.123Z"
FIXED6="2026-12-24T10:00:00.123000Z"
VECTORS={
    "positive":(14109,"62bc7d33afdb8b4e590cee8de122b05432f71158f6466db5f402b8396df2b8de",4053,"f0d58d530ca34da95d2a13accbdbf6289a4be46cd9fdc5b2a1d4f0f23f730703"),
    "zero-reach":(10309,"404e5a4f64eacc63ed36d7321a462238daf5a626351b07bbc883df9642dce8cc",4130,"4f0e46c6754ba24ad2455d1f64c5780864c7606c9f60a84580ddcd61f236ae0f"),
    "zero-read":(10324,"777d9ef635a83c17f1aea9b640565d22c3c19b23273cccfbb924333893aaa36b",4144,"53ffb53d964f82591bad07f6a3fd332378ee9f56ab4b8d8a290aa3960c0af16f"),
    "zero-understand":(10303,"3294d44a24a427cb6b3109225971df93943a745c007ccd087f63e611b67c6119",4123,"9497db2cf3a8c2aa72fb5b1324b14e65b856b72d508204ed08369f567c0c6848"),
}
def eligible(rows):
    return {r["group"] for r in rows if r["reportedStatus"] in ("pass","warn","fail")}==set(h.GROUPS)
class SyntheticAuditManifestTest(unittest.TestCase):
    def test_exact_eight_sealed_originals_and_stale(self):
        for stem,(size,digest,mask_size,mask_digest) in h.SEALED.items():
            with self.subTest(stem=stem):
                raw=h.sealed_native(stem);mask=h.sealed_mask(stem)
                self.assertEqual((len(raw),h.sha(raw)),(size,digest))
                self.assertEqual((len(mask),h.sha(mask)),(mask_size,mask_digest))
                self.assertEqual(normalize(raw,h.ORIGIN,"v0.8.2"),mask)
                self.assertEqual(len(json.loads(mask)["checks"]),39)
        self.assertEqual(h.masked_fixture("stale"),h.sealed_mask())
        self.assertEqual(h.sha(h.masked_fixture("stale")),"d2dd74033ffa60e00d34290e0c1f008bf5c1d1f55c10ef7605d7dd29b8bccea1")
    def test_positive_timestamp_only_native_exact_reverse(self):
        raw=h.sealed_native();shifted=h.shifted_native(ANCHOR)
        self.assertEqual((len(raw),len(shifted)),(14109,14109))
        self.assertEqual(shifted.replace(NEW.encode(),h.ORIGINAL.encode(),1),raw)
        self.assertEqual(raw.count(h.ORIGINAL.encode()),1)
        a,b=json.loads(raw),json.loads(shifted)
        self.assertEqual(a.pop("auditedAt"),h.ORIGINAL);self.assertEqual(b.pop("auditedAt"),NEW);self.assertEqual(a,b)
        masked=h.masked_fixture("positive",ANCHOR)
        self.assertEqual(masked,normalize(shifted,h.ORIGIN,"v0.8.2"))
        self.assertEqual((len(shifted),h.sha(shifted),len(masked),h.sha(masked)),VECTORS["positive"])
        original=json.loads(h.sealed_mask());actual=json.loads(masked)
        self.assertEqual(actual["auditedAt"],FIXED6)
        self.assertEqual((actual["nativeFileSha256"],actual["nativeFileBytes"]),(h.sha(shifted),len(shifted)))
        self.assertNotEqual(h.sha(masked),h.sha(h.sealed_mask()))
        self.assertTrue(eligible(actual["checks"]))
        for key in ("auditedAt","nativeFileBytes","nativeFileSha256"):original.pop(key);actual.pop(key)
        self.assertEqual(original,actual)
    def test_three_explicit_insufficient_group_derivatives(self):
        positive=json.loads(h.shifted_native(ANCHOR))
        for group in h.GROUPS:
            with self.subTest(group=group):
                raw=h.zero_group_native(group,ANCHOR);native=json.loads(raw)
                original=json.loads(h.shifted_native(ANCHOR))
                statuses=[c["status"] for c in native["sites"][0]["checks"]]
                self.assertEqual(len(statuses),39)
                summary=native["sites"][0]["summary"]
                self.assertEqual(summary,{"pass":statuses.count("pass"),"warn":statuses.count("warn"),"fail":statuses.count("fail"),"notChecked":statuses.count("not_checked")})
                self.assertEqual(sum(summary.values())+statuses.count("info"),39)
                for a,b in zip(original["sites"][0]["checks"],native["sites"][0]["checks"],strict=True):
                    self.assertEqual(b["status"],"not_checked" if a["group"]==group else a["status"])
                    a.pop("status");b.pop("status")
                original["sites"][0].pop("summary");native["sites"][0].pop("summary")
                self.assertEqual(original,native)
                self.assertEqual(native["requests"],positive["requests"])
                self.assertEqual(native["sites"][0]["pages"],positive["sites"][0]["pages"])
                masked=h.masked_fixture("zero-"+group,ANCHOR)
                self.assertEqual(masked,normalize(raw,h.ORIGIN,"v0.8.2"))
                self.assertEqual(masked,h.masked_fixture("zero-"+group,ANCHOR))
                self.assertEqual((len(raw),h.sha(raw),len(masked),h.sha(masked)),VECTORS["zero-"+group])
                projected=json.loads(masked)
                self.assertEqual(projected["auditedAt"],FIXED6)
                self.assertEqual((projected["nativeFileSha256"],projected["nativeFileBytes"]),(h.sha(raw),len(raw)))
                self.assertFalse(eligible(projected["checks"]))
                self.assertTrue(all(c["reportedStatus"]=="not_checked" for c in projected["checks"] if c["group"]==group))
                self.assertEqual(len(projected["checks"]),39)
                self.assertEqual({c["group"] for c in projected["checks"] if c["reportedStatus"] in ("pass","warn","fail")},set(h.GROUPS)-{group})
                for term in (b"https://",b"ElmoBot",b'"score":',b'"title":',b'"evidence":',b'"fix":',b'"summary":',b'"hosts":',b'"sites":'):
                    self.assertNotIn(term,masked)
                self.assertNotEqual(h.sha(masked),h.sha(h.masked_fixture("positive",ANCHOR)))
    def test_explicit_anchor_only_and_no_unsealed_input(self):
        for bad in (None,"2026-12-24",ANCHOR.replace(tzinfo=None),ANCHOR.astimezone(dt.timezone(dt.timedelta(hours=1))),ANCHOR.replace(microsecond=123001),ANCHOR.replace(year=1969)):
            with self.assertRaises(ValueError):h.masked_fixture("positive",bad)
        for variant in ("unknown","../positive","zero-other",None):
            with self.assertRaises(ValueError):h.masked_fixture(variant,ANCHOR)
        with self.assertRaises(ValueError):h.masked_fixture("stale",ANCHOR)
        with self.assertRaises(ValueError):h.sealed_native("../synthetic-agent-readiness-warn")
        corrupt=h.sealed_native()+b" "
        with patch.object(h,"ROOT") as root:
            root.__truediv__.return_value.read_bytes.return_value=corrupt
            with self.assertRaises(ValueError):h.shifted_native(ANCHOR)
    def test_exact_elapsed_cutoff(self):
        sample=json.loads(h.masked_fixture("positive",ANCHOR))
        audited=dt.datetime.fromisoformat(sample["auditedAt"].replace("Z","+00:00"))
        cutoff=dt.timedelta(seconds=30*86400);plan=audited+cutoff
        self.assertEqual(audited,ANCHOR);self.assertEqual(audited,plan-cutoff)
        self.assertLess(audited,plan+dt.timedelta(microseconds=1)-cutoff)
        stale=dt.datetime.fromisoformat(json.loads(h.masked_fixture("stale"))["auditedAt"].replace("Z","+00:00"))
        self.assertLess(stale,ANCHOR-cutoff)

if __name__=="__main__":unittest.main()
