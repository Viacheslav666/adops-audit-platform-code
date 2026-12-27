"""Offline synthetic pinned full-report adapter tests. No provider or capture."""
import copy
import hashlib
import json
import unittest
from pathlib import Path
from normalize_saved_elmo_audit_manifest import normalize, Problem, ORDER, MAX_NATIVE
BASE=Path(__file__).resolve().parents[1]/"adops-api/src/test/resources/elmo-v0.8.2"
GOLDENS={
    "synthetic-agent-readiness-fail.json": [
        14109,
        "cce980e925e8cf0a0cf8556a341b49f9b97e2bc9d2668299dc0bd2b90de742f7",
        4053,
        "33d6612cf1366e2bdde85ba62eb52e2a8902bda0175d7f40e90fcb1a938b0f86"
    ],
    "synthetic-agent-readiness-not_checked.json": [
        11858,
        "c862658a97c902b5c53f94ca1aff7e536fb01fd870dff1147cbf9529213a8752",
        4144,
        "0b41eed59bb74d6236e84dd87252a1d7cd03d31623472200eb084d90e09c0758"
    ],
    "synthetic-agent-readiness-pass.json": [
        13649,
        "cfefc1f474a352296e0b5a07d0d0d462e8a2b34eb4e9580fad75ab5e853b9c94",
        4053,
        "f58c08929ce3919d4a32f43be5627a56184d318bb2174167dab771e729a632ef"
    ],
    "synthetic-agent-readiness-warn.json": [
        14109,
        "2f3b1320a23efd2d7ceff96a19b17d06d5466f9a1eb3b4e74b17ea38f536193e",
        4053,
        "d2dd74033ffa60e00d34290e0c1f008bf5c1d1f55c10ef7605d7dd29b8bccea1"
    ],
    "synthetic-article-passages-fail.json": [
        14541,
        "c261e3c3bc23038e3b982202b0f2b4fa8ba7a178e86742209f6029eac12b597d",
        4136,
        "a4f8b20d4e309871bc503808ecaf200233ffc49ebf6037865dc9236c83f530e7"
    ],
    "synthetic-article-passages-not_checked.json": [
        13903,
        "52b5cd41a59fb3ccb06e5d19df3e0a28c8a5d454c0047e9cb16b8337625c3fb6",
        4150,
        "de9102f5c9848bab932db21f71db52b69dfeed34da5644981aa165c4b2035396"
    ],
    "synthetic-article-passages-pass.json": [
        14196,
        "8d61abe6d62ca18c66e69c72a3ba791a5bb503d78e4f2d8fbc3224a3b39b737e",
        4136,
        "18d0b1cffcd3f3b00a86a5f2793c8d060e81a5a89dde6d0b2437e1bec9c8e132"
    ],
    "synthetic-article-passages-warn.json": [
        14505,
        "2c007c22abdc6c435c6125cff597389917ea6164a95f6142fd5f256442653d49",
        4136,
        "f477b6e4c03ce0a3e1834129891f9e88433cbb28f826440ff29d174c1932cf80"
    ]
}
KEYS=("schema","adapterRevision","nativeFileSha256","nativeFileBytes","nativeRelease","expectedOriginSha256","auditedAt","reportedRequestUsed","reportedRequestLimit","reportedBudgetExhausted","sampledPageCount","pages","checks")
def sha(data):
    return hashlib.sha256(data).hexdigest()
def encoded(value):
    return json.dumps(value,ensure_ascii=True,separators=(",",":"),allow_nan=False).encode("ascii")
def normalized(raw):
    return normalize(raw,"https://example.com","v0.8.2")
def native(name="synthetic-agent-readiness-warn.json"):
    return (BASE/name).read_bytes()
def changed(fun):
    data=json.loads(native())
    fun(data)
    return encoded(data)
def golden_path(name):
    return BASE/name.replace(".json",".audit-manifest.masked.json")
class AuditManifestTest(unittest.TestCase):
    def assert_rejected(self,raw,code=None,ordinal=None):
        with self.assertRaises(Problem) as e:
            normalized(raw)
        if code is not None:self.assertEqual(e.exception.code,code)
        if ordinal is not None:self.assertEqual(e.exception.ordinal,ordinal)
        self.assertNotIn("private-sentinel",str(e.exception))
    def test_exact_all_eight_pinned_native_and_masks(self):
        for name,(in_size,in_sha,out_size,out_sha) in GOLDENS.items():
            with self.subTest(name=name):
                raw=native(name);out=normalized(raw)
                self.assertEqual((len(raw),sha(raw)),(in_size,in_sha))
                self.assertEqual((len(out),sha(out)),(out_size,out_sha))
                self.assertEqual(out,golden_path(name).read_bytes())
                j=json.loads(out);r=json.loads(raw);site=r["sites"][0]
                self.assertEqual(tuple(j),KEYS)
                self.assertEqual(out,encoded(j))
                self.assertEqual(j["nativeFileSha256"],in_sha)
                self.assertEqual(j["nativeFileBytes"],in_size)
                self.assertEqual(j["sampledPageCount"],len(site["pages"]))
                self.assertEqual(j["pages"],[{"ordinal":i,"pageUrlSha256":sha(u.encode())} for i,u in enumerate(site["pages"],1)])
                self.assertEqual(j["checks"],[{"ordinal":i,"checkId":c["id"],"group":c["group"],"reportedStatus":c["status"]} for i,c in enumerate(site["checks"],1)])
                self.assertEqual(tuple((c["group"],c["checkId"]) for c in j["checks"]),ORDER)
                self.assertEqual(j["reportedRequestUsed"],r["requests"]["used"])
                self.assertEqual(j["reportedRequestLimit"],r["requests"]["limit"])
                self.assertIs(j["reportedBudgetExhausted"],False)
                statuses=[c["reportedStatus"] for c in j["checks"]]
                self.assertEqual(site["summary"],{"pass":statuses.count("pass"),"warn":statuses.count("warn"),"fail":statuses.count("fail"),"notChecked":statuses.count("not_checked")})
                self.assertEqual(sum(site["summary"].values())+statuses.count("info"),39)
                for forbidden in (b"https://",b"ElmoBot",b'"score":',b'"title":',b'"evidence":',b'"fix":',b'"summary":',b'"hosts":',b'"sites":'):
                    self.assertNotIn(forbidden,out)
    def test_profile_order_and_status_strict(self):
        for edit in (
            lambda x:x["sites"][0]["checks"].pop(),
            lambda x:x["sites"][0]["checks"].append(copy.deepcopy(x["sites"][0]["checks"][0])),
            lambda x:x["sites"][0]["checks"].reverse(),
            lambda x:x["sites"][0]["checks"][0].update(id="private-sentinel"),
            lambda x:x["sites"][0]["checks"][0].update(group="read"),
            lambda x:x["sites"][0]["checks"][0].update(status="PASS"),
            lambda x:x["sites"][0]["checks"][0].update(status=None),
            lambda x:x["sites"][0]["checks"][0].update(status=[]),
        ):
            with self.subTest(edit=edit):self.assert_rejected(changed(edit))
        self.assert_rejected(changed(lambda x:x["sites"][0]["checks"][0].update(status="private-sentinel")),ordinal=1)
    def test_summary_excludes_info_and_exact_integers(self):
        for edit in (
            lambda x:x["sites"][0]["summary"].update(info=4),
            lambda x:x["sites"][0]["summary"].update(pass_=13),
            lambda x:x["sites"][0]["summary"].pop("notChecked"),
            lambda x:x["sites"][0]["summary"].update({"pass":True}),
            lambda x:x["sites"][0]["summary"].update({"pass":13.0}),
            lambda x:x["sites"][0]["summary"].update({"pass":14}),
            lambda x:x["sites"][0]["checks"][0].update(status="pass"),
        ):
            with self.subTest(edit=edit):self.assert_rejected(changed(edit))
        for lexeme in (b"13.0",b"13e0",b"-0",b"true"):
            source=encoded(json.loads(native()))
            needle=b'"summary":{"pass":13,'
            self.assertIn(needle,source)
            self.assert_rejected(source.replace(needle,b'"summary":{"pass":'+lexeme+b',',1))
    def test_scope_and_inventory(self):
        for edit in (
            lambda x:x["sites"][0].update(blockedAudit=True),
            lambda x:x["sites"][0].update(blockedAudit=0),
            lambda x:x["sites"][0].update(aliases=["https://example.org"]),
            lambda x:x["hosts"][0].update(hops=[{}]),
            lambda x:x["hosts"][0].update(error="private-sentinel"),
            lambda x:x["hosts"][0].update(finalOrigin="https://example.org"),
            lambda x:x["sites"][0]["pages"].pop(0),
            lambda x:x["sites"][0]["pages"].append(x["sites"][0]["pages"][0]),
            lambda x:x["sites"][0]["pages"].append("https://example.org/foreign"),
            lambda x:x["sites"][0]["pages"].append("https://example.com/path?private-sentinel"),
            lambda x:x["sites"][0]["pages"].append("https://example.com/%2e%2e/private-sentinel"),
            lambda x:x["sites"][0]["pages"].append("https://example.com/admin"),
        ):
            with self.subTest(edit=edit):self.assert_rejected(changed(edit))
        for origin in ("https://example.org","https://example.com/","http://example.com","https://127.0.0.1"):
            with self.assertRaises(Problem):normalize(native(),origin,"v0.8.2")
        with self.assertRaises(Problem):normalize(native(),"https://example.com","0.8.2")
    def test_report_context_and_lexemes(self):
        for edit in (
            lambda x:x.update(schemaVersion=1.0),
            lambda x:x.update(schemaVersion=True),
            lambda x:x.update(userAgent="private-sentinel"),
            lambda x:x.update(auditedAt="2026-02-30T00:00:00.000Z"),
            lambda x:x.update(auditedAt="2026-01-02T00:00:00.123001Z"),
            lambda x:x.update(auditedAt="2026-01-02T24:00:00.000Z"),
            lambda x:x.update(auditedAt="1969-12-31T23:59:59.999Z"),
            lambda x:x["requests"].update(used=76),
            lambda x:x["requests"].update(used=True),
            lambda x:x["requests"].update(limit=75.0),
            lambda x:x["requests"].update(budgetExhausted=True),
            lambda x:x["requests"].update(budgetExhausted=0),
            lambda x:x["requests"].update(budgetExhausted=None),
        ):
            with self.subTest(edit=edit):self.assert_rejected(changed(edit))
        future=normalized(changed(lambda x:x.update(auditedAt="9999-12-31T23:59:59.999Z")))
        self.assertEqual(json.loads(future)["auditedAt"],"9999-12-31T23:59:59.999000Z")
        source=encoded(json.loads(native()))
        self.assert_rejected(source.replace(b'"used":19',b'"used":-0',1))
    def test_ignored_prose_no_leak_or_semantics(self):
        before=json.loads(normalized(native()))
        def edit(x):
            x["score"]="private-sentinel"
            x["sites"][0]["score"]={"private-sentinel":"secret"}
            c=x["sites"][0]["checks"][0]
            c.update(title="private-sentinel",evidence="private-sentinel",fix="private-sentinel",pages=["https://foreign.example.org/private-sentinel"])
        raw=changed(edit);out=normalized(raw);after=json.loads(out)
        self.assertEqual(after["nativeFileSha256"],sha(raw))
        self.assertNotIn(b"private-sentinel",out)
        for k in ("nativeFileBytes","nativeFileSha256"):before.pop(k);after.pop(k)
        self.assertEqual(before,after)
    def test_strict_json_and_bounds(self):
        source=encoded(json.loads(native()))
        for raw in (b"",b"\xef\xbb\xbf"+source,b"\xff",b'{"x":1,"x":2}',b'{"x":NaN}',b'{"x":"\\ud800"}',b'{"x":'+b'1'*129+b'}',b'{"'+b'a'*257+b'":1}',b'['*65+b']'*65,b"x"*(MAX_NATIVE+1),source+b"x",source.replace(b'"schemaVersion":1',b'"schemaVersion":1,"schemaVersion":1',1)):
            with self.subTest(length=len(raw)):self.assert_rejected(raw)
    def test_minimum_structural_projection(self):
        j={"schema":"elmo-audit-manifest-owner-file-v1","adapterRevision":"elmo-audit-manifest-offline-v1","nativeFileSha256":sha(b"x"),"nativeFileBytes":1,"nativeRelease":"v0.8.2","expectedOriginSha256":sha(b"https://example.com"),"auditedAt":"1970-01-01T00:00:00.000000Z","reportedRequestUsed":0,"reportedRequestLimit":1,"reportedBudgetExhausted":False,"sampledPageCount":1,"pages":[{"ordinal":1,"pageUrlSha256":sha(b"https://example.com/")}],"checks":[{"ordinal":i,"checkId":ident,"group":group,"reportedStatus":"fail"} for i,(group,ident) in enumerate(ORDER,1)]}
        b=encoded(j)
        self.assertEqual(len(b),3818)
        self.assertEqual(4*((len(b)+2)//3),5092)
        self.assertEqual(sha(b),"e88280d2cc295d0042e0e4950505116433e8794b7be303aa76f6569b064937c0")
if __name__=="__main__":
    unittest.main()
