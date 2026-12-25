#!/usr/bin/env python3
"""Offline, owner-held Canonry traffic-events masker. No network, source acquisition or capture."""
import argparse
import datetime as dt
import hashlib
import json
import os
import re
import stat
import unicodedata
from decimal import Decimal, DecimalException

MAX_NATIVE=8_388_608
MAX_FILE=131_072
MAX_TOKENS=8_000
PRIVATE_SUFFIXES=(".home",".corp",".localdomain",".intranet",".private",".home.arpa",".localhost",".local",".internal",".lan",".test",".invalid",".example",".onion",".arpa")
DENIED_SEGMENTS=frozenset("admin administrator account accounts login signin sign-in logout checkout cart payment billing profile auth oauth api private internal dashboard user users reset token password".split())
ASCII_SPACE="\t\n\v\f\r "
class Problem(ValueError):
    def __init__(self,code="INVALID_CANONRY_TRAFFIC_EVENTS_REPORT",ordinal=None):
        self.code=code;self.ordinal=ordinal
        super().__init__(code)
    def __str__(self):
        return self.code+("" if self.ordinal is None else f" ordinal={self.ordinal}")

def reject(code="INVALID_CANONRY_TRAFFIC_EVENTS_REPORT"):
    raise Problem(code)
def digest(b):
    return hashlib.sha256(b if isinstance(b,bytes) else b.encode("utf-8")).hexdigest()
def pairs(values):
    out={}
    for k,v in values:
        if k in out:reject("INVALID_CANONRY_TRAFFIC_EVENTS_FORMAT")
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
    except UnicodeError:reject("INVALID_CANONRY_TRAFFIC_EVENTS_FORMAT")
    return v
# Bounded lexical pass before full native json.loads; no interpretation of ignored strings.
LEX=re.compile(r'[\t\n\r ]+|"(?:[^"\\\x00-\x1f]|\\(?:["\\/bfnrt]|u[0-9A-Fa-f]{4}))*"|(?:-?(?:0|[1-9][0-9]*)(?:\.[0-9]+)?(?:[eE][+-]?[0-9]+)?)|true|false|null|[{}\[\],:]')
def lexical_check(text):
    p=depth=tokens=0
    while p<len(text):
        m=LEX.match(text,p)
        if not m:reject("INVALID_CANONRY_TRAFFIC_EVENTS_FORMAT")
        v=m.group();p=m.end()
        if v[0] in "\t\n\r " or v in ",:":continue
        tokens+=1
        if tokens>500000:reject("INVALID_CANONRY_TRAFFIC_EVENTS_FORMAT")
        if v in ("{","["):
            depth+=1
            if depth>64:reject("INVALID_CANONRY_TRAFFIC_EVENTS_FORMAT")
        elif v in ("}","]"):
            depth-=1
            if depth<0:reject("INVALID_CANONRY_TRAFFIC_EVENTS_FORMAT")
        elif v[0] in "-0123456789" and len(v)>128:reject("INVALID_CANONRY_TRAFFIC_EVENTS_FORMAT")
        elif v.startswith('"'):
            # Validate bounded key UTF-8 before parsing whole tree; values bounded by native bytes.
            at=p
            while at<len(text) and text[at] in "\t\n\r ":at+=1
            if at<len(text) and text[at]==":":
                if len(v)>1538:reject("INVALID_CANONRY_TRAFFIC_EVENTS_FORMAT")
                key=json.loads(v)
                if len(key.encode("utf-8","strict"))>256:reject("INVALID_CANONRY_TRAFFIC_EVENTS_FORMAT")
    if depth:reject("INVALID_CANONRY_TRAFFIC_EVENTS_FORMAT")
def native_tree(raw):
    if type(raw) is not bytes or not raw:reject("INVALID_CANONRY_TRAFFIC_EVENTS_FORMAT")
    if len(raw)>MAX_NATIVE:reject("CANONRY_TRAFFIC_EVENTS_FILE_LIMIT")
    try:
        text=raw.decode("utf-8","strict")
        if text.startswith("\ufeff"):reject("INVALID_CANONRY_TRAFFIC_EVENTS_FORMAT")
        lexical_check(text)
        tree=json.loads(text,object_pairs_hook=pairs,parse_int=lambda token:Decimal(token) if token=="-0" else int(token),parse_float=Decimal,parse_constant=lambda _:reject("INVALID_CANONRY_TRAFFIC_EVENTS_FORMAT"))
        stack=[tree]
        while stack:
            value=stack.pop()
            if type(value) is dict:
                for k,v in value.items():scalar(k,256);stack.append(v)
            elif type(value) is list:stack.extend(value)
            elif type(value) is str:scalar(value,MAX_NATIVE)
            elif type(value) is Decimal and not value.is_finite():reject("INVALID_CANONRY_TRAFFIC_EVENTS_FORMAT")
        return object_(tree)
    except Problem:raise
    except (ValueError,UnicodeError,OverflowError,RecursionError,DecimalException,MemoryError):reject("INVALID_CANONRY_TRAFFIC_EVENTS_FORMAT")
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
    if type(origin) is not str or not origin.startswith("https://") or not host_ok(origin[8:]):reject("INVALID_CANONRY_TRAFFIC_EVENTS_SCOPE")
    return origin

# Only exact, deliberately narrow pinned bot/operator labels.
CORE_BOTS={"openai-gptbot":"OpenAI","openai-searchbot":"OpenAI","anthropic-claudebot":"Anthropic",
           "claude-searchbot":"Anthropic","perplexity-bot":"Perplexity","parallel-shapbot":"Parallel"}
PATH_CLASSES=frozenset(("content","sitemap","robots","asset","other"))
SAFE_ID=re.compile(r"[A-Za-z0-9._:-]{1,128}",re.ASCII)
SAFE_VERSION=re.compile(r"[A-Za-z0-9._:+-]{1,128}",re.ASCII)
SAFE_SEGMENT=re.compile(r"[A-Za-z0-9._~-]+",re.ASCII)
COUNTS=("nativeEventRowsCount","retainedCount","omittedUnknownBotCount","omittedUnknownVerificationCount",
        "omittedClaimedUnverifiedCount","omittedNoneligibleCount","omittedUnsupportedPathCount",
        "omittedIncompleteManifestCount","omittedLimitCount")

def int_between(value,lo,hi):
    return type(value) is int and lo<=value<=hi

def core_string(value,maxlen):
    v=scalar(value,maxlen)
    if any(unicodedata.category(c)=="Cc" for c in v):reject()
    return v

def hour(value):
    if type(value) is not str or not re.fullmatch(r"[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:00:00[.]000Z",value,re.ASCII):reject()
    try:
        at=dt.datetime.fromisoformat(value[:-1]+"+00:00")
        if at.year<1970:reject()
        return at
    except (ValueError,OverflowError):reject()

def fixed6(at):
    return at.isoformat(timespec="microseconds").replace("+00:00","Z")

def safe_path(value,allow_id=True):
    if type(value) is not str or not 1<=len(value)<=2048 or not value.startswith("/") or "//" in value:return False
    if value=="/":return True
    segments=value[1:].split("/")
    if segments[-1]=="":segments.pop()
    return all((allow_id and s==":id" or SAFE_SEGMENT.fullmatch(s) is not None)
               and s not in (".","..") and s.lower() not in DENIED_SEGMENTS for s in segments)

def safe_manifest_source(value):
    if type(value) is not str or not 1<=len(value)<=2048:return False
    m=re.fullmatch(r"https://([a-z0-9.-]+)(/.*)?",value,re.ASCII)
    return bool(m and host_ok(m.group(1)) and (m.group(2) is None or safe_path(m.group(2),allow_id=False)))

def token(value):
    data=value.encode("utf-8","strict")
    return b"V"+str(len(data)).encode("ascii")+b":"+data

def verified_manifests(event,hits):
    unattributed=event.get("verificationUnattributedHits")
    records=event.get("verificationManifests")
    if not int_between(unattributed,0,0) or type(records) is not list or not 1<=len(records)<=8:return None
    ids=set();hashes=set();usage=[];total=0
    for use in records:
        if type(use) is not dict or set(use)!={"manifestId","manifest","hits"}:return None
        label=use["manifestId"];m=use["manifest"];n=use["hits"]
        if type(label) is not str or not SAFE_ID.fullmatch(label) or label in ids or not int_between(n,1,1_000_000_000):return None
        if type(m) is not dict or set(m)!={"id","source","version"} or m["id"]!=label:return None
        source=m["source"];version=m["version"]
        if not safe_manifest_source(source) or type(version) is not str or not SAFE_VERSION.fullmatch(version):return None
        sha=digest(b"".join(token(v) for v in ("canonry-traffic-manifest-label-v1",label,source,version)))
        if sha in hashes:return None
        ids.add(label);hashes.add(sha);total+=n
        usage.append({"manifestSha256":sha,"hits":n})
    return usage if total==hits else None

def lexical_count(node,depth=0):
    if type(node) is dict:
        if depth>=8:reject("INVALID_CANONRY_TRAFFIC_EVENTS_FORMAT")
        return 2+len(node)+sum(lexical_count(v,depth+1) for v in node.values())
    if type(node) is list:
        if depth>=8:reject("INVALID_CANONRY_TRAFFIC_EVENTS_FORMAT")
        return 2+sum(lexical_count(v,depth+1) for v in node)
    return 1

def normalize(raw,project_origin,source_id,native_release):
    origin=canonical_origin(project_origin)
    if type(source_id) is not str or not SAFE_ID.fullmatch(source_id):reject("INVALID_CANONRY_TRAFFIC_EVENTS_SCOPE")
    if native_release!="v7.200.0":reject("INVALID_CANONRY_TRAFFIC_EVENTS_FORMAT")
    root=native_tree(raw)
    try:
        start=hour(required(root,"windowStart"));end=hour(required(root,"windowEnd"))
        if not 0<(end-start).total_seconds()<=604800:reject()
        filters=object_(required(root,"filters"))
        if (filters.get("kinds")!=["crawler"] or filters.get("sourceId")!=source_id or
            "path" not in filters or filters["path"] is not None or
            "agent" not in filters or filters["agent"] is not None or "groups" in root):reject()
        page=object_(required(root,"eventRows"));events=arr(required(root,"events"),2000)
        if (not int_between(page.get("total"),0,2000) or not int_between(page.get("returned"),0,2000) or
            page["total"]!=len(events) or page["returned"]!=len(events) or page.get("truncated") is not False or
            "nextCursor" not in page or page["nextCursor"] is not None):reject()
    except Problem:reject("INVALID_CANONRY_TRAFFIC_EVENTS_SCOPE")
    counts=dict.fromkeys(COUNTS,0);counts["nativeEventRowsCount"]=len(events)
    previous=end;seen=set();rows=[]
    for ordinal,e in enumerate(events,1):
        try:
            e=object_(e)
            if e.get("kind")!="crawler" or e.get("sourceId")!=source_id:reject("INVALID_CANONRY_TRAFFIC_EVENTS_SCOPE")
            at=hour(required(e,"tsHour"))
            if not start<=at<end or at>previous:reject()
            previous=at
            bot=core_string(required(e,"botId"),128);operator=core_string(required(e,"operator"),128)
            verification=core_string(required(e,"verificationStatus"),128)
            path=core_string(required(e,"pathNormalized"),2048)
            path_class=core_string(required(e,"pathClass"),128)
            status=required(e,"status");hits=required(e,"hits")
            if path_class not in PATH_CLASSES or not (int_between(status,0,0) or int_between(status,100,599)) or not int_between(hits,0,1_000_000_000):reject()
            key=(source_id,at,bot,verification,path,status)
            if key in seen:reject()
            seen.add(key)
        except Problem as ex:raise Problem(ex.code,ordinal if ex.code in ("INVALID_CANONRY_TRAFFIC_EVENTS_REPORT","INVALID_CANONRY_TRAFFIC_EVENTS_FORMAT") else None) from None
        if CORE_BOTS.get(bot)!=operator:
            counts["omittedUnknownBotCount"]+=1;continue
        if verification not in ("verified","claimed_unverified"):
            counts["omittedUnknownVerificationCount"]+=1;continue
        if verification=="claimed_unverified":
            counts["omittedClaimedUnverifiedCount"]+=1;continue
        if status==0 or hits==0:
            counts["omittedNoneligibleCount"]+=1;continue
        if not safe_path(path):
            counts["omittedUnsupportedPathCount"]+=1;continue
        usages=verified_manifests(e,hits)
        if usages is None:
            counts["omittedIncompleteManifestCount"]+=1;continue
        if len(rows)>=100:
            counts["omittedLimitCount"]+=1;continue
        rows.append({"ordinal":ordinal,"tsHour":fixed6(at),"botId":bot,"verificationStatus":"verified",
                     "pathSha256":digest(path),"pathClass":path_class,"status":status,"hits":hits,
                     "verificationUnattributedHits":0,"manifestUsages":usages})
    counts["retainedCount"]=len(rows)
    masked={"schema":"canonry-traffic-events-owner-file-v1","adapterRevision":"canonry-traffic-events-offline-v1",
            "nativeFileSha256":digest(raw),"nativeFileBytes":len(raw),"nativeRelease":native_release,
            "expectedOriginSha256":digest(origin),"sourceIdSha256":digest(source_id),"windowStart":fixed6(start),
            "windowEnd":fixed6(end),"counts":counts,"rows":rows}
    if lexical_count(masked)>MAX_TOKENS:reject("CANONRY_TRAFFIC_EVENTS_FILE_LIMIT")
    output=json.dumps(masked,ensure_ascii=True,separators=(",",":"),sort_keys=False,allow_nan=False).encode("ascii")
    if not 774<=len(output)<=MAX_FILE:reject("CANONRY_TRAFFIC_EVENTS_FILE_LIMIT")
    return output
class ArgParser(argparse.ArgumentParser):
    def error(self,message):reject("INVALID_CANONRY_TRAFFIC_EVENTS_FORMAT")
def main(argv=None):
    try:
        p=ArgParser(description="Mask an already-held native Canonry traffic-events report without network access")
        p.add_argument("--input",required=True);p.add_argument("--output",required=True);p.add_argument("--project-origin",required=True)
        p.add_argument("--source-id",required=True);p.add_argument("--native-release",required=True)
        p.add_argument("--overwrite",action="store_true",help="explicitly replace a distinct existing regular output file")
        a=p.parse_args(argv)
        flags=getattr(os,"O_NOFOLLOW",0)|getattr(os,"O_NONBLOCK",0)
        if os.path.islink(a.input) or os.path.islink(a.output):reject("INVALID_CANONRY_TRAFFIC_EVENTS_FORMAT")
        fd=os.open(a.input,os.O_RDONLY|flags)
        with os.fdopen(fd,"rb") as f:
            src=os.fstat(f.fileno())
            if not stat.S_ISREG(src.st_mode):reject("INVALID_CANONRY_TRAFFIC_EVENTS_FORMAT")
            if src.st_size>MAX_NATIVE:reject("CANONRY_TRAFFIC_EVENTS_FILE_LIMIT")
            raw=f.read(MAX_NATIVE+1)
        masked=normalize(raw,a.project_origin,a.source_id,a.native_release)
        if os.path.lexists(a.output):
            dest=os.stat(a.output,follow_symlinks=False)
            if not stat.S_ISREG(dest.st_mode) or (dest.st_dev,dest.st_ino)==(src.st_dev,src.st_ino) or not a.overwrite:reject("INVALID_CANONRY_TRAFFIC_EVENTS_FORMAT")
        destfd=os.open(a.output,os.O_WRONLY|os.O_CREAT|flags|(0 if a.overwrite else os.O_EXCL),0o600)
        with os.fdopen(destfd,"wb") as out:
            dest=os.fstat(out.fileno())
            if not stat.S_ISREG(dest.st_mode) or (dest.st_dev,dest.st_ino)==(src.st_dev,src.st_ino):reject("INVALID_CANONRY_TRAFFIC_EVENTS_FORMAT")
            os.ftruncate(out.fileno(),0)
            out.write(masked)
        return 0
    except Problem as e:
        print(str(e),file=__import__("sys").stderr);return 2
    except (OSError,ValueError,UnicodeError,OverflowError,RecursionError,DecimalException,MemoryError):
        print("INVALID_CANONRY_TRAFFIC_EVENTS_FORMAT",file=__import__("sys").stderr);return 2
if __name__=="__main__":
    raise SystemExit(main())
