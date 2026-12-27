"""Explicit test-only derivatives of exact sealed V063 synthetic native Canonry detail fixtures.

Never a fresh capture, owner input, producer output, or arbitrary masked-time rewrite.
The caller supplies an explicit UTC millisecond anchor (original declared window start).
"""
import datetime as dt
import hashlib
import json
import re
from pathlib import Path
from normalize_saved_canonry_agent_journey import normalize

ROOT=Path(__file__).resolve().parents[1]/"adops-api"/"src"/"test"/"resources"/"canonry-v7.200.0"
ORIGIN="https://example.com"
PROJECT="synthetic-project"
SOURCE="synthetic-source"
RELEASE="v7.200.0"
ORIGINAL=dt.datetime(2026,1,2,10,tzinfo=dt.timezone.utc)
SEALED={
    "positive": [
        "synthetic-agent-journey-positive",
        4873,
        "3cbbcc7964140446cc7ff3830bf380235d51b274813fcf00f49b8e2539f4e3d9",
        4,
        2463,
        "2a1386e35fac80527e0d1c978c766656598b2bbb788b5b1105ab55b0da42841f"
    ],
    "ordinary": [
        "synthetic-agent-journey-ordinary",
        4340,
        "c47ecec0115802afed68a45ed488ee01ba635affe040b3d3accde0f91bf514be",
        3,
        2047,
        "8056fc9e0c1aa8ce2d102def78cf39ab49f261391d56d38f0faa9f708852c6e8"
    ],
    "mixed": [
        "synthetic-agent-journey-mixed",
        4265,
        "725ad6750bdb3726cba5df81b14b37bc981555b3437ececade795d2ea6208ca2",
        4,
        2257,
        "6cecf2a02e6d986466c52c19bf54e96b2405f88e8d9218f64496afecad381496"
    ]
}
NATIVE_TIME=re.compile(rb'("(windowStart|windowEnd|startedAt|endedAt|ts)"\s*:\s*")([0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}\.[0-9]{3}Z)(")')
def sha(raw):return hashlib.sha256(raw).hexdigest()
def _variant(variant):
    if type(variant) is not str or variant not in SEALED:raise ValueError("Invalid synthetic fixture variant")
    return SEALED[variant]

def sealed_native(variant):
    stem,size,digest,entries,_,_=_variant(variant)
    raw=(ROOT/(stem+".json")).read_bytes()
    if (len(raw),sha(raw))!=(size,digest):raise ValueError("Unexpected sealed synthetic native bytes")
    report=json.loads(raw)
    if len(report["events"])!=entries or report["totalEvents"]!=entries or _at(report["windowStart"])!=ORIGINAL:raise ValueError("Unexpected sealed synthetic structure")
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

def _native_fields(tree):
    return [(tree,"windowStart"),(tree,"windowEnd"),(tree["journey"],"startedAt"),(tree["journey"],"endedAt")]+[(event,"ts") for event in tree["events"]]

def shifted_native(variant,anchor):
    anchor=_anchor(anchor);raw=sealed_native(variant);delta=anchor-ORIGINAL
    before=json.loads(raw);old_fields=[(key,obj[key]) for obj,key in _native_fields(before)]
    matches=[(m.group(2).decode("ascii"),m.group(3).decode("ascii")) for m in NATIVE_TIME.finditer(raw)]
    if matches!=old_fields:raise ValueError("Unexpected sealed typed timestamp fields")
    def replace(m,d):return m.group(1)+_shift(m.group(3).decode("ascii"),d).encode("ascii")+m.group(4)
    # Replace only the named typed lexemes. Discarded limitation prose with sync
    # timestamps remains exactly unchanged; no global string substitution.
    shifted=NATIVE_TIME.sub(lambda m:replace(m,delta),raw)
    after=json.loads(shifted);new_fields=[(key,obj[key]) for obj,key in _native_fields(after)]
    if len(shifted)!=len(raw) or new_fields!=[(key,_shift(v,delta)) for key,v in old_fields]:
        raise ValueError("Unexpected synthetic time shift")
    if NATIVE_TIME.sub(lambda m:replace(m,-delta),shifted)!=raw:
        raise ValueError("Synthetic reverse byte mismatch")
    # Independent deep equality after stripping only known typed timestamps.
    for (original,key),(derivative,new_key) in zip(_native_fields(before),_native_fields(after),strict=True):
        if key!=new_key or _at(derivative.pop(key))-_at(original.pop(key))!=delta:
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
    # Only the actual V063 adapter consumes the synthetic typed-time derivative.
    # No owner native file, publisher range, provider request or clock override.
    masked=normalize(native,ORIGIN,PROJECT,SOURCE,RELEASE)
    sealed=(ROOT/(stem+".masked.json")).read_bytes()
    if (len(sealed),sha(sealed))!=(size,digest):raise ValueError("Unexpected sealed synthetic masked bytes")
    if variant=="stale" and masked!=sealed:raise ValueError("Unexpected sealed output")
    expected=json.loads(sealed);expected["nativeFileSha256"]=sha(native);expected["nativeFileBytes"]=len(native)
    for k in ("windowStart","windowEnd","reportedStartedAt","reportedEndedAt"):expected[k]=_shift(expected[k],delta,False)
    for row in expected["rows"]:row["observedAt"]=_shift(row["observedAt"],delta,False)
    if json.loads(masked)!=expected:
        raise ValueError("Unexpected synthetic masked derivative")
    return masked

if __name__=="__main__":
    # Explicit fixture-only CLI. No arbitrary input, output path, project scope,
    # clock or native bytes; emits only canonical masked bytes.
    import argparse
    import sys
    p=argparse.ArgumentParser(description="Emit only a verified masked synthetic test fixture")
    p.add_argument("--synthetic-test-only",required=True,action="store_true")
    p.add_argument("--variant",choices=("stale","positive","ordinary","mixed"),required=True)
    p.add_argument("--anchor",help="explicit new window start, YYYY-MM-DDTHH:mm:ss.SSSZ")
    args=p.parse_args()
    try:
        if args.anchor is not None and not re.fullmatch(r"[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}\.[0-9]{3}Z",args.anchor):
            raise ValueError("Invalid synthetic anchor")
        anchor=None if args.anchor is None else _at(args.anchor)
        sys.stdout.buffer.write(masked_fixture(args.variant,anchor))
    except (ValueError,OSError,OverflowError):
        print("INVALID_SYNTHETIC_CANONRY_AGENT_JOURNEY_FIXTURE",file=sys.stderr)
        raise SystemExit(2)
