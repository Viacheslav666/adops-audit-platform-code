"""Actual V059 adapter with explicit timestamp-only derivatives of exact synthetic native fixtures."""
import datetime as dt
import json
import re
import unittest
from unittest.mock import patch
import synthetic_har_video_response_fixture as h
from normalize_saved_har_video_response import normalize

ANCHOR=dt.datetime(2026,12,24,10,0,0,123000,dt.timezone.utc)
DELTA=ANCHOR-h.ORIGINAL
VECTORS={
    "positive":("b5059ae503b0014a2722674be087ebb7fc5d5f9bfce97e3581c2e239f5d69513","4ea10704764a6eb0add46c50bd8e3e2f5fb5f3bfc6bb7fc158e821a8132b8b5f"),
    "ordinary":("46e16aae1e7d2f5c20320913534efde08986408a26083622d4f82d3a462c25c0","08ddd0b3c1e3dfeb4dcd1e09154724811403641d075a4b3a688098244567e7f1"),
}
TIME_FIELDS=re.compile(rb'("startedDateTime"\s*:\s*")([0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}\.[0-9]{3}Z)(")')
def at(v):return dt.datetime.fromisoformat(v[:-1]+"+00:00")
def lex(v):return v.isoformat(timespec="milliseconds").replace("+00:00","Z")
def nodes(tree):return tree["log"]["pages"]+tree["log"]["entries"]

class SyntheticHarVideoFixtureTest(unittest.TestCase):
    def test_exact_stale_and_fixed_inventory(self):
        stale=h.masked_fixture("stale")
        self.assertEqual(stale,(h.ROOT/"synthetic-video-writer-output.masked.json").read_bytes())
        self.assertEqual((len(stale),h.sha(stale)),(4629,"fe345cc1e59b46ada3dbc7d3f5db3074b76f6861fd31a19707f94b8549683376"))
        inv=h.sealed_inventory()
        self.assertEqual((len(inv),h.sha(inv)),h.INVENTORY)
        self.assertEqual(len(json.loads(inv)["items"]),21)
    def test_both_native_derivatives_reverse_byte_exact_and_full_structure(self):
        for variant in h.SEALED:
            with self.subTest(variant=variant):
                raw=h.sealed_native(variant);shifted=h.shifted_native(variant,ANCHOR)
                self.assertEqual(len(shifted),len(raw))
                self.assertNotEqual(h.sha(shifted),h.sha(raw))
                self.assertEqual(TIME_FIELDS.sub(lambda m:m.group(1)+lex(at(m.group(2).decode())-DELTA).encode()+m.group(3),shifted),raw)
                a,b=json.loads(raw),json.loads(shifted)
                self.assertEqual(len(nodes(a)),24 if variant=="positive" else 3)
                for before,after in zip(nodes(a),nodes(b),strict=True):
                    self.assertEqual(at(after.pop("startedDateTime"))-at(before.pop("startedDateTime")),DELTA)
                self.assertEqual(a,b)
                self.assertEqual(h.shifted_native(variant,h.ORIGINAL),raw)
    def test_actual_adapter_masked_derivatives_and_commitments(self):
        for variant in h.SEALED:
            with self.subTest(variant=variant):
                stem,size,_,_,masked_size,masked_sha=h.SEALED[variant]
                raw=h.sealed_native(variant);shifted=h.shifted_native(variant,ANCHOR)
                inv=h.sealed_inventory();old=(h.ROOT/(stem+".masked.json")).read_bytes()
                self.assertEqual((len(old),h.sha(old)),(masked_size,masked_sha))
                self.assertEqual(normalize(raw,inv,h.ORIGIN),old)
                new=h.masked_fixture(variant,ANCHOR)
                self.assertEqual(new,normalize(shifted,inv,h.ORIGIN))
                self.assertEqual(new,h.masked_fixture(variant,ANCHOR))
                self.assertNotEqual(h.sha(new),h.sha(old))
                self.assertEqual((h.sha(shifted),h.sha(new)),VECTORS[variant])
                self.assertEqual(len(new),len(old))
                a,b=json.loads(old),json.loads(new)
                self.assertEqual((b["nativeFileSha256"],b["nativeFileBytes"]),(h.sha(shifted),len(shifted)))
                self.assertEqual((a["nativeFileSha256"],a["nativeFileBytes"]),(h.sha(raw),size))
                self.assertEqual((b["approvedInventoryFileSha256"],b["approvedInventoryFileBytes"]),(h.sha(inv),len(inv)))
                self.assertEqual(b["documentStartedAt"],"2026-12-24T10:00:00.123000Z")
                self.assertEqual(b["pageStartedAt"],"2026-12-24T10:00:00.124000Z")
                self.assertEqual([x["ordinal"] for x in b["rows"]],[3,4,5,6] if variant=="positive" else [])
                self.assertEqual(list(b["counts"].values()),[23,21,4,7,2,1,8,0] if variant=="positive" else [2,21,0,0,0,0,1,0])
                for k in ("nativeFileSha256","nativeFileBytes"):
                    a.pop(k);b.pop(k)
                for k in ("pageStartedAt","documentStartedAt"):
                    self.assertEqual(at(b.pop(k))-at(a.pop(k)),DELTA)
                for prior,current in zip(a["rows"],b["rows"],strict=True):
                    self.assertEqual(at(current.pop("startedAt"))-at(prior.pop("startedAt")),DELTA)
                self.assertEqual(a,b)
                for sentinel in (b"https://",b"fixture-video-",b"?synthetic",b"x-unknown",b"application/x-synthetic",b"synthetic-failure"):
                    self.assertNotIn(sentinel,new)
    def test_reject_arbitrary_variant_anchor_and_mutated_seals(self):
        for invalid in (None,"2026-12-24",ANCHOR.replace(tzinfo=None),ANCHOR.astimezone(dt.timezone(dt.timedelta(hours=1))),ANCHOR.replace(microsecond=123001),ANCHOR.replace(year=1969)):
            with self.assertRaises(ValueError):h.masked_fixture("positive",invalid)
        for invalid in ("wrong-group","../positive","unknown",None):
            with self.assertRaises(ValueError):h.masked_fixture(invalid,ANCHOR)
        with self.assertRaises(ValueError):h.masked_fixture("stale",ANCHOR)
        for invalid in (dt.datetime(1970,1,1,tzinfo=dt.timezone.utc),dt.datetime(9999,12,31,23,59,59,999000,dt.timezone.utc)):
            with self.assertRaises(ValueError):h.masked_fixture("positive",invalid)
        corrupt=h.sealed_native("positive")+b" "
        with patch.object(h,"ROOT") as root:
            root.__truediv__.return_value.read_bytes.return_value=corrupt
            with self.assertRaises(ValueError):h.shifted_native("positive",ANCHOR)
        corrupt=h.sealed_inventory()+b" "
        with patch.object(h,"ROOT") as root:
            root.__truediv__.return_value.read_bytes.return_value=corrupt
            with self.assertRaises(ValueError):h.sealed_inventory()
    def test_elapsed_anchor_cutoff_and_distinct_page_timestamp(self):
        sample=json.loads(h.masked_fixture("positive",ANCHOR))
        anchor=min(at(sample["documentStartedAt"]),at(sample["pageStartedAt"]))
        self.assertEqual(anchor,ANCHOR)
        self.assertEqual(at(sample["pageStartedAt"])-anchor,dt.timedelta(milliseconds=1))
        cutoff=dt.timedelta(seconds=30*86400)
        plan_at=anchor+cutoff
        self.assertEqual(anchor,plan_at-cutoff)
        self.assertLess(anchor,plan_at+dt.timedelta(microseconds=1)-cutoff)
        original=json.loads(h.masked_fixture("stale"))
        self.assertLess(at(original["documentStartedAt"]),ANCHOR-cutoff)

if __name__=="__main__":unittest.main()
