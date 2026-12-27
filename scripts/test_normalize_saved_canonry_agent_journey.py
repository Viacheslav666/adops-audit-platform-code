"""Offline exact pinned synthetic agent-journey detail profile tests."""
import base64
import hashlib
import json
import unittest
from pathlib import Path
from normalize_saved_canonry_agent_journey import normalize, Problem, safe_public_path, label_hash, MAX_NATIVE
BASE=Path(__file__).resolve().parents[1]/"adops-api/src/test/resources/canonry-v7.200.0"
PINS={
    "positive": [
        4873,
        "3cbbcc7964140446cc7ff3830bf380235d51b274813fcf00f49b8e2539f4e3d9",
        2463,
        "2a1386e35fac80527e0d1c978c766656598b2bbb788b5b1105ab55b0da42841f"
    ],
    "ordinary": [
        4340,
        "c47ecec0115802afed68a45ed488ee01ba635affe040b3d3accde0f91bf514be",
        2047,
        "8056fc9e0c1aa8ce2d102def78cf39ab49f261391d56d38f0faa9f708852c6e8"
    ],
    "mixed": [
        4265,
        "725ad6750bdb3726cba5df81b14b37bc981555b3437ececade795d2ea6208ca2",
        2257,
        "6cecf2a02e6d986466c52c19bf54e96b2405f88e8d9218f64496afecad381496"
    ],
    "paginated": [
        3805,
        "9c841d7ecfafbeddabe8f86c92fad0be972400f9bc46ef5c9408eb5444ec4ccf"
    ],
    "unlinked": [
        3078,
        "584755630df4e4f47af4a778fb39e959382a4368c823700899d06ca5e6398fa9"
    ],
    "foreign": [
        3820,
        "c24fceb458c9eb525ec6594083b4ef040849d6507d2b8fa835cc8ee3942b2a17"
    ]
}
KEYS=("schema","adapterRevision","nativeFileSha256","nativeFileBytes","nativeRelease","expectedOriginSha256","declaredSourceSha256","reportedAgentId","reportedSourceType","windowStart","windowEnd","reportedCorrelationBasis","reportedCorrelation","reportedStartedAt","reportedEndedAt","reportedEventCount","reportedErrorCount","rows")
ROW=("ordinal","observedAt","pathSha256","reportedMethod","reportedStatus","reportedVerificationStatus","reportedTrust","reportedTrustReasons","verificationManifestSha256")
def sha(b):
    return hashlib.sha256(b).hexdigest()
def encoded(j):
    return json.dumps(j,ensure_ascii=True,separators=(",",":"),allow_nan=False).encode("ascii")
def native(name="positive"):
    return (BASE/("synthetic-agent-journey-"+name+".json")).read_bytes()
def masked(name):
    return (BASE/("synthetic-agent-journey-"+name+".masked.json")).read_bytes()
def norm(raw):
    return normalize(raw,"https://example.com","synthetic-project","synthetic-source","v7.200.0")
def changed(edit,name="positive"):
    j=json.loads(native(name));edit(j);return encoded(j)
def fixed6(s):
    return s[:-1]+"000Z"
class AgentJourneyTest(unittest.TestCase):
    def assert_rejected(self,raw,code=None,ordinal=None):
        with self.assertRaises(Problem) as e:
            norm(raw)
        if code is not None:self.assertEqual(e.exception.code,code)
        if ordinal is not None:self.assertEqual(e.exception.ordinal,ordinal)
        self.assertNotIn("private-sentinel",str(e.exception))
    def test_exact_pinned_synthetic_native_positive_ordinary_mixed_goldens(self):
        for name in ("positive","ordinary","mixed"):
            with self.subTest(name=name):
                raw=native(name);out=norm(raw);j=json.loads(out);r=json.loads(raw)
                a,b,c,d=PINS[name]
                self.assertEqual((len(raw),sha(raw)),(a,b));self.assertEqual((len(out),sha(out)),(c,d))
                self.assertEqual(out,masked(name));self.assertEqual(out,encoded(j));self.assertEqual(tuple(j),KEYS)
                self.assertEqual(j["nativeFileSha256"],b);self.assertEqual(j["nativeFileBytes"],a)
                self.assertEqual(j["expectedOriginSha256"],sha(b"https://example.com"))
                self.assertEqual(j["declaredSourceSha256"],label_hash("canonry-agent-journey-source-label-v1","synthetic-source"))
                self.assertEqual(j["reportedEventCount"],r["totalEvents"]);self.assertEqual(j["reportedErrorCount"],r["journey"]["errorCount"])
                self.assertEqual(j["windowStart"],fixed6(r["windowStart"]));self.assertEqual(j["windowEnd"],fixed6(r["windowEnd"]))
                self.assertEqual(j["reportedStartedAt"],fixed6(r["journey"]["startedAt"]));self.assertEqual(j["reportedEndedAt"],fixed6(r["journey"]["endedAt"]))
                self.assertEqual(len(j["rows"]),len(r["events"]))
                for i,(row,event) in enumerate(zip(j["rows"],r["events"]),1):
                    self.assertEqual(tuple(row),ROW)
                    m=event["verificationManifest"]
                    expected=None if m is None else label_hash("canonry-agent-journey-manifest-label-v1",m["id"],m["source"],m["version"])
                    self.assertEqual(row,{"ordinal":i,"observedAt":fixed6(event["ts"]),"pathSha256":sha(event["path"].encode()),"reportedMethod":"GET","reportedStatus":event["status"],"reportedVerificationStatus":event["verificationStatus"],"reportedTrust":event["trust"],"reportedTrustReasons":event["trustReasons"],"verificationManifestSha256":expected})
                for term in (b"example.com",b"openai.com",b"synthetic-home",b"synthetic-guide",b"synthetic-project",b"synthetic-source",b"synthetic-v1",b"positive-a",b"mixed-a",b"ordinary-a",b'"id":',b'"scope":',b'"journey":',b'"latencyMs":',b'"coverage":',b'"limitations":'):
                    self.assertNotIn(term,out)
        p=json.loads(masked("positive"));o=json.loads(masked("ordinary"));m=json.loads(masked("mixed"))
        self.assertEqual([r["reportedStatus"] for r in p["rows"]],[200,404,200,500])
        self.assertEqual(p["reportedErrorCount"],2);self.assertEqual(o["reportedErrorCount"],0)
        self.assertEqual([r["reportedTrust"] for r in m["rows"]],["verified","likely_real","unknown","verified"])
        self.assertIsNone(m["rows"][3]["verificationManifestSha256"])
        self.assertEqual(m["rows"][0]["pathSha256"],m["rows"][3]["pathSha256"]) # repeated original path, distinct ordinal
    def test_exact_three_rejected_pinned_native_variants(self):
        for name in ("paginated","unlinked","foreign"):
            with self.subTest(name=name):
                raw=native(name);self.assertEqual((len(raw),sha(raw)),tuple(PINS[name]));self.assert_rejected(raw,"INVALID_CANONRY_AGENT_JOURNEY_SCOPE")
    def test_private_paths_and_lexical_subset(self):
        for path in ("/secret","/config","/123456","/550e8400-e29b-41d4-a716-446655440000","/private-page","/deadbeef","/foo_bar","/foo.json","/foo/:id","/foo/:token","/foo/:email","/foo?x=private-sentinel","/foo#x","/a/%2e%2e","/foo//bar","/foo\\bar","/foo/../bar","/Foo","/abcdefghijklmnoaa","/foo-bar-baz-qux","/"+"/".join(["a"]*17),"/secretly/"+("a"*17),"/a\u0000","/a/ф"):
            with self.subTest(path=path):
                self.assertFalse(safe_public_path(path))
                self.assert_rejected(changed(lambda j:j["events"][0].update(path=path)),ordinal=1)
        for path in ("/","/synthetic-home","/synthetic-guide/","/public-page/guide","/a-b-c"):
            self.assertTrue(safe_public_path(path))
        # Lexical acceptance is deliberately not a sensitive-data detector.
        self.assertTrue(safe_public_path("/public-word"))
    def test_scope_and_complete_detail(self):
        for edit in (
            lambda j:j["scope"].update(project="private-sentinel"),
            lambda j:j["scope"].update(sourceId="different"),
            lambda j:j["scope"].update(trust="verified"),
            lambda j:j["scope"].update(targetKey="selected"),
            lambda j:j["scope"].update(mode="advanced"),
            lambda j:j["scope"].update(planRevision=1),
            lambda j:j["scope"].update(unavailableDimensions=[]),
            lambda j:j["journey"].update(product="ChatGPT"),
            lambda j:j["journey"].update(correlationBasis="unlinked"),
            lambda j:j["journey"].update(correlation="unlinked"),
            lambda j:j.update(offset=1),
            lambda j:j.update(offset=False),
            lambda j:j.update(limit=2),
            lambda j:j.update(totalEvents=3),
            lambda j:j["journey"].update(requestCount=3),
            lambda j:j["coverage"].update(recordingEnabled=False),
            lambda j:j["coverage"].update(retentionDays=30.0),
            lambda j:j["coverage"].update(cappedSourceDays=[{"sourceId":"synthetic-source","day":"2026-01-02"}]),
            lambda j:j["coverage"].update(likelyFakeRequests=None),
            lambda j:j["coverage"]["sources"].append(j["coverage"]["sources"][0]),
            lambda j:j["coverage"]["sources"][1].update(sourceType="wordpress"),
            lambda j:j["events"][1].update(host="foreign.example.com"),
        ):
            with self.subTest(edit=edit):self.assert_rejected(changed(edit))
        for args in (("https://example.org","synthetic-project","synthetic-source","v7.200.0"),("https://example.com/","synthetic-project","synthetic-source","v7.200.0"),("https://example.com","other","synthetic-source","v7.200.0"),("https://example.com","synthetic-project","other","v7.200.0"),("https://example.com","synthetic-project","synthetic-source","7.200.0")):
            with self.assertRaises(Problem):normalize(native(),*args)
    def test_time_original_order_and_exact_summary(self):
        for edit in (
            lambda j:j.update(windowStart=j["windowEnd"]),
            lambda j:j.update(windowEnd="2026-01-10T00:00:00.000Z"),
            lambda j:j.update(windowStart="2026-02-30T10:00:00.000Z"),
            lambda j:j["events"][1].update(ts=j["events"][0]["ts"]),
            lambda j:j["events"].reverse(),
            lambda j:j["events"][1].update(ts="2026-01-02T10:31:00.000Z"),
            lambda j:j["events"][1].update(ts="2026-01-02T10:01:00.123001Z"),
            lambda j:j["events"][1].update(ts="2026-01-02T24:00:00.000Z"),
            lambda j:j["events"][1].update(ts="2026-01-01T10:01:00.000Z"),
            lambda j:j["events"][1].update(id=j["events"][0]["id"]),
            lambda j:j["events"][1].update(method="POST"),
            lambda j:j["events"][1].update(status=None),
            lambda j:j["events"][1].update(status=404.0),
            lambda j:j["events"][1].update(status=600),
            lambda j:j["events"][1].update(latencyMs=-1),
            lambda j:j["journey"].update(errorCount=1),
            lambda j:j["journey"].update(startedAt=j["events"][1]["ts"]),
            lambda j:j["journey"].update(lastPath="/different"),
            lambda j:j["journey"].update(id="different"),
            lambda j:j["journey"].update(trustLevels=["unknown"]),
        ):
            with self.subTest(edit=edit):self.assert_rejected(changed(edit))
        # Exact future syntactic source is accepted offline; actual DB preview
        # clock remains the authority, never the local adapter clock.
        future=json.loads(native())
        for k in ("windowStart","windowEnd"):future[k]=future[k].replace("2026-01-02","9999-12-30")
        for k in ("startedAt","endedAt"):future["journey"][k]=future["journey"][k].replace("2026-01-02","9999-12-30")
        for e in future["events"]:e["ts"]=e["ts"].replace("2026-01-02","9999-12-30")
        self.assertTrue(json.loads(norm(encoded(future)))["windowEnd"].startswith("9999-12-30"))
    def test_reported_trust_reason_and_manifest_consistency(self):
        for edit in (
            lambda j:j["events"][0].update(verificationStatus="claimed_unverified"),
            lambda j:j["events"][0].update(verificationStatus="unknown_ai_like"),
            lambda j:j["events"][0].update(trust="likely_real"),
            lambda j:j["events"][0].update(trustReasons=["documented-user-agent","ip-in-published-list"]),
            lambda j:j["events"][0].update(trustReasons=["ip-in-published-list","ip-in-published-list"]),
            lambda j:j["events"][0].update(trustReasons=["ip-in-published-list","no-ip"]),
            lambda j:j["events"][0].update(trustReasons=["ip-in-published-list","unusual-user-agent","documented-user-agent"]),
            lambda j:j["events"][0].update(trustReasons=["private-sentinel"]),
            lambda j:j["events"][0].update(trustReasons=[]),
            lambda j:j["events"][0].update(trustReasons=[{}]),
            lambda j:j["events"][0]["verificationManifest"].update(source="https://example.com/manifest.json"),
            lambda j:j["events"][0]["verificationManifest"].update(id="private-sentinel"),
            lambda j:j["events"][0]["verificationManifest"].update(version="different"),
            lambda j:j["events"][0]["verificationManifest"].update(id=j["events"][0]["verificationManifest"]["id"][:-1]+"G"),
            lambda j:j["events"][0]["verificationManifest"].update(extra="private-sentinel"),
        ):
            with self.subTest(edit=edit):self.assert_rejected(changed(edit),ordinal=1)
        # Reported verified without retained label is accepted as declared context,
        # not a qualifying future S02 witness.
        j=json.loads(norm(changed(lambda x:x["events"][0].update(verificationManifest=None))))
        self.assertIsNone(j["rows"][0]["verificationManifestSha256"])
    def test_no_prose_or_hidden_identifier_leak(self):
        before=json.loads(norm(native()))
        def edit(j):
            j["coverage"]["limitations"]=["private-sentinel"]
            for src in j["coverage"]["sources"]:src["label"]="private-sentinel"
            j["journey"]["id"]="private-sentinel"
            j["events"][0]["id"]="private-sentinel"
            j["events"][0]["latencyMs"]=123.5
        raw=changed(edit);out=norm(raw);after=json.loads(out)
        self.assertNotIn(b"private-sentinel",out);self.assertEqual(after["nativeFileSha256"],sha(raw))
        for k in ("nativeFileBytes","nativeFileSha256"):before.pop(k);after.pop(k)
        self.assertEqual(before,after)
        self.assert_rejected(changed(lambda j:j["events"][0].update(remoteIp="private-sentinel")),ordinal=1)
    def test_strict_json_bounds(self):
        source=encoded(json.loads(native()))
        for raw in (b"",b"\xef\xbb\xbf"+source,b"\xff",b'{"x":1,"x":2}',b'{"x":NaN}',b'{"x":"\\ud800"}',b'{"x":'+b'1'*129+b'}',b'{"'+b'a'*257+b'":1}',b'['*65+b']'*65,b"x"*(MAX_NATIVE+1),source+b"x",source.replace(b'"offset":0',b'"offset":-0',1),source.replace(b'"offset":0',b'"offset":0,"offset":0',1)):
            with self.subTest(length=len(raw)):self.assert_rejected(raw)
    def test_minimum_structural_projection(self):
        a="1970-01-01T00:00:00.000000Z";b="1970-01-01T00:00:00.001000Z"
        j={"schema":"canonry-agent-journey-owner-file-v1","adapterRevision":"canonry-agent-journey-offline-v1","nativeFileSha256":sha(b"x"),"nativeFileBytes":1,"nativeRelease":"v7.200.0","expectedOriginSha256":sha(b"https://example.com"),"declaredSourceSha256":label_hash("canonry-agent-journey-source-label-v1","synthetic-source"),"reportedAgentId":"openai-chatgpt-user","reportedSourceType":"generic-log","windowStart":a,"windowEnd":b,"reportedCorrelationBasis":"ip-ua","reportedCorrelation":"inferred","reportedStartedAt":a,"reportedEndedAt":a,"reportedEventCount":1,"reportedErrorCount":0,"rows":[{"ordinal":1,"observedAt":a,"pathSha256":sha(b"/"),"reportedMethod":"GET","reportedStatus":100,"reportedVerificationStatus":"claimed_unverified","reportedTrust":"unknown","reportedTrustReasons":["no-ip"],"verificationManifestSha256":None}]}
        file=encoded(j)
        self.assertEqual(len(file),1120);self.assertEqual(len(base64.b64encode(file)),1496)
if __name__=="__main__":
    unittest.main()
