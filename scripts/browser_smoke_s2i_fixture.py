"""Synthetic UI-only v6 browser contract fixture. Local setup writes only; no proof, consent, launch or target requests reach backend."""
import argparse
import hashlib
import json
import os
import re
import time
import uuid
from datetime import datetime, timedelta, timezone
from pathlib import Path
from urllib.parse import urlparse
from playwright.sync_api import sync_playwright, expect

if os.environ.get("ADOPS_SMOKE") != "fixture" or os.environ.get("ADOPS_LIVE_V6_UI_MOCK") != "fixture":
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
project_name = f"UI-S2i-synthetic-{time.time_ns()}"
host = "example.com" # reserved documentation domain, never requested
target_url = f"https://{host}/"
robots_url = target_url+"robots.txt"
browser_path = os.environ.get("ADOPS_CHROMIUM")
uuid_pattern = r"[a-fA-F0-9]{8}(?:-[a-fA-F0-9]{4}){3}-[a-fA-F0-9]{12}"
mandatory = {"LIVE_MODE_UNAVAILABLE", "PRODUCTION_OWNERSHIP_UNAVAILABLE"}

def read(page, project_id, endpoint=""):
    assert re.fullmatch(uuid_pattern, project_id)
    assert endpoint in ("", "domain-claims", "scope-versions", "live-readiness", "audit-drafts", "live-capability", "live-runs", "crawlseo-connection", "crawlseo-imports", "canonry-connection", "canonry-imports", "openseo-connection", "openseo-imports", "elmo-connection", "elmo-imports", "stored-import-runs") or re.fullmatch(r"domain-claims/"+uuid_pattern+r"/verification-attempts", endpoint)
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


with sync_playwright() as pw:
    browser=pw.chromium.launch(**({"executable_path":browser_path} if browser_path else {}),timeout=20000)
    try:
        context=browser.new_context(viewport={"width":1440,"height":900},service_workers="block")
        blocked=[]; mutations=[]; fixture={}
        def route_local(route):
            req=route.request;u=urlparse(req.url)
            if (u.scheme,u.hostname,u.port)!=(origin.scheme,origin.hostname,origin.port):
                blocked.append("external");route.abort();return
            path=u.path;project=fixture.get("project")
            if project and path.startswith("/api/v1/projects/"+project+"/"):
                endpoint=path.split("/api/v1/projects/"+project+"/",1)[1]
                if endpoint=="live-capability" and req.method=="GET":
                    route.fulfill(json=fixture["capability"]);return
                if endpoint=="live-preview-v6" or endpoint.endswith("/live-preview-v6"):
                    assert req.method=="POST" and req.headers.get("x-workspace-id")==workspace_id and req.post_data_json==fixture["previewRequest"]
                    assert not mutations;mutations.append("preview");route.fulfill(status=200,json=fixture["preview"]);return
                if endpoint=="live-consents":
                    if req.method=="GET":route.fulfill(json={"items":[fixture["consent"]] if "consent" in mutations else [],"total":int("consent" in mutations)});return
                    assert req.method=="POST" and mutations==["preview"] and req.post_data_json=={"previewId":fixture["preview"]["previewId"],"previewSha256":fixture["preview"]["previewSha256"]}
                    mutations.append("consent");route.fulfill(status=201,json=fixture["consent"]);return
                if endpoint=="live-runs":
                    if req.method=="GET":route.fulfill(json={"items":[fixture["run"]] if "launch" in mutations else [],"total":int("launch" in mutations)});return
                    assert req.method=="POST" and mutations==["preview","consent"] and req.headers.get("idempotency-key") and req.post_data_json=={"consentId":fixture["consent"]["consentId"],"consentSha256":fixture["consent"]["consentSha256"]}
                    mutations.append("launch");route.fulfill(status=202,json=fixture["run"]);return
                rid=fixture["run"]["runId"]
                if endpoint=="live-runs/"+rid:route.fulfill(json=fixture["run"]);return
                if endpoint=="live-runs/"+rid+"/rules":route.fulfill(json={"items":fixture["rules"],"total":4});return
                if endpoint=="live-runs/"+rid+"/evidence":route.fulfill(json={"items":[fixture["evidence"]],"total":1});return
            if req.method!="GET" and any(x in path for x in ("/verify","/live-preview","/live-consents","/live-runs","/crawlseo-imports","/canonry-imports","/openseo-imports","/elmo-imports","/stored-import-runs")):
                blocked.append("unexpected mutation");route.abort();return
            route.continue_()
        context.route("**/*",route_local)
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

        # Actual local PREPARATION_ONLY setup: pending claim + exact scope + immutable draft.
        setup.get_by_label("Домен (имя хоста, без URL)",exact=True).fill(host)
        setup.get_by_role("button",name="Подготовить TXT-заявку",exact=True).click()
        expect(setup.get_by_role("heading",name=host,exact=True)).to_be_visible(timeout=20000)
        claim=single(read(page,project_id,"domain-claims"));claim_id=claim["claimId"]
        setup.get_by_label("URL 1",exact=True).fill(target_url)
        setup.get_by_role("combobox",name="Заявка 1",exact=True).select_option(value=claim_id)
        setup.get_by_role("button",name="Добавить URL",exact=True).click()
        setup.get_by_label("URL 2",exact=True).fill(robots_url)
        setup.get_by_role("combobox",name="Заявка 2",exact=True).select_option(value=claim_id)
        setup.get_by_role("button",name="Сохранить версию области",exact=True).click()
        expect(setup.get_by_role("heading",name="Версия области №1 · текущая",exact=True)).to_be_visible(timeout=20000)
        scope=single(read(page,project_id,"scope-versions"))
        picker=drafts.locator(".s2c-rule-picker")
        for rule_id in ("F-01","M-26","M-61","M-62"):
            picker.get_by_role("checkbox",name=re.compile(rf"^{rule_id}(?:\s|$)")).check()
        drafts.get_by_role("button",name="Сохранить подготовительный черновик",exact=True).click()
        expect(drafts.get_by_text("Подготовлен",exact=True)).to_be_visible(timeout=20000)
        draft=single(read(page,project_id,"audit-drafts"))
        assert read(page,project_id,"live-runs")=={"items":[],"total":0}
        assert read(page,project_id,"live-capability")["v6LiveHttpAvailable"] is False
        # Synthetic DTO only; actual live gate stays denied.
        uid=lambda:str(uuid.uuid4());sha="a"*64;now=datetime.now(timezone.utc);iso=lambda delta:(now+timedelta(seconds=delta)).isoformat().replace("+00:00","Z")
        v2=["M-01","M-02","M-03","M-04","M-08","M-10","M-26","M-27","M-28"];v3=sorted(v2+["X-01","M-X1","M-15","M-21","M-37","M-48a"]);v4=sorted(v3+["M-30","M-36","M-44","M-48b","M-54","M-55","M-72","M-73","X-02"]);v5=sorted(v4+["M-22","M-29","M-32","M-39","M-40","M-42","M-43","M-45","M-49","M-67","M-71"]);v6=sorted(v5+["F-01","M-61","M-62"])
        preview_id,consent_id,run_id,evidence_id=uid(),uid(),uid(),uid()
        declared=(now.replace(microsecond=0)-timedelta(seconds=1)).isoformat().replace("+00:00","Z")
        cell_s={"robotsUrl":robots_url,"targetUrl":target_url,"purpose":"SEARCH","agent":"searchbot","expectedDecision":"ALLOW"}
        cell_t={"robotsUrl":robots_url,"targetUrl":target_url,"purpose":"TRAINING","agent":"trainbot","expectedDecision":"DISALLOW"}
        pair={"robotsUrl":robots_url,"targetUrl":target_url,"searchAgent":"searchbot","trainingAgent":"trainbot"}
        ai={"ownerDecisionVersion":"fixture-owner-policy","ownerDeclaredAt":declared,"confirmOwnerPolicy":True,"cells":[cell_s,cell_t],"separationPairs":[pair]}
        policy={"ruleId":"M-26","robotsPaths":[{"robotsUrl":robots_url,"targetUrl":target_url,"agent":"testbot","shouldAllow":True,"fileRequired":True}]}
        required={"M-61":["AGENT_READINESS","BOT_PURPOSE_VERIFICATION","SERVER_ACCESS","VERIFIED_TRAFFIC"],"M-62":["AGENT_READINESS","BOT_PURPOSE_VERIFICATION","OWNER_POLICY_INDEPENDENT_VERIFICATION","TRAINING_COMPLIANCE"],"F-01":["AGENT_READINESS","BOT_PURPOSE_VERIFICATION","CDN_WAF_POLICY","SERVER_ACCESS","TRAINING_COMPLIANCE","USER_REQUEST_AGENT_POLICY","VERIFIED_TRAFFIC"]}
        def row(id,cells,pairs):
            return {"ruleId":id,"targetUrls":[robots_url],"evaluatorRevision":"ai-robots-declaration-evidence-v1","requiredSources":sorted(required[id]+["HTTP"]),"policy":dict(ai,ruleId=id,cells=cells,separationPairs=pairs)}
        rows=[row("F-01",[cell_s,cell_t],[pair]),{"ruleId":"M-26","targetUrls":sorted([target_url,robots_url]),"evaluatorRevision":"acquired-audit-v1","requiredSources":["CRAWLSEO","GSC_INSPECTIONS","HTTP"],"policy":policy},row("M-61",[cell_s],[]),row("M-62",[cell_t],[])]
        ids=["F-01","M-26","M-61","M-62"];linked=["F-01","M-61","M-62"]
        limit={"maxRequests":32,"maxDnsQueries":64,"maxBodyBytes":4194304,"maxHeaderBytes":32768,"maxRedirects":3,"maxConcurrency":1,"totalTimeoutMs":120000}
        reasons={"F-01":"AI_SEARCH_TRAINING_SEPARATION_MATCH","M-61":"AI_SEARCH_DECLARATION_MATCH","M-62":"AI_TRAINING_DECLARATION_MATCH"}
        rule_rows=[{"ruleId":id,"status":"COMPLETED","verdict":"PARTIAL","reason":reasons[id],"complete":False,"reasonCodes":[reasons[id]],"evidenceIds":[evidence_id],"missingSources":sorted(required[id])} if id!="M-26" else {"ruleId":id,"status":"COMPLETED","verdict":"NO_DATA","reason":"SOURCE_UNAVAILABLE","complete":False,"reasonCodes":["SOURCE_UNAVAILABLE"],"evidenceIds":[],"missingSources":["HTTP"]} for id in ids]
        fixture.update(project=project_id,capability={"dnsVerificationAvailable":False,"liveHttpAvailable":False,"v3LiveHttpAvailable":False,"v4LiveHttpAvailable":False,"v5LiveHttpAvailable":False,"v6LiveHttpAvailable":True,"blockers":[],"supportedRuleIds":["M-08"],"v2SupportedRuleIds":v2,"v3SupportedRuleIds":v3,"v4SupportedRuleIds":v4,"v5SupportedRuleIds":v5,"v6SupportedRuleIds":v6},
          previewRequest={"policies":[policy],"staticPolicies":[],"contentPolicies":[],"structurePolicies":[],"aiRobotsPolicy":ai},
          preview={"previewId":preview_id,"previewSha256":sha,"draftId":draft["draftId"],"scopeVersionId":scope["scopeVersionId"],"scopeSha256":scope["scopeSha256"],"configVersionId":config_id,"catalogVersionId":"2026-12-23-v1","ruleIds":ids,"supportedRuleIds":ids,"unsupportedRuleIds":[],"targets":[t["url"] for t in scope["targets"]],"missingUrl":None,"proofs":[{"claimId":claim_id,"attemptId":uid(),"validUntil":iso(1800),"receiptSha256":sha}],"limits":limit,"expectedMaxRequests":1,"expectedMaxDnsQueries":2,"expiresAt":iso(240),"eligible":True,"blockers":[],"estimatedMaxCost":0,"currency":"USD","quotaRevision":"live-http-audit-v6","rulePolicy":rows,"acquisitionRoots":[{"ordinal":1,"rootUrl":robots_url,"allowedUrls":[robots_url],"maxRedirects":0}]},
          consent={"consentId":consent_id,"consentSha256":sha,"previewId":preview_id,"expiresAt":iso(1200),"status":"APPROVED"},
          run={"runId":run_id,"projectId":project_id,"status":"COMPLETED_PARTIAL","createdAt":iso(0),"configVersionId":config_id,"catalogVersionId":"2026-12-23-v1","selected":4,"executionCounts":{"COMPLETED":4},"verdictCounts":{"PARTIAL":3,"NO_DATA":1},"executionMode":"LIVE_HTTP_ONLY","informative":0,"coverage":{"numerator":0,"denominator":4,"value":0},"quality":None,"quotaRevision":"live-http-audit-v6","consentId":consent_id,"previewId":preview_id,"scopeVersionId":scope["scopeVersionId"],"supportedRuleIds":ids,"unsupportedRuleIds":[]},rules=rule_rows)
        common={"targetUrlSha256":hashlib.sha256(target_url.encode("ascii")).hexdigest(),"decisionSource":"MATCHED_RULE","group":"EXACT","winningLineOrdinal":2,"winningSpecificity":1,"winningRuleSha256":"b"*64,"comparison":"MATCH"}
        facts={"bodyState":"READY_200_UTF8_TEXT","cells":[dict(common,cellOrdinal=1,purpose="SEARCH",agent="searchbot",expectedDecision="ALLOW",observedDecision="ALLOW"),dict(common,cellOrdinal=2,purpose="TRAINING",agent="trainbot",expectedDecision="DISALLOW",observedDecision="DISALLOW")],"pairs":[{"searchCellOrdinal":1,"trainingCellOrdinal":2,"comparison":"SEPARATION_MATCH"}]}
        fixture["evidence"]={"evidenceId":evidence_id,"ruleId":"F-01","ruleIds":linked,"source":"HTTP_AI_ROBOTS_DECLARATION","observedAt":iso(0),"fetchedAt":iso(0),"artifactSha256":sha,"artifactType":"JSON","artifactBytes":1000,"normalizerRevision":"ai-robots-declaration-evidence-v1","aiRobotsFacts":{"rootOrdinal":1,"hopIndex":0,"walkId":uid(),"dialIntentId":uid(),"targetSha256":hashlib.sha256(robots_url.encode("ascii")).hexdigest(),"bodySha256":sha,"bodyBytes":100,"status":200,"tlsVerified":True,"bodyComplete":True,"policySha256":sha,"ownerDecisionVersion":ai["ownerDecisionVersion"],"ownerDeclaredAt":declared,"ownerPolicyTrust":"OWNER_DECLARED_POLICY","authorizesMetricPass":False,"facts":facts}}
        page.reload(wait_until="domcontentloaded")
        page.get_by_role("combobox",name="Рабочая область",exact=True).select_option(value=workspace_id)
        page.get_by_role("combobox",name="Проект",exact=True).select_option(value=project_id)
        pilot=page.get_by_role("region",name="Пилот фактической HTTP-проверки",exact=True)
        mode=pilot.get_by_role("combobox",name="Режим HTTP-проверки",exact=True)
        expect(mode.locator('option[value="live-http-audit-v6"]')).to_be_enabled(timeout=20000)
        mode.select_option(value="live-http-audit-v6")
        pilot.get_by_role("combobox",name="Текущий подготовительный черновик с правилами v6",exact=True).select_option(value=draft["draftId"])
        pilot.get_by_role("checkbox",name="Задать явную политику M-26",exact=True).check()
        prepare=pilot.get_by_role("button",name="Сформировать серверный HTTP-предпросмотр v6",exact=True)
        expect(prepare).to_be_disabled()
        pilot.get_by_role("combobox",name="Точный URL /robots.txt",exact=True).select_option(value=robots_url)
        pilot.get_by_role("combobox",name="Проверяемый URL пути",exact=True).select_option(value=target_url)
        pilot.get_by_label("User-agent (точное имя)",exact=True).fill("testbot")
        pilot.get_by_role("combobox",name="Ожидаемый доступ",exact=True).select_option("true")
        pilot.get_by_role("combobox",name="Файл robots.txt обязателен",exact=True).select_option("true")
        editor=pilot.get_by_role("group",name="Явная политика AI robots",exact=True)
        editor.get_by_label("Метка версии декларации",exact=True).fill(ai["ownerDecisionVersion"])
        editor.get_by_label("Дата декларации владельца UTC",exact=True).fill(declared)
        for i,cell in enumerate((cell_s,cell_t),1):
            editor.get_by_role("button",name="Добавить явную ячейку AI robots",exact=True).click()
            editor.get_by_role("combobox",name=f"Корень robots.txt · ячейка {i}",exact=True).select_option(robots_url)
            editor.get_by_role("combobox",name=f"URL сравнения (не запрашивается) · ячейка {i}",exact=True).select_option(target_url)
            editor.get_by_role("combobox",name=f"Назначение · ячейка {i}",exact=True).select_option(cell["purpose"])
            editor.get_by_label(f"Точный продуктовый токен · ячейка {i}",exact=True).fill(cell["agent"])
            editor.get_by_role("combobox",name=f"Ожидание владельца · ячейка {i}",exact=True).select_option(cell["expectedDecision"])
        editor.get_by_role("button",name="Добавить явную пару F-01",exact=True).click()
        editor.get_by_role("combobox",name="Корень robots.txt · пара 1",exact=True).select_option(robots_url)
        editor.get_by_role("combobox",name="URL сравнения · пара 1",exact=True).select_option(target_url)
        editor.get_by_role("combobox",name="Токен SEARCH · пара 1",exact=True).select_option("searchbot")
        editor.get_by_role("combobox",name="Токен TRAINING · пара 1",exact=True).select_option("trainbot")
        owner_confirm=editor.get_by_role("checkbox",name=re.compile(r"^Подтверждаю собственную декларацию"))
        expect(prepare).to_be_disabled()
        owner_confirm.check()
        expect(prepare).to_be_enabled()
        # A base policy edit invalidates owner attestation even if URLs unchanged.
        pilot.get_by_label("User-agent (точное имя)",exact=True).fill("anotherbot")
        expect(owner_confirm).not_to_be_checked()
        expect(prepare).to_be_disabled()
        pilot.get_by_label("User-agent (точное имя)",exact=True).fill("testbot")
        owner_confirm.check()
        expect(prepare).to_be_enabled()
        expect(pilot.get_by_text("Локальный расчёт до серверного предпросмотра: 1 корней, максимум 1 GET / 2 DNS-запросов.",exact=True)).to_be_visible()
        assert not mutations
        prepare.click()
        expect(pilot.get_by_text("HTTP-аудит v6 · 1 корней получения.",exact=True)).to_be_visible(timeout=20000)
        expect(pilot.get_by_role("button",name="Дать согласие на этот HTTP-пилот",exact=True)).to_be_disabled()
        # Explicit consent checkbox and distinct launch.
        pilot.get_by_role("checkbox",name=re.compile(r"^Разрешаю получение")).check()
        pilot.get_by_role("button",name="Дать согласие на этот HTTP-пилот",exact=True).click()
        launch=pilot.get_by_role("button",name="Запустить HTTP-аудит по предпросмотру (v6)",exact=True)
        expect(launch).to_be_visible(timeout=20000)
        launch.click()
        expect(pilot.get_by_role("heading",name="HTTP-пилот "+run_id,exact=True)).to_be_visible(timeout=20000)
        expect(pilot.get_by_text("HTTP_AI_ROBOTS_DECLARATION",exact=False)).to_be_visible()
        expect(pilot.get_by_text("Охват: 0/4",exact=False)).to_contain_text("качество информативных результатов: нет данных")
        dashboard=page.get_by_role("region",name="Сводный аудит",exact=True)
        dashboard.get_by_role("button",name="Открыть сводный аудит",exact=True).click()
        dashboard.get_by_role("combobox",name="Терминальный HTTP-запуск",exact=True).select_option(value=run_id)
        dashboard.get_by_role("button",name="Собрать сводку из выбранных данных",exact=True).click()
        export=dashboard.get_by_role("button",name="Скачать JSON-снимок сводного аудита",exact=True)
        expect(export).to_be_visible(timeout=20000)
        with page.expect_download() as downloaded:
            export.click()
        snapshot=json.loads(Path(downloaded.value.path()).read_text(encoding="utf-8"))
        assert snapshot["schemaVersion"]=="adops-dashboard-v7" and snapshot["live"]["run"]["quality"] is None and snapshot["live"]["run"]["informative"]==0
        assert snapshot["live"]["evidence"]==[fixture["evidence"]] and robots_url not in json.dumps(snapshot) and target_url not in json.dumps(snapshot)
        assert mutations==["preview","consent","launch"] and not blocked
        # APIRequestContext bypasses route mocks; actual gate remained unused.
        assert read(page,project_id,"live-runs")=={"items":[],"total":0}
        print("Browser S2i synthetic UI contract PASS (independent v6 gate, exact one root, owner attestation and explicit consent/launch, PARTIAL/NO_DATA, no real HTTP or DNS calls)")
    finally:
        browser.close()
