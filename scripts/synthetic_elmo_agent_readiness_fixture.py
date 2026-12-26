"""Explicit test-only Elmo V055 fixture derivatives; never native owner input or capture.
Only the sealed synthetic producer report's auditedAt lexeme may be changed.
The original pinned producer bytes remain available unchanged for the stale vector.
"""
import datetime as dt
import hashlib
import json
from pathlib import Path
from normalize_saved_elmo_agent_readiness import normalize

ROOT=Path(__file__).resolve().parents[1]/"adops-api"/"src"/"test"/"resources"/"elmo-v0.8.2"
SEALED={
    "warn":(14109,"2f3b1320a23efd2d7ceff96a19b17d06d5466f9a1eb3b4e74b17ea38f536193e"),
    "fail":(14109,"cce980e925e8cf0a0cf8556a341b49f9b97e2bc9d2668299dc0bd2b90de742f7"),
    "pass":(13649,"cfefc1f474a352296e0b5a07d0d0d462e8a2b34eb4e9580fad75ab5e853b9c94"),
    "not_checked":(11858,"c862658a97c902b5c53f94ca1aff7e536fb01fd870dff1147cbf9529213a8752"),
}
ORIGINAL="2026-01-02T11:00:00.000Z"
def sha(raw):
    return hashlib.sha256(raw).hexdigest()

def sealed_native(variant):
    if type(variant) is not str or variant not in SEALED:raise ValueError("Invalid synthetic fixture variant")
    raw=(ROOT/f"synthetic-agent-readiness-{variant}.json").read_bytes()
    if (len(raw),sha(raw))!=SEALED[variant] or json.loads(raw)["auditedAt"]!=ORIGINAL:
        raise ValueError("Unexpected sealed synthetic fixture bytes")
    return raw

def shifted_native(variant, anchor):
    # Explicit test date, not a local clock override, report regeneration or actual producer output.
    if (type(anchor) is not dt.datetime or anchor.tzinfo is None or anchor.utcoffset()!=dt.timedelta(0)
        or anchor.year<1970 or anchor.microsecond%1000):
        raise ValueError("Synthetic fixture anchor must be explicit UTC milliseconds")
    raw=sealed_native(variant)
    before=ORIGINAL.encode("ascii")
    after=anchor.isoformat(timespec="milliseconds").replace("+00:00","Z").encode("ascii")
    if raw.count(before)!=1:raise ValueError("Unexpected sealed timestamp occurrence")
    # Keep every other byte unchanged, including producer's formatting and all report labels.
    shifted=raw.replace(before,after,1)
    if len(shifted)!=len(raw):raise ValueError("Unexpected synthetic timestamp size")
    return shifted

def masked_fixture(variant, anchor=None):
    if variant=="stale":
        if anchor is not None:raise ValueError("Sealed stale fixture must not be shifted")
        native=sealed_native("warn")
    else:
        native=shifted_native(variant,anchor)
    return normalize(native,"https://example.com","v0.8.2")
