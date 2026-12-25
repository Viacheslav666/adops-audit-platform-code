"""Offline-only tests against sealed synthetic pinned Canonry route output; all variants synthetic."""
import copy
import hashlib
import json
import unittest
from pathlib import Path
import normalize_saved_canonry_traffic_events as adapter

FIXTURE=Path(__file__).resolve().parents[1]/"adops-api/src/test/resources/canonry-v7.200.0/synthetic-traffic-events.json"
ORIGIN="https://example.com";SOURCE="synthetic-source";RELEASE="v7.200.0"
def fixture():return FIXTURE.read_bytes()
def tree():return json.loads(fixture())
def encode(value):return json.dumps(value,ensure_ascii=True,separators=(",",":")).encode()
def normalize(value):return json.loads(adapter.normalize(encode(value),ORIGIN,SOURCE,RELEASE))
def positive():return copy.deepcopy(tree()["events"][1])
def report(rows,start=None,end=None):
    value=tree();value["events"]=rows;value["eventRows"]["total"]=value["eventRows"]["returned"]=len(rows)
    if start:value["windowStart"]=start
    if end:value["windowEnd"]=end
    return value
def sha(value):return hashlib.sha256(value if isinstance(value,bytes) else value.encode()).hexdigest()
class TestCanonryTrafficEvents(unittest.TestCase):
    def test_exact_pinned_route_golden(self):
        raw=fixture()
        self.assertEqual(len(raw),2433)
        self.assertEqual(sha(raw),"7ca2fdfd284d4adafaaf6fa6e7a07cf6beabd13bf8f1a6f8f511e1ee4c5868c3")
        out=adapter.normalize(raw,ORIGIN,SOURCE,RELEASE)
        self.assertEqual(len(out),1251)
        self.assertEqual(sha(out),"9cda0898d07febd5968062230b876d6d644441f70dcec7758d1727f9b6a406bf")
        result=json.loads(out)
        self.assertEqual(list(result),["schema","adapterRevision","nativeFileSha256","nativeFileBytes","nativeRelease","expectedOriginSha256","sourceIdSha256","windowStart","windowEnd","counts","rows"])
        self.assertEqual(result["counts"],dict(nativeEventRowsCount=3,retainedCount=1,omittedUnknownBotCount=0,omittedUnknownVerificationCount=0,omittedClaimedUnverifiedCount=1,omittedNoneligibleCount=0,omittedUnsupportedPathCount=0,omittedIncompleteManifestCount=1,omittedLimitCount=0))
        self.assertEqual(result["rows"],[dict(ordinal=2,tsHour="2026-01-02T10:00:00.000000Z",botId="openai-gptbot",verificationStatus="verified",
            pathSha256="ffbf95c897c21c28d3506e0306f0f500a6ee3add08495c1d6794d7eb4f83de20",pathClass="content",status=200,hits=5,verificationUnattributedHits=0,
            manifestUsages=[dict(manifestSha256="2a66ead4526a2220fa5fe67b19f188d4c2a903a0cd673b957b1c11fc749d1164",hits=2),
                            dict(manifestSha256="87a7eecafa061f7c227fd85cdbff15a7ee82dcae79f98abbfa4a8f6c03055af7",hits=3)])])
        for raw_secret in (b"example.com",b"synthetic-source",b"synthetic-manifest",b"synthetic-v1",b"synthetic-page",b"coverageStart",b"crawlerHits",b"operator"):
            self.assertNotIn(raw_secret,out)
    def test_scope_and_explicit_declarations(self):
        raw=fixture()
        for origin,source,release in (("http://example.com",SOURCE,RELEASE),("https://example.com/",SOURCE,RELEASE),
          ("https://example.com:443",SOURCE,RELEASE),("https://Example.com",SOURCE,RELEASE),("https://127.0.0.1",SOURCE,RELEASE),
          ("https://example.test",SOURCE,RELEASE),(ORIGIN,"SYNTHETIC-source",RELEASE),(ORIGIN,"synthetic-source ",RELEASE),(ORIGIN,"",RELEASE),(ORIGIN,SOURCE,"7.200.0"),(ORIGIN,SOURCE,"v7.201.0")):
            with self.assertRaises(adapter.Problem):adapter.normalize(raw,origin,source,release)
        for change in (
            lambda v:v.update(groups=None),lambda v:v.update(groups=[]),lambda v:v.pop("filters"),
            lambda v:v["filters"].update(kinds=["crawler","ai_user_fetch"]),lambda v:v["filters"].update(sourceId=None),
            lambda v:v["filters"].update(path="/synthetic"),lambda v:v["filters"].pop("path"),lambda v:v["filters"].update(agent="bot"),
            lambda v:v["eventRows"].update(truncated=True),lambda v:v["eventRows"].update(nextCursor="synthetic"),
            lambda v:v["eventRows"].pop("nextCursor"),lambda v:v["eventRows"].update(total=4),lambda v:v["eventRows"].update(returned=True),
            lambda v:v["eventRows"].update(returned=3.0),lambda v:v["events"][0].update(sourceId="different"),
            lambda v:v["events"][0].update(kind="ai_user_fetch"),lambda v:v.update(windowStart="2026-01-02T10:00:00.001Z"),
            lambda v:v.update(windowStart="2026-01-02T10:30:00.000Z"),lambda v:v.update(windowEnd=v["windowStart"]),
            lambda v:v.update(windowEnd="2026-01-09T11:00:00.000Z"),lambda v:v.update(windowStart="1969-12-31T23:00:00.000Z"),
            lambda v:v.update(windowStart="2026-02-30T10:00:00.000Z")):
            value=tree();change(value)
            with self.assertRaises(adapter.Problem):normalize(value)
    def test_classification_precedence_and_exact_pattern(self):
        rows=[]
        for i,updates in enumerate((
            dict(botId="unknown",verificationStatus="other",status=0),
            dict(operator="openai",verificationStatus="other"),
            dict(verificationStatus="other",status=0),
            dict(verificationStatus="claimed_unverified",status=0),
            dict(status=0),dict(hits=0),
            dict(pathNormalized="/private/sentinel"),
            dict(pathNormalized="/synthetic?secret=sentinel"),
            dict(pathNormalized="/a//b"),dict(pathNormalized="/a/../b"),dict(pathNormalized="https://example.com/a"),
            dict(pathNormalized="/a/%2e"),dict(pathNormalized="/a/:ID"),dict(pathNormalized="/a/back\\slash"),
            dict(pathNormalized="/synthetic/:id/page/",pathClass="robots",status=503),
            dict(pathNormalized="/",pathClass="other",status=301),
            dict(pathNormalized="/synthetic/legacy",verificationManifests=None),
            dict(pathNormalized="/synthetic/unattributed",verificationUnattributedHits=1),
            dict(pathNormalized="/synthetic/sum",hits=6))):
            row=positive();row["pathNormalized"]="/synthetic/row-"+str(i);row.update(updates);rows.append(row)
        value=report(rows);value["series"]={"ignored":"synthetic-secret-sentinel"};value["totals"]={"ignored":99};value["events"][14]["ignored"]="synthetic-secret-sentinel"
        out=adapter.normalize(encode(value),ORIGIN,SOURCE,RELEASE);result=json.loads(out)
        self.assertEqual(result["counts"],dict(nativeEventRowsCount=19,retainedCount=2,omittedUnknownBotCount=2,omittedUnknownVerificationCount=1,omittedClaimedUnverifiedCount=1,omittedNoneligibleCount=2,omittedUnsupportedPathCount=8,omittedIncompleteManifestCount=3,omittedLimitCount=0))
        self.assertEqual([r["ordinal"] for r in result["rows"]],[15,16])
        self.assertEqual(result["rows"][0]["pathSha256"],sha("/synthetic/:id/page/"))
        self.assertEqual(result["rows"][0]["pathClass"],"robots") # reported source enum, not inferred
        self.assertEqual([r["status"] for r in result["rows"]],[503,301])
        self.assertNotIn(b"synthetic-secret-sentinel",out);self.assertNotIn(b"/synthetic",out)
    def test_manifest_validation_omits_without_auth_claim(self):
        changes=(
          lambda e:e.pop("verificationUnattributedHits"),lambda e:e.update(verificationUnattributedHits=False),
          lambda e:e.update(verificationManifests=[]),lambda e:e.update(verificationManifests=[{}]),
          lambda e:e["verificationManifests"][0].update(manifest=None),
          lambda e:e["verificationManifests"][0].update(hits=0),lambda e:e["verificationManifests"][0].update(hits=True),
          lambda e:e["verificationManifests"][0].update(hits=2.0),lambda e:e["verificationManifests"][0].update(hits=1_000_000_001),
          lambda e:e["verificationManifests"][0]["manifest"].update(id="mismatch"),
          lambda e:e["verificationManifests"][0]["manifest"].update(source="http://example.com/a"),
          lambda e:e["verificationManifests"][0]["manifest"].update(source="https://example.com:443/a"),
          lambda e:e["verificationManifests"][0]["manifest"].update(source="https://a:b@example.com/a"),
          lambda e:e["verificationManifests"][0]["manifest"].update(source="https://example.com/api/sentinel"),
          lambda e:e["verificationManifests"][0]["manifest"].update(source="https://example.com/a?sentinel=x"),
          lambda e:e["verificationManifests"][0]["manifest"].update(source="https://127.0.0.1/a"),
          lambda e:e["verificationManifests"][0]["manifest"].update(version="bad version"),
          lambda e:e["verificationManifests"][0].update(manifestId="bad id"),
          lambda e:e["verificationManifests"].append(copy.deepcopy(e["verificationManifests"][0])),
          lambda e:e.update(verificationManifests=e["verificationManifests"]*5))
        for change in changes:
            row=positive();change(row);r=normalize(report([row]))
            self.assertEqual(r["counts"]["retainedCount"],0);self.assertEqual(r["counts"]["omittedIncompleteManifestCount"],1)
        row=positive();row["hits"]=1_000_000_000
        row["verificationManifests"]=[dict(manifestId="m"+str(i),manifest=dict(id="m"+str(i),source="https://example.com/m.json",version="2026-01-02T10:00:00Z"),hits=n)
                                      for i,n in enumerate([1_000_000_000,1_000_000_000,1_000_000_000,1_000_000_000,1_000_000_000,1_000_000_000,1_000_000_000,1_000_000_000])]
        self.assertEqual(normalize(report([row]))["counts"]["omittedIncompleteManifestCount"],1)
        # 2^32 + 5 sum would falsely match row.hits=5 using a wrapped int32 accumulator.
        row["hits"]=5
        row["verificationManifests"]=row["verificationManifests"][:5]
        for m,n in zip(row["verificationManifests"],[1_000_000_000]*4+[294_967_301]):m["hits"]=n
        self.assertEqual(normalize(report([row]))["counts"]["omittedIncompleteManifestCount"],1)
    def test_core_fields_malformed_are_report_failures_even_for_unknown_rows(self):
        for updates in (dict(status=True),dict(status="200"),dict(status=200.0),dict(status=99),dict(status=600),dict(status=-1),
            dict(hits=False),dict(hits=-1),dict(hits=1_000_000_001),dict(hits=5.0),dict(pathClass="CONTENT"),dict(pathClass=None),
            dict(pathNormalized="x"*2049),dict(pathNormalized="/a\u0000"),dict(operator="x"*129),dict(botId=[]),dict(verificationStatus=None)):
            row=positive();row["botId"]="unknown";row.update(updates)
            with self.assertRaises(adapter.Problem) as ex:normalize(report([row]))
            self.assertEqual(ex.exception.ordinal,1)
        row=positive();raw=encode(report([row]))
        for edited in (raw.replace(b'"status":200',b'"status":2e2'),raw.replace(b'"status":200',b'"status":-0'),raw.replace(b'"hits":5',b'"hits":5e0')):
            with self.assertRaises(adapter.Problem):adapter.normalize(edited,ORIGIN,SOURCE,RELEASE)
    def test_order_dedup_cap_full_native_check_and_zero(self):
        rows=[]
        for i in range(101):
            row=positive();row["pathNormalized"]="/synthetic/"+str(i);rows.append(row)
        r=normalize(report(rows));self.assertEqual(r["counts"]["retainedCount"],100);self.assertEqual(r["counts"]["omittedLimitCount"],1)
        self.assertEqual([x["ordinal"] for x in r["rows"]],list(range(1,101)))
        duplicate=copy.deepcopy(rows[0]);duplicate["hits"]=0
        with self.assertRaises(adapter.Problem):normalize(report(rows+[duplicate]))
        # Same pattern distinct hourly composite keyed by status or actual hour is legal.
        a=positive();b=copy.deepcopy(a);b["status"]=404
        self.assertEqual(normalize(report([a,b]))["counts"]["retainedCount"],2)
        b["tsHour"]="2026-01-02T11:00:00.000Z"
        with self.assertRaises(adapter.Problem):normalize(report([a,b],end="2026-01-02T12:00:00.000Z"))
        self.assertEqual([r["tsHour"] for r in normalize(report([b,a],end="2026-01-02T12:00:00.000Z"))["rows"]],["2026-01-02T11:00:00.000000Z","2026-01-02T10:00:00.000000Z"])
        b["tsHour"]="2026-01-02T12:00:00.000Z"
        with self.assertRaises(adapter.Problem):normalize(report([b,a],end="2026-01-02T12:00:00.000Z"))
        self.assertEqual(normalize(report([]))["rows"],[])
        self.assertEqual(normalize(report([]))["counts"]["nativeEventRowsCount"],0)
        self.assertEqual(normalize(report([],start="2099-01-01T10:00:00.000Z",end="2099-01-08T10:00:00.000Z"))["windowEnd"],"2099-01-08T10:00:00.000000Z")
    def test_global_json_rejection_safe(self):
        for raw in (b"",b"\xef\xbb\xbf{}",b'{"x":1,"x":2}',b'{"x":NaN}',b'{"x":"\\ud800"}',b'{"x":1e'+b'9'*129+b'}',b'['*65+b']'*65,b'{"'+b'a'*257+b'":1}',b' '*8388609):
            with self.assertRaises(adapter.Problem) as ex:adapter.normalize(raw,ORIGIN,SOURCE,RELEASE)
            self.assertNotIn("sentinel",str(ex.exception))
        # Unused native telemetry may be present, but globally duplicate/malformed JSON is still rejected.
        raw=fixture().replace(b'"crawlerHits":10',b'"crawlerHits":10,"crawlerHits":10',1)
        with self.assertRaises(adapter.Problem):adapter.normalize(raw,ORIGIN,SOURCE,RELEASE)
if __name__=="__main__":
    unittest.main()
