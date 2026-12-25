#!/usr/bin/env python3
"""Offline validator for already-exported typed metrics. No collection or provenance proof."""
import argparse
import datetime as dt
import json
import re
import sys
from urllib.parse import urlsplit

MAX_FILE = 524288
SCHEMA = "browser-comparison-file-v1"
EMPTY_SHA = "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855"
REGIONS = frozenset("AD AE AF AG AI AL AM AO AQ AR AS AT AU AW AX AZ BA BB BD BE BF BG BH BI BJ BL BM BN BO BQ BR BS BT BV BW BY BZ CA CC CD CF CG CH CI CK CL CM CN CO CR CU CV CW CX CY CZ DE DJ DK DM DO DZ EC EE EG EH ER ES ET FI FJ FK FM FO FR GA GB GD GE GF GG GH GI GL GM GN GP GQ GR GS GT GU GW GY HK HM HN HR HT HU ID IE IL IM IN IO IQ IR IS IT JE JM JO JP KE KG KH KI KM KN KP KR KW KY KZ LA LB LC LI LK LR LS LT LU LV LY MA MC MD ME MF MG MH MK ML MM MN MO MP MQ MR MS MT MU MV MW MX MY MZ NA NC NE NF NG NI NL NO NP NR NU NZ OM PA PE PF PG PH PK PL PM PN PR PS PT PW PY QA RE RO RS RU RW SA SB SC SD SE SG SH SI SJ SK SL SM SN SO SR SS ST SV SX SY SZ TC TD TF TG TH TJ TK TL TM TN TO TR TT TV TW TZ UA UG UM US UY UZ VA VC VE VG VI VN VU WF WS YE YT ZA ZM ZW".split())
PROFILES = ("DESKTOP_JS_ON", "MOBILE_360_JS_ON", "MOBILE_390_JS_ON", "DESKTOP_JS_OFF")
STATES = frozenset(("NOT_CAPTURED", "NAVIGATION_ERROR", "TIMEOUT", "BLOCKED", "REDIRECTED", "CAPTURED"))
DENIED = frozenset("admin administrator account accounts login signin sign-in logout checkout cart payment billing profile auth oauth api private internal dashboard user users reset token password".split())
ROOT = frozenset("schema capturedStartAt capturedEndAt browserFamily browserVersion runSha256 releaseSha256 locale region contextSha256 groups".split())
GROUP = frozenset("targetUrl mainSelectorSha256 profiles".split())
PROFILE = frozenset("profile state capturedAt finalUrl httpStatus userAgentSha256 documentClientWidthCssPx documentScrollWidthCssPx title mainText h1Count canonical".split())
TEXT = frozenset("state codePointCount sha256".split())
CANONICAL = frozenset("state hrefSha256".split())
TIME = re.compile(r"[0-9]{4}-[0-9]{2}-[0-9]{2}T(?:[01][0-9]|2[0-3]):[0-5][0-9]:[0-5][0-9](?:\.[0-9]{1,6})?Z")
PATH = re.compile(r"[A-Za-z0-9_~.!$&'()*+,=:@/\-]*")
DNS_LABEL = re.compile(r"[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?")
PRIVATE_SUFFIXES = (".home", ".corp", ".localdomain", ".intranet", ".private", ".home.arpa", ".localhost", ".local", ".internal", ".lan", ".test", ".invalid", ".example", ".onion", ".arpa")


class InvalidReport(ValueError):
    """Fixed message, no raw values, source paths or exception chaining."""


def fail():
    raise InvalidReport("Browser comparison typed report rejected")


def exact(value, keys):
    if type(value) is not dict or set(value) != keys:
        fail()


def unique_object(pairs):
    out = {}
    for key, value in pairs:
        if key in out:
            fail()
        out[key] = value
    return out


def parse_int(value):
    if len(value) > 12:
        fail()
    return int(value)


def reject_number(_):
    fail()


def validate_tree(value, depth=1):
    """The input is bounded before parsing. Reject noncanonical scalar types/control characters."""
    if depth > 12:
        fail()
    if type(value) is dict:
        count = 2
        for key, child in value.items():
            safe_string(key, 64)
            count += 1 + validate_tree(child, depth + 1)
        return count
    if type(value) is list:
        return 2 + sum(validate_tree(child, depth + 1) for child in value)
    if type(value) is str:
        safe_string(value, 2048)
    elif value is not None and type(value) not in (int, bool):
        fail()
    return 1


def safe_string(value, max_length):
    if type(value) is not str or len(value) > max_length:
        fail()
    if any(ord(c) < 32 or 127 <= ord(c) <= 159 or 0xD800 <= ord(c) <= 0xDFFF for c in value):
        fail()


def matches(value, regex, max_length, nullable=False):
    if value is None and nullable:
        return
    safe_string(value, max_length)
    if re.fullmatch(regex, value) is None:
        fail()


def sha(value, nullable=False, nonempty=False):
    matches(value, r"[0-9a-f]{64}", 64, nullable)
    if value is not None and nonempty and value == EMPTY_SHA:
        fail()


def integer(value, low, high, nullable=False):
    if value is None and nullable:
        return
    if type(value) is not int or not low <= value <= high:
        fail()


def time(value):
    matches(value, TIME, 32)
    try:
        result = dt.datetime.fromisoformat(value[:-1] + "+00:00")
        if result.year < 1970:
            fail()
        return result
    except (ValueError, OverflowError):
        fail()


def fixed(value):
    return value.isoformat(timespec="microseconds").replace("+00:00", "Z")


def target(value):
    safe_string(value, 2048)
    if not value.startswith("https://") or any(ord(c) < 33 or ord(c) > 126 for c in value) or any(c in value for c in "%\\;?#"):
        fail()
    try:
        u = urlsplit(value)
        host = u.hostname
        if host is None or u.scheme != "https" or u.netloc != host or not u.path or not u.path.startswith("/") or "//" in u.path or len(host) > 239 or "." not in host or host.endswith(".") or host.endswith(PRIVATE_SUFFIXES) or host == "home.arpa":
            fail()
        labels = host.split(".")
        if any(DNS_LABEL.fullmatch(label) is None or re.fullmatch(r"0x[0-9a-f]+", label) for label in labels) or not re.fullmatch(r"[a-z][a-z0-9-]+", labels[-1]):
            fail()
        for label in labels:
            if label.startswith("xn--"):
                unicode_label = label.encode("ascii").decode("idna")
                if unicode_label.lower() == label or unicode_label.encode("idna").decode("ascii").lower() != label:
                    fail()
        if PATH.fullmatch(u.path) is None or any(part in (".", "..") or part.lower() in DENIED for part in u.path.split("/")):
            fail()
        if value != "https://" + host + u.path:
            fail()
        return host
    except (ValueError, UnicodeError):
        fail()


def text_measurement(value):
    exact(value, TEXT)
    state, count, h = value["state"], value["codePointCount"], value["sha256"]
    if state == "NOT_MEASURED":
        if count is not None or h is not None:
            fail()
    elif state == "MEASURED_EMPTY":
        integer(count, 0, 0)
        if h != EMPTY_SHA:
            fail()
    elif state == "MEASURED_NONEMPTY":
        integer(count, 1, 1000000)
        sha(h, nonempty=True)
    else:
        fail()


def canonical_measurement(value):
    exact(value, CANONICAL)
    state, h = value["state"], value["hrefSha256"]
    if state == "SINGLE":
        sha(h, nonempty=True)
    elif state in ("NOT_MEASURED", "ABSENT", "MULTIPLE"):
        if h is not None:
            fail()
    else:
        fail()


def normalize_bytes(raw):
    """Validate an explicit typed input; normalize only timestamp spelling and JSON formatting."""
    if type(raw) is not bytes or not 1 <= len(raw) <= MAX_FILE or raw.startswith(b"\xef\xbb\xbf"):
        fail()
    try:
        root = json.loads(raw.decode("utf-8", "strict"), object_pairs_hook=unique_object,
                          parse_int=parse_int, parse_float=reject_number, parse_constant=reject_number)
        if validate_tree(root) > 50000:
            fail()
        exact(root, ROOT)
        if root["schema"] != SCHEMA or root["browserFamily"] != "CHROMIUM":
            fail()
        start, end = time(root["capturedStartAt"]), time(root["capturedEndAt"])
        if start > end or end - start > dt.timedelta(hours=24):
            fail()
        matches(root["browserVersion"], r"[0-9]+(?:\.[0-9]+)*", 64, True)
        sha(root["runSha256"])
        sha(root["releaseSha256"], True)
        matches(root["locale"], r"[a-z]{2}(?:-[A-Z]{2})?", 5, True)
        if root["region"] is not None and (type(root["region"]) is not str or root["region"] not in REGIONS):
            fail()
        sha(root["contextSha256"], True)
        groups = root["groups"]
        if type(groups) is not list or not 1 <= len(groups) <= 50:
            fail()
        seen, all_times, captured, origin = set(), [], 0, None
        for group in groups:
            exact(group, GROUP)
            url = group["targetUrl"]
            host = target(url)
            if origin is None:
                origin = host
            if origin != host or url in seen:
                fail()
            seen.add(url)
            sha(group["mainSelectorSha256"], nonempty=True)
            profiles = group["profiles"]
            if type(profiles) is not list or len(profiles) != 4:
                fail()
            for ordinal, p in enumerate(profiles):
                exact(p, PROFILE)
                if p["profile"] != PROFILES[ordinal] or type(p["state"]) is not str or p["state"] not in STATES:
                    fail()
                state = p["state"]
                if state == "NOT_CAPTURED":
                    if any(p[k] is not None for k in PROFILE - {"profile", "state"}):
                        fail()
                    continue
                stamp = time(p["capturedAt"])
                all_times.append(stamp)
                p["capturedAt"] = fixed(stamp)
                integer(p["httpStatus"], 100, 599, True)
                if state != "CAPTURED":
                    if any(p[k] is not None for k in PROFILE - {"profile", "state", "capturedAt", "httpStatus"}):
                        fail()
                    continue
                captured += 1
                if p["httpStatus"] != 200 or p["finalUrl"] != url or target(p["finalUrl"]) != origin:
                    fail()
                sha(p["userAgentSha256"], nonempty=True)
                client, scroll = p["documentClientWidthCssPx"], p["documentScrollWidthCssPx"]
                integer(client, 1, 10000000, True)
                integer(scroll, 1, 10000000, True)
                if (client is None) != (scroll is None) or client is not None and scroll < client:
                    fail()
                integer(p["h1Count"], 0, 10000, True)
                text_measurement(p["title"])
                text_measurement(p["mainText"])
                canonical_measurement(p["canonical"])
        if not captured or not all_times or start != min(all_times) or end != max(all_times):
            fail()
        root["capturedStartAt"], root["capturedEndAt"] = fixed(start), fixed(end)
        # No local clock or metadata fill. Current project scope and future-time check are authoritative on server.
        output = json.dumps(root, ensure_ascii=True, separators=(",", ":"), sort_keys=True, allow_nan=False).encode("ascii")
        if len(output) > MAX_FILE:
            fail()
        return output
    except (ValueError, TypeError, KeyError, UnicodeError, RecursionError, OverflowError):
        fail()


class SafeArgumentParser(argparse.ArgumentParser):
    def error(self, message):
        self.exit(2, "Browser comparison validator: invalid arguments\n")


def main(argv=None):
    parser = SafeArgumentParser(description="Validate already-exported typed browser metrics offline; no capture or proof.")
    parser.add_argument("--input", required=True, help="Explicit owner-selected typed metrics file")
    parser.add_argument("--output", required=True, help="New output file (must not exist)")
    args = parser.parse_args(argv)
    try:
        with open(args.input, "rb") as source:
            data = source.read(MAX_FILE + 1)
        result = normalize_bytes(data)
        with open(args.output, "xb") as output:
            output.write(result)
        return 0
    except (OSError, InvalidReport):
        print("Browser comparison validator: input rejected or output unavailable", file=sys.stderr)
        return 1


if __name__ == "__main__":
    sys.exit(main())
