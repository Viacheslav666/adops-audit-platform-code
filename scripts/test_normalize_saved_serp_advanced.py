"""Synthetic native schema fixtures only; no provider/site requests."""
import copy
import contextlib
import hashlib
import io
import json
import os
import tempfile
import unittest
from pathlib import Path
import normalize_saved_serp_advanced as adapter

TASK="12345678-1234-1234-1234-123456789abc"
ORIGIN="https://example.com"
QUERY="synthetic fixture literal + %20"
URL="https://example.com/a"
TYPES=["organic","featured_snippet","people_also_ask","ai_overview","results_container"]

def fixture():
    def block(kind,ordinal,**kw):
        return {"type":kind,"rank_group":1,"rank_absolute":ordinal,"page":1,"position":"left",**kw}
    ref={"type":"ai_overview_reference","url":URL,"title":"fixture-private-title"}
    result={"keyword":QUERY,"type":"organic","location_code":2840,"language_code":"en","se_domain":"google.com",
        "datetime":"2026-01-01 00:00:00 +00:00","spell":None,"item_types":TYPES.copy(),"items_count":5,"items":[
        block("organic",1,url=URL,title="fixture-raw-title",description="fixture-raw-description"),
        block("results_container",2,items=[block("organic",1,url="https://example.com/nested")]),
        block("featured_snippet",3,url="https://example.com/snippet?q=secret"),
        block("people_also_ask",4,items=[
            {"type":"other_element"},
            {"type":"people_also_ask_element","title":"fixture-question","expanded_element":[
                {"type":"people_also_ask_ai_overview_expanded_element","items":[{"type":"ai_overview_element","text":"nested synthetic AIO"}]},
                {"type":"people_also_ask_expanded_element","url":None,"description":" \t\r\n"},
                {"type":"people_also_ask_expanded_element","url":URL,"description":"fixture-answer"}]}]),
        block("ai_overview",5,asynchronous_ai_overview=True,markdown=None,items=[
            {"type":"ai_overview_expanded_element","text":"unretained text"},
            {"type":"ai_overview_element","text":"fixture-direct-AIO","references":[ref,{"type":"other_ref"},ref]}],
            references=[ref])]}
    return {"version":"0.1.20260101","status_code":20000,"tasks_count":1,"tasks_error":0,"cost":0.001,"tasks":[{
        "id":TASK,"status_code":20000,"result_count":1,"path":["v3","serp","google","organic","task_get","advanced",TASK],
        "data":{"api":"serp","function":"task_get","se":"google","se_type":"organic","device":"desktop","os":"windows","keyword":QUERY,"tag":"fixture-tag"},
        "result":[result]}]}
def native_bytes(root):return json.dumps(root,separators=(",",":"),ensure_ascii=False).encode("utf-8")
def result(root):return root["tasks"][0]["result"][0]
def norm(root):return json.loads(adapter.normalize(native_bytes(root),ORIGIN))

class AdapterTest(unittest.TestCase):
    def test_exact_native_selected_fields_and_no_raw(self):
        raw=native_bytes(fixture());masked=adapter.normalize(raw,ORIGIN);out=json.loads(masked)
        self.assertEqual(adapter.normalize(raw,ORIGIN),masked)
        self.assertEqual(masked,json.dumps(out,separators=(",",":"),ensure_ascii=True).encode("ascii"))
        self.assertEqual(out["nativeFileSha256"],hashlib.sha256(raw).hexdigest())
        self.assertEqual(out["nativeFileBytes"],len(raw))
        self.assertEqual(out["querySha256"],adapter.digest(QUERY))
        self.assertEqual([x["itemOrdinal"] for x in out["items"]],[1,3,4,5])
        self.assertEqual([x["type"] for x in out["items"]],["ORGANIC","FEATURED_SNIPPET","PEOPLE_ALSO_ASK","AI_OVERVIEW"])
        self.assertEqual(out["items"][0]["url"]["urlSha256"],adapter.digest(URL))
        self.assertEqual(out["items"][1]["url"],{"state":"UNSAFE_OR_UNSUPPORTED","urlSha256":None,"hostSha256":None})
        q=out["items"][2]["details"]["questions"][0]
        self.assertEqual((q["questionOrdinal"],q["otherExpandedCount"]), (2,1))
        self.assertEqual([a["answerOrdinal"] for a in q["answers"]],[2,3])
        self.assertEqual([a["textState"] for a in q["answers"]],["EMPTY","NONEMPTY"])
        aio=out["items"][3]["details"]
        self.assertTrue(aio["asynchronous"]);self.assertEqual(aio["markdownState"],"UNAVAILABLE")
        self.assertEqual(aio["elements"][0]["elementOrdinal"],2)
        self.assertEqual([r["referenceOrdinal"] for r in aio["elements"][0]["references"]],[1,3])
        self.assertEqual(aio["elements"][0]["otherReferenceCount"],1)
        for value in [TASK,QUERY,URL,"google.com","fixture-raw-title","fixture-answer","fixture-direct-AIO","secret","fixture-tag","fixture-question"]:
            self.assertNotIn(value.encode(),masked)
    def test_native_scope_status_type_and_query_mismatch(self):
        mutations=[lambda r:r.update(status_code=20100),lambda r:r["tasks"][0].update(status_code=40100),
                   lambda r:r["tasks"][0].update(id="00000000-0000-0000-0000-000000000000"),
                   lambda r:r["tasks"][0]["path"].__setitem__(5,"regular"),lambda r:r["tasks"][0]["data"].update(os="ios"),
                   lambda r:r["tasks"][0]["data"].update(location_code=True),lambda r:r["tasks"][0]["data"].update(keyword=QUERY.replace("+"," ")),
                   lambda r:result(r).update(keyword="different"),lambda r:result(r).update(location_code=True),
                   lambda r:result(r).update(datetime="2026-02-30 00:00:00 +00:00")]
        for mutate in mutations:
            r=fixture();mutate(r)
            with self.assertRaises(adapter.Problem):norm(r)
        future=fixture();result(future)["datetime"]="9999-12-31 00:00:00 +00:00"
        self.assertEqual(norm(future)["observedAt"],"9999-12-31T00:00:00Z") # Server DB clock rejects any future preview.
        r=fixture();result(r)["spell"]={"type":"did_you_mean","keyword":"synthetic corrected"}
        x=norm(r);self.assertEqual(x["correctionType"],"DID_YOU_MEAN");self.assertEqual(x["correctedQuerySha256"],adapter.digest("synthetic corrected"))
    def test_null_empty_only_summary_and_other(self):
        for state,rows in [("NOT_AVAILABLE",None),("ARRAY_RETAINED",[]),("ARRAY_RETAINED",[{"type":"results_container","items":[{"type":"organic"}]}])]:
            root=fixture();result(root).update(items=rows,items_count=len(rows or []))
            x=norm(root);self.assertEqual(x["nativeItemsState"],state);self.assertEqual(x["items"],[])
            self.assertTrue(all(x["listed"] for x in x["typeSummary"]))
    def test_strict_native_parser_bounds(self):
        variants=[b'{"x":1,"x":2}',b'\xef\xbb\xbf{}',b'{"x":NaN}',b'{"x":1e99999999999999999999999999999}',b'{"x":"\\ud800"}',b'{"x":"\xff"}',b'['*41+b']'*41]
        for raw in variants:
            with self.assertRaises(adapter.Problem):adapter.normalize(raw,ORIGIN)
        with self.assertRaises(adapter.Problem):adapter.normalize(b"x"*(adapter.MAX_NATIVE+1),ORIGIN)
        r=fixture();r["unknown"]="x"*(2_097_153)
        with self.assertRaises(adapter.Problem):norm(r)
        r=fixture();result(r)["items"][0]["rank_group"]=True
        with self.assertRaises(adapter.Problem):norm(r)
        r=fixture();result(r)["items"][4]["asynchronous"]=True;del result(r)["items"][4]["asynchronous_ai_overview"]
        with self.assertRaises(adapter.Problem):norm(r)
    def test_url_narrow_policy_and_text_ascii(self):
        for u in ["https://EXAMPLE.com/a","https://example.com:443/a","https://example.com","https://example.com/a?x=y","https://example.com/a#x","http://127.0.0.1/","https://host.local/a","https://example.com/a%2f","https://example.com/a//b","https://example.com/a/../b","https://example.com/admin","https://example.com/a;b","https://name@example.com/a"]:
            self.assertEqual(adapter.url(u)["state"],"UNSAFE_OR_UNSUPPORTED")
        self.assertEqual(adapter.url("http://example.com/a$&")["state"],"USABLE")
        self.assertEqual(adapter.text_state("\u00a0"),"NONEMPTY")
        self.assertEqual(adapter.url(None)["state"],"UNAVAILABLE")
        with self.assertRaises(adapter.Problem):adapter.url(1)
    def test_ordinal_caps_rejected_without_truncation(self):
        root=fixture();result(root)["items"][3]["items"]=[{"type":"other"}]*31
        with self.assertRaises(adapter.Problem):norm(root)
        root=fixture();row=result(root)["items"][0];result(root).update(items=[row]*101,items_count=101)
        with self.assertRaises(adapter.Problem):norm(root)
        root=fixture();result(root)["items"][4]["references"]=[{"type":"other"}]*51
        with self.assertRaises(adapter.Problem):norm(root)
    def test_cli_writes_only_explicit_distinct_output_and_redacted_errors(self):
        with tempfile.TemporaryDirectory() as d:
            src=Path(d)/"secret-input-filename.json";dst=Path(d)/"masked.json";src.write_bytes(native_bytes(fixture()))
            args=["--input",str(src),"--output",str(dst),"--project-origin",ORIGIN]
            with contextlib.redirect_stderr(io.StringIO()) as stderr:
                self.assertEqual(adapter.main(args),0);before=src.read_bytes()
                self.assertEqual(adapter.main(args),2)
                self.assertEqual(adapter.main(["--input",str(src),"--output",str(src),"--project-origin",ORIGIN,"--overwrite"]),2)
                self.assertEqual(src.read_bytes(),before)
                self.assertEqual(adapter.main(args+["--overwrite"]),0)
                bad=Path(d)/"bad-secret.json";bad.write_text(QUERY)
                self.assertEqual(adapter.main(["--input",str(bad),"--output",str(dst),"--project-origin",ORIGIN,"--overwrite"]),2)
                self.assertNotIn("secret",stderr.getvalue());self.assertNotIn(QUERY,stderr.getvalue())
            self.assertEqual(dst.read_bytes(),adapter.normalize(before,ORIGIN))
if __name__=="__main__":unittest.main()
