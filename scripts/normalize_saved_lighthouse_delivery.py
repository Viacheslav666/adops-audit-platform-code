#!/usr/bin/env python3
"""Offline, owner-held Lighthouse 12.8.2 delivery diagnostics masker. No network or provider acquisition."""
import argparse
import datetime as dt
import hashlib
import json
import os
import re
import stat
from decimal import Decimal, DecimalException

MAX_NATIVE=4_194_304
MAX_FILE=131_072
AUDITS=(("TEXT_COMPRESSION","uses-text-compression","opportunity"),("CACHE_TTL","uses-long-cache-ttl","table"))
PRIVATE_SUFFIXES=(".home",".corp",".localdomain",".intranet",".private",".home.arpa",".localhost",".local",".internal",".lan",".test",".invalid",".example",".onion",".arpa")
DENIED_SEGMENTS=frozenset("admin administrator account accounts login signin sign-in logout checkout cart payment billing profile auth oauth api private internal dashboard user users reset token password".split())
ASCII_SPACE="\t\n\v\f\r "
class Problem(ValueError):
    def __init__(self,code="INVALID_LIGHTHOUSE_DELIVERY_REPORT",audit_kind=None,ordinal=None):
        self.code=code;self.audit_kind=audit_kind;self.ordinal=ordinal
        super().__init__(code)
    def __str__(self):
        return self.code+("" if self.audit_kind is None else f" auditKind={self.audit_kind}")+("" if self.ordinal is None else f" ordinal={self.ordinal}")

def reject(code="INVALID_LIGHTHOUSE_DELIVERY_REPORT"):
    raise Problem(code)
def digest(b):
    return hashlib.sha256(b if isinstance(b,bytes) else b.encode("utf-8")).hexdigest()
def pairs(values):
    out={}
    for k,v in values:
        if k in out:reject("INVALID_LIGHTHOUSE_DELIVERY_FORMAT")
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
    except UnicodeError:reject("INVALID_LIGHTHOUSE_DELIVERY_FORMAT")
    return v
def numeric(v,lo,hi):
    if type(v) not in (int,Decimal) or not lo<=v<=hi:reject()
    return v
def integer(v,lo,hi):
    x=numeric(v,lo,hi)
    if type(x) is Decimal and x!=x.to_integral_value():reject()
    return int(x)
# Bounded lexical pass before full native json.loads; no interpretation of ignored strings.
LEX=re.compile(r'[\t\n\r ]+|"(?:[^"\\\x00-\x1f]|\\(?:["\\/bfnrt]|u[0-9A-Fa-f]{4}))*"|(?:-?(?:0|[1-9][0-9]*)(?:\.[0-9]+)?(?:[eE][+-]?[0-9]+)?)|true|false|null|[{}\[\],:]')
def lexical_check(text):
    p=depth=tokens=0
    while p<len(text):
        m=LEX.match(text,p)
        if not m:reject("INVALID_LIGHTHOUSE_DELIVERY_FORMAT")
        v=m.group();p=m.end()
        if v[0] in "\t\n\r " or v in ",:":continue
        tokens+=1
        if tokens>500000:reject("INVALID_LIGHTHOUSE_DELIVERY_FORMAT")
        if v in ("{","["):
            depth+=1
            if depth>64:reject("INVALID_LIGHTHOUSE_DELIVERY_FORMAT")
        elif v in ("}","]"):
            depth-=1
            if depth<0:reject("INVALID_LIGHTHOUSE_DELIVERY_FORMAT")
        elif v[0] in "-0123456789" and len(v)>64:reject("INVALID_LIGHTHOUSE_DELIVERY_FORMAT")
        elif v.startswith('"'):
            # Validate bounded key UTF-8 before parsing whole tree; values bounded by native bytes.
            at=p
            while at<len(text) and text[at] in "\t\n\r ":at+=1
            if at<len(text) and text[at]==":":
                if len(v)>1538:reject("INVALID_LIGHTHOUSE_DELIVERY_FORMAT")
                key=json.loads(v)
                if len(key.encode("utf-8","strict"))>256:reject("INVALID_LIGHTHOUSE_DELIVERY_FORMAT")
    if depth:reject("INVALID_LIGHTHOUSE_DELIVERY_FORMAT")
def native_tree(raw):
    if type(raw) is not bytes or not raw:reject("INVALID_LIGHTHOUSE_DELIVERY_FORMAT")
    if len(raw)>MAX_NATIVE:reject("LIGHTHOUSE_DELIVERY_FILE_LIMIT")
    try:
        text=raw.decode("utf-8","strict")
        if text.startswith("\ufeff"):reject("INVALID_LIGHTHOUSE_DELIVERY_FORMAT")
        lexical_check(text)
        tree=json.loads(text,object_pairs_hook=pairs,parse_float=Decimal,parse_constant=lambda _:reject("INVALID_LIGHTHOUSE_DELIVERY_FORMAT"))
        stack=[tree]
        while stack:
            value=stack.pop()
            if type(value) is dict:
                for k,v in value.items():scalar(k,256);stack.append(v)
            elif type(value) is list:stack.extend(value)
            elif type(value) is str:scalar(value,MAX_NATIVE)
            elif type(value) is Decimal and not value.is_finite():reject("INVALID_LIGHTHOUSE_DELIVERY_FORMAT")
        return object_(tree)
    except Problem:raise
    except (ValueError,UnicodeError,OverflowError,RecursionError,DecimalException,MemoryError):reject("INVALID_LIGHTHOUSE_DELIVERY_FORMAT")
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
    if type(origin) is not str or not origin.startswith("https://") or not host_ok(origin[8:]):reject("INVALID_LIGHTHOUSE_DELIVERY_SCOPE")
    return origin

def accepted_url(v):
    if type(v) is not str:reject()
    if len(v)>2048:return None
    m=re.fullmatch(r"https?://([a-z0-9.-]+)(/[A-Za-z0-9_~.!$&'()*+,=:@/-]*)",v,re.ASCII)
    if not m or not host_ok(m.group(1)) or "//" in m.group(2) or any(x in (".","..") or x.lower() in DENIED_SEGMENTS for x in m.group(2).split("/")):return None
    return m.group(1)
def timestamp(v):
    if type(v) is not str or not re.fullmatch(r"[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}(?:\.[0-9]{1,6})?Z",v,re.ASCII):reject()
    try:
        at=dt.datetime.fromisoformat(v[:-1]+"+00:00")
        if at.year<1970:reject()
        return at.isoformat(timespec="microseconds").replace("+00:00","Z")
    except (ValueError,OverflowError):reject()
def empty(kind,state):
    return {"auditKind":kind,"state":state,"reportedItemCount":None,"retainedItemCount":None,"omittedZeroCount":None,"omittedUnsupportedCount":None,"omittedLimitCount":None,"items":[]}
def audit(audits,kind,audit_id,details_type):
    if audit_id not in audits:return empty(kind,"MISSING")
    try:
        obj=object_(audits[audit_id])
        if required(obj,"id")!=audit_id:reject()
        mode=required(obj,"scoreDisplayMode");score=required(obj,"score")
        warnings=arr(obj["warnings"],500000) if "warnings" in obj else []
        for warning in warnings:scalar(warning,MAX_NATIVE)
        if mode in ("error","notApplicable","manual"):
            if score is not None or obj.get("details") is not None:reject()
            if obj.get("errorMessage") is not None:scalar(obj["errorMessage"],MAX_NATIVE)
            return empty(kind,"UNAVAILABLE")
        if mode!="metricSavings" or "errorMessage" in obj:reject()
        numeric(score,0,1)
        details=object_(required(obj,"details"))
        if required(details,"type")!=details_type:reject()
        rows=arr(required(details,"items"),500)
        retained=[];zero=unsupported=limit=0
        for ordinal,row in enumerate(rows,1):
            try:
                row=object_(row);url=required(row,"url")
                if type(url) is not str:reject()
                total=integer(required(row,"totalBytes"),0,1_000_000_000)
                wasted=integer(required(row,"wastedBytes"),0,total)
                ttl=integer(required(row,"cacheLifetimeMs"),0,315_360_000_000) if kind=="CACHE_TTL" else None
                if accepted_url(url) is None:unsupported+=1
                elif wasted==0:zero+=1
                elif len(retained)==100:limit+=1
                else:retained.append({"ordinal":ordinal,"resourceUrlSha256":digest(url),"totalBytes":total,"wastedBytes":wasted,"cacheLifetimeMs":ttl})
            except (Problem,DecimalException,OverflowError):raise Problem("INVALID_LIGHTHOUSE_DELIVERY_REPORT",kind,ordinal) from None
        if warnings:return empty(kind,"UNAVAILABLE")
        return {"auditKind":kind,"state":"MEASURED","reportedItemCount":len(rows),"retainedItemCount":len(retained),"omittedZeroCount":zero,"omittedUnsupportedCount":unsupported,"omittedLimitCount":limit,"items":retained}
    except Problem as ex:raise Problem(ex.code,kind,ex.ordinal) from None
    except (DecimalException,OverflowError):raise Problem("INVALID_LIGHTHOUSE_DELIVERY_REPORT",kind) from None
def lexical_count(node,depth=0):
    if isinstance(node,dict):
        if depth>=8:reject("INVALID_LIGHTHOUSE_DELIVERY_FORMAT")
        return 2+len(node)+sum(lexical_count(v,depth+1) for v in node.values())
    if isinstance(node,list):
        if depth>=8:reject("INVALID_LIGHTHOUSE_DELIVERY_FORMAT")
        return 2+sum(lexical_count(v,depth+1) for v in node)
    return 1
def normalize(raw,project_origin):
    origin=canonical_origin(project_origin);root=native_tree(raw)
    if required(root,"lighthouseVersion")!="12.8.2" or required(root,"gatherMode")!="navigation" or root.get("runtimeError") is not None or type(required(root,"runWarnings")) is not list or root["runWarnings"]:reject()
    page=required(root,"requestedUrl")
    if type(page) is not str or not page.startswith("https://") or accepted_url(page)!=origin[8:]:reject("INVALID_LIGHTHOUSE_DELIVERY_SCOPE")
    if any(required(root,k)!=page for k in ("mainDocumentUrl","finalDisplayedUrl")) or "finalUrl" in root and root["finalUrl"]!=page:reject("INVALID_LIGHTHOUSE_DELIVERY_SCOPE")
    observed=timestamp(required(root,"fetchTime"))
    config=object_(required(root,"configSettings"));form=required(config,"formFactor")
    if form not in ("mobile","desktop"):reject()
    screen=object_(required(config,"screenEmulation"))
    if required(screen,"disabled") is not False or required(screen,"mobile") is not (form=="mobile"):reject()
    width=integer(required(screen,"width"),1,10000);height=integer(required(screen,"height"),1,10000)
    try:
        dpr=numeric(required(screen,"deviceScaleFactor"),Decimal("0.001"),10)
        # Exact multiply using Decimal tuple/exponent, independent of global rounding context.
        if type(dpr) is Decimal:
            t=dpr.as_tuple();dpr=Decimal((t.sign,t.digits,t.exponent+3))
        else:dpr*=1000
        milli=integer(dpr,1,10000)
    except (DecimalException,OverflowError):reject()
    audits=object_(required(root,"audits"));masked={
        "schema":"lighthouse-delivery-owner-file-v1","adapterRevision":"lighthouse-delivery-offline-v1",
        "nativeFileSha256":digest(raw),"nativeFileBytes":len(raw),"nativeVersion":"12.8.2",
        "expectedOriginSha256":digest(origin),"pageUrlSha256":digest(page),"observedAt":observed,"formFactor":form.upper(),
        "configuredViewport":{"width":width,"height":height,"dprMilli":milli},
        "audits":[audit(audits,*args) for args in AUDITS]}
    if lexical_count(masked)>8000:reject("LIGHTHOUSE_DELIVERY_FILE_LIMIT")
    output=json.dumps(masked,ensure_ascii=True,separators=(",",":"),sort_keys=False,allow_nan=False).encode("ascii")
    if len(output)>MAX_FILE:reject("LIGHTHOUSE_DELIVERY_FILE_LIMIT")
    return output
class ArgParser(argparse.ArgumentParser):
    def error(self,message):reject("INVALID_LIGHTHOUSE_DELIVERY_FORMAT")
def main(argv=None):
    try:
        p=ArgParser(description="Mask an already-held local native Lighthouse delivery report without network access")
        p.add_argument("--input",required=True);p.add_argument("--output",required=True);p.add_argument("--project-origin",required=True)
        p.add_argument("--overwrite",action="store_true",help="explicitly replace a distinct existing regular output file")
        a=p.parse_args(argv)
        flags=getattr(os,"O_NOFOLLOW",0)|getattr(os,"O_NONBLOCK",0)
        if os.path.islink(a.input) or os.path.islink(a.output):reject("INVALID_LIGHTHOUSE_DELIVERY_FORMAT")
        fd=os.open(a.input,os.O_RDONLY|flags)
        with os.fdopen(fd,"rb") as f:
            src=os.fstat(f.fileno())
            if not stat.S_ISREG(src.st_mode):reject("INVALID_LIGHTHOUSE_DELIVERY_FORMAT")
            if src.st_size>MAX_NATIVE:reject("LIGHTHOUSE_DELIVERY_FILE_LIMIT")
            raw=f.read(MAX_NATIVE+1)
        masked=normalize(raw,a.project_origin)
        if os.path.lexists(a.output):
            dest=os.stat(a.output,follow_symlinks=False)
            if not stat.S_ISREG(dest.st_mode) or (dest.st_dev,dest.st_ino)==(src.st_dev,src.st_ino) or not a.overwrite:reject("INVALID_LIGHTHOUSE_DELIVERY_FORMAT")
        destfd=os.open(a.output,os.O_WRONLY|os.O_CREAT|flags|(0 if a.overwrite else os.O_EXCL),0o600)
        with os.fdopen(destfd,"wb") as out:
            dest=os.fstat(out.fileno())
            if not stat.S_ISREG(dest.st_mode) or (dest.st_dev,dest.st_ino)==(src.st_dev,src.st_ino):reject("INVALID_LIGHTHOUSE_DELIVERY_FORMAT")
            os.ftruncate(out.fileno(),0)
            out.write(masked)
        return 0
    except Problem as e:
        print(str(e),file=__import__("sys").stderr);return 2
    except (OSError,ValueError,UnicodeError,OverflowError,RecursionError,DecimalException,MemoryError):
        print("INVALID_LIGHTHOUSE_DELIVERY_FORMAT",file=__import__("sys").stderr);return 2
if __name__=="__main__":
    raise SystemExit(main())
