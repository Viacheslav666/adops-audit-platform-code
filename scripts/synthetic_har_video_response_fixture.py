"""Explicit test-only derivatives of exact sealed V059 synthetic native Writer fixtures.

Never a fresh capture, owner input, producer output, or arbitrary masked-time rewrite.
The caller supplies an explicit UTC millisecond anchor (original document start).
"""
import datetime as dt
import hashlib
import json
import re
from pathlib import Path
from normalize_saved_har_video_response import normalize

ROOT=Path(__file__).resolve().parents[1]/"adops-api"/"src"/"test"/"resources"/"har"/"devtools-ea72e560"
ORIGIN="https://example.com"
ORIGINAL=dt.datetime(2026,1,1,tzinfo=dt.timezone.utc)
SEALED={
    "positive":("synthetic-video-writer-output",30661,"e8c30809a6fefdad99532b1f1ad50c360d2624c2f9621ea3b6ab10186529f9e4",23,4629,"fe345cc1e59b46ada3dbc7d3f5db3074b76f6861fd31a19707f94b8549683376"),
    "ordinary":("synthetic-video-ordinary-writer-output",3011,"0da5d3c2ba068f12e688dd806baededd57e44f666bb9c0d1dd8089a155c6453d",2,3533,"44736c833d89aaf93a3398f4efbe57bd7a01bb8a95834990ab3547c23ce1695b"),
}
INVENTORY=(1773,"4d0ddec32fb2941d28fd5280474a66600b100bb870a713cc959ff73e891074b6")
NATIVE_TIME=re.compile(rb'("startedDateTime"\s*:\s*")([0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}\.[0-9]{3}Z)(")')
ABSOLUTE_TIME=re.compile(rb'[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}\.[0-9]{3}Z')
def sha(raw):return hashlib.sha256(raw).hexdigest()
def _variant(variant):
    if type(variant) is not str or variant not in SEALED:raise ValueError("Invalid synthetic fixture variant")
    return SEALED[variant]

def sealed_native(variant):
    stem,size,digest,entries,_,_=_variant(variant)
    raw=(ROOT/(stem+".har.json")).read_bytes()
    if (len(raw),sha(raw))!=(size,digest):raise ValueError("Unexpected sealed synthetic native bytes")
    log=json.loads(raw)["log"]
    if len(log["pages"])!=1 or len(log["entries"])!=entries:raise ValueError("Unexpected sealed synthetic structure")
    return raw

def sealed_inventory():
    raw=(ROOT/"synthetic-video-targets.json").read_bytes()
    if (len(raw),sha(raw))!=INVENTORY:raise ValueError("Unexpected sealed synthetic inventory bytes")
    return raw

def _anchor(anchor):
    if (type(anchor) is not dt.datetime or anchor.tzinfo is None or anchor.utcoffset()!=dt.timedelta(0)
        or anchor.year<1970 or anchor.microsecond%1000):
        raise ValueError("Synthetic fixture anchor must be explicit UTC milliseconds")
    return anchor.astimezone(dt.timezone.utc)

def _at(value):return dt.datetime.fromisoformat(value.replace("Z","+00:00"))
def _lex(at,millis=True):return at.isoformat(timespec="milliseconds" if millis else "microseconds").replace("+00:00","Z")
def _shift(value,delta,millis=True):
    try:shifted=_at(value)+delta
    except (ValueError,OverflowError):raise ValueError("Synthetic fixture timestamp out of supported range") from None
    if shifted.year<1970:raise ValueError("Synthetic fixture timestamp out of supported range")
    return _lex(shifted,millis)

def _native_objects(tree):
    return tree["log"]["pages"]+tree["log"]["entries"]

def shifted_native(variant,anchor):
    anchor=_anchor(anchor);raw=sealed_native(variant);delta=anchor-ORIGINAL
    # Datetime arithmetic uses an exact integer millisecond delta, never float seconds.
    before=json.loads(raw);old_times=[x["startedDateTime"] for x in _native_objects(before)]
    if not any(x["_resourceType"]=="document" and _at(x["startedDateTime"])==ORIGINAL for x in before["log"]["entries"]):
        raise ValueError("Unexpected sealed document anchor")
    matches=[m.group(2).decode("ascii") for m in NATIVE_TIME.finditer(raw)]
    if matches!=old_times or len(ABSOLUTE_TIME.findall(raw))!=len(old_times):
        raise ValueError("Unexpected sealed absolute time fields")
    # Replace only the named lexemes, keeping every other original producer byte,
    # including relative durations, original group IDs and native fields.
    shifted=NATIVE_TIME.sub(lambda m:m.group(1)+_shift(m.group(2).decode("ascii"),delta).encode("ascii")+m.group(3),raw)
    after=json.loads(shifted);new_times=[x["startedDateTime"] for x in _native_objects(after)]
    if len(shifted)!=len(raw) or new_times!=[_shift(v,delta) for v in old_times]:
        raise ValueError("Unexpected synthetic time shift")
    if NATIVE_TIME.sub(lambda m:m.group(1)+_shift(m.group(2).decode("ascii"),-delta).encode("ascii")+m.group(3),shifted)!=raw:
        raise ValueError("Synthetic reverse byte mismatch")
    # Also independently verify each typed value and deep equality after stripping
    # only these known absolute timestamps, no other property or structure.
    for original,derivative in zip(_native_objects(before),_native_objects(after),strict=True):
        if _at(derivative.pop("startedDateTime"))-_at(original.pop("startedDateTime"))!=delta:
            raise ValueError("Synthetic timestamp delta mismatch")
    if before!=after:raise ValueError("Unexpected synthetic native structure change")
    return shifted

def masked_fixture(variant,anchor=None):
    if variant=="stale":
        if anchor is not None:raise ValueError("Sealed stale fixture must not be shifted")
        name="positive";native=sealed_native(name);delta=dt.timedelta(0)
    else:
        name=variant;delta=_anchor(anchor)-ORIGINAL;native=shifted_native(name,anchor)
    stem,_,_,_,size,digest=_variant(name)
    inventory=sealed_inventory()
    # Actual V059 adapter consumes the timestamp-shifted native bytes and exact
    # unchanged declaration; raw native and manifest are never uploaded.
    masked=normalize(native,inventory,ORIGIN)
    sealed=(ROOT/(stem+".masked.json")).read_bytes()
    if (len(sealed),sha(sealed))!=(size,digest):raise ValueError("Unexpected sealed synthetic masked bytes")
    if variant=="stale" and masked!=sealed:raise ValueError("Unexpected sealed output")
    expected=json.loads(sealed);expected["nativeFileSha256"]=sha(native);expected["nativeFileBytes"]=len(native)
    for k in ("pageStartedAt","documentStartedAt"):expected[k]=_shift(expected[k],delta,False)
    for row in expected["rows"]:row["startedAt"]=_shift(row["startedAt"],delta,False)
    if json.loads(masked)!=expected or (len(inventory),sha(inventory))!=INVENTORY:
        raise ValueError("Unexpected synthetic masked derivative or inventory change")
    # Only the actual adapter's canonical bytes are returned, never a hand-edited mask.
    return masked

if __name__=="__main__":
    # Explicit fixture-only CLI for the local integration harness. No arbitrary
    # input, output path, project scope, clock or native bytes are accepted.
    import argparse
    import sys
    p=argparse.ArgumentParser(description="Emit only a verified masked synthetic test fixture")
    p.add_argument("--synthetic-test-only",required=True,action="store_true")
    p.add_argument("--variant",choices=("stale","positive","ordinary"),required=True)
    p.add_argument("--anchor",help="explicit new document start, YYYY-MM-DDTHH:mm:ss.SSSZ")
    args=p.parse_args()
    try:
        if args.anchor is not None and not re.fullmatch(r"[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}\.[0-9]{3}Z",args.anchor):
            raise ValueError("Invalid synthetic anchor")
        anchor=None if args.anchor is None else _at(args.anchor)
        sys.stdout.buffer.write(masked_fixture(args.variant,anchor))
    except (ValueError,OSError,OverflowError):
        print("INVALID_SYNTHETIC_HAR_VIDEO_FIXTURE",file=sys.stderr)
        raise SystemExit(2)
