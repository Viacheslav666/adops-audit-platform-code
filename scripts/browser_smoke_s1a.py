"""Optional actual-browser smoke. Requires Playwright Chromium (managed or explicit installed executable)
and the same network namespace as the isolated dev web origin. No providers; tests the
local plan-only UI against a disposable dev workspace. Retains created test
project/run for inspection; never point this at a live deployment."""
import os
import re
import time
from pathlib import Path
from urllib.parse import urlparse
from playwright.sync_api import sync_playwright, expect

if os.environ.get("ADOPS_SMOKE") != "fixture":
    raise SystemExit("Explicit isolated-fixture opt-in required")
base = os.environ.get("ADOPS_SMOKE_WEB_URL", "http://127.0.0.1:5173").rstrip("/")
origin = urlparse(base)
if not (origin.scheme == "http" and origin.hostname == "127.0.0.1" and origin.port and
        not (origin.path or origin.username or origin.password or origin.query or origin.fragment)):
    raise SystemExit("Loopback development URL only")
username = os.environ["ADOPS_DEV_USERNAME"]
password = os.environ["ADOPS_DEV_PASSWORD"]
name = f"UI-S1a-smoke-{time.time_ns()}"
browser_path = os.environ.get("ADOPS_CHROMIUM")
with sync_playwright() as pw:
    browser = pw.chromium.launch(**({"executable_path": browser_path} if browser_path else {}), timeout=20000)
    try:
        context = browser.new_context(viewport={"width": 1440, "height": 900}, service_workers="block")
        def only_fixture_origin(route):
            url = urlparse(route.request.url)
            if (url.scheme, url.hostname, url.port) == (origin.scheme, origin.hostname, origin.port):
                route.continue_()
            else:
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
        try:
            expect(ws).to_be_visible(timeout=20000)
            expect(ws).to_be_enabled()
            expect(ws).to_have_value("")
            owner = ws.locator("option").filter(has_text=re.compile(r"— OWNER$"))
            expect(owner).to_have_count(1)
            owner_id = owner.get_attribute("value")
            assert owner_id, "OWNER fixture has no workspace id"
            ws.select_option(value=owner_id)
            expect(ws).to_have_value(owner_id)
            expect(page.get_by_text("роль: OWNER", exact=False)).to_be_visible()
        except Exception:
            # Fixture-only panel, excludes login fields and credentials.
            print("Workspace panel:", page.locator("#projects").inner_text(timeout=3000)[:800])
            raise
        expect(page.get_by_role("button", name="Создать проект", exact=True)).to_be_visible()
        page.get_by_label("Название", exact=True).fill(name)
        page.get_by_label("Адрес сайта", exact=True).fill("https://example.invalid")
        page.get_by_role("button", name="Создать проект", exact=True).click()
        expect(page.get_by_role("heading", name=name, exact=True)).to_be_visible(timeout=20000)
        project = page.get_by_role("combobox", name="Проект", exact=True)
        expect(project).to_be_visible()
        expect(project).to_be_enabled()
        created = project.locator("option").filter(has_text=re.compile(rf"^{re.escape(name)} · версия 1$"))
        expect(created).to_have_count(1)
        project_id = created.get_attribute("value")
        assert project_id, "Created fixture project has no id"
        expect(project).to_have_value(project_id)
        project.select_option(value="")
        expect(page.get_by_role("heading", name=name, exact=True)).to_have_count(0)
        project.select_option(value=project_id)
        expect(project).to_have_value(project_id)
        expect(page.get_by_role("heading", name=name, exact=True)).to_be_visible(timeout=20000)
        page.get_by_role("button", name="Создать новую версию настроек").click()
        page.get_by_label("Лимит страниц", exact=True).fill("101")
        page.get_by_role("button", name="Сохранить новую версию").click()
        expect(page.get_by_text("Версия настроек №2", exact=False)).to_be_visible(timeout=20000)
        picker = page.locator(".rule-picker")
        expect(picker.locator("input[type=checkbox]")).to_have_count(184)
        picker.locator("input[type=checkbox]").first.check()
        page.get_by_role("button", name="Сформировать план", exact=True).click()
        expect(page.locator(".s1-plan")).to_be_visible(timeout=20000)
        expect(page.get_by_text("0 USD, без провайдеров", exact=True)).to_be_visible()
        page.get_by_label("Понимаю, что это запуск локальной очереди, а не фактический аудит сайта.").check()
        page.get_by_role("button", name="Зарегистрировать запуск", exact=True).click()
        details = page.locator(".run-detail")
        expect(details.get_by_text("Обслуживание завершено частично", exact=True)).to_be_visible(timeout=30000)
        expect(details.get_by_text("Пропущено · Нет данных", exact=False)).to_be_visible()
        expect(details.get_by_text("Информативных проверок: 0 из 1.", exact=False)).to_be_visible()
        expect(page.get_by_text("Реализован путь оценки: 100 из 184", exact=True)).to_be_visible(timeout=20000)
        page.set_viewport_size({"width":390,"height":844})
        assert page.evaluate("document.documentElement.scrollWidth <= window.innerWidth"), "Horizontal page overflow"
        screenshot = os.environ.get("ADOPS_SMOKE_SCREENSHOT")
        if screenshot:
            target = Path(screenshot)
            target.parent.mkdir(parents=True, exist_ok=True)
            page.screenshot(path=str(target))
        print("Browser S1a smoke: PASS (UI login, project, version, zero-cost plan, local queue, NO_DATA, 390px).")
    finally:
        browser.close()
