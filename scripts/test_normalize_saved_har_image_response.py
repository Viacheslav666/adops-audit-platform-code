"""Offline-only tests using sealed synthetic pinned Writer output, never a user capture."""
import unittest
import json
import hashlib
import copy
from pathlib import Path
import normalize_saved_har_image_response as adapter

FIXTURE=Path(__file__).resolve().parents[1]/"adops-api/src/test/resources/har/devtools-ea72e560/synthetic-writer-output.har.json"
def fixture():
    return FIXTURE.read_bytes()
def mutated():
    return json.loads(fixture())
def encode(value):
    return json.dumps(value,ensure_ascii=True,separators=(",",":")).encode()
def normalize(value):
    return json.loads(adapter.normalize(encode(value),"https://example.com"))
class TestHarImageResponse(unittest.TestCase):
    def test_pinned_writer(self):
        raw=fixture()
        self.assertEqual(hashlib.sha256(raw).hexdigest(),"84da9d48e4871cf634fa72b19dad7715b043985944a4bd67aadf074ba7caa0a9")
        output=adapter.normalize(raw,"https://example.com")
        self.assertEqual(len(output),1057)
        self.assertEqual(hashlib.sha256(output).hexdigest(),"10c374e42c92493bdf89f33f0be8003ee67aefbf6473c707cd1bfbd7ad219733")
        result=json.loads(output)
        self.assertEqual(result["counts"],dict(nativeEntriesCount=12,retainedCount=2,omittedUnknownCount=5,omittedUnsupportedCount=1,omittedNoneligibleCount=3,omittedLimitCount=0))
        self.assertEqual([r["reportedStatus"] for r in result["rows"]],[404,410])
        self.assertEqual([r["ordinal"] for r in result["rows"]],[2,3])
        self.assertGreater(result["pageStartedAt"],result["documentStartedAt"])
        for secret in (b"example.com",b"fixture-a.png",b"page_1",b"synthetic-failure",b"WebInspector"):
            self.assertNotIn(secret,output)
    def test_native_scope_anchor(self):
        for change in (
            lambda l:l.update(version="1.1"),
            lambda l:l["creator"].update(version="VERSION"),
            lambda l:l["pages"].append(copy.deepcopy(l["pages"][0])),
            lambda l:l["entries"].append(copy.deepcopy(l["entries"][0])),
            lambda l:l["entries"][0]["response"].update(status=0),
            lambda l:l["entries"][0]["response"].update(status=302),
            lambda l:l["entries"][0]["request"].update(url="https://example.com/fixture?synthetic=1"),
            lambda l:l["pages"][0].update(title="https://127.0.0.1/fixture"),
            lambda l:l["pages"][0].update(startedDateTime="2026-01-01T01:00:00.001Z"),
            lambda l:l["entries"][0].pop("pageref")):
            value=mutated();change(value["log"])
            with self.assertRaises(adapter.Problem):normalize(value)
    def test_classification_precedence_and_no_ignored_field_leak(self):
        value=mutated();l=value["log"];base=l["entries"][1]
        l["entries"]=l["entries"][:1]
        for edit in (
            lambda e:e.update(_resourceType="IMAGE"),
            lambda e:e.update(_resourceType="unknown"),
            lambda e:e.update(_resourceType=[]),
            lambda e:e.update(pageref="page_2"),
            lambda e:e["response"].update(status=404.0),
            lambda e:e["response"].update(status=True),
            lambda e:e["response"].update(status=0),
            lambda e:e["response"].pop("_error"),
            lambda e:e["response"].pop("_fetchedViaServiceWorker"),
            lambda e:e.update(_fromCache=None),
            lambda e:e["request"].update(method="POST"),
            lambda e:e.update(startedDateTime="2026-01-01T01:00:00.001Z"),
            lambda e:e["request"].update(url=None),
            lambda e:e["request"].update(url="https://example.com/token/sentinel.png"),
            lambda e:e["request"].update(url="https://example.com/fixture.png?synthetic=1"),
            lambda e:e["request"].update(url="https://example.com/%2e/file.png"),
            lambda e:e["response"].update(status=429),
            lambda e:e["response"].update(status=503),
            lambda e:e["response"].update(redirectURL="/next"),
            lambda e:e.update(_resourceType="wasm"),
            lambda e:e["request"].update(url="http://example.org/synthetic.png")):
            row=copy.deepcopy(base);edit(row);l["entries"].append(row)
        l["entries"][-1]["request"]["headers"]=[{"name":"synthetic-header","value":"synthetic-secret-sentinel"}]
        out=adapter.normalize(encode(value),"https://example.com");result=json.loads(out)
        self.assertEqual(result["counts"],dict(nativeEntriesCount=22,retainedCount=1,omittedUnknownCount=12,omittedUnsupportedCount=4,omittedNoneligibleCount=4,omittedLimitCount=0))
        self.assertEqual(result["rows"][0]["resourceUrlSha256"],hashlib.sha256(b"http://example.org/synthetic.png").hexdigest())
        self.assertNotIn(b"synthetic-secret-sentinel",out)
    def test_cap_with_trailing_anchor_and_duplicate_occurrences(self):
        value=mutated();l=value["log"];doc,base=l["entries"][:2]
        l["entries"]=[copy.deepcopy(base) for _ in range(101)]+[doc]
        result=normalize(value)
        self.assertEqual(result["documentOrdinal"],102)
        self.assertEqual(result["counts"]["retainedCount"],100)
        self.assertEqual(result["counts"]["omittedLimitCount"],1)
        self.assertEqual([r["ordinal"] for r in result["rows"]],list(range(1,101)))
        self.assertEqual(len(set(r["resourceUrlSha256"] for r in result["rows"])),1)
    def test_time_bounds_and_future_offline(self):
        value=mutated();l=value["log"]
        l["pages"][0]["startedDateTime"]="2099-01-01T01:00:00.000Z"
        for e in l["entries"]:e["startedDateTime"]="2099-01-01T00:00:00.000Z"
        l["entries"][1]["startedDateTime"]="2099-01-01T01:00:00.000Z"
        self.assertEqual(normalize(value)["rows"][0]["startedAt"],"2099-01-01T01:00:00.000000Z")
        l["entries"][1]["startedDateTime"]="2099-01-01T01:00:00.001Z"
        self.assertEqual(normalize(value)["counts"]["retainedCount"],1)
    def test_global_json_rejection_safe(self):
        for raw in (b"",b"\xef\xbb\xbf{}",b'{"x":1,"x":2}',b'{"x":NaN}',b'{"x":"\\ud800"}',b'{"x":1e'+b'9'*129+b'}',b'['*65+b']'*65,b'{"'+b'a'*257+b'":1}',b' '*8388609):
            with self.assertRaises(adapter.Problem) as ex:adapter.normalize(raw,"https://example.com")
            self.assertNotIn("sentinel",str(ex.exception))
if __name__=="__main__":
    unittest.main()
