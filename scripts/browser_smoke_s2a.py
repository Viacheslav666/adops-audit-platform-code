"""Hosted browser smoke for S2a ownership/scope setup, disposable loopback only.
No verification, DNS changes, actual domain/site or provider calls. No real proof.
"""
import argparse
import os
import re
import time
from pathlib import Path
from urllib.parse import urlparse
from playwright.sync_api import sync_playwright, expect

parser = argparse.ArgumentParser()
parser.add_argument("mode", choices=("disabled", "enabled"))
args = parser.parse_args()
if os.environ.get("ADOPS_SMOKE") != "fixture":
    raise SystemExit("Explicit isolated-fixture opt-in required")
base = os.environ.get("ADOPS_SMOKE_WEB_URL", "http://127.0.0.1:13000").rstrip("/")
origin = urlparse(base)
if not (origin.scheme == "http" and origin.hostname == "127.0.0.1" and origin.port and
        not (origin.path or origin.username or origin.password or origin.query or origin.fragment)):
    raise SystemExit("Loopback development URL only")
if os.environ.get("ADOPS_DEV_USERNAME") != "fixture-owner":
    raise SystemExit("Dedicated fixture-owner user required")
username = os.environ["ADOPS_DEV_USERNAME"]
password = os.environ["ADOPS_DEV_PASSWORD"]
workspace_id = "d5c0b9d8-4a56-37cd-bc1b-6d0c1306575b"
project_name = f"UI-S2a-{args.mode}-{time.time_ns()}"
host = "example.com" # reserved documentation domain; never resolved or requested
target_url = f"https://{host}/"
browser_path = os.environ.get("ADOPS_CHROMIUM")
mandatory_blockers = {"LIVE_MODE_UNAVAILABLE", "PRODUCTION_OWNERSHIP_UNAVAILABLE"}

def assert_ui_reply(response, code, expected_url):
    assert response.status == code, f"Expected HTTP {code}, got {response.status}"
    assert response.url == expected_url
    assert response.request.headers.get("x-workspace-id") == workspace_id

def read_project(page, project_id, endpoint):
    # Authenticated same-origin GET from the browser cookie context rather than
    # a DevTools response body that may disappear across React remounts.
    assert re.fullmatch(r"[a-fA-F0-9]{8}(?:-[a-fA-F0-9]{4}){3}-[a-fA-F0-9]{12}", project_id)
    assert endpoint in ("domain-claims", "scope-versions", "live-readiness")
    response = page.request.get(base + "/api/v1/projects/" + project_id + "/" + endpoint,
        headers={"Accept": "application/json", "X-Workspace-Id": workspace_id},
        max_redirects=0, timeout=10000)
    assert response.status == 200, f"Expected HTTP 200, got {response.status}"
    return response.json()

def single_item(payload):
    assert payload["total"] == len(payload["items"]) == 1
    return payload["items"][0]

def readiness(payload):
    assert payload["eligible"] is False
    assert payload["proofMode"] == "UNVERIFIED"
    assert mandatory_blockers <= set(payload["blockers"])
    return set(payload["blockers"])

with sync_playwright() as pw:
    browser = pw.chromium.launch(**({"executable_path": browser_path} if browser_path else {}), timeout=20000)
    try:
        context = browser.new_context(viewport={"width": 1440, "height": 900}, service_workers="block")
        blocked = []
        def only_fixture_origin(route):
            url = urlparse(route.request.url)
            if (url.scheme, url.hostname, url.port) == (origin.scheme, origin.hostname, origin.port):
                route.continue_()
            else:
                blocked.append((url.scheme, url.hostname))
                route.abort()
        context.route("**/*", only_fixture_origin)
        page = context.new_page()
        page.goto(base + "/", wait_until="domcontentloaded")
        page.get_by_role("link", name="Войти", exact=True).click()
        page.locator("input[name=username]").fill(username)
        page.locator("input[name=password]").fill(password)
        page.locator("button[type=submit]").click()
        expect(page.get_by_text("Версия каталога: 2026-12-23-v1", exact=True)).to_be_visible(timeout=20000)
        ws = page.get_by_role("combobox", name="Рабочая область", exact=True)
        expect(ws).to_be_visible(timeout=20000)
        expect(ws.locator("option").filter(has_text=re.compile(r"— OWNER$"))).to_have_count(1)
        ws.select_option(value=workspace_id)
        expect(ws).to_have_value(workspace_id)
        expect(page.get_by_text("роль: OWNER", exact=False)).to_be_visible()
        page.get_by_label("Название", exact=True).fill(project_name)
        page.get_by_label("Адрес сайта", exact=True).fill(target_url)
        with page.expect_response(lambda r: r.url.startswith(base + "/api/v1/projects/") and r.url.endswith("/live-readiness") and r.request.method == "GET", timeout=20000) as ready_response:
            page.get_by_role("button", name="Создать проект", exact=True).click()
        expect(page.get_by_role("heading", name=project_name, exact=True)).to_be_visible(timeout=20000)
        project = page.get_by_role("combobox", name="Проект", exact=True)
        expect(project).to_be_visible()
        created_option = project.locator("option").filter(has_text=re.compile(rf"^{re.escape(project_name)} · версия 1$"))
        expect(created_option).to_have_count(1, timeout=20000)
        project_id = created_option.get_attribute("value")
        assert project_id is not None
        expect(project).to_have_value(project_id)
        assert re.fullmatch(r"[a-fA-F0-9]{8}(?:-[a-fA-F0-9]{4}){3}-[a-fA-F0-9]{12}", project_id)
        project_api = base + "/api/v1/projects/" + project_id
        assert_ui_reply(ready_response.value, 200, project_api + "/live-readiness")
        initial = read_project(page, project_id, "live-readiness")
        blockers = readiness(initial)
        assert initial["scopeVersionId"] is None and initial["quotaPolicyRevision"] is None
        assert "SCOPE_VERSION_MISSING" in blockers
        setup = page.get_by_role("region", name="Настройка владения и области доступа", exact=True)
        expect(setup).to_be_visible(timeout=20000)
        expect(setup.get_by_text("Реальный аудит недоступен", exact=True)).to_be_visible()
        expect(setup.get_by_text("Не готово", exact=True)).to_be_visible()
        expect(setup.get_by_text("Фактический аудит не реализован", exact=True)).to_be_visible()
        expect(setup.get_by_text("Механизм реального подтверждения владения пока недоступен", exact=True)).to_be_visible()
        create_button = setup.get_by_role("button", name="Подготовить TXT-заявку", exact=True)
        if args.mode == "disabled":
            assert "SCOPE_SETUP_DISABLED" in blockers
            expect(setup.get_by_text("Настройка отключена для этой рабочей области", exact=True)).to_be_visible()
            expect(create_button).to_have_count(0)
            expect(setup.get_by_role("button", name="Сохранить версию области", exact=True)).to_have_count(0)
            assert not blocked, f"Unexpected origins: {blocked}"
            print("Browser S2a disabled: PASS (blocked real readiness; no domain/scope write controls).")
        else:
            assert "SCOPE_SETUP_DISABLED" not in blockers
            expect(create_button).to_be_enabled(timeout=20000)
            setup.get_by_label("Домен (имя хоста, без URL)", exact=True).fill(host)
            with page.expect_response(lambda r: r.url.startswith(base + "/api/v1/projects/") and r.url.endswith("/domain-claims") and r.request.method == "POST", timeout=20000) as claim_response:
                create_button.click()
            assert_ui_reply(claim_response.value, 201, project_api + "/domain-claims")
            expect(setup.get_by_role("heading", name=host, exact=True)).to_be_visible(timeout=20000)
            claim = single_item(read_project(page, project_id, "domain-claims"))
            assert claim["host"] == host and claim["method"] == "DNS_TXT"
            assert claim["status"] == "PENDING" and claim["proofId"] is None and claim["productionEligible"] is False
            assert claim["challengeName"] == f"_adops-verify.{host}"
            assert re.fullmatch(r"[a-zA-Z0-9_-]{43}", claim["challengeValue"])
            expect(setup.get_by_role("heading", name=host, exact=True)).to_be_visible(timeout=20000)
            expect(setup.get_by_text("Ожидает подтверждения", exact=True)).to_be_visible()
            expect(setup.get_by_text(claim["challengeName"], exact=True)).to_be_visible()
            expect(setup.get_by_text(claim["challengeValue"], exact=True)).to_be_visible()
            expect(setup.get_by_text("проверки DNS нет", exact=False)).to_be_visible()
            setup.get_by_label("URL 1", exact=True).fill(target_url)
            selector = setup.get_by_role("combobox", name="Заявка 1", exact=True)
            expect(selector).to_be_enabled()
            selector.select_option(value=claim["claimId"])
            expect(selector).to_have_value(claim["claimId"])
            with page.expect_response(lambda r: r.url.startswith(base + "/api/v1/projects/") and r.url.endswith("/scope-versions") and r.request.method == "POST", timeout=20000) as scope_response:
                with page.expect_response(lambda r: r.url.startswith(base + "/api/v1/projects/") and r.url.endswith("/live-readiness") and r.request.method == "GET", timeout=20000) as refreshed:
                    setup.get_by_role("button", name="Сохранить версию области", exact=True).click()
            assert_ui_reply(scope_response.value, 201, project_api + "/scope-versions")
            assert_ui_reply(refreshed.value, 200, project_api + "/live-readiness")
            expect(setup.get_by_role("heading", name="Версия области №1 · текущая", exact=True)).to_be_visible(timeout=20000)
            scope = single_item(read_project(page, project_id, "scope-versions"))
            assert scope["version"] == 1 and scope["productionEligible"] is False
            assert scope["canonicalPolicyRevision"] == "scope-url-v1" and scope["quotaPolicyRevision"] == "s2a-fixed-v1"
            assert re.fullmatch(r"[0-9a-f]{64}", scope["scopeSha256"])
            assert scope["targets"] == [{"url": target_url, "claimId": claim["claimId"], "proofId": None}]
            assert scope["limits"] == {"maxRequests":10,"maxDnsQueries":10,"maxBodyBytes":1048576,"maxHeaderBytes":32768,"maxRedirects":3,"maxConcurrency":1,"totalTimeoutMs":30000}
            after_scope = read_project(page, project_id, "live-readiness")
            assert readiness(after_scope) >= mandatory_blockers | {"OWNERSHIP_UNVERIFIED"}
            assert after_scope["scopeVersionId"] == scope["scopeVersionId"]
            expect(setup.get_by_role("heading", name="Версия области №1 · текущая", exact=True)).to_be_visible(timeout=20000)
            expect(setup.get_by_text(scope["scopeSha256"], exact=True)).to_be_visible()
            expect(setup.get_by_text("Без подтверждения", exact=False)).to_be_visible()
            expect(setup.get_by_text("Владение доменом не подтверждено", exact=True)).to_be_visible()
            setup.get_by_role("button", name="Отозвать заявку", exact=True).click()
            expect(setup.get_by_text("DNS-записи не меняются.", exact=False)).to_be_visible()
            with page.expect_response(lambda r: r.url.startswith(base + "/api/v1/projects/") and r.url.endswith("/domain-claims/"+claim["claimId"]+"/revoke") and r.request.method == "POST", timeout=20000) as revoked_response:
                with page.expect_response(lambda r: r.url.startswith(base + "/api/v1/projects/") and r.url.endswith("/live-readiness") and r.request.method == "GET", timeout=20000) as final_ready:
                    setup.get_by_role("button", name="Подтвердить отзыв", exact=True).click()
            assert_ui_reply(revoked_response.value, 200, project_api + "/domain-claims/" + claim["claimId"] + "/revoke")
            assert_ui_reply(final_ready.value, 200, project_api + "/live-readiness")
            expect(setup.get_by_text("Отозвано", exact=True)).to_be_visible(timeout=20000)
            revoked = single_item(read_project(page, project_id, "domain-claims"))
            assert revoked["status"] == "REVOKED" and revoked["claimId"] == claim["claimId"] and revoked["proofId"] is None and revoked["productionEligible"] is False
            final = read_project(page, project_id, "live-readiness")
            assert "SCOPE_PROOF_STALE" in readiness(final)
            assert final["scopeVersionId"] == scope["scopeVersionId"]
            expect(setup.get_by_text("Отозвано", exact=True)).to_be_visible(timeout=20000)
            expect(setup.get_by_text("Подтверждение устарело или отозвано", exact=True)).to_be_visible()
            expect(setup.get_by_role("heading", name="Версия области №1 · текущая", exact=True)).to_be_visible()
            expect(setup.get_by_text("Не готово", exact=True)).to_be_visible()
            expect(setup.get_by_role("button", name="Сохранить версию области", exact=True)).to_be_disabled()
            page.set_viewport_size({"width":390,"height":844})
            assert page.evaluate("document.documentElement.scrollWidth <= window.innerWidth"), "Horizontal page overflow"
            assert not blocked, f"Unexpected origins: {blocked}"
            screenshot = os.environ.get("ADOPS_S2A_SMOKE_SCREENSHOT")
            if screenshot:
                path = Path(screenshot)
                path.parent.mkdir(parents=True, exist_ok=True)
                page.screenshot(path=str(path))
            print("Browser S2a enabled: PASS (pending TXT, immutable scope, fixed limits, revoke+stale proof, real readiness false, 390px).")
    finally:
        browser.close()


