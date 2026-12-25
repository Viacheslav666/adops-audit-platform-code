#!/usr/bin/env python3
"""S1a integration smoke via development web origin; creates disposable test rows only.

Usage: point at an isolated dev/test PostgreSQL + same-origin web proxy on loopback.
Requires S1_SMOKE_ENABLE=fixture, S1_SMOKE_USERNAME, S1_SMOKE_PASSWORD.
Optional S1_SMOKE_VIEWER_USERNAME/PASSWORD and S1_SMOKE_OTHER_USERNAME/PASSWORD.
No provider, real user, production, DNS lookup or actual target website is used.
"""
import argparse
from concurrent.futures import ThreadPoolExecutor
import http.cookiejar
from html.parser import HTMLParser
import json
import os
import time
import urllib.error
import urllib.parse
import urllib.request
import uuid


class FormParser(HTMLParser):
    token = None

    def handle_starttag(self, tag, attrs):
        values = dict(attrs)
        if tag == "input" and values.get("name") == "_csrf":
            self.token = values.get("value")


class LocalRedirect(urllib.request.HTTPRedirectHandler):
    def __init__(self, base):
        self.base = urllib.parse.urlsplit(base)

    def redirect_request(self, req, fp, code, msg, headers, newurl):
        dest = urllib.parse.urlsplit(newurl)
        if (dest.scheme, dest.hostname, dest.port) != (self.base.scheme, self.base.hostname, self.base.port):
            raise RuntimeError("Unexpected redirect outside the isolated web origin")
        return super().redirect_request(req, fp, code, msg, headers, newurl)


class Client:
    def __init__(self, base):
        self.base = base
        self.jar = http.cookiejar.CookieJar()
        self.opener = urllib.request.build_opener(
            urllib.request.ProxyHandler({}), LocalRedirect(base),
            urllib.request.HTTPCookieProcessor(self.jar),
        )
        self.csrf = {}
        self.workspace = None

    def call(self, path, body=None, *, status=None, headers=None, raw=None, csrf=True):
        assert path.startswith("/") and not path.startswith("//") and not urllib.parse.urlsplit(path).netloc
        options = {"Accept": "application/json"}
        if self.workspace:
            options["X-Workspace-Id"] = self.workspace
        if csrf and (body is not None or raw is not None):
            options.update(self.csrf)
        if body is not None:
            options["Content-Type"] = "application/json"
            raw = json.dumps(body).encode()
        options.update(headers or {})
        req = urllib.request.Request(self.base + path, data=raw, headers=options)
        try:
            with self.opener.open(req, timeout=20) as result:
                code, mime, payload = result.status, result.headers.get("Content-Type", ""), result.read()
        except urllib.error.HTTPError as ex:
            code, mime, payload = ex.code, ex.headers.get("Content-Type", ""), ex.read()
        if status is not None:
            expected = status if isinstance(status, tuple) else (status,)
            assert code in expected, f"{req.get_method()} {path}: expected {expected}, got {code}"
        data = json.loads(payload) if payload and "json" in mime else payload
        return code, data

    def login(self, username, password):
        _, html = self.call("/login", status=200, headers={"Accept": "text/html"})
        form = FormParser()
        form.feed(html.decode())
        assert form.token, "Login form lacks a CSRF token"
        body = urllib.parse.urlencode({"username": username, "password": password, "_csrf": form.token}).encode()
        self.call("/login", raw=body, status=(200, 302, 403, 404),
                  headers={"Content-Type": "application/x-www-form-urlencoded", "Accept": "text/html"}, csrf=False)
        _, me = self.call("/api/v1/me", status=200)
        assert me["username"] == username
        _, t = self.call("/api/v1/csrf", status=200)
        self.csrf[t["headerName"]] = t["token"]
        _, w = self.call("/api/v1/workspaces", status=200)
        assert w["total"] == len(w["items"])
        return me, w["items"]


def require_problem(result, error_code):
    status, data = result
    assert status >= 400 and isinstance(data, dict), "Expected machine-readable API error"
    assert data.get("code") == error_code, f"Expected error code {error_code}, got {data.get('code')}"


def by_role(items, role):
    return next((w["id"] for w in items if w["role"] == role), None)


def wait_terminal(client, run_path):
    deadline = time.monotonic() + 40
    while time.monotonic() < deadline:
        _, r = client.call(run_path, status=200)
        if r["status"] in ("COMPLETED_PARTIAL", "CANCELLED"):
            return r
        assert r["status"] in ("QUEUED", "RUNNING", "CANCEL_REQUESTED"), "Unexpected run status"
        time.sleep(0.35)
    raise AssertionError("Local queue did not reach a terminal state in 40 seconds")


def creds(prefix):
    user, password = os.environ.get(prefix + "_USERNAME"), os.environ.get(prefix + "_PASSWORD")
    assert bool(user) == bool(password), f"Set both {prefix}_USERNAME and {prefix}_PASSWORD or neither"
    return user, password


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--base", default="http://127.0.0.1:15173")
    args = parser.parse_args()
    base = args.base.rstrip("/")
    u = urllib.parse.urlsplit(base)
    assert os.environ.get("S1_SMOKE_ENABLE") == "fixture", "Explicit isolated-fixture opt-in required"
    assert (u.scheme == "http" and u.hostname == "127.0.0.1" and u.port and not
            (u.path or u.username or u.password or u.query or u.fragment)), "Loopback development URL only"
    username, password = creds("S1_SMOKE")
    assert username and password, "Test-only credentials required"
    c = Client(base)
    prefix = "/api/v1"
    for path in ("/me", "/workspaces", "/projects", "/catalog/versions/current/rules"):
        c.call(prefix + path, status=401)
    _, workspaces = c.login(username, password)
    workspace = by_role(workspaces, "OWNER")
    assert workspace, "The fixture needs an OWNER workspace"
    c.call(prefix + "/projects", status=400)
    c.workspace = str(uuid.uuid4())
    c.call(prefix + "/projects", status=404)
    c.workspace = workspace

    # Unique synthetic names, reserved .invalid hostname, no external acquisition.
    project_name = "S1a-qa-" + uuid.uuid4().hex[:12]
    config = dict(siteUrl="https://example.invalid", market="CY", language="en",
                  device="DESKTOP", timezone="UTC", maxPages=10, maxDepth=2)
    project_body = dict(name=project_name, config=config)
    c.call(prefix + "/projects", project_body, status=403, csrf=False)
    _, p = c.call(prefix + "/projects", project_body, status=201)
    project_path = prefix + "/projects/" + p["id"]
    assert p["workspaceId"] == workspace and p["configVersion"] == 1
    original = p["configVersionId"]
    _, stored = c.call(project_path, status=200)
    assert stored == p
    print("PASS unauth 401 / missing workspace 400 / inaccessible workspace 404 / CSRF 403 / project v1")

    selected = ["M-01", "M-05"]
    def plan(version=original, rule_ids=None):
        _, p = c.call(project_path + "/run-plans",
                      dict(configVersionId=version, ruleIds=selected if rule_ids is None else rule_ids),
                      status=(200, 201))
        assert p["versions"]["configVersionId"] == version
        assert p["versions"]["catalogVersionId"] == "2026-12-23-v1"
        assert p["selected"] == len(selected) and p["newJobs"] == len(selected)
        assert p["estimatedMaxCost"] == 0 and p["currency"] == "USD" and p["moneyUnit"] == "USD_MICROS"
        assert p["reuse"] == 0 and p["actionsNeedingApproval"] == []
        assert p["executionMode"] == "PLAN_ONLY" and "AUDIT_EXECUTION_NOT_IMPLEMENTED" in p["missingSources"]
        assert p["planId"] and p["planHash"] and p["expiresAt"]
        return p

    for bad in ([], ["UNKNOWN-RULE"], ["M-01", "M-01"]):
        c.call(project_path + "/run-plans", dict(configVersionId=original, ruleIds=bad), status=(400, 422))
    stale = plan()
    chosen = plan()
    body = dict(planId=chosen["planId"], planHash=chosen["planHash"])
    key = uuid.uuid4().hex

    # Explicit invalid plan hash, then concurrent duplicate requests with the same key.
    c.call(project_path + "/runs", dict(planId=chosen["planId"], planHash="0" * 64),
           status=(400, 409, 422), headers={"Idempotency-Key": uuid.uuid4().hex})
    def launch():
        return c.call(project_path + "/runs", body, status=202, headers={"Idempotency-Key": key})[1]
    with ThreadPoolExecutor(max_workers=10) as pool:
        results = list(pool.map(lambda _: launch(), range(20)))
    run_id = results[0]["runId"]
    assert all(r["runId"] == run_id for r in results), "Concurrent replay created duplicate run"
    assert all(r["configVersionId"] == original for r in results)
    require_problem(c.call(project_path + "/runs", body, status=409,
                           headers={"Idempotency-Key": uuid.uuid4().hex}), "PLAN_USED")
    require_problem(c.call(project_path + "/runs",
                           dict(planId=stale["planId"], planHash=stale["planHash"]), status=409,
                           headers={"Idempotency-Key": key}), "IDEMPOTENCY_CONFLICT")
    print("PASS invalid selections/hash and 20 concurrent requests → one run; one-use/conflicting key")

    config2 = {**config, "maxPages": 11}
    update = dict(expectedVersionId=original, config=config2)
    _, latest = c.call(project_path + "/config-versions", update, status=201)
    assert latest["configVersion"] == 2 and latest["configVersionId"] != original
    require_problem(c.call(project_path + "/config-versions", update, status=409), "CONFIG_VERSION_CONFLICT")
    require_problem(c.call(project_path + "/runs",
                           dict(planId=stale["planId"], planHash=stale["planHash"]), status=409,
                           headers={"Idempotency-Key": uuid.uuid4().hex}), "PLAN_STALE")
    assert launch()["runId"] == run_id, "Stale original plan prevented same-key replay"

    run_path = project_path + "/runs/" + run_id
    r = wait_terminal(c, run_path)
    assert r["status"] == "COMPLETED_PARTIAL" and r["configVersionId"] == original
    assert r["catalogVersionId"] == "2026-12-23-v1" and r["executionMode"] == "PLAN_ONLY"
    assert r["selected"] == len(selected) and r["informative"] == 0 and r["quality"] is None
    assert r["coverage"] == dict(numerator=0, denominator=len(selected), value=0)
    assert r["verdictCounts"].get("NO_DATA", 0) == len(selected)
    _, rr = c.call(run_path + "/rules", status=200)
    assert rr["total"] == len(selected) and {x["ruleId"] for x in rr["items"]} == set(selected)
    assert all(x["status"] == "SKIPPED" and x["verdict"] == "NO_DATA" and
               x["reason"] == "AUDIT_EXECUTION_NOT_IMPLEMENTED" for x in rr["items"])
    _, ls = c.call(project_path + "/runs", status=200)
    assert sum(x["runId"] == run_id for x in ls["items"]) == 1 and ls["total"] == 1
    print("PASS immutable revision + stale plan + replay + terminal NO_DATA and reconciled counters")

    # Cancellation may lose a fast local-worker race; do not report the cancel path as tested if so.
    cancel_plan = plan(latest["configVersionId"])
    _, candidate = c.call(project_path + "/runs", dict(planId=cancel_plan["planId"], planHash=cancel_plan["planHash"]),
                          status=202, headers={"Idempotency-Key": uuid.uuid4().hex})
    cancel_path = project_path + "/runs/" + candidate["runId"]
    status, data = c.call(prefix + "/runs/" + candidate["runId"] + "/cancel", {}, status=(200, 202, 409))
    c_result = wait_terminal(c, cancel_path)
    if c_result["status"] == "CANCELLED":
        _, cr = c.call(cancel_path + "/rules", status=200)
        assert cr["total"] == len(selected)
        assert all(x["verdict"] == "NO_DATA" and x["status"] in ("SKIPPED", "CANCELLED") for x in cr["items"])
        print("PASS cancellation reaches NO_DATA, no active rule remains")
    else:
        print("SKIP cancellation won no race: local worker completed first")
    assert c_result["quality"] is None and c_result["informative"] == 0

    # Prove a wrong workspace context is not treated as authorization.
    c.workspace = str(uuid.uuid4())
    c.call(project_path, status=404)
    c.call(run_path, status=404)
    c.workspace = workspace
    viewer, viewer_password = creds("S1_SMOKE_VIEWER")
    if viewer:
        v = Client(base)
        _, ws = v.login(viewer, viewer_password)
        assert any(w["id"] == workspace and w["role"] == "VIEWER" for w in ws)
        v.workspace = workspace
        v.call(project_path, status=200)
        v.call(prefix + "/projects", project_body, status=403)
        v.call(project_path + "/run-plans", dict(configVersionId=latest["configVersionId"], ruleIds=selected), status=403)
        print("PASS same-workspace VIEWER read-only")
    else:
        print("SKIP same-workspace VIEWER fixture not supplied")
    other, other_password = creds("S1_SMOKE_OTHER")
    if other:
        o = Client(base)
        _, ws = o.login(other, other_password)
        assert all(w["id"] != workspace for w in ws)
        other_ws = by_role(ws, "OWNER")
        assert other_ws
        for scope in (workspace, other_ws):
            o.workspace = scope
            o.call(project_path, status=404)
            o.call(run_path, status=404)
            o.call(run_path + "/rules", status=404)
        print("PASS second identity cannot read foreign project/run/rules")
    else:
        print("SKIP second identity fixture not supplied; random UUID is not full isolation proof")
    print("S1a loopback smoke finished. Test rows retained in disposable fixture DB only.")


if __name__ == "__main__":
    main()
