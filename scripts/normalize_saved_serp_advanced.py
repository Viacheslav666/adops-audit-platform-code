#!/usr/bin/env python3
"""Offline, owner-held Google Organic Advanced Task GET JSON masker. No network or provider acquisition."""
import argparse
import datetime as dt
import hashlib
import json
import os
import re
import stat
import uuid
from decimal import Decimal, DecimalException

MAX_NATIVE=16_777_216
MAX_FILE=524_288
TYPES=("organic","featured_snippet","people_also_ask","ai_overview")
PRIVATE_SUFFIXES=(".home",".corp",".localdomain",".intranet",".private",".home.arpa",".localhost",".local",".internal",".lan",".test",".invalid",".example",".onion",".arpa")
DENIED_SEGMENTS=frozenset("admin administrator account accounts login signin sign-in logout checkout cart payment billing profile auth oauth api private internal dashboard user users reset token password".split())
ASCII_SPACE="\t\n\v\f\r "
class Problem(ValueError):
    def __init__(self,code="INVALID_SERP_REPORT",ordinal=None):
        self.code=code
        self.ordinal=ordinal
        super().__init__(code)
    def __str__(self):
        return self.code if self.ordinal is None else f"{self.code} itemOrdinal={self.ordinal}"

def reject(code="INVALID_SERP_REPORT"):
    raise Problem(code)
def digest(b):
    return hashlib.sha256(b if isinstance(b,bytes) else b.encode("utf-8")).hexdigest()
def pairs(values):
    out={}
    for k,v in values:
        if k in out:reject("INVALID_SERP_FORMAT")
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
def number(v,lo,hi):
    if type(v) is not int or not lo<=v<=hi:reject()
    return v
def scalar(v,maxlen,nonblank=False):
    if type(v) is not str:reject()
    try:
        if len(v.encode("utf-8","strict"))>maxlen:reject()
    except UnicodeError:reject("INVALID_SERP_FORMAT")
    if nonblank and not v.strip():reject()
    return v
def match(v,pat,maxlen):
    v=scalar(v,maxlen,True)
    if not re.fullmatch(pat,v,re.ASCII):reject()
    return v
def equals(v,w):
    if type(v) is not type(w) or v!=w:reject()
def token(o):
    return match(required(object_(o),"type"),r"[a-z0-9_]{1,64}",64)
def lexical_depth(text):
    depth=0;quoted=False;escaped=False
    for ch in text:
        if quoted:
            if escaped:escaped=False
            elif ch=="\\":escaped=True
            elif ch=='"':quoted=False
        elif ch=='"':quoted=True
        elif ch in "{[":
            depth+=1
            if depth>40:reject("INVALID_SERP_FORMAT")
        elif ch in "}]":
            depth-=1
            if depth<0:reject("INVALID_SERP_FORMAT")
    if quoted or depth:reject("INVALID_SERP_FORMAT")
def native_tree(raw):
    if type(raw) is not bytes or not raw:reject("INVALID_SERP_FORMAT")
    if len(raw)>MAX_NATIVE:reject("SERP_FILE_LIMIT")
    try:
        text=raw.decode("utf-8","strict")
        if text.startswith("\ufeff"):reject("INVALID_SERP_FORMAT")
        lexical_depth(text)
        tree=json.loads(text,object_pairs_hook=pairs,parse_float=Decimal,parse_constant=lambda _:reject("INVALID_SERP_FORMAT"))
        stack=[(tree,1)];nodes=0
        while stack:
            value,depth=stack.pop();nodes+=1
            if nodes>500_000 or depth>41:reject("INVALID_SERP_FORMAT")
            if type(value) is dict:
                for k,v in value.items():
                    scalar(k,128);nodes+=1;stack.append((v,depth+1))
            elif type(value) is list:stack.extend((v,depth+1) for v in value)
            elif type(value) is str:scalar(value,2_097_152)
            elif isinstance(value,Decimal) and not value.is_finite():reject("INVALID_SERP_FORMAT")
        return object_(tree)
    except Problem:raise
    except (ValueError,UnicodeError,OverflowError,RecursionError,DecimalException,MemoryError):reject("INVALID_SERP_FORMAT")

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
    if type(origin) is not str or not origin.startswith("https://") or not host_ok(origin[8:]):reject("INVALID_SERP_SCOPE")
    return origin
def url(v):
    if v is None or v=="":
        return {"state":"UNAVAILABLE","urlSha256":None,"hostSha256":None}
    if type(v) is not str:reject()
    m=re.fullmatch(r"https?://([a-z0-9.-]+)(/[A-Za-z0-9_~.!$&'()*+,=:@/-]*)",v,re.ASCII)
    if len(v)>2048 or not m or not host_ok(m.group(1)) or "//" in m.group(2) or any(x in (".","..") or x.lower() in DENIED_SEGMENTS for x in m.group(2).split("/")):
        return {"state":"UNSAFE_OR_UNSUPPORTED","urlSha256":None,"hostSha256":None}
    return {"state":"USABLE","urlSha256":digest(v),"hostSha256":digest(m.group(1))}
def text_state(v):
    if v is None:return "UNAVAILABLE"
    if type(v) is not str:reject()
    return "NONEMPTY" if v.strip(ASCII_SPACE) else "EMPTY"
def partition(value,maxlen,wanted,fn):
    if value is None:return "NOT_AVAILABLE",[],0
    values=arr(value,maxlen);rows=[];other=0
    for ordinal,row in enumerate(values,1):
        if token(row)==wanted:rows.append(fn(row,ordinal))
        else:other+=1
    return "ARRAY_RETAINED",rows,other
def answer(row,ordinal):
    return {"answerOrdinal":ordinal,"url":url(row.get("url")),"textState":text_state(row.get("description"))}
def question(row,ordinal):
    title=scalar(required(row,"title"),2048,True)
    state,answers,other=partition(row.get("expanded_element"),20,"people_also_ask_expanded_element",answer)
    return {"questionOrdinal":ordinal,"questionSha256":digest(title),"expandedState":state,"answers":answers,"otherExpandedCount":other}
def reference(row,ordinal):
    return {"referenceOrdinal":ordinal,"url":url(row.get("url"))}
def element(row,ordinal):
    state,refs,other=partition(row.get("references"),50,"ai_overview_reference",reference)
    return {"elementOrdinal":ordinal,"textState":text_state(row.get("text")),"referencesState":state,"references":refs,"otherReferenceCount":other}
def item(row,ordinal,kind):
    rank_group=number(required(row,"rank_group"),1,1000);rank_absolute=number(required(row,"rank_absolute"),1,1000)
    page=number(required(row,"page"),1,100);side=required(row,"position")
    if type(side) is not str or side not in ("left","right"):reject()
    address=None;details=None
    if kind in ("organic","featured_snippet"):address=url(row.get("url"))
    elif kind=="people_also_ask":
        state,questions,other=partition(required(row,"items"),30,"people_also_ask_element",question)
        details={"questionsState":state,"questions":questions,"otherChildCount":other}
    elif kind=="ai_overview":
        asynchronous=required(row,"asynchronous_ai_overview")
        if type(asynchronous) is not bool:reject()
        state,elements,other=partition(row.get("items"),30,"ai_overview_element",element)
        ref_state,refs,other_refs=partition(row.get("references"),50,"ai_overview_reference",reference)
        details={"asynchronous":asynchronous,"markdownState":text_state(row.get("markdown")),"elementsState":state,"elements":elements,"otherElementCount":other,"referencesState":ref_state,"references":refs,"otherReferenceCount":other_refs}
    return {"itemOrdinal":ordinal,"type":kind.upper(),"rankGroup":rank_group,"rankAbsolute":rank_absolute,"page":page,"position":side.upper(),"url":address,"details":details}

def timestamp(v):
    v=match(v,r"[0-9]{4}-[0-9]{2}-[0-9]{2} [0-9]{2}:[0-9]{2}:[0-9]{2} \+00:00",26)
    try:
        at=dt.datetime.strptime(v,"%Y-%m-%d %H:%M:%S +00:00").replace(tzinfo=dt.timezone.utc)
        if at.year<1970 or at.strftime("%Y-%m-%d %H:%M:%S +00:00")!=v:reject()
        # Do not use the owner machine clock as authority; server DB preview creation checks future time.
        return at.strftime("%Y-%m-%dT%H:%M:%SZ")
    except (ValueError,OverflowError):reject()
def lexical_count(node,depth=0):
    if isinstance(node,dict):
        if depth>=12:reject("INVALID_SERP_FORMAT")
        return 2+len(node)+sum(lexical_count(v,depth+1) for v in node.values())
    if isinstance(node,list):
        if depth>=12:reject("INVALID_SERP_FORMAT")
        return 2+sum(lexical_count(v,depth+1) for v in node)
    return 1
def normalize(raw,project_origin):
    origin=canonical_origin(project_origin);root=native_tree(raw)
    version=match(required(root,"version"),r"[0-9]+(?:\.[0-9]+){1,3}",32)
    for k,w in (("status_code",20000),("tasks_count",1),("tasks_error",0)):equals(required(root,k),w)
    tasks=arr(required(root,"tasks"),1)
    if len(tasks)!=1:reject()
    task=object_(tasks[0]);equals(required(task,"status_code"),20000);equals(required(task,"result_count"),1)
    task_id=scalar(required(task,"id"),36,True)
    try:
        parsed=uuid.UUID(task_id)
        if parsed.int==0 or str(parsed)!=task_id:reject()
    except (ValueError,AttributeError):reject()
    path=arr(required(task,"path"),7);equals(path,["v3","serp","google","organic","task_get","advanced",task_id])
    data=object_(required(task,"data"))
    for k,w in (("api","serp"),("function","task_get"),("se","google"),("se_type","organic")):equals(required(data,k),w)
    device=scalar(required(data,"device"),7,True);os_name=scalar(required(data,"os"),7,True)
    if device not in ("desktop","mobile") or os_name not in (("windows","macos") if device=="desktop" else ("android","ios")):reject()
    query=scalar(required(data,"keyword"),2048,True)
    results=arr(required(task,"result"),1)
    if len(results)!=1:reject()
    res=object_(results[0]);equals(required(res,"type"),"organic");equals(scalar(required(res,"keyword"),2048,True),query)
    location=number(required(res,"location_code"),1,2_147_483_647)
    lang=match(required(res,"language_code"),r"[a-z]{2,3}(?:-[a-z0-9]{2,8}){0,2}",22)
    domain=scalar(required(res,"se_domain"),253,True)
    if not host_ok(domain,253):reject()
    for k,v in (("location_code",location),("language_code",lang),("se_domain",domain)):
        if data.get(k) is not None:equals(data[k],v)
    observed=timestamp(required(res,"datetime"));spell=required(res,"spell")
    correction=None;corrected=None
    if spell is not None:
        spell=object_(spell);correction=scalar(required(spell,"type"),32,True)
        if correction not in ("did_you_mean","showing_results_for","no_results_found_for","including_results_for"):reject()
        correction=correction.upper();corrected=digest(scalar(required(spell,"keyword"),2048,True))
    listed=[match(x,r"[a-z0-9_]{1,64}",64) for x in arr(required(res,"item_types"),100)]
    if len(set(listed))!=len(listed):reject()
    count=number(required(res,"items_count"),0,500);native=required(res,"items");state="NOT_AVAILABLE" if native is None else "ARRAY_RETAINED"
    rows=[] if native is None else arr(native,500)
    if len(rows)!=count:reject()
    items=[]
    for ordinal,row in enumerate(rows,1):
        try:
            kind=token(row)
            if kind not in TYPES:continue
            if kind not in listed or len(items)>=100:reject()
            items.append(item(row,ordinal,kind))
        except Problem as ex:raise Problem(ex.code,ordinal) from None
    masked={"schema":"serp-advanced-owner-file-v1","adapterRevision":"serp-advanced-offline-v1","nativeFileSha256":digest(raw),"nativeFileBytes":len(raw),"nativeApiVersion":version,
            "expectedOriginSha256":digest(origin),"querySha256":digest(query),"searchDomainSha256":digest(domain),"locationCode":location,"languageCode":lang,"device":device.upper(),"os":os_name.upper(),"observedAt":observed,
            "spellState":"NONE_REPORTED" if spell is None else "CORRECTION_REPORTED","correctionType":correction,"correctedQuerySha256":corrected,"nativeItemsState":state,"nativeItemsCount":count,
            "typeSummary":[{"type":kind.upper(),"listed":kind in listed} for kind in TYPES],"items":items}
    if lexical_count(masked)>50_000:reject("SERP_FILE_LIMIT")
    output=json.dumps(masked,ensure_ascii=True,separators=(",",":"),sort_keys=False,allow_nan=False).encode("ascii")
    if len(output)>MAX_FILE:reject("SERP_FILE_LIMIT")
    return output

class ArgParser(argparse.ArgumentParser):
    def error(self,message):reject("INVALID_SERP_FORMAT")
def main(argv=None):
    try:
        p=ArgParser(description="Mask an already-held local native SERP report without network access")
        p.add_argument("--input",required=True);p.add_argument("--output",required=True);p.add_argument("--project-origin",required=True)
        p.add_argument("--overwrite",action="store_true",help="explicitly replace a distinct existing regular output file")
        a=p.parse_args(argv)
        flags=getattr(os,"O_NOFOLLOW",0)|getattr(os,"O_NONBLOCK",0)
        if os.path.islink(a.input) or os.path.islink(a.output):reject("INVALID_SERP_FORMAT")
        fd=os.open(a.input,os.O_RDONLY|flags)
        with os.fdopen(fd,"rb") as f:
            src=os.fstat(f.fileno())
            if not stat.S_ISREG(src.st_mode):reject("INVALID_SERP_FORMAT")
            if src.st_size>MAX_NATIVE:reject("SERP_FILE_LIMIT")
            raw=f.read(MAX_NATIVE+1)
        masked=normalize(raw,a.project_origin)
        if os.path.lexists(a.output):
            dest=os.stat(a.output,follow_symlinks=False)
            if not stat.S_ISREG(dest.st_mode) or (dest.st_dev,dest.st_ino)==(src.st_dev,src.st_ino) or not a.overwrite:reject("INVALID_SERP_FORMAT")
        destfd=os.open(a.output,os.O_WRONLY|os.O_CREAT|flags|(0 if a.overwrite else os.O_EXCL),0o600)
        with os.fdopen(destfd,"wb") as out:
            dest=os.fstat(out.fileno())
            if not stat.S_ISREG(dest.st_mode) or (dest.st_dev,dest.st_ino)==(src.st_dev,src.st_ino):reject("INVALID_SERP_FORMAT")
            os.ftruncate(out.fileno(),0)
            out.write(masked)
        return 0
    except Problem as e:
        print(str(e),file=__import__("sys").stderr);return 2
    except (OSError,ValueError,UnicodeError,OverflowError,RecursionError,DecimalException,MemoryError):
        print("INVALID_SERP_FORMAT",file=__import__("sys").stderr);return 2
if __name__=="__main__":
    raise SystemExit(main())
