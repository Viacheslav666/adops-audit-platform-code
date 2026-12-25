"""Hosted S2c browser smoke; only synthetic disposable localhost fixture data.
Scope setup gate is reused from S2a. DNS verifier is unavailable; never click
or send a verify request. Drafts are PREPARATION_ONLY, not real authorization.
"""
import argparse
import os
import re
import time
from datetime import datetime, timedelta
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
project_name = f"UI-S2c-{args.mode}-{time.time_ns()}"
host = "example.com" # reserved documentation domain, never requested
target_url = f"https://{host}/"
browser_path = os.environ.get("ADOPS_CHROMIUM")
uuid_pattern = r"[a-fA-F0-9]{8}(?:-[a-fA-F0-9]{4}){3}-[a-fA-F0-9]{12}"
mandatory = {"LIVE_MODE_UNAVAILABLE", "PRODUCTION_OWNERSHIP_UNAVAILABLE"}

def read(page, project_id, endpoint=""):
    assert re.fullmatch(uuid_pattern, project_id)
    assert endpoint in ("", "domain-claims", "scope-versions", "live-readiness", "audit-drafts", "live-capability", "live-runs", "crawlseo-connection", "crawlseo-imports", "canonry-connection", "canonry-imports", "canonry-graph-connection", "canonry-graph-imports", "openseo-connection", "openseo-imports", "elmo-connection", "elmo-imports", "stored-import-runs") or re.fullmatch(r"domain-claims/"+uuid_pattern+r"/verification-attempts", endpoint)
    url = base+"/api/v1/projects/"+project_id+("/"+endpoint if endpoint else "")
    response = page.request.get(url, headers={"Accept":"application/json","X-Workspace-Id":workspace_id}, max_redirects=0, timeout=10000)
    assert response.status == 200
    return response.json()

def single(payload):
    assert payload["total"] == len(payload["items"]) == 1
    return payload["items"][0]

def assert_status(response, code, url):
    assert response.status == code, f"Expected HTTP {code}, got {response.status}"
    assert response.url == url and response.request.headers.get("x-workspace-id") == workspace_id

def ready(payload):
    assert payload["eligible"] is False
    assert payload["proofMode"] == "UNVERIFIED"
    assert mandatory <= set(payload["blockers"])
    return set(payload["blockers"])

def assert_default_live_denied(page, project_id):
    capability = read(page, project_id, "live-capability")
    assert capability["dnsVerificationAvailable"] is False
    assert capability["liveHttpAvailable"] is False
    assert capability["supportedRuleIds"] == ["M-08"]
    assert sorted(capability["v2SupportedRuleIds"]) == ["M-01","M-02","M-03","M-04","M-08","M-10","M-26","M-27","M-28"]
    assert capability["v3LiveHttpAvailable"] is False
    assert capability["v4LiveHttpAvailable"] is False
    assert capability["v5LiveHttpAvailable"] is False
    assert sorted(capability["v5SupportedRuleIds"]) == sorted(capability["v4SupportedRuleIds"]+["M-22","M-29","M-32","M-39","M-40","M-42","M-43","M-45","M-49","M-67","M-71"])
    assert sorted(capability["v4SupportedRuleIds"]) == sorted(capability["v3SupportedRuleIds"]+["M-30","M-36","M-44","M-48b","M-54","M-55","M-72","M-73","X-02"])
    assert sorted(capability["v3SupportedRuleIds"]) == sorted(["M-01","M-02","M-03","M-04","M-08","M-10","M-26","M-27","M-28","X-01","M-X1","M-15","M-21","M-37","M-48a"])
    assert isinstance(capability["blockers"], list) and capability["blockers"]
    pilot = page.get_by_role("region", name="Пилот фактической HTTP-проверки", exact=True)
    expect(pilot).to_be_visible(timeout=20000)
    expect(pilot.locator("strong").filter(has_text=re.compile(r"^HTTP-пилот отключён$"))).to_have_count(1)
    expect(pilot.get_by_role("combobox", name="Режим HTTP-проверки", exact=True)).to_have_count(0)
    for name in ("Сформировать HTTP-предпросмотр", "Сформировать серверный HTTP-предпросмотр v2", "Сформировать серверный HTTP-предпросмотр v3", "Сформировать серверный HTTP-предпросмотр v4", "Сформировать серверный HTTP-предпросмотр v5", "Дать согласие на этот HTTP-пилот", "Запустить один HTTP GET (M-08)", "Запустить HTTP-аудит по предпросмотру (v2)", "Запустить HTTP-аудит по предпросмотру (v3)", "Запустить HTTP-аудит по предпросмотру (v4)", "Запустить HTTP-аудит по предпросмотру (v5)"):
        expect(pilot.get_by_role("button", name=name, exact=True)).to_have_count(0)
    expect(pilot.get_by_text("Нет зарегистрированных HTTP-пилотов.", exact=True)).to_be_visible(timeout=20000)
    assert read(page, project_id, "live-runs") == {"items": [], "total": 0}

def assert_default_crawlseo_denied(page, project_id):
    connection = read(page, project_id, "crawlseo-connection")
    # Exact masked schema: no configured origin, authorization header, raw credentials,
    # credential reference or secret fragments appear in the user-facing response.
    assert set(connection) == {"available","connectorId","sourceVersion","siteId","expectedDomain","configVersionId","bindingRevision","blockers"}
    assert connection["available"] is False
    assert connection["sourceVersion"] == "v0.4.0"
    assert connection["connectorId"] is None and connection["siteId"] is None and connection["expectedDomain"] is None and connection["bindingRevision"] is None
    assert connection["configVersionId"] == read(page, project_id)["configVersionId"]
    assert "CRAWLSEO_DISABLED" in connection["blockers"]
    panel = page.get_by_role("region", name="CrawlSEO — импорт существующего обхода", exact=True)
    expect(panel).to_be_visible(timeout=20000)
    expect(panel.get_by_text("Подключение к CrawlSEO недоступно", exact=True)).to_be_visible(timeout=20000)
    expect(panel.get_by_text("Только чтение завершённого исторического обхода", exact=True)).to_be_visible()
    expect(panel.get_by_label("Точный ID обхода CrawlSEO", exact=True)).to_have_count(0)
    for name in ("Подготовить чтение существующего обхода", "Импортировать существующий обход CrawlSEO"):
        expect(panel.get_by_role("button", name=name, exact=True)).to_have_count(0)
    expect(panel.get_by_text("Импортов CrawlSEO пока нет.", exact=True)).to_be_visible(timeout=20000)
    assert read(page, project_id, "crawlseo-imports") == {"items": [], "total": 0}

def assert_default_canonry_denied(page, project_id):
    connection = read(page, project_id, "canonry-connection")
    assert set(connection) == {"available","connectorId","sourceVersion","providerProjectId","providerProjectName","expectedDomain","configVersionId","bindingRevision","blockers"}
    assert connection["available"] is False
    assert connection["sourceVersion"] == "v7.200.0"
    assert all(connection[key] is None for key in ("connectorId","providerProjectId","providerProjectName","expectedDomain","bindingRevision"))
    assert connection["configVersionId"] == read(page, project_id)["configVersionId"]
    assert "CANONRY_DISABLED" in connection["blockers"]
    panel = page.get_by_role("region", name="Canonry — импорт существующего запуска", exact=True)
    expect(panel).to_be_visible(timeout=20000)
    expect(panel.get_by_text("Подключение к Canonry недоступно", exact=True)).to_be_visible(timeout=20000)
    expect(panel.get_by_text("Только чтение терминального исторического запуска", exact=True)).to_be_visible()
    expect(panel.get_by_label("Точный ID запуска Canonry", exact=True)).to_have_count(0)
    for name in ("Подготовить чтение существующего запуска", "Импортировать существующий запуск Canonry"):
        expect(panel.get_by_role("button", name=name, exact=True)).to_have_count(0)
    expect(panel.get_by_text("Импортов Canonry пока нет.", exact=True)).to_be_visible(timeout=20000)
    assert read(page, project_id, "canonry-imports") == {"items": [], "total": 0}

def assert_default_graph_denied(page, project_id):
    connection = read(page, project_id, "canonry-graph-connection")
    assert connection["available"] is False and connection["sourceVersion"] == "v7.200.0"
    assert all(connection[field] is None for field in ("connectorId","providerProjectId","providerProjectName","expectedDomain","providerSiteKey","bindingRevision"))
    assert connection["configVersionId"]==read(page,project_id)["configVersionId"]
    assert connection["blockers"]
    panel=page.get_by_role("region",name="Canonry Graph — импорт сохранённого графа",exact=True)
    expect(panel.get_by_text("Подключение к Canonry Graph недоступно",exact=True)).to_be_visible(timeout=20000)
    expect(panel.get_by_label("Точный ID запуска Canonry Graph",exact=True)).to_have_count(0)
    for name in ("Подготовить чтение сохранённого графа","Импортировать сохранённый граф Canonry"):
        expect(panel.get_by_role("button",name=name,exact=True)).to_have_count(0)
    expect(panel.get_by_text("Импортов Canonry Graph пока нет.",exact=True)).to_be_visible(timeout=20000)
    assert read(page,project_id,"canonry-graph-imports")=={"items":[],"total":0}


def assert_default_openseo_denied(page, project_id):
    connection = read(page, project_id, "openseo-connection")
    assert set(connection) == {"available","connectorId","sourceVersion","providerProjectId","expectedDomain","configVersionId","bindingRevision","blockers"}
    assert connection["available"] is False
    assert connection["sourceVersion"] == "v0.1.37"
    assert all(connection[key] is None for key in ("connectorId","providerProjectId","expectedDomain","bindingRevision"))
    assert connection["configVersionId"] == read(page, project_id)["configVersionId"]
    assert "OPENSEO_DISABLED" in connection["blockers"]
    panel = page.get_by_role("region", name="OpenSEO — импорт существующего аудита", exact=True)
    expect(panel).to_be_visible(timeout=20000)
    expect(panel.get_by_text("Подключение к OpenSEO недоступно", exact=True)).to_be_visible(timeout=20000)
    expect(panel.get_by_text("Только чтение завершённого исторического аудита", exact=True)).to_be_visible()
    expect(panel.get_by_label("Точный ID аудита OpenSEO", exact=True)).to_have_count(0)
    for name in ("Подготовить чтение существующего аудита", "Импортировать существующий аудит OpenSEO"):
        expect(panel.get_by_role("button", name=name, exact=True)).to_have_count(0)
    expect(panel.get_by_text("Импортов OpenSEO пока нет.", exact=True)).to_be_visible(timeout=20000)
    assert read(page, project_id, "openseo-imports") == {"items": [], "total": 0}

def assert_default_elmo_denied(page, project_id):
    connection = read(page, project_id, "elmo-connection")
    assert set(connection) == {"available","connectorId","sourceVersion","providerOrganizationId","providerBrandId","providerPromptId","expectedDomain","configVersionId","bindingRevision","blockers"}
    assert connection["available"] is False
    assert connection["sourceVersion"] == "v0.8.2"
    assert all(connection[key] is None for key in ("connectorId","providerOrganizationId","providerBrandId","providerPromptId","expectedDomain","bindingRevision"))
    assert connection["configVersionId"] == read(page, project_id)["configVersionId"]
    assert "ELMO_DISABLED" in connection["blockers"]
    panel = page.get_by_role("region", name="Elmo — импорт существующего запуска", exact=True)
    expect(panel).to_be_visible(timeout=20000)
    expect(panel.get_by_text("Подключение к Elmo недоступно", exact=True)).to_be_visible(timeout=20000)
    expect(panel.get_by_text("Только чтение сохранённого исторического запуска", exact=True)).to_be_visible()
    expect(panel.get_by_label("Точный ID запуска Elmo", exact=True)).to_have_count(0)
    for name in ("Подготовить чтение существующего запуска", "Импортировать существующий запуск Elmo"):
        expect(panel.get_by_role("button", name=name, exact=True)).to_have_count(0)
    expect(panel.get_by_text("Импортов Elmo пока нет.", exact=True)).to_be_visible(timeout=20000)
    assert read(page, project_id, "elmo-imports") == {"items": [], "total": 0}

def assert_default_stored_empty(page, project_id):
    assert read(page, project_id, "stored-import-runs") == {"items": [], "total": 0}
    panel = page.get_by_role("region", name="Локальная оценка сохранённых импортов", exact=True)
    expect(panel).to_be_visible(timeout=20000)
    panel.get_by_role("button", name="Открыть локальную оценку", exact=True).click()
    for name in ("CrawlSEO","Canonry","OpenSEO","Elmo"):
        choice = panel.get_by_role("combobox", name="Сохранённый импорт "+name, exact=True)
        expect(choice).to_have_value("")
    expect(panel.get_by_role("button", name="Подготовить неизменяемый локальный план", exact=True)).to_be_disabled()
    expect(panel.get_by_text("Локальных оценок сохранённых импортов пока нет.", exact=True)).to_be_visible(timeout=20000)
    expect(panel.get_by_role("button", name="Выполнить локальную оценку сохранённых импортов", exact=True)).to_have_count(0)
    panel.get_by_role("button", name="Закрыть локальную оценку", exact=True).click()

def assert_default_dashboard_empty(page):
    dashboard = page.get_by_role("region", name="Сводный аудит", exact=True)
    expect(dashboard).to_be_visible(timeout=20000)
    dashboard.get_by_role("button", name="Открыть сводный аудит", exact=True).click()
    live = dashboard.get_by_role("combobox", name="Терминальный HTTP-запуск", exact=True)
    provider = dashboard.get_by_role("combobox", name="Завершённый импорт CrawlSEO (необязательно)", exact=True)
    expect(live).to_have_value("")
    expect(provider).to_have_value("")
    canonry = dashboard.get_by_role("combobox", name="Завершённый импорт Canonry (необязательно)", exact=True)
    expect(canonry).to_have_value("")
    openseo = dashboard.get_by_role("combobox", name="Завершённый импорт OpenSEO (необязательно)", exact=True)
    elmo = dashboard.get_by_role("combobox", name="Завершённый импорт Elmo (необязательно)", exact=True)
    expect(openseo).to_have_value("")
    expect(elmo).to_have_value("")
    assemble = dashboard.get_by_role("button", name="Собрать сводку из выбранных данных", exact=True)
    expect(assemble).to_be_disabled()
    expect(dashboard.get_by_text("Сводка не собрана. Нет данных для оценки.", exact=True)).to_be_visible()
    expect(dashboard.get_by_role("button", name="Скачать JSON-снимок сводного аудита", exact=True)).to_have_count(0)
    live.select_option(value="__manual")
    dashboard.get_by_label("Точный ID источника (Терминальный HTTP-запуск)", exact=True).fill("not-a-uuid")
    expect(assemble).to_be_disabled()
    live.select_option(value="")
    canonry.select_option(value="__manual")
    dashboard.get_by_label("Точный ID источника (Завершённый импорт Canonry (необязательно))", exact=True).fill("not-a-uuid")
    expect(assemble).to_be_disabled()
    canonry.select_option(value="")
    for name,selector in (("OpenSEO",openseo),("Elmo",elmo)):
        selector.select_option(value="__manual")
        dashboard.get_by_label(f"Точный ID источника (Завершённый импорт {name} (необязательно))", exact=True).fill("not-a-uuid")
        expect(assemble).to_be_disabled()
        selector.select_option(value="")
    dashboard.get_by_role("button", name="Закрыть сводный аудит", exact=True).click()

with sync_playwright() as pw:
    browser = pw.chromium.launch(**({"executable_path":browser_path} if browser_path else {}), timeout=20000)
    try:
        context = browser.new_context(viewport={"width":1440,"height":900}, service_workers="block")
        blocked = []
        verify_requests = []
        live_mutations = []
        crawlseo_mutations = []
        def only_fixture_origin(route):
            url = urlparse(route.request.url)
            if (url.scheme,url.hostname,url.port)!=(origin.scheme,origin.hostname,origin.port):
                blocked.append((url.scheme,url.hostname))
                route.abort()
            elif route.request.method != "GET" and url.path.endswith("/verify"):
                verify_requests.append(url.path)
                route.abort()
            elif route.request.method != "GET" and (url.path.endswith("/live-preview") or url.path.endswith("/live-preview-v2") or url.path.endswith("/live-preview-v3") or url.path.endswith("/live-preview-v4") or url.path.endswith("/live-preview-v5") or "/live-consents" in url.path or "/live-runs" in url.path):
                live_mutations.append(url.path)
                route.abort()
            elif route.request.method != "GET" and ("/crawlseo-imports" in url.path or url.path.endswith("/crawlseo-connection") or "/canonry-graph-imports" in url.path or url.path.endswith("/canonry-graph-connection") or "/canonry-imports" in url.path or url.path.endswith("/canonry-connection") or "/openseo-imports" in url.path or url.path.endswith("/openseo-connection") or "/elmo-imports" in url.path or url.path.endswith("/elmo-connection") or "/stored-import-plans" in url.path or "/stored-import-runs" in url.path):
                crawlseo_mutations.append(url.path)
                route.abort()
            else:
                route.continue_()
        context.route("**/*", only_fixture_origin)
        page = context.new_page()
        page.goto(base+"/", wait_until="domcontentloaded")
        page.get_by_role("link",name="Войти",exact=True).click()
        page.locator("input[name=username]").fill(username)
        page.locator("input[name=password]").fill(password)
        page.locator("button[type=submit]").click()
        expect(page.get_by_text("Версия каталога: 2026-12-23-v1",exact=True)).to_be_visible(timeout=20000)
        ws = page.get_by_role("combobox",name="Рабочая область",exact=True)
        expect(ws.locator("option").filter(has_text=re.compile(r"— OWNER$"))).to_have_count(1,timeout=20000)
        ws.select_option(value=workspace_id)
        expect(ws).to_have_value(workspace_id)
        page.get_by_label("Название",exact=True).fill(project_name)
        page.get_by_label("Адрес сайта",exact=True).fill(target_url)
        page.get_by_role("button",name="Создать проект",exact=True).click()
        expect(page.get_by_role("heading",name=project_name,exact=True)).to_be_visible(timeout=20000)
        project = page.get_by_role("combobox",name="Проект",exact=True)
        option = project.locator("option").filter(has_text=re.compile(rf"^{re.escape(project_name)} · версия 1$"))
        expect(option).to_have_count(1,timeout=20000)
        project_id = option.get_attribute("value")
        assert project_id and re.fullmatch(uuid_pattern,project_id)
        expect(project).to_have_value(project_id)
        project_api = base+"/api/v1/projects/"+project_id
        config = read(page,project_id)
        config_id = config["configVersionId"]
        assert re.fullmatch(uuid_pattern,config_id)
        setup = page.get_by_role("region",name="Настройка владения и области доступа",exact=True)
        verification = page.get_by_role("region",name="История серверной проверки TXT",exact=True)
        drafts = page.get_by_role("region",name="Подготовительные черновики будущего аудита",exact=True)
        expect(verification.get_by_text("Реальная DNS-проверка отключена или не подключена",exact=True)).to_be_visible(timeout=20000)
        expect(verification.get_by_role("button",name="Проверить TXT (недоступно)",exact=True)).to_be_disabled()
        expect(drafts.get_by_text("Черновик — не согласие на реальный запуск",exact=True)).to_be_visible()
        expect(drafts.get_by_text("Черновиков пока нет.",exact=True)).to_be_visible(timeout=20000)
        assert read(page,project_id,"audit-drafts")=={"items":[],"total":0}
        initial = ready(read(page,project_id,"live-readiness"))
        assert_default_live_denied(page, project_id)
        assert_default_crawlseo_denied(page, project_id)
        assert_default_dashboard_empty(page)
        assert_default_canonry_denied(page, project_id)
        assert_default_graph_denied(page, project_id)
        assert_default_openseo_denied(page, project_id)
        assert_default_elmo_denied(page, project_id)
        assert_default_stored_empty(page, project_id)
        if args.mode=="disabled":
            assert "SCOPE_SETUP_DISABLED" in initial
            expect(setup.get_by_text("Настройка отключена для этой рабочей области",exact=True)).to_be_visible()
            expect(drafts.get_by_role("button",name="Сохранить подготовительный черновик",exact=True)).to_have_count(0)
            print("Browser S2c disabled: PASS (drafts read-only/empty, real TXT verification unavailable).")
        else:
            assert "SCOPE_SETUP_DISABLED" not in initial
            setup.get_by_label("Домен (имя хоста, без URL)",exact=True).fill(host)
            with page.expect_response(lambda r:r.url==project_api+"/domain-claims" and r.request.method=="POST",timeout=20000) as claim_response:
                setup.get_by_role("button",name="Подготовить TXT-заявку",exact=True).click()
            assert_status(claim_response.value,201,project_api+"/domain-claims")
            expect(setup.get_by_role("heading",name=host,exact=True)).to_be_visible(timeout=20000)
            claim = single(read(page,project_id,"domain-claims"))
            assert claim["status"]=="PENDING" and claim["proofId"] is None and claim["productionEligible"] is False
            claim_id = claim["claimId"]
            assert re.fullmatch(uuid_pattern,claim_id)
            history_selector = verification.get_by_role("combobox",name="Заявка для истории TXT",exact=True)
            history_selector.select_option(value=claim_id)
            expect(verification.get_by_text("Попыток пока нет.",exact=True)).to_be_visible(timeout=20000)
            assert read(page,project_id,"domain-claims/"+claim_id+"/verification-attempts")=={"items":[],"total":0}
            expect(verification.get_by_role("button",name="Проверить TXT (недоступно)",exact=True)).to_be_disabled()
            setup.get_by_label("URL 1",exact=True).fill(target_url)
            setup.get_by_role("combobox",name="Заявка 1",exact=True).select_option(value=claim_id)
            with page.expect_response(lambda r:r.url==project_api+"/scope-versions" and r.request.method=="POST",timeout=20000) as scope_response:
                setup.get_by_role("button",name="Сохранить версию области",exact=True).click()
            assert_status(scope_response.value,201,project_api+"/scope-versions")
            expect(setup.get_by_role("heading",name="Версия области №1 · текущая",exact=True)).to_be_visible(timeout=20000)
            scope = single(read(page,project_id,"scope-versions"))
            assert scope["productionEligible"] is False
            picker = drafts.locator(".s2c-rule-picker")
            expect(picker.locator("input[type=checkbox]")).to_have_count(184)
            for rid in ("M-01","M-03"):
                checkbox=picker.get_by_role("checkbox",name=re.compile(rf"^{rid}(?:\s|$)"))
                expect(checkbox).to_have_count(1)
                checkbox.check()
            expect(drafts.get_by_text("Правил в черновике: 2 из 184",exact=True)).to_be_visible()
            with page.expect_response(lambda r:r.url==project_api+"/audit-drafts" and r.request.method=="POST",timeout=20000) as draft_response:
                drafts.get_by_role("button",name="Сохранить подготовительный черновик",exact=True).click()
            assert_status(draft_response.value,201,project_api+"/audit-drafts")
            expect(drafts.get_by_text("Подготовлен",exact=True)).to_be_visible(timeout=20000)
            draft = single(read(page,project_id,"audit-drafts"))
            draft_id = draft["draftId"]
            assert re.fullmatch(uuid_pattern,draft_id)
            assert draft["status"]=="PREPARED" and draft["mode"]=="PREPARATION_ONLY" and draft["productionEligible"] is False
            assert draft["scopeVersionId"]==scope["scopeVersionId"] and draft["scopeSha256"]==scope["scopeSha256"]
            assert draft["configVersionId"]==config_id and draft["catalogVersionId"]=="2026-12-23-v1"
            assert sorted(draft["ruleIds"])==["M-01","M-03"]
            assert draft["estimatedMaxCost"]==0 and draft["currency"]=="USD" and draft["limits"]==scope["limits"]
            assert re.fullmatch(r"[a-f0-9]{64}",draft["draftSha256"])
            assert datetime.fromisoformat(draft["expiresAt"])-datetime.fromisoformat(draft["createdAt"])==timedelta(days=1)
            expect(drafts.get_by_role("heading",name=f"Черновик {draft_id}",exact=True)).to_be_visible()
            expect(drafts.get_by_text(draft["draftSha256"],exact=True)).to_be_visible()
            expect(drafts.get_by_text("0 USD, без провайдеров",exact=True)).to_be_visible()
            expect(drafts.get_by_text("не допущено к реальному аудиту",exact=False)).to_be_visible()
            page.get_by_role("button",name="Создать новую версию настроек",exact=True).click()
            page.get_by_label("Лимит страниц",exact=True).fill("101")
            page.get_by_role("button",name="Сохранить новую версию",exact=True).click()
            expect(page.get_by_text("Версия настроек №2",exact=False)).to_be_visible(timeout=20000)
            expect(drafts.get_by_role("heading",name=f"Черновик {draft_id}",exact=True)).to_be_visible(timeout=20000)
            expect(drafts.get_by_text(f"{config_id} (не текущая версия)",exact=True)).to_be_visible()
            latest_config=read(page,project_id)
            assert latest_config["configVersionId"]!=config_id
            assert single(read(page,project_id,"audit-drafts"))==draft
            drafts.get_by_role("button",name="Отозвать черновик",exact=True).click()
            with page.expect_response(lambda r:r.url==project_api+"/audit-drafts/"+draft_id+"/revoke" and r.request.method=="POST",timeout=20000) as revoke_response:
                drafts.get_by_role("button",name="Подтвердить отзыв черновика",exact=True).click()
            assert_status(revoke_response.value,200,project_api+"/audit-drafts/"+draft_id+"/revoke")
            expect(drafts.get_by_text("Отозван",exact=True)).to_be_visible(timeout=20000)
            revoked=single(read(page,project_id,"audit-drafts"))
            assert revoked["status"]=="REVOKED" and revoked["productionEligible"] is False
            for key in ("draftId","draftSha256","scopeVersionId","scopeSha256","configVersionId","catalogVersionId","ruleIds","createdAt","expiresAt","limits","estimatedMaxCost","currency","mode"):
                assert revoked[key]==draft[key], f"Immutable draft field changed: {key}"
            assert "OWNERSHIP_UNVERIFIED" in ready(read(page,project_id,"live-readiness"))
            assert read(page,project_id,"domain-claims/"+claim_id+"/verification-attempts")=={"items":[],"total":0}
            expect(verification.get_by_role("button",name="Проверить TXT (недоступно)",exact=True)).to_be_disabled()
            page.set_viewport_size({"width":390,"height":844})
            assert page.evaluate("document.documentElement.scrollWidth <= window.innerWidth"),"Horizontal page overflow"
            screenshot=os.environ.get("ADOPS_S2C_SMOKE_SCREENSHOT")
            if screenshot:
                path=Path(screenshot);path.parent.mkdir(parents=True,exist_ok=True);page.screenshot(path=str(path))
            print("Browser S2c enabled: PASS (no verification, pending scope, zero-cost immutable PREPARATION_ONLY draft, historical config, revoke, no authority, 390px).")
        assert_default_live_denied(page, project_id)
        assert_default_crawlseo_denied(page, project_id)
        assert_default_dashboard_empty(page)
        assert_default_canonry_denied(page, project_id)
        assert_default_graph_denied(page, project_id)
        assert_default_openseo_denied(page, project_id)
        assert_default_elmo_denied(page, project_id)
        assert_default_stored_empty(page, project_id)
        assert not blocked and not verify_requests and not live_mutations and not crawlseo_mutations, f"Unexpected origins/verifier/live/import calls: {blocked}, {verify_requests}, {live_mutations}, {crawlseo_mutations}"
        print("Browser S3a default denied: PASS (masked unavailable connection, no import controls or results, no mutation or provider call).")
        print("Browser S6a default empty: PASS (no automatically selected import or rule, no preview/launch, empty stored run history).")
        print("Browser S3d Elmo default denied: PASS (exact masked descriptor, no read controls or results, no mutation or model call).")
        print("Browser S3c OpenSEO default denied: PASS (exact masked descriptor, no read controls or results, no mutation or MCP call).")
        print("Browser S3b Canonry default denied: PASS (exact masked descriptor, no read controls or results, no mutation or provider call).")
        print("Browser S4a default empty: PASS (no automatically selected source, no score/export, invalid manual UUID blocked).")
        print("Browser S2d/S2e/S2f/S2g/S2h default denied: PASS (actual capability false, v1/v2/v3/v4/v5 supported catalog, no preview/consent/launch controls, empty real runs, no verification or live mutation request).")
    finally:
        browser.close()




