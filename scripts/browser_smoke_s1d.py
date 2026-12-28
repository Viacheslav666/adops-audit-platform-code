"""S1d hosted-only browser smoke against explicitly disposable loopback Compose.
Tests disabled gate, enabled default PLAN_ONLY, and explicit synthetic fixture results.
No provider/site/network operations. Browser routes forbid all other origins.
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
fixture_id = "synthetic-mixed"
project_name = f"UI-S1d-{args.mode}-{time.time_ns()}"
browser_path = os.environ.get("ADOPS_CHROMIUM")

def select_rule(page, rule_id):
    check = page.locator(".rule-picker").get_by_role("checkbox", name=re.compile(rf"^{re.escape(rule_id)}(?:\s|$)"))
    expect(check).to_have_count(1)
    check.check()

def expect_plan_only(page):
    select_rule(page, "M-03")
    page.get_by_role("button", name="Сформировать план", exact=True).click()
    plan = page.locator(".s1-plan")
    expect(plan).to_be_visible(timeout=20000)
    expect(plan.get_by_text("0 USD, без провайдеров", exact=True)).to_be_visible()
    expect(plan.get_by_text("Синтетический тест — сайт проекта не проверялся", exact=True)).to_have_count(0)
    plan.get_by_label("Понимаю, что это запуск локальной очереди, а не фактический аудит сайта.").check()
    plan.get_by_role("button", name="Зарегистрировать запуск", exact=True).click()
    details = page.locator(".run-detail")
    expect(details.get_by_text("Обслуживание завершено частично", exact=True)).to_be_visible(timeout=30000)
    expect(details.get_by_text("Информативных проверок: 0 из 1.", exact=False)).to_be_visible()
    expect(details.get_by_text("Пропущено · Нет данных", exact=False)).to_be_visible()
    expect(details.get_by_text("Синтетический тест — сайт проекта не проверялся", exact=True)).to_have_count(0)
    return details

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
        page.get_by_label("Адрес сайта", exact=True).fill("https://example.invalid")
        with page.expect_response(lambda r: r.url == base + "/api/v1/fixtures" and r.request.method == "GET", timeout=20000) as response:
            page.get_by_role("button", name="Создать проект", exact=True).click()
        catalog_response = response.value
        assert catalog_response.status == 200
        assert catalog_response.request.headers.get("x-workspace-id") == workspace_id
        expect(page.get_by_role("heading", name=project_name, exact=True)).to_be_visible()
        picker = page.locator(".rule-picker")
        expect(picker.locator("input[type=checkbox]")).to_have_count(184)
        # Keep the actual UI request status/scope assertions above. Its body may be
        # evicted by Chromium when the newly-created project remounts. Read the
        # same immutable fixture manifest via this browser's authenticated session,
        # without following redirects or requesting any other origin.
        manifest_read = page.request.get(base + "/api/v1/fixtures",
            headers={"Accept": "application/json", "X-Workspace-Id": workspace_id},
            max_redirects=0, timeout=10000)
        assert manifest_read.status == 200
        manifests = manifest_read.json()
        mode = page.get_by_role("combobox", name="Режим запуска", exact=True)
        if args.mode == "disabled":
            assert manifests == {"items": [], "total": 0}, "Disabled fixture catalog must be empty"
            expect(mode).to_have_count(0)
            expect_plan_only(page)
            assert not blocked, f"Unexpected origins: {blocked}"
            print("Browser S1d disabled: PASS (empty owner manifest catalog, no fixture selector, PLAN_ONLY NO_DATA).")
        else:
            assert manifests["total"] == len(manifests["items"]) == 1
            manifest = manifests["items"][0]
            assert manifest["id"] == fixture_id and manifest["revision"] == "v1"
            assert re.fullmatch(r"[a-f0-9]{64}", manifest["sha256"])
            assert {"M-01", "M-03", "M-28"} <= set(manifest["supportedRuleIds"])
            assert "M-05" not in manifest["supportedRuleIds"]
            expect(mode).to_be_visible(timeout=20000)
            expect(mode).to_have_value("")
            expect_plan_only(page)
            page.get_by_role("button", name="Снять выбор", exact=True).click()
            mode.select_option(value=fixture_id)
            expect(mode).to_have_value(fixture_id)
            for rule_id in ("M-01", "M-03", "M-28", "M-05"):
                select_rule(page, rule_id)
            page.get_by_role("button", name="Сформировать план", exact=True).click()
            plan = page.locator(".s1-plan")
            expect(plan).to_be_visible(timeout=20000)
            banner = "Синтетический тест — сайт проекта не проверялся"
            expect(plan.get_by_text(banner, exact=True)).to_be_visible()
            expect(plan.get_by_text("0 USD, без провайдеров", exact=True)).to_be_visible()
            expect(plan.get_by_text(f"SHA-256: {manifest['sha256']}", exact=True)).to_be_visible()
            expect(plan.get_by_text("Поддержано набором: 3; вне набора: 1.", exact=False)).to_be_visible()
            plan.get_by_label("Понимаю, что это синтетический тест на фиксированных данных, а не фактический аудит сайта.").check()
            plan.get_by_role("button", name="Зарегистрировать запуск", exact=True).click()
            details = page.locator(".run-detail")
            expect(details.get_by_text(banner, exact=True)).to_be_visible(timeout=30000)
            expect(details.get_by_text("Обслуживание завершено частично", exact=True)).to_be_visible(timeout=30000)
            expect(details.get_by_text("Информативных синтетических проверок: 2 из 4.", exact=False)).to_be_visible()
            expect(details.get_by_text("Охват тестовых данных: 2/4", exact=False)).to_be_visible()
            expect(details.get_by_text(re.compile(r"качество тестовых данных: 50\s*%", re.IGNORECASE))).to_be_visible()
            expected_rows = {
                "M-01": ("Соответствует", "Полный результат"),
                "M-03": ("Не соответствует", "Полный результат"),
                "M-28": ("Не соответствует", "Неполный результат"),
                "M-05": ("Нет данных", "Неполный результат"),
            }
            rows = details.locator("ul.run-rules").first
            for rid, (verdict, completeness) in expected_rows.items():
                row = rows.locator("li").filter(has=page.get_by_text(rid, exact=True))
                expect(row).to_have_count(1)
                # Full row text is deliberately anchored, so e.g. 'Не соответствует'
                # cannot satisfy the PASS or 'Неполный' the 'Полный' assertion.
                expect(row).to_contain_text(re.compile(rf" · {re.escape(verdict)}(?:\s*·|$)"))
                expect(row.locator("small").filter(has_text=re.compile(rf"^\s*· {re.escape(completeness)}\s*$"))).to_have_count(1)
                if rid == "M-05":
                    expect(row).to_contain_text("Пропущено · Нет данных")
                    expect(row.get_by_text("Доказательств:", exact=False)).to_have_count(0)
                else:
                    expect(row.get_by_text("Доказательств: 1", exact=True)).to_be_visible()
            evidence = details.locator("section").filter(has=page.get_by_role("heading", name="Метаданные доказательств синтетического теста", exact=True))
            expect(evidence.locator("li")).to_have_count(3, timeout=20000)
            for rid in ("M-01", "M-03", "M-28"):
                item = evidence.locator("li").filter(has_text=re.compile(rf"^{rid} ·"))
                expect(item).to_have_count(1)
                expect(item.get_by_text(re.compile(r"SHA-256: [a-f0-9]{64}"))).to_be_visible()
                expect(item.get_by_text("JSON", exact=False)).to_be_visible()
            expect(evidence.locator("li").filter(has_text="M-05")).to_have_count(0)
            expect(page.get_by_text("Реализован путь оценки: 100 из 184", exact=True)).to_be_visible(timeout=20000)
            page.set_viewport_size({"width":390,"height":844})
            assert page.evaluate("document.documentElement.scrollWidth <= window.innerWidth"), "Horizontal page overflow"
            assert not blocked, f"Unexpected origins: {blocked}"
            screenshot = os.environ.get("ADOPS_S1D_SMOKE_SCREENSHOT")
            if screenshot:
                target = Path(screenshot)
                target.parent.mkdir(parents=True, exist_ok=True)
                page.screenshot(path=str(target))
            print("Browser S1d enabled: PASS (default PLAN_ONLY, explicit fixed manifest, known PASS/FAIL/incomplete/unsupported, linked evidence metadata, 390px).")
    finally:
        browser.close()


