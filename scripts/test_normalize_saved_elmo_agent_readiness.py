"""Offline adapter contract tests, based only on sealed synthetic pinned producer output."""
import copy
import hashlib
import io
import json
from pathlib import Path
import unittest
from contextlib import redirect_stderr, redirect_stdout

from normalize_saved_elmo_agent_readiness import normalize, Problem, main, MAX_NATIVE

FIXTURES=Path(__file__).resolve().parents[1]/"adops-api"/"src"/"test"/"resources"/"elmo-v0.8.2"
ORIGIN="https://example.com"
RELEASE="v0.8.2"
NATIVE={
    "warn":(14109,"2f3b1320a23efd2d7ceff96a19b17d06d5466f9a1eb3b4e74b17ea38f536193e",1000,"4cd576bfc8849761c14568aaa5b52b405aae52f23d6e7198e667ea54d962a4a8",2),
    "fail":(14109,"cce980e925e8cf0a0cf8556a341b49f9b97e2bc9d2668299dc0bd2b90de742f7",1000,"01fe1297d73eb39cc67afc79cc7d5cd5570d7c752e73d136d0ec7d33a7b80dbd",2),
    "pass":(13649,"cfefc1f474a352296e0b5a07d0d0d462e8a2b34eb4e9580fad75ab5e853b9c94",807,"edeb5977ad6c38382352bdb862c3748368a7b0fcf17404383dfee08b19cc7e7d",0),
    "not_checked":(11858,"c862658a97c902b5c53f94ca1aff7e536fb01fd870dff1147cbf9529213a8752",814,"603227b91f7f43d6b59b625e1a6eb336e8e1890fb2161dfdc9c4df15bd454bd5",0),
}
KEYS=("schema","adapterRevision","nativeFileSha256","nativeFileBytes","nativeRelease","expectedOriginSha256","auditedAt","reportedBudgetExhausted","reportedCheckOrdinal","reportedCheckStatus","sampledPageCount","affectedPageCount","pages","rows")
def sha(b):
    return hashlib.sha256(b).hexdigest()
def raw(status="warn"):
    return (FIXTURES/f"synthetic-agent-readiness-{status}.json").read_bytes()
def encode(tree):
    return json.dumps(tree,ensure_ascii=True,separators=(",",":")).encode()
def parsed(tree):
    return json.loads(normalize(encode(tree),ORIGIN,RELEASE))

class AdapterTest(unittest.TestCase):
    def setUp(self):
        self.tree=json.loads(raw())
    def change(self,fn,code=None):
        tree=copy.deepcopy(self.tree)
        fn(tree,tree["sites"][0],tree["sites"][0]["checks"][11])
        with self.assertRaises(Problem) as ex:parsed(tree)
        if code:self.assertEqual(ex.exception.code,code)
        self.assertNotIn("SECRET",str(ex.exception))
        self.assertNotIn("example.com",str(ex.exception))
    def test_exact_pinned_producer_vectors(self):
        for status,(native_len,native_sha,masked_len,masked_sha,affected) in NATIVE.items():
            with self.subTest(status=status):
                source=raw(status);self.assertEqual((len(source),sha(source)),(native_len,native_sha))
                output=normalize(source,ORIGIN,RELEASE);self.assertEqual((len(output),sha(output)),(masked_len,masked_sha))
                value=json.loads(output);self.assertEqual(tuple(value),KEYS)
                self.assertEqual(value["nativeFileSha256"],native_sha);self.assertEqual(value["nativeFileBytes"],native_len)
                self.assertEqual(value["expectedOriginSha256"],sha(ORIGIN.encode()))
                self.assertEqual(value["auditedAt"],"2026-01-02T11:00:00.000000Z")
                self.assertEqual((value["reportedCheckOrdinal"],value["reportedCheckStatus"],value["sampledPageCount"],value["affectedPageCount"]),(12,status,3,affected))
                self.assertIs(value["reportedBudgetExhausted"],False)
                self.assertEqual(value["pages"], [{"ordinal":i,"pageUrlSha256":sha(url.encode())} for i,url in enumerate(json.loads(source)["sites"][0]["pages"],1)])
                self.assertEqual(value["rows"],value["pages"][1:] if affected else [])
                self.assertEqual(output,encode(value))
                self.assertEqual(output,(FIXTURES/f"synthetic-agent-readiness-{status}.masked.json").read_bytes())
                self.assertNotIn(ORIGIN.encode(),output);self.assertNotIn(b"JavaScript",output)
    def test_scope_and_inventory(self):
        for fn in (
            lambda r,s,c:r["hosts"].append(r["hosts"][0]),
            lambda r,s,c:r["sites"].append(s),
            lambda r,s,c:r["hosts"][0].update(host="other.invalid"),
            lambda r,s,c:r["hosts"][0].update(outcome="error"),
            lambda r,s,c:r["hosts"][0].update(error="SECRET"),
            lambda r,s,c:r["hosts"][0].update(hops=["SECRET"]),
            lambda r,s,c:r["hosts"][0].update(finalOrigin=ORIGIN+"/"),
            lambda r,s,c:s.update(origin=ORIGIN+"/"),
            lambda r,s,c:s.update(aliases=[ORIGIN]),
            lambda r,s,c:s.update(blockedAudit=True),
            lambda r,s,c:s.update(blockedAudit=0),
            lambda r,s,c:s.update(pages=[]),
            lambda r,s,c:s["pages"].reverse(),
            lambda r,s,c:s["pages"].append(s["pages"][1]),
            lambda r,s,c:s["pages"].extend([ORIGIN+f"/synthetic-extra-{i}" for i in range(98)]),
        ):self.change(fn)
        for url in ("http://example.com/path","https://example.com:443/path","https://example.com/path?SECRET","https://example.com/path#SECRET",
                    "https://u@example.com/path","https://EXAMPLE.com/path","https://other.invalid/path","https://example.com/a/%2e","https://example.com/a/../b",
                    "https://example.com/a//b","https://example.com/a/%2F","https://example.com/a\\b","https://example.com/admin","https://example.com/a b"):
            self.change(lambda r,s,c:s["pages"].__setitem__(1,url))
        for origin in (ORIGIN+"/",ORIGIN+":443","http://example.com","https://localhost","https://127.0.0.1","https://EXAMPLE.com"):
            with self.assertRaises(Problem):normalize(raw(),origin,RELEASE)
    def test_exact_check_order_and_affected_subset(self):
        for fn in (
            lambda r,s,c:s["checks"].pop(),
            lambda r,s,c:s["checks"].append(c),
            lambda r,s,c:s["checks"].__setitem__(0,s["checks"][1]),
            lambda r,s,c:s["checks"].__setitem__(11,s["checks"][12]),
            lambda r,s,c:c.update(group="reach"),
            lambda r,s,c:c.update(id="SECRET"),
            lambda r,s,c:s["checks"][0].update(status="UNKNOWN"),
            lambda r,s,c:c.update(status="info"),
            lambda r,s,c:c.update(status="WARN"),
            lambda r,s,c:c.update(title=1),
            lambda r,s,c:c.pop("evidence"),
            lambda r,s,c:c.update(evidence=None),
            lambda r,s,c:c.pop("fix"),
            lambda r,s,c:c.update(fix=False),
            lambda r,s,c:c.pop("pages"),
            lambda r,s,c:c.update(pages=[]),
            lambda r,s,c:c.update(pages=None),
            lambda r,s,c:c.update(pages=[s["pages"][1],s["pages"][1]]),
            lambda r,s,c:c["pages"].reverse(),
            lambda r,s,c:c.update(pages=[ORIGIN+"/not-sampled"]),
            lambda r,s,c:c.update(pages=[ORIGIN+"/synthetic-one?SECRET"]),
        ):self.change(fn)
        for status in ("pass","not_checked"):
            for extra in ({"pages":[]},{"pages":None},{"fix":"SECRET"}):
                tree=json.loads(raw(status));tree["sites"][0]["checks"][11].update(extra)
                with self.assertRaises(Problem):parsed(tree)
    def test_native_version_time_and_budget(self):
        with self.assertRaises(Problem):normalize(raw(),ORIGIN,"v0.8.3")
        for fn in (
            lambda r,s,c:r.update(schemaVersion=True),lambda r,s,c:r.update(schemaVersion=2),
            lambda r,s,c:r.update(schemaVersion=1.0),lambda r,s,c:r.update(userAgent="SECRET"),
            lambda r,s,c:r.update(auditedAt="2026-02-29T11:00:00.000Z"),
            lambda r,s,c:r.update(auditedAt="2026-01-02T24:00:00.000Z"),
            lambda r,s,c:r.update(auditedAt="1969-01-02T11:00:00.000Z"),
            lambda r,s,c:r.update(auditedAt="2026-01-02T11:00:00Z"),
            lambda r,s,c:r["requests"].update(used=76),
            lambda r,s,c:r["requests"].update(used=-1),
            lambda r,s,c:r["requests"].update(used=True),
            lambda r,s,c:r["requests"].update(limit=0),
            lambda r,s,c:r["requests"].update(limit=1000001),
            lambda r,s,c:r["requests"].update(budgetExhausted=0),
        ):self.change(fn)
        tree=copy.deepcopy(self.tree);tree["requests"]["budgetExhausted"]=True;tree["auditedAt"]="9999-12-31T23:59:59.999Z"
        self.assertEqual(parsed(tree)["auditedAt"],"9999-12-31T23:59:59.999000Z")
        self.assertIs(parsed(tree)["reportedBudgetExhausted"],True)
        with self.assertRaises(Problem):normalize(raw().replace(b'"used": 19',b'"used": -0'),ORIGIN,RELEASE)
    def test_global_lexical_rejections_and_bounds(self):
        sample=raw()
        for bad in (b"",b"\xef\xbb\xbf"+sample,b"\xff",b"{",b"[]",sample+b"{}",
                    b'{"a":1,"a":2}',sample.replace(b'"schemaVersion": 1',b'"schemaVersion": 1,"schemaVersion": 1'),
                    b'{"ignored":NaN}',b'{"ignored":Infinity}',b'{"ignored":"\\ud800"}',
                    b'{"'+b'a'*257+b'":0}',b'{"ignored":'+b'1'*129+b'}',
                    b'['*65+b'0'+b']'*65,b'['+b'0,'*500001+b'0]',b'x'*(MAX_NATIVE+1)):
            with self.assertRaises(Problem):normalize(bad,ORIGIN,RELEASE)
    def test_ignored_prose_not_interpreted_or_disclosed_and_inventory_cap(self):
        original=json.loads(normalize(raw(),ORIGIN,RELEASE))
        tree=copy.deepcopy(self.tree);site=tree["sites"][0];check=site["checks"][11]
        sentinel="SECRET_NATIVE_SENTINEL"
        check.update(title=sentinel,evidence=sentinel,fix=sentinel)
        site["score"]={"arbitrary":sentinel};site["summary"]={"arbitrary":sentinel};tree["score"]=sentinel
        site["checks"][0].update(title=sentinel,evidence=sentinel,pages=[sentinel],status="info")
        output=normalize(encode(tree),ORIGIN,RELEASE);actual=json.loads(output)
        self.assertNotIn(sentinel.encode(),output)
        for field in KEYS:
            if field not in ("nativeFileBytes","nativeFileSha256"):self.assertEqual(actual[field],original[field])
        site["pages"]=[ORIGIN+"/"]+[ORIGIN+f"/synthetic-p{i}" for i in range(1,100)]
        check["pages"]=list(site["pages"])
        max_mask=parsed(tree);self.assertEqual((max_mask["sampledPageCount"],max_mask["affectedPageCount"]),(100,100))
        self.assertEqual(max_mask["pages"],max_mask["rows"]);self.assertEqual(max_mask["rows"][-1]["ordinal"],100)
    def test_cli_redacts_rejected_arguments_and_paths(self):
        for argv in (["--unknown","SECRET"],["--input","/nonexistent/SECRET","--output","/nonexistent/SECRET-out","--project-origin",ORIGIN,"--native-release",RELEASE]):
            out,err=io.StringIO(),io.StringIO()
            with redirect_stdout(out),redirect_stderr(err):self.assertEqual(main(argv),2)
            self.assertEqual(out.getvalue(),"");self.assertEqual(err.getvalue(),"INVALID_ELMO_AGENT_READINESS_FORMAT\n")

if __name__=="__main__":
    unittest.main()
