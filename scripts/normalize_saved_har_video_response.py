#!/usr/bin/env python3
"""Offline, owner-held DevTools HAR 1.2 video-response masker. No network or capture."""
import argparse
import datetime as dt
import hashlib
import json
import os
import re
import stat
from decimal import Decimal, DecimalException

MAX_NATIVE=8_388_608
MAX_FILE=65_536
RESOURCE_TYPES=frozenset('document stylesheet image media font script texttrack xhr fetch prefetch eventsource websocket webtransport directsocket wasm manifest signed-exchange ping csp-violation-report other preflight sm-script sm-stylesheet fedcm'.split())
PRIVATE_SUFFIXES=(".home",".corp",".localdomain",".intranet",".private",".home.arpa",".localhost",".local",".internal",".lan",".test",".invalid",".example",".onion",".arpa")
DENIED_SEGMENTS=frozenset("admin administrator account accounts login signin sign-in logout checkout cart payment billing profile auth oauth api private internal dashboard user users reset token password".split())
ASCII_SPACE="\t\n\v\f\r "
class Problem(ValueError):
    def __init__(self,code="INVALID_HAR_VIDEO_RESPONSE_REPORT",ordinal=None):
        self.code=code;self.ordinal=ordinal
        super().__init__(code)
    def __str__(self):
        return self.code+("" if self.ordinal is None else f" ordinal={self.ordinal}")

def reject(code="INVALID_HAR_VIDEO_RESPONSE_REPORT"):
    raise Problem(code)
def digest(b):
    return hashlib.sha256(b if isinstance(b,bytes) else b.encode("utf-8")).hexdigest()
def pairs(values):
    out={}
    for k,v in values:
        if k in out:reject("INVALID_HAR_VIDEO_RESPONSE_FORMAT")
        out[k]=v
    return out
def object_(v):
    if type(v) is not dict:reject()
    return v
def required(n,k):
    if k not in n:reject()
    return n[k]
def arr(v,maxlen):
    if type(v) is not list or len(v)>maxlen:reject()
    return v

def scalar(v,maxlen):
    if type(v) is not str:reject()
    try:
        if len(v.encode("utf-8","strict"))>maxlen:reject()
    except UnicodeError:reject("INVALID_HAR_VIDEO_RESPONSE_FORMAT")
    return v
# Bounded lexical pass before full native json.loads; no interpretation of ignored strings.
LEX=re.compile(r'[\t\n\r ]+|"(?:[^"\\\x00-\x1f]|\\(?:["\\/bfnrt]|u[0-9A-Fa-f]{4}))*"|(?:-?(?:0|[1-9][0-9]*)(?:\.[0-9]+)?(?:[eE][+-]?[0-9]+)?)|true|false|null|[{}\[\],:]')
def lexical_check(text):
    p=depth=tokens=0
    while p<len(text):
        m=LEX.match(text,p)
        if not m:reject("INVALID_HAR_VIDEO_RESPONSE_FORMAT")
        v=m.group();p=m.end()
        if v[0] in "\t\n\r " or v in ",:":continue
        tokens+=1
        if tokens>500000:reject("INVALID_HAR_VIDEO_RESPONSE_FORMAT")
        if v in ("{","["):
            depth+=1
            if depth>64:reject("INVALID_HAR_VIDEO_RESPONSE_FORMAT")
        elif v in ("}","]"):
            depth-=1
            if depth<0:reject("INVALID_HAR_VIDEO_RESPONSE_FORMAT")
        elif v[0] in "-0123456789" and len(v)>128:reject("INVALID_HAR_VIDEO_RESPONSE_FORMAT")
        elif v.startswith('"'):
            # Validate bounded key UTF-8 before parsing whole tree; values bounded by native bytes.
            at=p
            while at<len(text) and text[at] in "\t\n\r ":at+=1
            if at<len(text) and text[at]==":":
                if len(v)>1538:reject("INVALID_HAR_VIDEO_RESPONSE_FORMAT")
                key=json.loads(v)
                if len(key.encode("utf-8","strict"))>256:reject("INVALID_HAR_VIDEO_RESPONSE_FORMAT")
    if depth:reject("INVALID_HAR_VIDEO_RESPONSE_FORMAT")
def native_tree(raw):
    if type(raw) is not bytes or not raw:reject("INVALID_HAR_VIDEO_RESPONSE_FORMAT")
    if len(raw)>MAX_NATIVE:reject("HAR_VIDEO_RESPONSE_FILE_LIMIT")
    try:
        text=raw.decode("utf-8","strict")
        if text.startswith("\ufeff"):reject("INVALID_HAR_VIDEO_RESPONSE_FORMAT")
        lexical_check(text)
        tree=json.loads(text,object_pairs_hook=pairs,parse_float=Decimal,parse_constant=lambda _:reject("INVALID_HAR_VIDEO_RESPONSE_FORMAT"))
        stack=[tree]
        while stack:
            value=stack.pop()
            if type(value) is dict:
                for k,v in value.items():scalar(k,256);stack.append(v)
            elif type(value) is list:stack.extend(value)
            elif type(value) is str:scalar(value,MAX_NATIVE)
            elif type(value) is Decimal and not value.is_finite():reject("INVALID_HAR_VIDEO_RESPONSE_FORMAT")
        return object_(tree)
    except Problem:raise
    except (ValueError,UnicodeError,OverflowError,RecursionError,DecimalException,MemoryError):reject("INVALID_HAR_VIDEO_RESPONSE_FORMAT")
def host_ok(host,maxlen=239):
    if type(host) is not str or not 1<=len(host)<=maxlen or host!=host.lower() or "." not in host or host=="home.arpa" or any(host.endswith(s) for s in PRIVATE_SUFFIXES):return False
    labels=host.split(".")
    for label in labels:
        if not re.fullmatch(r"[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?",label,re.ASCII) or re.fullmatch(r"0x[0-9a-f]+",label):return False
        if label.startswith("xn--"):
            try:
                if label.encode("ascii").decode("idna").encode("idna").decode("ascii").lower()!=label:return False
            except UnicodeError:return False
    return bool(re.fullmatch(r"[a-z]{2,63}",labels[-1],re.ASCII) or labels[-1].startswith("xn--"))
def canonical_origin(origin):
    if type(origin) is not str or not origin.startswith("https://") or not host_ok(origin[8:]):reject("INVALID_HAR_VIDEO_RESPONSE_SCOPE")
    return origin

def accepted_url(v):
    if type(v) is not str:return None
    if len(v)>2048:return None
    m=re.fullmatch(r"https?://([a-z0-9.-]+)(/[A-Za-z0-9_~.!$&'()*+,=:@/-]*)",v,re.ASCII)
    if not m or not host_ok(m.group(1)) or "//" in m.group(2) or any(x in (".","..") or x.lower() in DENIED_SEGMENTS for x in m.group(2).split("/")):return None
    return m.group(1)
def timestamp(v):
    if type(v) is not str or not re.fullmatch(r"[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}\.[0-9]{3}Z",v,re.ASCII):reject()
    try:
        at=dt.datetime.fromisoformat(v[:-1]+"+00:00")
        if at.year<1970:reject()
        return at
    except (ValueError,OverflowError):reject()
def fixed6(at):
    return at.isoformat(timespec="microseconds").replace("+00:00","Z")
def lexical_count(node,depth=0):
    if isinstance(node,dict):
        if depth>=6:reject("INVALID_HAR_VIDEO_RESPONSE_FORMAT")
        return 2+len(node)+sum(lexical_count(v,depth+1) for v in node.values())
    if isinstance(node,list):
        if depth>=6:reject("INVALID_HAR_VIDEO_RESPONSE_FORMAT")
        return 2+sum(lexical_count(v,depth+1) for v in node)
    return 1
def response_fields(entry):
    request=object_(required(entry,"request"));response=object_(required(entry,"response"))
    status=required(response,"status");redirect=required(response,"redirectURL")
    if (required(request,"method")!="GET" or type(status) is not int or not 100<=status<=599
        or type(redirect) is not str or required(response,"_error") is not None
        or required(response,"_fetchedViaServiceWorker") is not False or "_fromCache" in entry):reject()
    return request,status,redirect,timestamp(required(entry,"startedDateTime"))
EXPECTED_MIMES=frozenset(("video/mp4","video/webm","video/ogg"))
NONVIDEO_MIMES=frozenset(("text/html","application/json"))
RETAINED_MIMES=EXPECTED_MIMES|NONVIDEO_MIMES
MAX_INVENTORY=65_536

def same_origin_url(url,origin):
    return type(url) is str and url.startswith("https://") and accepted_url(url)==origin[8:]

def canonical_json(value):
    return json.dumps(value,ensure_ascii=True,separators=(",",":"),sort_keys=False,allow_nan=False).encode("ascii")

def approved_inventory(raw,origin):
    if type(raw) is not bytes or not 1<=len(raw)<=MAX_INVENTORY:reject("INVALID_HAR_VIDEO_RESPONSE_FORMAT")
    inventory=native_tree(raw)
    if list(inventory)!=["schema","items"] or inventory["schema"]!="har-video-targets-v1":reject()
    items=arr(inventory["items"],100)
    if not items:reject()
    previous="";approved={}
    for item in items:
        if type(item) is not dict or list(item)!=["url","expectedMime"]:reject()
        url=item["url"];mime=item["expectedMime"]
        if not same_origin_url(url,origin):reject("INVALID_HAR_VIDEO_RESPONSE_SCOPE")
        if url<=previous or type(mime) is not str or mime not in EXPECTED_MIMES:reject()
        approved[url]=mime;previous=url
    if canonical_json(inventory)!=raw:reject("INVALID_HAR_VIDEO_RESPONSE_FORMAT")
    return approved

def normalize(raw,inventory_raw,project_origin):
    origin=canonical_origin(project_origin);approved=approved_inventory(inventory_raw,origin);root=native_tree(raw)
    log=object_(required(root,"log"));creator=object_(required(log,"creator"))
    if required(log,"version")!="1.2" or required(creator,"name")!="WebInspector" or required(creator,"version")!="537.36":reject()
    pages=required(log,"pages")
    if type(pages) is not list or len(pages)!=1:reject("INVALID_HAR_VIDEO_RESPONSE_SCOPE")
    page=object_(pages[0]);page_id=required(page,"id");url=required(page,"title")
    if (type(page_id) is not str or not re.fullmatch(r"page_[1-9][0-9]{0,9}",page_id,re.ASCII)
        or type(url) is not str or not url.startswith("https://") or accepted_url(url)!=origin[8:]):reject("INVALID_HAR_VIDEO_RESPONSE_SCOPE")
    page_at=timestamp(required(page,"startedDateTime"))
    entries=arr(required(log,"entries"),2000)
    for entry in entries:object_(entry)
    documents=[(i,e) for i,e in enumerate(entries,1) if e.get("pageref")==page_id and e.get("_resourceType")=="document"]
    if len(documents)!=1:reject("INVALID_HAR_VIDEO_RESPONSE_SCOPE")
    doc_ordinal,doc=documents[0]
    try:
        request,status,redirect,anchor=response_fields(doc)
        if request.get("url")!=url or status!=200 or redirect!="":reject()
        if abs((page_at-anchor).total_seconds())>3600:reject()
    except Problem:reject("INVALID_HAR_VIDEO_RESPONSE_SCOPE")
    rows=[];unknown=unsupported=unselected=noneligible=limit=0
    for ordinal,entry in enumerate(entries,1):
        if ordinal==doc_ordinal:continue
        kind=entry.get("_resourceType")
        if entry.get("pageref")!=page_id or type(kind) is not str or kind not in RESOURCE_TYPES:
            unknown+=1;continue
        if kind!="media":
            noneligible+=1;continue
        try:
            request,status,redirect,at=response_fields(entry)
            if not 0<=(at-anchor).total_seconds()<=3600:reject()
            mime=scalar(required(object_(required(object_(required(entry,"response")),"content")),"mimeType"),128)
            if any(ord(c)<32 or 127<=ord(c)<=159 for c in mime):reject()
        except Problem:
            unknown+=1;continue
        resource=request.get("url")
        if not same_origin_url(resource,origin):
            unsupported+=1;continue
        if resource not in approved:
            unselected+=1;continue
        reported=mime if mime in RETAINED_MIMES else "UNRETAINED"
        if status in (404,410):candidate="REPORTED_HTTP_NOT_FOUND"
        elif status==200 and mime in NONVIDEO_MIMES:candidate="REPORTED_NONVIDEO_MIME_HTTP200"
        else:candidate=None
        if candidate is None or redirect!="":
            noneligible+=1;continue
        if len(rows)>=100:
            limit+=1;continue
        rows.append({"ordinal":ordinal,"resourceUrlSha256":digest(resource),"startedAt":fixed6(at),"reportedStatus":status,"declaredExpectedMime":approved[resource],"reportedMime":reported,"candidateKind":candidate})
    masked={"schema":"har-video-response-owner-file-v1","adapterRevision":"har-video-response-offline-v1",
        "nativeFileSha256":digest(raw),"nativeFileBytes":len(raw),"nativeHarVersion":"1.2","creatorProduct":"WEBINSPECTOR_WEBKIT_537_36",
        "expectedOriginSha256":digest(origin),"pageUrlSha256":digest(url),"pageStartedAt":fixed6(page_at),
        "documentOrdinal":doc_ordinal,"documentStartedAt":fixed6(anchor),
        "approvedInventoryFileSha256":digest(inventory_raw),"approvedInventoryFileBytes":len(inventory_raw),
        "approvedMedia":[{"resourceUrlSha256":digest(u),"declaredExpectedMime":m} for u,m in sorted(approved.items(),key=lambda item:digest(item[0]))],
        "counts":{"nativeEntriesCount":len(entries),"approvedMediaCount":len(approved),"retainedCount":len(rows),"omittedUnknownCount":unknown,
                  "omittedUnsupportedCount":unsupported,"omittedUnselectedCount":unselected,"omittedNoneligibleCount":noneligible,"omittedLimitCount":limit},"rows":rows}
    if lexical_count(masked)>4000:reject("HAR_VIDEO_RESPONSE_FILE_LIMIT")
    output=json.dumps(masked,ensure_ascii=True,separators=(",",":"),sort_keys=False,allow_nan=False).encode("ascii")
    if len(output)>MAX_FILE:reject("HAR_VIDEO_RESPONSE_FILE_LIMIT")
    return output
class ArgParser(argparse.ArgumentParser):
    def error(self,message):reject("INVALID_HAR_VIDEO_RESPONSE_FORMAT")
def main(argv=None):
    try:
        p=ArgParser(description="Mask an already-held local native DevTools HAR video-response report without network access")
        p.add_argument("--input",required=True);p.add_argument("--approved-video-list",required=True);p.add_argument("--output",required=True);p.add_argument("--project-origin",required=True)
        p.add_argument("--overwrite",action="store_true",help="explicitly replace a distinct existing regular output file")
        a=p.parse_args(argv)
        flags=getattr(os,"O_NOFOLLOW",0)|getattr(os,"O_NONBLOCK",0)
        if os.path.islink(a.input) or os.path.islink(a.approved_video_list) or os.path.islink(a.output):reject("INVALID_HAR_VIDEO_RESPONSE_FORMAT")
        fd=os.open(a.input,os.O_RDONLY|flags)
        with os.fdopen(fd,"rb") as f:
            src=os.fstat(f.fileno())
            if not stat.S_ISREG(src.st_mode):reject("INVALID_HAR_VIDEO_RESPONSE_FORMAT")
            if src.st_size>MAX_NATIVE:reject("HAR_VIDEO_RESPONSE_FILE_LIMIT")
            raw=f.read(MAX_NATIVE+1)
        invfd=os.open(a.approved_video_list,os.O_RDONLY|flags)
        with os.fdopen(invfd,"rb") as f:
            inv=os.fstat(f.fileno())
            if not stat.S_ISREG(inv.st_mode):reject("INVALID_HAR_VIDEO_RESPONSE_FORMAT")
            if inv.st_size>MAX_INVENTORY:reject("HAR_VIDEO_RESPONSE_FILE_LIMIT")
            inventory_raw=f.read(MAX_INVENTORY+1)
        masked=normalize(raw,inventory_raw,a.project_origin)
        if os.path.lexists(a.output):
            dest=os.stat(a.output,follow_symlinks=False)
            if not stat.S_ISREG(dest.st_mode) or (dest.st_dev,dest.st_ino) in ((src.st_dev,src.st_ino),(inv.st_dev,inv.st_ino)) or not a.overwrite:reject("INVALID_HAR_VIDEO_RESPONSE_FORMAT")
        destfd=os.open(a.output,os.O_WRONLY|os.O_CREAT|flags|(0 if a.overwrite else os.O_EXCL),0o600)
        with os.fdopen(destfd,"wb") as out:
            dest=os.fstat(out.fileno())
            if not stat.S_ISREG(dest.st_mode) or (dest.st_dev,dest.st_ino) in ((src.st_dev,src.st_ino),(inv.st_dev,inv.st_ino)):reject("INVALID_HAR_VIDEO_RESPONSE_FORMAT")
            os.ftruncate(out.fileno(),0)
            out.write(masked)
        return 0
    except Problem as e:
        print(str(e),file=__import__("sys").stderr);return 2
    except (OSError,ValueError,UnicodeError,OverflowError,RecursionError,DecimalException,MemoryError):
        print("INVALID_HAR_VIDEO_RESPONSE_FORMAT",file=__import__("sys").stderr);return 2
if __name__=="__main__":
    raise SystemExit(main())
