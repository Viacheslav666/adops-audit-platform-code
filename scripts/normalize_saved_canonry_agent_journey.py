#!/usr/bin/env python3
"""Offline, owner-held Canonry agent-journey masker. No network, source acquisition or capture."""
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
MAX_TOKENS=4_000
PRIVATE_SUFFIXES=(".home",".corp",".localdomain",".intranet",".private",".home.arpa",".localhost",".local",".internal",".lan",".test",".invalid",".example",".onion",".arpa")
DENIED_SEGMENTS=frozenset("admin administrator administration account accounts login signin signout logout auth oauth oauth2 sso api private internal dashboard user users profile profiles reset password passwords token tokens secret secrets config configs configuration credential credentials key keys id ids uuid session sessions mail email emails access backup backups debug settings checkout cart payment billing invoices invoice order orders customer customers personal contact contacts address addresses phone phones secure security callback register registration signup verify verification".split())
ASCII_SPACE="\t\n\v\f\r "
class Problem(ValueError):
    def __init__(self,code="INVALID_CANONRY_AGENT_JOURNEY_REPORT",ordinal=None):
        self.code=code;self.ordinal=ordinal
        super().__init__(code)
    def __str__(self):
        return self.code+("" if self.ordinal is None else f" ordinal={self.ordinal}")

def reject(code="INVALID_CANONRY_AGENT_JOURNEY_REPORT"):
    raise Problem(code)
def digest(b):
    return hashlib.sha256(b if isinstance(b,bytes) else b.encode("utf-8")).hexdigest()
def pairs(values):
    out={}
    for k,v in values:
        if k in out:reject("INVALID_CANONRY_AGENT_JOURNEY_FORMAT")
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
    except UnicodeError:reject("INVALID_CANONRY_AGENT_JOURNEY_FORMAT")
    return v
# Bounded lexical pass before full native json.loads; no interpretation of ignored strings.
LEX=re.compile(r'[\t\n\r ]+|"(?:[^"\\\x00-\x1f]|\\(?:["\\/bfnrt]|u[0-9A-Fa-f]{4}))*"|(?:-?(?:0|[1-9][0-9]*)(?:\.[0-9]+)?(?:[eE][+-]?[0-9]+)?)|true|false|null|[{}\[\],:]')
def lexical_check(text):
    p=depth=tokens=0
    while p<len(text):
        m=LEX.match(text,p)
        if not m:reject("INVALID_CANONRY_AGENT_JOURNEY_FORMAT")
        v=m.group();p=m.end()
        if v[0] in "\t\n\r " or v in ",:":continue
        tokens+=1
        if tokens>500000:reject("INVALID_CANONRY_AGENT_JOURNEY_FORMAT")
        if v in ("{","["):
            depth+=1
            if depth>64:reject("INVALID_CANONRY_AGENT_JOURNEY_FORMAT")
        elif v in ("}","]"):
            depth-=1
            if depth<0:reject("INVALID_CANONRY_AGENT_JOURNEY_FORMAT")
        elif v[0] in "-0123456789" and len(v)>128:reject("INVALID_CANONRY_AGENT_JOURNEY_FORMAT")
        elif v.startswith('"'):
            # Validate bounded key UTF-8 before parsing whole tree; values bounded by native bytes.
            at=p
            while at<len(text) and text[at] in "\t\n\r ":at+=1
            if at<len(text) and text[at]==":":
                if len(v)>1538:reject("INVALID_CANONRY_AGENT_JOURNEY_FORMAT")
                key=json.loads(v)
                if len(key.encode("utf-8","strict"))>256:reject("INVALID_CANONRY_AGENT_JOURNEY_FORMAT")
    if depth:reject("INVALID_CANONRY_AGENT_JOURNEY_FORMAT")
def native_tree(raw):
    if type(raw) is not bytes or not raw:reject("INVALID_CANONRY_AGENT_JOURNEY_FORMAT")
    if len(raw)>MAX_NATIVE:reject("CANONRY_AGENT_JOURNEY_FILE_LIMIT")
    try:
        text=raw.decode("utf-8","strict")
        if text.startswith("\ufeff"):reject("INVALID_CANONRY_AGENT_JOURNEY_FORMAT")
        lexical_check(text)
        tree=json.loads(text,object_pairs_hook=pairs,parse_int=lambda token:Decimal(token) if token=="-0" else int(token),parse_float=Decimal,parse_constant=lambda _:reject("INVALID_CANONRY_AGENT_JOURNEY_FORMAT"))
        stack=[tree]
        while stack:
            value=stack.pop()
            if type(value) is dict:
                for k,v in value.items():scalar(k,256);stack.append(v)
            elif type(value) is list:stack.extend(value)
            elif type(value) is str:scalar(value,MAX_NATIVE)
            elif type(value) is Decimal and not value.is_finite():reject("INVALID_CANONRY_AGENT_JOURNEY_FORMAT")
        return object_(tree)
    except Problem:raise
    except (ValueError,UnicodeError,OverflowError,RecursionError,DecimalException,MemoryError):reject("INVALID_CANONRY_AGENT_JOURNEY_FORMAT")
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
    if type(origin) is not str or not origin.startswith("https://") or not host_ok(origin[8:]):reject("INVALID_CANONRY_AGENT_JOURNEY_SCOPE")
    return origin

# Pinned narrow direct simple single-source user-fetch detail profile.
SAFE_ID=re.compile(r"[A-Za-z0-9._:-]{1,128}",re.ASCII)
SAFE_VERSION=re.compile(r"[A-Za-z0-9._:+-]{1,128}",re.ASCII)
SAFE_SEGMENT=re.compile(r"[a-z]{1,16}(?:-[a-z]{1,16}){0,2}",re.ASCII)
SOURCE_TYPES=("cloud-run","wordpress","cloudflare","vercel","generic-log")
TRUST=("verified","likely_real","unknown")
REASON_ORDER=("scanner-path","scanner-burst","unusual-user-agent","ip-in-published-list","ip-outside-published-list","no-ip","no-published-list","documented-user-agent")
IP_REASONS=("ip-in-published-list","ip-outside-published-list","no-ip","no-published-list")
FAKE_REASONS=("scanner-path","scanner-burst","unusual-user-agent")
PUBLISHER="https://openai.com/chatgpt-user.json"
AGENT="openai-chatgpt-user"
SCOPE="INVALID_CANONRY_AGENT_JOURNEY_SCOPE"
REPORT="INVALID_CANONRY_AGENT_JOURNEY_REPORT"
FORMAT="INVALID_CANONRY_AGENT_JOURNEY_FORMAT"
LIMIT="CANONRY_AGENT_JOURNEY_FILE_LIMIT"
def int_between(value,lo,hi):
    return type(value) is int and lo<=value<=hi

def exact(v,keys,code=REPORT):
    if type(v) is not dict or set(v)!=set(keys.split()):reject(code)
    return v

def milliseconds(value):
    if type(value) is not str or not re.fullmatch(r"[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}\.[0-9]{3}Z",value,re.ASCII):reject()
    try:
        at=dt.datetime.fromisoformat(value[:-1]+"+00:00")
        if at.year<1970:reject()
        return at
    except (ValueError,OverflowError):reject()

def fixed6(at):
    return at.isoformat(timespec="microseconds").replace("+00:00","Z")

def safe_id(value):
    return type(value) is str and SAFE_ID.fullmatch(value) is not None

def safe_public_path(value):
    # This lexical subset is intentionally narrow, not proof that an allowed
    # value is nonsensitive. Only use owner-approved public paths.
    if type(value) is not str or not 1<=len(value)<=512 or not value.startswith("/") or "//" in value:return False
    if value=="/":return True
    segments=value[1:].split("/")
    if segments[-1]=="":segments.pop()
    if not 1<=len(segments)<=16:return False
    return all(1<=len(s)<=32 and SAFE_SEGMENT.fullmatch(s) is not None
               and re.fullmatch(r"[a-f]{8,}",s.replace("-",""),re.ASCII) is None
               and not any(word in DENIED_SEGMENTS for word in s.split("-")) for s in segments)

def token(value):
    data=value.encode("utf-8","strict")
    return b"V"+str(len(data)).encode("ascii")+b":"+data

def label_hash(*values):
    return digest(b"".join(token(v) for v in values))

def manifest_sha(value):
    if value is None:return None
    m=exact(value,"id source version")
    source=m["source"];version=m["version"];label=m["id"]
    if source!=PUBLISHER or type(version) is not str or not SAFE_VERSION.fullmatch(version):reject()
    prefix=source+"#"+version+"#sha256:"
    if type(label) is not str or len(label)>256 or not label.startswith(prefix) or re.fullmatch(r"[0-9a-f]{64}",label[len(prefix):],re.ASCII) is None:reject()
    # Only the native reported label's structured grammar is checked. No
    # publisher request, IP range data or verification of actual membership.
    return label_hash("canonry-agent-journey-manifest-label-v1",label,source,version)

def trust_labels(event):
    status=event["verificationStatus"];trust=event["trust"];reasons=event["trustReasons"]
    if status not in ("verified","claimed_unverified") or trust not in TRUST or type(reasons) is not list or not 1<=len(reasons)<=len(REASON_ORDER):reject()
    if any(type(r) is not str or r not in REASON_ORDER for r in reasons):reject()
    if reasons!=[r for r in REASON_ORDER if r in reasons]:reject()
    if sum(r in reasons for r in IP_REASONS)!=1 or ("documented-user-agent" in reasons and "unusual-user-agent" in reasons):reject()
    verified="ip-in-published-list" in reasons
    if status!=("verified" if verified else "claimed_unverified"):reject()
    if verified:expected="verified"
    elif any(r in reasons for r in FAKE_REASONS):reject()
    elif "documented-user-agent" in reasons and ("no-ip" in reasons or "no-published-list" in reasons):expected="likely_real"
    else:expected="unknown"
    if trust!=expected:reject()
    return status,trust,reasons

def limitations(value):
    for line in arr(value,100):scalar(line,4096)

def lexical_count(node,depth=0):
    if type(node) is dict:
        if depth>=6:reject(FORMAT)
        return 2+len(node)+sum(lexical_count(v,depth+1) for v in node.values())
    if type(node) is list:
        if depth>=6:reject(FORMAT)
        return 2+sum(lexical_count(v,depth+1) for v in node)
    return 1

def normalize(raw,project_origin,project_name,source_id,native_release):
    origin=canonical_origin(project_origin);hostname=origin[8:]
    if not safe_id(project_name) or not safe_id(source_id):reject(SCOPE)
    if native_release!="v7.200.0":reject(FORMAT)
    root=exact(native_tree(raw),"scope windowStart windowEnd properties coverage journey totalEvents limit offset events",SCOPE)
    start=milliseconds(root["windowStart"]);end=milliseconds(root["windowEnd"])
    if not 0<(end-start).total_seconds()<=604800:reject(SCOPE)
    scope=exact(root["scope"],"project sourceId agentId trust targetKey mode planRevision attribution unavailableDimensions",SCOPE)
    if scope!={"project":project_name,"sourceId":source_id,"agentId":AGENT,"trust":None,"targetKey":None,"mode":"simple","planRevision":None,"attribution":"project","unavailableDimensions":["market","query","query-class","model","task"]} or root["properties"]!=[]:reject(SCOPE)
    coverage=exact(root["coverage"],"recordingEnabled retentionDays idleMinutes dailyEventLimit windowBounded cappedSourceDays likelyFakeRequests sources limitations",SCOPE)
    if (coverage["recordingEnabled"] is not True or coverage["windowBounded"] is not True
        or not int_between(coverage["retentionDays"],30,30) or not int_between(coverage["idleMinutes"],30,30)
        or not int_between(coverage["dailyEventLimit"],10000,10000) or coverage["cappedSourceDays"]!=[]
        or not int_between(coverage["likelyFakeRequests"],0,1_000_000_000)):reject(SCOPE)
    limitations(coverage["limitations"])
    seen_sources=set();matches=0
    for src in arr(coverage["sources"],100):
        src=exact(src,"sourceId sourceType label limitations",SCOPE)
        if not safe_id(src["sourceId"]) or src["sourceId"] in seen_sources or src["sourceType"] not in SOURCE_TYPES:reject(SCOPE)
        seen_sources.add(src["sourceId"]);scalar(src["label"],256);limitations(src["limitations"])
        if src["sourceId"]==source_id:
            if src["sourceType"]!="generic-log":reject(SCOPE)
            matches+=1
    if matches!=1:reject(SCOPE)
    journey=exact(root["journey"],"id sourceId agentId operator product correlationBasis correlation startedAt endedAt firstHost firstPath lastPath requestCount errorCount trustLevels targetKeys",SCOPE)
    if (journey["sourceId"]!=source_id or journey["agentId"]!=AGENT or journey["operator"]!="OpenAI"
        or journey["product"]!="ChatGPT-User" or journey["correlationBasis"]!="ip-ua" or journey["correlation"]!="inferred"
        or journey["targetKeys"]!=[] or journey["firstHost"]!=hostname or not safe_id(journey["id"])):reject(SCOPE)
    events=arr(root["events"],100)
    if (not int_between(root["totalEvents"],1,100) or not int_between(journey["requestCount"],1,100)
        or root["totalEvents"]!=len(events) or journey["requestCount"]!=len(events)
        or not int_between(root["limit"],1,200) or len(events)>root["limit"] or not int_between(root["offset"],0,0)
        or not int_between(journey["errorCount"],0,100)):reject(SCOPE)
    rows=[];seen_ids=set();previous=None
    for ordinal,e in enumerate(events,1):
        try:
            e=exact(e,"id ts host path method status latencyMs verificationStatus verificationManifest trust trustReasons targetKey attribution")
            if not safe_id(e["id"]) or e["id"] in seen_ids:reject()
            seen_ids.add(e["id"])
            at=milliseconds(e["ts"])
            if not start<=at<=end or (previous is not None and not 0<(at-previous).total_seconds()<1800):reject()
            previous=at
            if e["host"]!=hostname or e["targetKey"] is not None or e["attribution"]!="not-configured":reject(SCOPE)
            if e["method"]!="GET" or not safe_public_path(e["path"]) or not int_between(e["status"],100,599):reject()
            latency=e["latencyMs"]
            if latency is not None and (type(latency) not in (int,Decimal) or not 0<=latency<=1_000_000_000):reject()
            verification,trust,reasons=trust_labels(e)
            rows.append({"ordinal":ordinal,"observedAt":fixed6(at),"pathSha256":digest(e["path"]),
                         "reportedMethod":"GET","reportedStatus":e["status"],"reportedVerificationStatus":verification,
                         "reportedTrust":trust,"reportedTrustReasons":reasons,"verificationManifestSha256":manifest_sha(e["verificationManifest"])})
        except Problem as ex:raise Problem(ex.code,ordinal if ex.code in (REPORT,FORMAT) else None) from None
    if (journey["id"]!=events[0]["id"] or journey["startedAt"]!=events[0]["ts"] or journey["endedAt"]!=events[-1]["ts"]
        or journey["firstPath"]!=events[0]["path"] or journey["lastPath"]!=events[-1]["path"]
        or journey["trustLevels"]!=[t for t in TRUST if any(r["reportedTrust"]==t for r in rows)]
        or journey["errorCount"]!=sum(400<=r["reportedStatus"]<=599 for r in rows)):reject()
    masked={"schema":"canonry-agent-journey-owner-file-v1","adapterRevision":"canonry-agent-journey-offline-v1",
            "nativeFileSha256":digest(raw),"nativeFileBytes":len(raw),"nativeRelease":native_release,
            "expectedOriginSha256":digest(origin),"declaredSourceSha256":label_hash("canonry-agent-journey-source-label-v1",source_id),
            "reportedAgentId":AGENT,"reportedSourceType":"generic-log","windowStart":fixed6(start),"windowEnd":fixed6(end),
            "reportedCorrelationBasis":"ip-ua","reportedCorrelation":"inferred","reportedStartedAt":rows[0]["observedAt"],
            "reportedEndedAt":rows[-1]["observedAt"],"reportedEventCount":len(rows),"reportedErrorCount":journey["errorCount"],"rows":rows}
    if lexical_count(masked)>MAX_TOKENS:reject(LIMIT)
    output=json.dumps(masked,ensure_ascii=True,separators=(",",":"),sort_keys=False,allow_nan=False).encode("ascii")
    if not 1120<=len(output)<=MAX_FILE:reject(LIMIT)
    return output
class ArgParser(argparse.ArgumentParser):
    def error(self,message):reject("INVALID_CANONRY_AGENT_JOURNEY_FORMAT")
def main(argv=None):
    try:
        p=ArgParser(description="Mask an already-held native Canonry agent journey report without network access")
        p.add_argument("--input",required=True);p.add_argument("--output",required=True);p.add_argument("--project-origin",required=True)
        p.add_argument("--project-name",required=True);p.add_argument("--source-id",required=True);p.add_argument("--native-release",required=True)
        p.add_argument("--overwrite",action="store_true",help="explicitly replace a distinct existing regular output file")
        a=p.parse_args(argv)
        flags=getattr(os,"O_NOFOLLOW",0)|getattr(os,"O_NONBLOCK",0)
        if os.path.islink(a.input) or os.path.islink(a.output):reject("INVALID_CANONRY_AGENT_JOURNEY_FORMAT")
        fd=os.open(a.input,os.O_RDONLY|flags)
        with os.fdopen(fd,"rb") as f:
            src=os.fstat(f.fileno())
            if not stat.S_ISREG(src.st_mode):reject("INVALID_CANONRY_AGENT_JOURNEY_FORMAT")
            if src.st_size>MAX_NATIVE:reject("CANONRY_AGENT_JOURNEY_FILE_LIMIT")
            raw=f.read(MAX_NATIVE+1)
        masked=normalize(raw,a.project_origin,a.project_name,a.source_id,a.native_release)
        if os.path.lexists(a.output):
            dest=os.stat(a.output,follow_symlinks=False)
            if not stat.S_ISREG(dest.st_mode) or (dest.st_dev,dest.st_ino)==(src.st_dev,src.st_ino) or not a.overwrite:reject("INVALID_CANONRY_AGENT_JOURNEY_FORMAT")
        destfd=os.open(a.output,os.O_WRONLY|os.O_CREAT|flags|(0 if a.overwrite else os.O_EXCL),0o600)
        with os.fdopen(destfd,"wb") as out:
            dest=os.fstat(out.fileno())
            if not stat.S_ISREG(dest.st_mode) or (dest.st_dev,dest.st_ino)==(src.st_dev,src.st_ino):reject("INVALID_CANONRY_AGENT_JOURNEY_FORMAT")
            os.ftruncate(out.fileno(),0)
            out.write(masked)
        return 0
    except Problem as e:
        print(str(e),file=__import__("sys").stderr);return 2
    except (OSError,ValueError,UnicodeError,OverflowError,RecursionError,DecimalException,MemoryError):
        print("INVALID_CANONRY_AGENT_JOURNEY_FORMAT",file=__import__("sys").stderr);return 2
if __name__=="__main__":
    raise SystemExit(main())
