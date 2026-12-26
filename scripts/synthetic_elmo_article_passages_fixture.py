"""Explicit test-only Elmo V057 fixture derivatives; never native owner input or capture.
Only the sealed synthetic producer report's auditedAt lexeme may be changed.
The original pinned producer bytes remain available unchanged for the stale vector.
"""
import datetime as dt
import hashlib
import json
from pathlib import Path
from normalize_saved_elmo_article_passages import normalize

ROOT=Path(__file__).resolve().parents[1]/"adops-api"/"src"/"test"/"resources"/"elmo-v0.8.2"
SEALED={
    "warn":(14505,"2c007c22abdc6c435c6125cff597389917ea6164a95f6142fd5f256442653d49"),
    "fail":(14541,"c261e3c3bc23038e3b982202b0f2b4fa8ba7a178e86742209f6029eac12b597d"),
    "pass":(14196,"8d61abe6d62ca18c66e69c72a3ba791a5bb503d78e4f2d8fbc3224a3b39b737e"),
    "not_checked":(13903,"52b5cd41a59fb3ccb06e5d19df3e0a28c8a5d454c0047e9cb16b8337625c3fb6"),
}
ORIGINAL="2026-01-02T11:00:00.000Z"
def sha(raw):
    return hashlib.sha256(raw).hexdigest()

def sealed_native(variant):
    if type(variant) is not str or variant not in SEALED:raise ValueError("Invalid synthetic fixture variant")
    raw=(ROOT/f"synthetic-article-passages-{variant}.json").read_bytes()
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
