"""Explicit test-only Elmo manifest synthetic derivatives. Never a real capture.

Positive retimes exactly the original sealed native auditedAt lexeme. Negative
variants are deliberately modified synthetic test inputs, NOT producer output.
Only the existing actual V061 offline adapter emits the returned masked bytes.
"""
import datetime as dt
import hashlib
import json
import re
from pathlib import Path
from normalize_saved_elmo_audit_manifest import normalize

ROOT=Path(__file__).resolve().parents[1]/"adops-api"/"src"/"test"/"resources"/"elmo-v0.8.2"
ORIGIN="https://example.com"
ORIGINAL="2026-01-02T11:00:00.000Z"
WARN="synthetic-agent-readiness-warn"
NOTCHECKED="synthetic-agent-readiness-not_checked"
SEALED={
    "synthetic-agent-readiness-fail":(14109,"cce980e925e8cf0a0cf8556a341b49f9b97e2bc9d2668299dc0bd2b90de742f7",4053,"33d6612cf1366e2bdde85ba62eb52e2a8902bda0175d7f40e90fcb1a938b0f86"),
    "synthetic-agent-readiness-not_checked":(11858,"c862658a97c902b5c53f94ca1aff7e536fb01fd870dff1147cbf9529213a8752",4144,"0b41eed59bb74d6236e84dd87252a1d7cd03d31623472200eb084d90e09c0758"),
    "synthetic-agent-readiness-pass":(13649,"cfefc1f474a352296e0b5a07d0d0d462e8a2b34eb4e9580fad75ab5e853b9c94",4053,"f58c08929ce3919d4a32f43be5627a56184d318bb2174167dab771e729a632ef"),
    WARN:(14109,"2f3b1320a23efd2d7ceff96a19b17d06d5466f9a1eb3b4e74b17ea38f536193e",4053,"d2dd74033ffa60e00d34290e0c1f008bf5c1d1f55c10ef7605d7dd29b8bccea1"),
    "synthetic-article-passages-fail":(14541,"c261e3c3bc23038e3b982202b0f2b4fa8ba7a178e86742209f6029eac12b597d",4136,"a4f8b20d4e309871bc503808ecaf200233ffc49ebf6037865dc9236c83f530e7"),
    "synthetic-article-passages-not_checked":(13903,"52b5cd41a59fb3ccb06e5d19df3e0a28c8a5d454c0047e9cb16b8337625c3fb6",4150,"de9102f5c9848bab932db21f71db52b69dfeed34da5644981aa165c4b2035396"),
    "synthetic-article-passages-pass":(14196,"8d61abe6d62ca18c66e69c72a3ba791a5bb503d78e4f2d8fbc3224a3b39b737e",4136,"18d0b1cffcd3f3b00a86a5f2793c8d060e81a5a89dde6d0b2437e1bec9c8e132"),
    "synthetic-article-passages-warn":(14505,"2c007c22abdc6c435c6125cff597389917ea6164a95f6142fd5f256442653d49",4136,"f477b6e4c03ce0a3e1834129891f9e88433cbb28f826440ff29d174c1932cf80"),
}
GROUPS=("reach","read","understand")
def sha(raw):return hashlib.sha256(raw).hexdigest()
def _seal(stem):
    if type(stem) is not str or stem not in SEALED:raise ValueError("Invalid synthetic fixture name")
    return SEALED[stem]
def sealed_native(stem=WARN):
    size,digest,_,_=_seal(stem)
    raw=(ROOT/(stem+".json")).read_bytes()
    if (len(raw),sha(raw))!=(size,digest) or json.loads(raw)["auditedAt"]!=ORIGINAL:
        raise ValueError("Unexpected sealed synthetic native bytes")
    return raw
def sealed_mask(stem=WARN):
    _,_,size,digest=_seal(stem)
    raw=(ROOT/(stem+".audit-manifest.masked.json")).read_bytes()
    if (len(raw),sha(raw))!=(size,digest):raise ValueError("Unexpected sealed synthetic mask")
    return raw
def _anchor(anchor):
    if (type(anchor) is not dt.datetime or anchor.tzinfo is None or anchor.utcoffset()!=dt.timedelta(0)
        or anchor.year<1970 or anchor.microsecond%1000):
        raise ValueError("Synthetic fixture anchor must be explicit UTC milliseconds")
    return anchor.astimezone(dt.timezone.utc)
def _time(anchor,micros=False):return _anchor(anchor).isoformat(timespec="microseconds" if micros else "milliseconds").replace("+00:00","Z")
def _shift_sealed_native(stem,anchor):
    if stem not in (WARN,NOTCHECKED):raise ValueError("Invalid fixed retimed synthetic fixture")
    raw=sealed_native(stem);before=ORIGINAL.encode("ascii");after=_time(anchor).encode("ascii")
    if raw.count(before)!=1:raise ValueError("Unexpected sealed auditedAt occurrence")
    shifted=raw.replace(before,after,1)
    if len(shifted)!=len(raw) or shifted.replace(after,before,1)!=raw:raise ValueError("Unexpected synthetic timestamp shift")
    old,new=json.loads(raw),json.loads(shifted)
    if old.pop("auditedAt")!=ORIGINAL or new.pop("auditedAt")!=_time(anchor) or old!=new:
        raise ValueError("Unexpected synthetic native structure change")
    return shifted
def shifted_native(anchor):return _shift_sealed_native(WARN,anchor)
def retimed_native_notchecked(anchor):
    # Fixed previously sealed unavailable synthetic report; timestamp-only derivative, never new producer output.
    shifted=_shift_sealed_native(NOTCHECKED,anchor)
    old=json.loads(sealed_mask(NOTCHECKED))["checks"]
    if len(old)!=39 or old[23]!={"ordinal":24,"checkId":"sitemap-lastmod","group":"read","reportedStatus":"warn"} or old[30]!={"ordinal":31,"checkId":"content-freshness","group":"understand","reportedStatus":"not_checked"} or any(r["reportedStatus"]!="not_checked" for r in old if r["group"]=="understand"):
        raise ValueError("Unexpected sealed unavailable observation")
    return shifted
def _summary(checks):
    return {key:sum(c["status"]==status for c in checks) for key,status in
            (("pass","pass"),("warn","warn"),("fail","fail"),("notChecked","not_checked"))}
def zero_group_native(group,anchor):
    if group not in GROUPS:raise ValueError("Invalid synthetic zero-group variant")
    # Retimed actual sealed native input first, then deliberate synthetic mutation.
    # This is not producer output or evidence of skipped actual execution.
    shifted=shifted_native(anchor);before=json.loads(shifted);after=json.loads(shifted)
    site=after["sites"][0];checks=site["checks"]
    for row in checks:
        if row["group"]==group:row["status"]="not_checked"
    site["summary"]=_summary(checks)
    # Verify exact original matrix/other group statuses and all unrelated native
    # values; raw score/prose/issue fields remain unaltered and ignored by adapter.
    if len(checks)!=39 or len(before["sites"][0]["checks"])!=39:raise ValueError("Unexpected synthetic matrix")
    if site["summary"]!=_summary(checks):raise ValueError("Unexpected synthetic summary")
    for a,b in zip(before["sites"][0]["checks"],checks,strict=True):
        expected="not_checked" if a["group"]==group else a["status"]
        if b["status"]!=expected:raise ValueError("Unexpected synthetic status")
        a.pop("status");b.pop("status")
    before["sites"][0].pop("summary");after["sites"][0].pop("summary")
    if before!=after:raise ValueError("Unexpected unrelated synthetic mutation")
    # Repeat the explicit mutation from untouched shifted native to retain fields.
    result=json.loads(shifted);s=result["sites"][0]
    for row in s["checks"]:
        if row["group"]==group:row["status"]="not_checked"
    s["summary"]=_summary(s["checks"])
    return json.dumps(result,ensure_ascii=True,separators=(",",":"),allow_nan=False).encode("ascii")
def sameas_status_native(status,anchor):
    if status not in ("warn","pass","info"):raise ValueError("Invalid sameAs synthetic status")
    # Explicit non-producer status-only mutation of a retimed sealed synthetic
    # native fixture. Underlying JSON-LD/hosts/prose are untouched and ignored.
    shifted=shifted_native(anchor);before=json.loads(shifted);after=json.loads(shifted)
    checks=after["sites"][0]["checks"]
    if len(checks)!=39 or checks[27]["id"]!="json-ld-sameas" or checks[27]["group"]!="understand" or checks[27]["status"]!="fail":
        raise ValueError("Unexpected sealed sameAs fixture")
    checks[27]["status"]=status;after["sites"][0]["summary"]=_summary(checks)
    expected=json.loads(shifted)
    expected["sites"][0]["checks"][27]["status"]=status
    expected["sites"][0]["summary"]=_summary(expected["sites"][0]["checks"])
    if after!=expected:raise ValueError("Unexpected unrelated sameAs mutation")
    return json.dumps(after,ensure_ascii=True,separators=(",",":"),allow_nan=False).encode("ascii")
def bot_reachability_status_native(status,anchor):
    if status not in ("warn","fail","info","not_checked"):raise ValueError("Invalid bot-reachability synthetic status")
    # Explicit non-producer status-only mutation of a retimed sealed synthetic
    # native fixture. HTTP/probe details and prose are untouched and ignored.
    shifted=shifted_native(anchor);before=json.loads(shifted);after=json.loads(shifted)
    checks=after["sites"][0]["checks"]
    if len(checks)!=39 or checks[5]["id"]!="bot-reachability" or checks[5]["group"]!="reach" or checks[5]["status"]!="pass":
        raise ValueError("Unexpected sealed bot-reachability fixture")
    checks[5]["status"]=status;after["sites"][0]["summary"]=_summary(checks)
    # Revert exactly the permitted row status and summary to compare all fields.
    reversed_value=json.loads(json.dumps(after,ensure_ascii=True,allow_nan=False))
    reversed_value["sites"][0]["checks"][5]["status"]="pass"
    reversed_value["sites"][0]["summary"]=before["sites"][0]["summary"]
    if reversed_value!=before:raise ValueError("Unexpected unrelated bot-reachability mutation")
    return json.dumps(after,ensure_ascii=True,separators=(",",":"),allow_nan=False).encode("ascii")
BOT_VARIANTS=("bot-reachability-warn","bot-reachability-fail","bot-reachability-info","bot-reachability-not-checked")
def _bot_status(variant):
    if variant not in BOT_VARIANTS:raise ValueError("Invalid synthetic bot-reachability variant")
    return variant.removeprefix("bot-reachability-").replace("-","_")
PRICING_VARIANTS=("pricing-warn","pricing-pass","pricing-fail","pricing-not-checked","pricing-info-only-understand")
def pricing_status_native(status,anchor):
    if status not in ("warn","pass","fail","not_checked"):raise ValueError("Invalid pricing synthetic status")
    # Explicit non-producer status-only mutation; FAIL is not a native pricing outcome.
    shifted=shifted_native(anchor);before=json.loads(shifted);after=json.loads(shifted)
    checks=after["sites"][0]["checks"]
    if len(checks)!=39 or checks[34]["id"]!="pricing" or checks[34]["group"]!="understand" or checks[34]["status"]!="info":
        raise ValueError("Unexpected sealed pricing fixture")
    checks[34]["status"]=status;after["sites"][0]["summary"]=_summary(checks)
    reversed_value=json.loads(json.dumps(after,ensure_ascii=True,allow_nan=False))
    reversed_value["sites"][0]["checks"][34]["status"]="info"
    reversed_value["sites"][0]["summary"]=before["sites"][0]["summary"]
    if reversed_value!=before:raise ValueError("Unexpected unrelated pricing mutation")
    return json.dumps(after,ensure_ascii=True,separators=(",",":"),allow_nan=False).encode("ascii")
def pricing_info_only_understand_native(anchor):
    # Deliberately mutated synthetic native fixture, NOT new producer output.
    shifted=shifted_native(anchor);before=json.loads(shifted);after=json.loads(shifted)
    checks=after["sites"][0]["checks"]
    if len(checks)!=39 or checks[34]["id"]!="pricing" or checks[34]["group"]!="understand" or checks[34]["status"]!="info" or any(c["group"]!="understand" for c in checks[26:39]) or any(c["group"]=="understand" for c in checks[:26]):
        raise ValueError("Unexpected sealed pricing matrix")
    for i,c in enumerate(checks):
        if c["group"]=="understand" and i!=34:c["status"]="not_checked"
    after["sites"][0]["summary"]=_summary(checks)
    reversed_value=json.loads(json.dumps(after,ensure_ascii=True,allow_nan=False))
    for i,c in enumerate(reversed_value["sites"][0]["checks"]):
        if c["group"]=="understand" and i!=34:c["status"]=before["sites"][0]["checks"][i]["status"]
    reversed_value["sites"][0]["summary"]=before["sites"][0]["summary"]
    if reversed_value!=before:raise ValueError("Unexpected unrelated pricing group mutation")
    return json.dumps(after,ensure_ascii=True,separators=(",",":"),allow_nan=False).encode("ascii")
def _pricing_status(variant):
    if variant not in PRICING_VARIANTS[:4]:raise ValueError("Invalid synthetic pricing variant")
    return variant.removeprefix("pricing-").replace("-","_")
def masked_fixture(variant,anchor=None):
    if variant=="stale":
        if anchor is not None:raise ValueError("Sealed stale fixture must not be shifted")
        native=sealed_native()
    elif variant=="positive":native=shifted_native(anchor)
    elif variant=="retimed-native-notchecked":native=retimed_native_notchecked(anchor)
    elif type(variant) is str and variant.startswith("zero-") and variant[5:] in GROUPS:native=zero_group_native(variant[5:],anchor)
    elif variant in ("sameas-warn","sameas-pass","sameas-info"):native=sameas_status_native(variant[7:],anchor)
    elif variant in BOT_VARIANTS:native=bot_reachability_status_native(_bot_status(variant),anchor)
    elif variant=="pricing-info-only-understand":native=pricing_info_only_understand_native(anchor)
    elif variant in PRICING_VARIANTS[:4]:native=pricing_status_native(_pricing_status(variant),anchor)
    else:raise ValueError("Invalid synthetic fixture variant")
    masked=normalize(native,ORIGIN,"v0.8.2")
    old=sealed_mask(NOTCHECKED if variant=="retimed-native-notchecked" else WARN)
    if variant=="stale":
        if masked!=old:raise ValueError("Unexpected sealed mask")
        return masked
    expected=json.loads(old)
    expected["nativeFileSha256"]=sha(native);expected["nativeFileBytes"]=len(native);expected["auditedAt"]=_time(anchor,True)
    if variant.startswith("zero-"):
        for row in expected["checks"]:
            if row["group"]==variant[5:]:row["reportedStatus"]="not_checked"
    if variant in ("sameas-warn","sameas-pass","sameas-info"):
        if expected["checks"][27]!={"ordinal":28,"checkId":"json-ld-sameas","group":"understand","reportedStatus":"fail"}:raise ValueError("Unexpected original sameAs mask")
        expected["checks"][27]["reportedStatus"]=variant[7:]
    if variant in BOT_VARIANTS:
        if expected["checks"][5]!={"ordinal":6,"checkId":"bot-reachability","group":"reach","reportedStatus":"pass"}:raise ValueError("Unexpected original bot-reachability mask")
        expected["checks"][5]["reportedStatus"]=_bot_status(variant)
    if variant in PRICING_VARIANTS:
        if expected["checks"][34]!={"ordinal":35,"checkId":"pricing","group":"understand","reportedStatus":"info"}:raise ValueError("Unexpected original pricing mask")
        if variant=="pricing-info-only-understand":
            for i,row in enumerate(expected["checks"]):
                if row["group"]=="understand" and i!=34:row["reportedStatus"]="not_checked"
        else:expected["checks"][34]["reportedStatus"]=_pricing_status(variant)
    if json.loads(masked)!=expected:raise ValueError("Unexpected synthetic mask projection")
    return masked

if __name__=="__main__":
    import argparse
    import sys
    p=argparse.ArgumentParser(description="Emit only a verified masked synthetic audit manifest fixture")
    p.add_argument("--synthetic-test-only",required=True,action="store_true")
    p.add_argument("--variant",choices=("stale","positive","zero-reach","zero-read","zero-understand","retimed-native-notchecked","sameas-warn","sameas-pass","sameas-info")+BOT_VARIANTS+PRICING_VARIANTS,required=True)
    p.add_argument("--anchor",help="explicit report completion YYYY-MM-DDTHH:mm:ss.SSSZ")
    args=p.parse_args()
    try:
        if args.anchor is not None and not re.fullmatch(r"[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}\.[0-9]{3}Z",args.anchor):
            raise ValueError("Invalid synthetic anchor")
        anchor=None if args.anchor is None else dt.datetime.fromisoformat(args.anchor[:-1]+"+00:00")
        sys.stdout.buffer.write(masked_fixture(args.variant,anchor))
    except (ValueError,OSError,OverflowError):
        print("INVALID_SYNTHETIC_ELMO_MANIFEST_FIXTURE",file=sys.stderr)
        raise SystemExit(2)
