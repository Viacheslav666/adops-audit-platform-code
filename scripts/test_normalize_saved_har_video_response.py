"""Offline tests: exact pinned writer outputs plus explicitly synthetic test mutations."""
import copy
import hashlib
import json
from pathlib import Path
import unittest
import normalize_saved_har_video_response as adapter

FIXTURES=Path(__file__).resolve().parents[1]/"adops-api/src/test/resources/har/devtools-ea72e560"
ORIGIN="https://example.com"

def read(name):return (FIXTURES/name).read_bytes()
def canonical(value):return json.dumps(value,ensure_ascii=True,separators=(",",":"),allow_nan=False).encode("ascii")
def sha(raw):return hashlib.sha256(raw).hexdigest()

class VideoResponseAdapterTest(unittest.TestCase):
    def setUp(self):
        self.raw=read("synthetic-video-writer-output.har.json")
        self.inventory=read("synthetic-video-targets.json")
        self.native=json.loads(self.raw)
        self.items=json.loads(self.inventory)
    def normalize(self,raw=None,inventory=None,origin=ORIGIN):
        return adapter.normalize(self.raw if raw is None else raw,self.inventory if inventory is None else inventory,origin)
    def mask(self,native):return json.loads(self.normalize(canonical(native)))
    def test_exact_pinned_main(self):
        out=self.normalize()
        self.assertEqual(out,read("synthetic-video-writer-output.masked.json"))
        self.assertEqual((len(out),sha(out)),(4629,"fe345cc1e59b46ada3dbc7d3f5db3074b76f6861fd31a19707f94b8549683376"))
        m=json.loads(out)
        self.assertEqual(list(m["counts"].values()),[23,21,4,7,2,1,8,0])
        self.assertEqual(m["documentOrdinal"],2)
        self.assertEqual(m["pageStartedAt"],"2026-01-01T00:00:00.001000Z")
        self.assertEqual(m["documentStartedAt"],"2026-01-01T00:00:00.000000Z")
        self.assertEqual([(r["ordinal"],r["reportedStatus"],r["declaredExpectedMime"],r["reportedMime"],r["candidateKind"]) for r in m["rows"]],[
          (3,404,"video/mp4","video/mp4","REPORTED_HTTP_NOT_FOUND"),(4,410,"video/webm","UNRETAINED","REPORTED_HTTP_NOT_FOUND"),
          (5,200,"video/mp4","text/html","REPORTED_NONVIDEO_MIME_HTTP200"),(6,200,"video/ogg","application/json","REPORTED_NONVIDEO_MIME_HTTP200")])
        self.assertEqual(m["approvedMedia"],sorted([{"resourceUrlSha256":sha(i["url"].encode()),"declaredExpectedMime":i["expectedMime"]} for i in self.items["items"]],key=lambda x:x["resourceUrlSha256"]))
        self.assertEqual((m["nativeFileSha256"],m["nativeFileBytes"],m["approvedInventoryFileSha256"],m["approvedInventoryFileBytes"]),(sha(self.raw),len(self.raw),sha(self.inventory),len(self.inventory)))
        for sentinel in (b"https://",b"fixture-video-",b"x-unknown",b"application/x-synthetic",b"synthetic-failure",b"?synthetic",b"headers",b"cookies",b"content.text"):
            self.assertNotIn(sentinel,out)
    def test_pinned_ordinary_and_wrong_group(self):
        out=self.normalize(read("synthetic-video-ordinary-writer-output.har.json"))
        self.assertEqual(out,read("synthetic-video-ordinary-writer-output.masked.json"))
        self.assertEqual((len(out),sha(out)),(3533,"44736c833d89aaf93a3398f4efbe57bd7a01bb8a95834990ab3547c23ce1695b"))
        self.assertEqual(list(json.loads(out)["counts"].values()),[2,21,0,0,0,0,1,0])
        with self.assertRaises(adapter.Problem):self.normalize(read("synthetic-video-wrong-group-writer-output.har.json"))
    def test_inventory_canonical_scope(self):
        for raw in (b"",self.inventory+b"\n",self.inventory.replace(b'"schema":',b'"schema" :',1),self.inventory.replace(b'"schema":',b'"schema":"x","schema":',1),b'{"schema":"har-video-targets-v1","items":[]}',self.inventory.replace(b"https://",b"https:\\/\\/",1)):
            with self.subTest(case=raw[:12]),self.assertRaises(adapter.Problem):self.normalize(inventory=raw)
        for url in ("http://example.com/a.mp4","https://example.org/a.mp4","https://example.com/a.mp4?sig=secret","https://example.com/%61.mp4","https://example.com/admin/a.mp4","https://example.com:443/a.mp4","https://example.com/a/../b.mp4","https://127.0.0.1/a.mp4","https://example.com/a.mp4#part"):
            with self.subTest(url=url),self.assertRaises(adapter.Problem):self.normalize(inventory=canonical({"schema":"har-video-targets-v1","items":[{"url":url,"expectedMime":"video/mp4"}]}))
        for items in (self.items["items"][::-1],self.items["items"]+[self.items["items"][-1]], [{"url":"https://example.com/a.mp4","expectedMime":"application/pdf"}],[{"expectedMime":"video/mp4","url":"https://example.com/a.mp4"}],[{"url":"https://example.com/a.mp4","expectedMime":"video/mp4","extra":True}]):
            with self.assertRaises(adapter.Problem):self.normalize(inventory=canonical({"schema":"har-video-targets-v1","items":items}))
        with self.assertRaises(adapter.Problem):self.normalize(origin="https://example.org")
    def test_strict_native(self):
        for raw in (b"\xef\xbb\xbf"+self.raw,b"\xff",b'{"log":1,"log":2}',b'{"bad":"\\ud800"}',b'{"bad":NaN}',b'{"bad":Infinity}',b"["*65+b"]"*65):
            with self.assertRaises(adapter.Problem):self.normalize(raw)
        for key,value in (("method","POST"),("url","https://example.com/other")):
            n=copy.deepcopy(self.native);n["log"]["entries"][1]["request"][key]=value
            with self.assertRaises(adapter.Problem):self.mask(n)
        n=copy.deepcopy(self.native);n["log"]["entries"].append(copy.deepcopy(n["log"]["entries"][1]))
        with self.assertRaises(adapter.Problem):self.mask(n)
    def test_candidate_exact_mime_and_precedence(self):
        for value in ("application/octet-stream","video/webm","TEXT/HTML","text/html; charset=UTF-8","application/x-private-label"):
            n=copy.deepcopy(self.native);n["log"]["entries"][4]["response"]["content"]["mimeType"]=value
            m=self.mask(n);self.assertEqual(m["counts"]["retainedCount"],3);self.assertEqual(m["counts"]["omittedNoneligibleCount"],9)
        for value in (None,42,"x\nsecret","x"*129):
            n=copy.deepcopy(self.native);n["log"]["entries"][4]["response"]["content"]["mimeType"]=value
            m=self.mask(n);self.assertEqual(m["counts"]["retainedCount"],3);self.assertEqual(m["counts"]["omittedUnknownCount"],8)
        n=copy.deepcopy(self.native);n["log"]["entries"][2]["response"]["content"]["mimeType"]="x-private-label"
        m=self.mask(n);self.assertEqual(m["rows"][0]["reportedMime"],"UNRETAINED")
        n=copy.deepcopy(self.native);n["log"]["entries"][8]["response"]["redirectURL"]="other"
        m=self.mask(n);self.assertEqual(m["counts"]["omittedUnselectedCount"],1)
    def test_truncation_original_ordinals_anchor(self):
        n=copy.deepcopy(self.native);entries=n["log"]["entries"]
        n["log"]["entries"]=[copy.deepcopy(entries[2]) for _ in range(101)]+[copy.deepcopy(entries[1])]
        m=self.mask(n)
        self.assertEqual(m["documentOrdinal"],102)
        self.assertEqual([r["ordinal"] for r in m["rows"]],list(range(1,101)))
        self.assertEqual(list(m["counts"].values()),[102,21,100,0,0,0,0,1])
        self.assertEqual(len({r["resourceUrlSha256"] for r in m["rows"]}),1)
    def test_time_boundaries(self):
        n=copy.deepcopy(self.native);n["log"]["entries"][2]["startedDateTime"]="2026-01-01T01:00:00.000Z"
        self.assertEqual(self.mask(n)["counts"]["retainedCount"],4)
        n["log"]["entries"][2]["startedDateTime"]="2026-01-01T01:00:00.001Z"
        self.assertEqual(self.mask(n)["counts"]["omittedUnknownCount"],8)
        n["log"]["pages"][0]["startedDateTime"]="2026-01-01T01:00:00.001Z"
        with self.assertRaises(adapter.Problem):self.mask(n)

if __name__=="__main__":unittest.main()
