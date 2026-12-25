"""V053 test-only synthetic derivative helper. Never accepts owner/native input or captures traffic.

Only the exact V052 sealed pinned producer fixture is read. The stale variant returns
its original bytes; positive is explicitly timestamp-shifted synthetic, not upstream
producer output or a real observation. Empty/boundary/zero are additional labelled
synthetic alterations. All normalization uses the existing offline V052 adapter.
"""
from datetime import datetime,timedelta,timezone
from pathlib import Path
import hashlib
import json
import normalize_saved_canonry_traffic_events as adapter

FIXTURE=Path(__file__).resolve().parents[1]/"adops-api/src/test/resources/canonry-v7.200.0/synthetic-traffic-events.json"
SEALED_SHA="7ca2fdfd284d4adafaaf6fa6e7a07cf6beabd13bf8f1a6f8f511e1ee4c5868c3"
STALE_MASKED_SHA="9cda0898d07febd5968062230b876d6d644441f70dcec7758d1727f9b6a406bf"
ORIGIN="https://example.com";SOURCE="synthetic-source";RELEASE="v7.200.0"
def sha(raw):return hashlib.sha256(raw).hexdigest()
def sealed_fixture():
    raw=FIXTURE.read_bytes()
    if len(raw)!=2433 or sha(raw)!=SEALED_SHA:raise ValueError("Synthetic Canonry fixture seal mismatch")
    return raw

def native_fixture(variant,anchor=None):
    sealed=sealed_fixture()
    if variant=="stale":
        if anchor is not None:raise ValueError("Stale fixture must remain the sealed original")
        return sealed
    if variant not in ("positive","empty","boundary","zero"):
        raise ValueError("Unknown synthetic fixture variant")
    # Explicit caller-supplied UTC whole hour. Browser tests pick a completed hour
    # relative to the real clock, with no fake time or adapter-side freshness cutoff.
    if not isinstance(anchor,datetime) or anchor.tzinfo is None or anchor.utcoffset()!=timedelta(0) or anchor.minute or anchor.second or anchor.microsecond:
        raise ValueError("Synthetic anchor must be an explicit UTC full hour")
    anchor=anchor.astimezone(timezone.utc)
    if anchor<datetime(1970,1,1,1,tzinfo=timezone.utc) or anchor>=datetime(9999,12,31,23,tzinfo=timezone.utc):
        raise ValueError("Synthetic anchor outside bounded calendar")
    native=json.loads(sealed)
    old=datetime.fromisoformat(native["windowStart"].replace("Z","+00:00"))
    delta=anchor-old
    def shift(value):
        at=datetime.fromisoformat(value.replace("Z","+00:00"))+delta
        return at.isoformat(timespec="milliseconds").replace("+00:00","Z")
    native["windowStart"]=shift(native["windowStart"]);native["windowEnd"]=shift(native["windowEnd"])
    for row in native["events"]:row["tsHour"]=shift(row["tsHour"])
    # Shift the exact synthetic producer's known related telemetry timestamps too.
    # This telemetry remains ignored by the actual V052 adapter and evaluator.
    series=native["series"]
    for k in ("coverageStart","recordedThrough","aiReferralCountingChangedAt","aiUserFetchCountingChangedAt"):
        if series[k] is not None:series[k]=shift(series[k])
    for point in series["points"]:point["bucket"]=shift(point["bucket"])
    series["partialBuckets"]=[shift(v) for v in series["partialBuckets"]]
    if variant=="empty":
        # Explicit test-only loss of one reported manifest attribution; reported
        # row stays positive-hits, historically verified label but ineligible.
        row=native["events"][1]
        row["verificationManifests"]=row["verificationManifests"][:1]
        row["verificationUnattributedHits"]=3
    elif variant=="boundary":
        # Explicit test-only two-hour window, positive row in its second hour.
        # Used to disprove freshness substitution by last retained row/end.
        native["windowStart"]=(anchor-timedelta(hours=1)).isoformat(timespec="milliseconds").replace("+00:00","Z")
    elif variant=="zero":
        # Explicit empty page variant; unrelated producer telemetry is ignored.
        native["events"]=[];native["eventRows"]["returned"]=native["eventRows"]["total"]=0
    return json.dumps(native,separators=(",",":"),ensure_ascii=True).encode("ascii")+b"\n"

def masked_fixture(variant,anchor=None):
    raw=native_fixture(variant,anchor)
    result=adapter.normalize(raw,ORIGIN,SOURCE,RELEASE)
    if variant=="stale" and (len(result)!=1251 or sha(result)!=STALE_MASKED_SHA):
        raise ValueError("Synthetic Canonry masked seal mismatch")
    return result
