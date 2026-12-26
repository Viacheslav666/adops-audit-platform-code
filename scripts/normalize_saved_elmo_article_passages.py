#!/usr/bin/env python3
"""Offline, owner-held Elmo editorial passage diagnostic masker. No network, acquisition or capture."""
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
PRIVATE_SUFFIXES=(".home",".corp",".localdomain",".intranet",".private",".home.arpa",".localhost",".local",".internal",".lan",".test",".invalid",".example",".onion",".arpa")
DENIED_SEGMENTS=frozenset("admin administrator account accounts login signin sign-in logout checkout cart payment billing profile auth oauth api private internal dashboard user users reset token password".split())
ASCII_SPACE="\t\n\v\f\r "
class Problem(ValueError):
    def __init__(self,code="INVALID_ELMO_ARTICLE_PASSAGES_REPORT",ordinal=None):
        self.code=code;self.ordinal=ordinal
        super().__init__(code)
    def __str__(self):
        return self.code+("" if self.ordinal is None else f" ordinal={self.ordinal}")

def reject(code="INVALID_ELMO_ARTICLE_PASSAGES_REPORT"):
    raise Problem(code)
def digest(b):
    return hashlib.sha256(b if isinstance(b,bytes) else b.encode("utf-8")).hexdigest()
def pairs(values):
    out={}
    for k,v in values:
        if k in out:reject("INVALID_ELMO_ARTICLE_PASSAGES_FORMAT")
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
    except UnicodeError:reject("INVALID_ELMO_ARTICLE_PASSAGES_FORMAT")
    return v
# Bounded lexical pass before full native json.loads; no interpretation of ignored strings.
LEX=re.compile(r'[\t\n\r ]+|"(?:[^"\\\x00-\x1f]|\\(?:["\\/bfnrt]|u[0-9A-Fa-f]{4}))*"|(?:-?(?:0|[1-9][0-9]*)(?:\.[0-9]+)?(?:[eE][+-]?[0-9]+)?)|true|false|null|[{}\[\],:]')
def lexical_check(text):
    p=depth=tokens=0
    while p<len(text):
        m=LEX.match(text,p)
        if not m:reject("INVALID_ELMO_ARTICLE_PASSAGES_FORMAT")
        v=m.group();p=m.end()
        if v[0] in "\t\n\r " or v in ",:":continue
        tokens+=1
        if tokens>500000:reject("INVALID_ELMO_ARTICLE_PASSAGES_FORMAT")
        if v in ("{","["):
            depth+=1
            if depth>64:reject("INVALID_ELMO_ARTICLE_PASSAGES_FORMAT")
        elif v in ("}","]"):
            depth-=1
            if depth<0:reject("INVALID_ELMO_ARTICLE_PASSAGES_FORMAT")
        elif v[0] in "-0123456789" and len(v)>128:reject("INVALID_ELMO_ARTICLE_PASSAGES_FORMAT")
        elif v.startswith('"'):
            # Validate bounded key UTF-8 before parsing whole tree; values bounded by native bytes.
            at=p
            while at<len(text) and text[at] in "\t\n\r ":at+=1
            if at<len(text) and text[at]==":":
                if len(v)>1538:reject("INVALID_ELMO_ARTICLE_PASSAGES_FORMAT")
                key=json.loads(v)
                if len(key.encode("utf-8","strict"))>256:reject("INVALID_ELMO_ARTICLE_PASSAGES_FORMAT")
    if depth:reject("INVALID_ELMO_ARTICLE_PASSAGES_FORMAT")
def native_tree(raw):
    if type(raw) is not bytes or not raw:reject("INVALID_ELMO_ARTICLE_PASSAGES_FORMAT")
    if len(raw)>MAX_NATIVE:reject("ELMO_ARTICLE_PASSAGES_FILE_LIMIT")
    try:
        text=raw.decode("utf-8","strict")
        if text.startswith("\ufeff"):reject("INVALID_ELMO_ARTICLE_PASSAGES_FORMAT")
        lexical_check(text)
        tree=json.loads(text,object_pairs_hook=pairs,parse_int=lambda token:Decimal(token) if token=="-0" else int(token),parse_float=Decimal,parse_constant=lambda _:reject("INVALID_ELMO_ARTICLE_PASSAGES_FORMAT"))
        stack=[tree]
        while stack:
            value=stack.pop()
            if type(value) is dict:
                for k,v in value.items():scalar(k,256);stack.append(v)
            elif type(value) is list:stack.extend(value)
            elif type(value) is str:scalar(value,MAX_NATIVE)
            elif type(value) is Decimal and not value.is_finite():reject("INVALID_ELMO_ARTICLE_PASSAGES_FORMAT")
        return object_(tree)
    except Problem:raise
    except (ValueError,UnicodeError,OverflowError,RecursionError,DecimalException,MemoryError):reject("INVALID_ELMO_ARTICLE_PASSAGES_FORMAT")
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
    if type(origin) is not str or not origin.startswith("https://") or not host_ok(origin[8:]):reject("INVALID_ELMO_ARTICLE_PASSAGES_SCOPE")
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
        if depth>=6:reject("INVALID_ELMO_ARTICLE_PASSAGES_FORMAT")
        return 2+len(node)+sum(lexical_count(v,depth+1) for v in node.values())
    if isinstance(node,list):
        if depth>=6:reject("INVALID_ELMO_ARTICLE_PASSAGES_FORMAT")
        return 2+sum(lexical_count(v,depth+1) for v in node)
    return 1
# Pinned no-alias producer check sequence. No other check evidence is consumed.
CHECKS = (
    ("reach", "robots-valid robots-ai-search robots-ai-user robots-ai-training content-signals bot-reachability noindex snippet-directives content-public redirect-hygiene not-found"),
    ("read", "content-no-js page-token-budget markdown-accept markdown-suffix markdown-alternate markdown-bot-ua markdown-quality llms-txt llms-txt-links llms-full-txt llms-txt-sections sitemap sitemap-lastmod link-headers agent-view"),
    ("understand", "json-ld-organization json-ld-sameas schema-breadth metadata content-freshness citable-passages authorship trust-pages pricing document-structure accessible-controls hidden-instructions schema-feeds"),
)
ORDER=tuple((group,id_) for group,ids in CHECKS for id_ in ids.split())
DEFAULT_USER_AGENT="ElmoBot/1.0 (+https://www.elmohq.com/docs/user-guide/agent-readiness-audit#elmobot)"
STATUSES=("pass","warn","fail","info","not_checked")

def int_between(value,lo,hi):
    return type(value) is int and lo<=value<=hi

def normalize(raw,project_origin,native_release):
    if native_release!="v0.8.2":reject()
    origin=canonical_origin(project_origin);root=native_tree(raw)
    if not int_between(required(root,"schemaVersion"),1,1) or required(root,"userAgent")!=DEFAULT_USER_AGENT:reject()
    audited=timestamp(required(root,"auditedAt"))
    hosts=arr(required(root,"hosts"),1);sites=arr(required(root,"sites"),1)
    if len(hosts)!=1 or len(sites)!=1:reject("INVALID_ELMO_ARTICLE_PASSAGES_SCOPE")
    host=object_(hosts[0]);site=object_(sites[0])
    hostname=origin[8:];expected_host=hostname[4:] if hostname.startswith("www.") else hostname
    if (host.get("host")!=expected_host or host.get("outcome")!="site" or host.get("finalOrigin")!=origin
        or host.get("hops")!=[] or "error" in host or site.get("origin")!=origin
        or site.get("aliases")!=[] or site.get("blockedAudit") is not False):
        reject("INVALID_ELMO_ARTICLE_PASSAGES_SCOPE")
    inventory=arr(required(site,"pages"),100)
    if not inventory or inventory[0]!=origin+"/":reject("INVALID_ELMO_ARTICLE_PASSAGES_SCOPE")
    positions={};pages=[]
    for ordinal,url in enumerate(inventory,1):
        if type(url) is not str or not url.startswith("https://") or accepted_url(url)!=hostname or url in positions:
            raise Problem("INVALID_ELMO_ARTICLE_PASSAGES_REPORT",ordinal)
        positions[url]=ordinal
        pages.append({"ordinal":ordinal,"pageUrlSha256":digest(url)})
    requests=object_(required(root,"requests"))
    exhausted=required(requests,"budgetExhausted")
    used=required(requests,"used");limit=required(requests,"limit")
    if type(exhausted) is not bool or not int_between(used,0,1000000) or not int_between(limit,1,1000000) or used>limit:reject()
    checks=arr(required(site,"checks"),39)
    if len(checks)!=len(ORDER):reject()
    for check,(group,id_) in zip(checks,ORDER):
        check=object_(check)
        if check.get("group")!=group or check.get("id")!=id_ or check.get("status") not in STATUSES:reject()
    target=checks[31];status=target["status"]
    if status=="info":reject()
    # Only types and length are inspected; no evidence or fix prose is interpreted or retained.
    scalar(required(target,"title"),65536);scalar(required(target,"evidence"),65536)
    rows=[]
    if status in ("warn","fail"):
        scalar(required(target,"fix"),65536)
        affected=arr(required(target,"pages"),100)
        if not affected:reject()
        prior=0
        for url in affected:
            if type(url) is not str or url not in positions or positions[url]<=prior:reject()
            prior=positions[url]
            rows.append(pages[prior-1].copy())
    elif "pages" in target or "fix" in target:reject()
    masked={"schema":"elmo-article-passages-owner-file-v1","adapterRevision":"elmo-article-passages-offline-v1",
            "nativeFileSha256":digest(raw),"nativeFileBytes":len(raw),"nativeRelease":native_release,
            "expectedOriginSha256":digest(origin),"auditedAt":fixed6(audited),
            "reportedBudgetExhausted":exhausted,"reportedCheckOrdinal":32,"reportedCheckStatus":status,
            "sampledPageCount":len(pages),"affectedPageCount":len(rows),"pages":pages,"rows":rows}
    if lexical_count(masked)>4000:reject("ELMO_ARTICLE_PASSAGES_FILE_LIMIT")
    output=json.dumps(masked,ensure_ascii=True,separators=(",",":"),sort_keys=False,allow_nan=False).encode("ascii")
    if not 610<=len(output)<=MAX_FILE:reject("ELMO_ARTICLE_PASSAGES_FILE_LIMIT")
    return output
class ArgParser(argparse.ArgumentParser):
    def error(self,message):reject("INVALID_ELMO_ARTICLE_PASSAGES_FORMAT")
def main(argv=None):
    try:
        p=ArgParser(description="Mask an already-held native Elmo editorial passage diagnostic report without network access")
        p.add_argument("--input",required=True);p.add_argument("--output",required=True);p.add_argument("--project-origin",required=True)
        p.add_argument("--native-release",required=True)
        p.add_argument("--overwrite",action="store_true",help="explicitly replace a distinct existing regular output file")
        a=p.parse_args(argv)
        flags=getattr(os,"O_NOFOLLOW",0)|getattr(os,"O_NONBLOCK",0)
        if os.path.islink(a.input) or os.path.islink(a.output):reject("INVALID_ELMO_ARTICLE_PASSAGES_FORMAT")
        fd=os.open(a.input,os.O_RDONLY|flags)
        with os.fdopen(fd,"rb") as f:
            src=os.fstat(f.fileno())
            if not stat.S_ISREG(src.st_mode):reject("INVALID_ELMO_ARTICLE_PASSAGES_FORMAT")
            if src.st_size>MAX_NATIVE:reject("ELMO_ARTICLE_PASSAGES_FILE_LIMIT")
            raw=f.read(MAX_NATIVE+1)
        masked=normalize(raw,a.project_origin,a.native_release)
        if os.path.lexists(a.output):
            dest=os.stat(a.output,follow_symlinks=False)
            if not stat.S_ISREG(dest.st_mode) or (dest.st_dev,dest.st_ino)==(src.st_dev,src.st_ino) or not a.overwrite:reject("INVALID_ELMO_ARTICLE_PASSAGES_FORMAT")
        destfd=os.open(a.output,os.O_WRONLY|os.O_CREAT|flags|(0 if a.overwrite else os.O_EXCL),0o600)
        with os.fdopen(destfd,"wb") as out:
            dest=os.fstat(out.fileno())
            if not stat.S_ISREG(dest.st_mode) or (dest.st_dev,dest.st_ino)==(src.st_dev,src.st_ino):reject("INVALID_ELMO_ARTICLE_PASSAGES_FORMAT")
            os.ftruncate(out.fileno(),0)
            out.write(masked)
        return 0
    except Problem as e:
        print(str(e),file=__import__("sys").stderr);return 2
    except (OSError,ValueError,UnicodeError,OverflowError,RecursionError,DecimalException,MemoryError):
        print("INVALID_ELMO_ARTICLE_PASSAGES_FORMAT",file=__import__("sys").stderr);return 2
if __name__=="__main__":
    raise SystemExit(main())
