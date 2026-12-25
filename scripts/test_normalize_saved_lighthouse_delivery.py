"""Fixture-only tests; no network, native acquisition or user data."""
import copy
import hashlib
import json
import pathlib
import tempfile
import unittest
from normalize_saved_lighthouse_delivery import normalize, Problem, main, MAX_NATIVE
ORIGIN="https://example.com"
PAGE=ORIGIN+"/fixture"
GOLDEN=pathlib.Path(__file__).resolve().parents[1]/"adops-api/src/test/resources/lighthouse/v12.8.2/sample_v2.json"
def bytes_(n):return json.dumps(n,ensure_ascii=True,separators=(",",":"),allow_nan=False).encode()
def masked(n):return json.loads(normalize(bytes_(n),ORIGIN))
def fixture():
    return {"lighthouseVersion":"12.8.2","gatherMode":"navigation","requestedUrl":PAGE,"mainDocumentUrl":PAGE,"finalDisplayedUrl":PAGE,"finalUrl":PAGE,"fetchTime":"2026-01-01T00:00:00.123456Z","runWarnings":[],
        "configSettings":{"formFactor":"mobile","screenEmulation":{"disabled":False,"mobile":True,"width":412,"height":823,"deviceScaleFactor":1.75}},
        "audits":{"uses-text-compression":{"id":"uses-text-compression","scoreDisplayMode":"metricSavings","score":0.5,"details":{"type":"opportunity","items":[{"url":ORIGIN+"/a","totalBytes":10,"wastedBytes":4}]}}}}
class DeliveryTest(unittest.TestCase):
    def invalid(self,n,code=None,kind=None,ordinal=None):
        with self.assertRaises(Problem) as ex:masked(n)
        if code:self.assertEqual(ex.exception.code,code)
        if kind:self.assertEqual(ex.exception.audit_kind,kind)
        if ordinal:self.assertEqual(ex.exception.ordinal,ordinal)
    def test_official_golden_scope_transform(self):
        raw=GOLDEN.read_bytes()
        with self.assertRaises(Problem) as ex:normalize(raw,ORIGIN)
        self.assertEqual(ex.exception.code,"INVALID_LIGHTHOUSE_DELIVERY_SCOPE")
        g=json.loads(raw)
        for k in ("requestedUrl","mainDocumentUrl","finalDisplayedUrl","finalUrl"):g[k]=PAGE
        compression=g["audits"]["uses-text-compression"]["details"]["items"]
        cache=g["audits"]["uses-long-cache-ttl"]["details"]["items"]
        self.assertEqual((len(compression),len(cache)),(2,20))
        compression[0]["url"]=ORIGIN+"/fixture.js";compression[1]["url"]=ORIGIN+"/fixture?secret=PRIVATE"
        cache[0]["url"]="http://cdn.example.com/fixture.gif";cache[1]["url"]=ORIGIN+"/fixture.js"
        g["ignoredRaw"]="PRIVATE"
        b=bytes_(g);m=json.loads(normalize(b,ORIGIN));a,c=m["audits"]
        self.assertEqual(m["nativeFileSha256"],hashlib.sha256(b).hexdigest())
        self.assertEqual(m["configuredViewport"],{"width":412,"height":823,"dprMilli":1750})
        self.assertEqual((a["reportedItemCount"],a["retainedItemCount"],a["omittedUnsupportedCount"]),(2,1,1))
        self.assertEqual(a["items"][0]["totalBytes"],166320);self.assertEqual(a["items"][0]["wastedBytes"],134831)
        self.assertEqual((c["reportedItemCount"],c["retainedItemCount"],c["omittedUnsupportedCount"]),(20,2,18))
        self.assertEqual(c["items"][0]["cacheLifetimeMs"],0)
        self.assertNotIn(b"PRIVATE",normalize(b,ORIGIN));self.assertNotIn(b"localhost",normalize(b,ORIGIN))
    def test_missing_empty_unavailable_and_warnings_validate_first(self):
        n=fixture();m=masked(n);self.assertEqual(m["audits"][1]["state"],"MISSING")
        a=n["audits"]["uses-text-compression"];a["details"]["items"]=[];self.assertEqual(masked(n)["audits"][0]["state"],"MEASURED")
        a["warnings"]=["private ignored"];self.assertEqual(masked(n)["audits"][0]["state"],"UNAVAILABLE")
        a["details"]["items"]=[{"url":"unsafe","totalBytes":1,"wastedBytes":2}];self.invalid(n,kind="TEXT_COMPRESSION",ordinal=1)
        a["details"]=None;a["score"]=None;a["scoreDisplayMode"]="error";a["errorMessage"]="private";self.assertEqual(masked(n)["audits"][0]["state"],"UNAVAILABLE")
        del a["score"];self.invalid(n)
    def test_first100_positive_occurrences_500_cap_zero_unsupported_numeric_all(self):
        n=fixture();a=n["audits"]["uses-text-compression"];items=[{"url":ORIGIN+"/a","totalBytes":10,"wastedBytes":4} for _ in range(500)]
        items[0]["url"]=ORIGIN+"/account";items[0]["wastedBytes"]=0;items[1]["wastedBytes"]=0;items[2]["url"]="data:x"
        a["details"]["items"]=items
        r=masked(n)["audits"][0];self.assertEqual((r["reportedItemCount"],r["retainedItemCount"],r["omittedZeroCount"],r["omittedUnsupportedCount"],r["omittedLimitCount"]),(500,100,1,2,397))
        self.assertEqual([x["ordinal"] for x in r["items"]],list(range(4,104)));self.assertEqual(len({x["resourceUrlSha256"] for x in r["items"]}),1)
        items[-1]["wastedBytes"]=-1;self.invalid(n,kind="TEXT_COMPRESSION",ordinal=500);items[-1]["wastedBytes"]=1
        items.append(items[0]);self.invalid(n)
    def test_scope_and_calendar_strict_but_now_not_local_authority(self):
        n=fixture();n["fetchTime"]="9999-12-31T23:59:59.999999Z";self.assertEqual(masked(n)["observedAt"],n["fetchTime"])
        for bad in ("2026-02-30T00:00:00Z","2026-01-01T00:00:60Z","2026-01-01T00:00:00+00:00","2026-01-01T00:00:00.1234567Z"):
            n["fetchTime"]=bad;self.invalid(n)
        n=fixture()
        for bad in ("https://example.com","https://example.com:443/a","https://example.com/a?x=1","https://example.com/a/../b","https://example.com/LOGIN","https://example.com/%61","https://sub.example.com/a"):
            for k in ("requestedUrl","mainDocumentUrl","finalDisplayedUrl","finalUrl"):n[k]=bad
            self.invalid(n,"INVALID_LIGHTHOUSE_DELIVERY_SCOPE")
    def test_numeric_and_native_shape(self):
        for bad in (-1,0.5,"1",None,True,1000000001):
            n=fixture();n["audits"]["uses-text-compression"]["details"]["items"][0]["totalBytes"]=bad;self.invalid(n,kind="TEXT_COMPRESSION",ordinal=1)
        n=fixture();n["audits"]["uses-long-cache-ttl"]={"id":"uses-long-cache-ttl","scoreDisplayMode":"metricSavings","score":1,"details":{"type":"table","items":[{"url":ORIGIN+"/a","totalBytes":5.0,"wastedBytes":1.0,"cacheLifetimeMs":315360000000}]}}
        self.assertEqual(masked(n)["audits"][1]["items"][0]["cacheLifetimeMs"],315360000000)
        n["audits"]["uses-long-cache-ttl"]["details"]["items"][0]["cacheLifetimeMs"]=315360000001;self.invalid(n,kind="CACHE_TTL",ordinal=1)
        for key,value in (("lighthouseVersion","13.0.0"),("gatherMode","timespan"),("runWarnings",["warn"]),("runtimeError",{}),("audits",None)):
            n=fixture();n[key]=value;self.invalid(n)
        n=fixture();n["audits"]["uses-text-compression"]["errorMessage"]=None;self.invalid(n)
        n=fixture();n["audits"]["uses-text-compression"]["warnings"]=None;self.invalid(n)
        n=fixture();n["configSettings"]["screenEmulation"]["deviceScaleFactor"]=1.7501;self.invalid(n)
        b=bytes_(fixture()).replace(b'1.75',b'1.7500');self.assertEqual(json.loads(normalize(b,ORIGIN))["configuredViewport"]["dprMilli"],1750)
    def test_malformed_native_bytes_and_privacy(self):
        for bad in (b'{"x":1,"x":2}',b'{"x":"\\ud800"}',b'{"x":NaN}',b'{"x":1}{}',b'\xef\xbb\xbf{}',b'{"x":'+b'1'*65+b'}',b'['*65+b']'*65,b'['+b'0,'*500000+b'0]',b' '* (MAX_NATIVE+1)):
            with self.assertRaises(Problem):normalize(bad,ORIGIN)
        n=fixture();n["secret"]="DO_NOT_PRINT";n["audits"]["uses-text-compression"]["details"]["items"][0]["url"]=ORIGIN+"/a?DO_NOT_PRINT"
        b=normalize(bytes_(n),ORIGIN);self.assertNotIn(b"DO_NOT_PRINT",b);self.assertNotIn(b"example.com",b);self.assertNotIn(b"score",b)
    def test_cli_distinct_regular_files(self):
        with tempfile.TemporaryDirectory() as d:
            src=pathlib.Path(d)/"input.json";out=pathlib.Path(d)/"output.json";src.write_bytes(bytes_(fixture()))
            args=["--input",str(src),"--output",str(out),"--project-origin",ORIGIN]
            self.assertEqual(main(args),0);self.assertEqual(out.read_bytes(),normalize(src.read_bytes(),ORIGIN));self.assertEqual(main(args),2)
            self.assertEqual(main(args+["--overwrite"]),0);self.assertEqual(main(["--input",str(src),"--output",str(src),"--project-origin",ORIGIN,"--overwrite"]),2)
if __name__=="__main__":unittest.main()
