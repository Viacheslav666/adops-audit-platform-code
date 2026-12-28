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
    def test_explicit_retimed_native_unavailable_exact_reverse(self):
        raw=h.sealed_native(h.NOTCHECKED);original=h.sealed_mask(h.NOTCHECKED)
        native=h.retimed_native_notchecked(ANCHOR);masked=h.masked_fixture("retimed-native-notchecked",ANCHOR)
        self.assertEqual(native.replace(NEW.encode(),h.ORIGINAL.encode(),1),raw)
        self.assertEqual(raw.count(h.ORIGINAL.encode()),1)
        a,b=json.loads(raw),json.loads(native)
        self.assertEqual(a.pop("auditedAt"),h.ORIGINAL);self.assertEqual(b.pop("auditedAt"),NEW);self.assertEqual(a,b)
        self.assertEqual((len(native),h.sha(native),len(masked),h.sha(masked)),
            (11858,"f05a393740c1387320c05f0f887a8e4ab87b9b527d7100bb8486e9da8e9f4e2f",4144,"92773dc0ecac70a7d69ff325f7d88aa41678028ba9e9c4c71352ebbb2c6c24d5"))
        self.assertEqual(normalize(native,h.ORIGIN,"v0.8.2"),masked)
        a,b=json.loads(original),json.loads(masked)
        self.assertEqual(b["auditedAt"],FIXED6)
        self.assertEqual((b["nativeFileSha256"],b["nativeFileBytes"]),(h.sha(native),len(native)))
        for key in ("auditedAt","nativeFileBytes","nativeFileSha256"):a.pop(key);b.pop(key)
        self.assertEqual(a,b)
        self.assertFalse(eligible(b["checks"]))
        self.assertEqual(b["checks"][23],{"ordinal":24,"checkId":"sitemap-lastmod","group":"read","reportedStatus":"warn"})
        self.assertEqual(b["checks"][30],{"ordinal":31,"checkId":"content-freshness","group":"understand","reportedStatus":"not_checked"})
        self.assertEqual(sum(r["group"]=="understand" for r in b["checks"]),13)
        self.assertTrue(all(r["reportedStatus"]=="not_checked" for r in b["checks"] if r["group"]=="understand"))
        for bad in (None,"2026-12-24",ANCHOR.replace(tzinfo=None),ANCHOR.replace(microsecond=123001)):
            with self.assertRaises(ValueError):h.masked_fixture("retimed-native-notchecked",bad)
        with self.assertRaises(ValueError):h._shift_sealed_native("synthetic-agent-readiness-pass",ANCHOR)
        with patch.object(h,"ROOT") as root:
            root.__truediv__.return_value.read_bytes.return_value=raw+b" "
            with self.assertRaises(ValueError):h.retimed_native_notchecked(ANCHOR)
    def test_explicit_sameas_status_only_synthetic_derivatives(self):
        for i,status in enumerate(("warn","pass","info")):
            with self.subTest(status=status):
                anchor=ANCHOR+dt.timedelta(milliseconds=i+1)
                shifted=h.shifted_native(anchor);old=json.loads(shifted)
                native=h.sameas_status_native(status,anchor);actual=json.loads(native)
                self.assertEqual(old["sites"][0]["checks"][27]["status"],"fail")
                self.assertEqual(actual["sites"][0]["checks"][27]["status"],status)
                statuses=[c["status"] for c in actual["sites"][0]["checks"]]
                self.assertEqual(actual["sites"][0]["summary"],{"pass":statuses.count("pass"),"warn":statuses.count("warn"),"fail":statuses.count("fail"),"notChecked":statuses.count("not_checked")})
                actual["sites"][0]["checks"][27]["status"]="fail"
                actual["sites"][0]["summary"]=old["sites"][0]["summary"]
                self.assertEqual(old,actual)
                mask=h.masked_fixture("sameas-"+status,anchor)
                self.assertEqual(mask,normalize(native,h.ORIGIN,"v0.8.2"))
                projected=json.loads(mask);expected=json.loads(h.sealed_mask())
                self.assertEqual(projected["checks"][27],{"ordinal":28,"checkId":"json-ld-sameas","group":"understand","reportedStatus":status})
                self.assertEqual((projected["nativeFileSha256"],projected["nativeFileBytes"]),(h.sha(native),len(native)))
                expected["checks"][27]["reportedStatus"]=status
                for key in ("auditedAt","nativeFileBytes","nativeFileSha256"):expected.pop(key);projected.pop(key)
                self.assertEqual(expected,projected)
                self.assertTrue(eligible(projected["checks"]))
        for bad in ("fail","not_checked","WARN","../../warn",None):
            with self.assertRaises(ValueError):h.sameas_status_native(bad,ANCHOR)
    def test_explicit_bot_reachability_status_only_synthetic_derivatives(self):
        digests={h.sha(h.shifted_native(ANCHOR))}
        for i,(variant,status) in enumerate(zip(h.BOT_VARIANTS,("warn","fail","info","not_checked"),strict=True)):
            with self.subTest(status=status):
                anchor=ANCHOR+dt.timedelta(milliseconds=i+1)
                shifted=h.shifted_native(anchor);old=json.loads(shifted)
                self.assertEqual(shifted.replace(h._time(anchor).encode(),h.ORIGINAL.encode(),1),h.sealed_native())
                native=h.bot_reachability_status_native(status,anchor);actual=json.loads(native)
                self.assertEqual(old["sites"][0]["checks"][5]["status"],"pass")
                self.assertEqual(actual["sites"][0]["checks"][5]["status"],status)
                statuses=[c["status"] for c in actual["sites"][0]["checks"]]
                self.assertEqual(actual["sites"][0]["summary"],{"pass":statuses.count("pass"),"warn":statuses.count("warn"),"fail":statuses.count("fail"),"notChecked":statuses.count("not_checked")})
                actual["sites"][0]["checks"][5]["status"]="pass"
                actual["sites"][0]["summary"]=old["sites"][0]["summary"]
                self.assertEqual(old,actual)
                mask=h.masked_fixture(variant,anchor)
                self.assertEqual(mask,normalize(native,h.ORIGIN,"v0.8.2"))
                projected=json.loads(mask);expected=json.loads(h.sealed_mask())
                self.assertEqual(projected["checks"][5],{"ordinal":6,"checkId":"bot-reachability","group":"reach","reportedStatus":status})
                self.assertEqual((projected["nativeFileSha256"],projected["nativeFileBytes"]),(h.sha(native),len(native)))
                self.assertNotIn(h.sha(native),digests);digests.add(h.sha(native))
                expected["checks"][5]["reportedStatus"]=status
                for key in ("auditedAt","nativeFileBytes","nativeFileSha256"):expected.pop(key);projected.pop(key)
                self.assertEqual(expected,projected)
                self.assertTrue(eligible(projected["checks"]))
        self.assertEqual(len(digests),5)
        for status in ("pass","error","WARN","../../warn",None):
            with self.assertRaises(ValueError):h.bot_reachability_status_native(status,ANCHOR)
        for variant in ("bot-reachability-pass","bot-reachability-not_checked","bot-reachability-error","../bot-reachability-warn"):
            with self.assertRaises(ValueError):h.masked_fixture(variant,ANCHOR)
    def test_explicit_pricing_status_and_info_only_group_derivatives(self):
        digests={h.sha(h.shifted_native(ANCHOR))}
        mask_digests={h.sha(h.masked_fixture("positive",ANCHOR))}
        for i,variant in enumerate(h.PRICING_VARIANTS):
            with self.subTest(variant=variant):
                anchor=ANCHOR+dt.timedelta(milliseconds=i+1)
                shifted=h.shifted_native(anchor);old=json.loads(shifted)
                self.assertEqual(shifted.replace(h._time(anchor).encode(),h.ORIGINAL.encode(),1),h.sealed_native())
                is_info_only=variant=="pricing-info-only-understand"
                status="info" if is_info_only else h._pricing_status(variant)
                native=h.pricing_info_only_understand_native(anchor) if is_info_only else h.pricing_status_native(status,anchor)
                actual=json.loads(native);checks=actual["sites"][0]["checks"];original=old["sites"][0]["checks"]
                self.assertEqual((checks[34]["id"],checks[34]["group"],original[34]["status"],checks[34]["status"]),("pricing","understand","info",status))
                statuses=[c["status"] for c in checks]
                summary=actual["sites"][0]["summary"]
                self.assertEqual(summary,{"pass":statuses.count("pass"),"warn":statuses.count("warn"),"fail":statuses.count("fail"),"notChecked":statuses.count("not_checked")})
                self.assertEqual(sum(summary.values())+statuses.count("info"),39)
                for j,(a,b) in enumerate(zip(original,checks,strict=True)):
                    want=status if j==34 else "not_checked" if is_info_only and a["group"]=="understand" else a["status"]
                    self.assertEqual(b["status"],want)
                    b["status"]=a["status"]
                actual["sites"][0]["summary"]=old["sites"][0]["summary"]
                self.assertEqual(old,actual)
                mask=h.masked_fixture(variant,anchor)
                self.assertEqual(mask,normalize(native,h.ORIGIN,"v0.8.2"))
                projected=json.loads(mask);expected=json.loads(h.sealed_mask())
                self.assertEqual(projected["checks"][34],{"ordinal":35,"checkId":"pricing","group":"understand","reportedStatus":status})
                self.assertEqual(projected["auditedAt"],h._time(anchor,True))
                self.assertEqual((projected["nativeFileSha256"],projected["nativeFileBytes"]),(h.sha(native),len(native)))
                self.assertNotIn(h.sha(native),digests);digests.add(h.sha(native))
                self.assertNotIn(h.sha(mask),mask_digests);mask_digests.add(h.sha(mask))
                self.assertEqual(eligible(projected["checks"]),not is_info_only)
                for j,row in enumerate(expected["checks"]):
                    if j==34:row["reportedStatus"]=status
                    elif is_info_only and row["group"]=="understand":row["reportedStatus"]="not_checked"
                for key in ("auditedAt","nativeFileBytes","nativeFileSha256"):expected.pop(key);projected.pop(key)
                self.assertEqual(expected,projected)
        self.assertEqual(len(digests),6);self.assertEqual(len(mask_digests),6)
        for status in ("info","error","WARN","../../pass",None):
            with self.assertRaises(ValueError):h.pricing_status_native(status,ANCHOR)
        for variant in ("pricing-info","pricing-not_checked","pricing-error","../pricing-warn","pricing-info-only-read"):
            with self.assertRaises(ValueError):h.masked_fixture(variant,ANCHOR)
    def test_exact_elapsed_cutoff(self):
        sample=json.loads(h.masked_fixture("positive",ANCHOR))
        audited=dt.datetime.fromisoformat(sample["auditedAt"].replace("Z","+00:00"))
        cutoff=dt.timedelta(seconds=30*86400);plan=audited+cutoff
        self.assertEqual(audited,ANCHOR);self.assertEqual(audited,plan-cutoff)
        self.assertLess(audited,plan+dt.timedelta(microseconds=1)-cutoff)
        stale=dt.datetime.fromisoformat(json.loads(h.masked_fixture("stale"))["auditedAt"].replace("Z","+00:00"))
        self.assertLess(stale,ANCHOR-cutoff)

if __name__=="__main__":unittest.main()
