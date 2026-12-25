"""Synthetic UI-only v5 browser contract fixture. Local setup writes only; no proof, consent, launch or target requests reach backend."""
import argparse
import os
import re
import time
import uuid
from datetime import datetime, timedelta, timezone
from pathlib import Path
from urllib.parse import urlparse
from playwright.sync_api import sync_playwright, expect

if os.environ.get("ADOPS_SMOKE") != "fixture" or os.environ.get("ADOPS_V5_UI_MOCK") != "fixture":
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
project_name = f"UI-S2h-synthetic-{time.time_ns()}"
host = "example.com" # reserved documentation domain, never requested
target_url = f"https://{host}/"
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
                if endpoint=="live-preview-v5" or endpoint.endswith("/live-preview-v5"):
                    assert req.method=="POST" and req.headers.get("x-workspace-id")==workspace_id and req.post_data_json=={"policies":[],"staticPolicies":[],"contentPolicies":[],"structurePolicies":[{"ruleId":"M-22","targets":[{"url":target_url,"expectedRelativeHrefTargets":{"a"*64:"b"*64}}]}]}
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
                if endpoint=="live-runs/"+rid+"/rules":route.fulfill(json={"items":fixture["rules"],"total":2});return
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
        setup.get_by_role("button",name="Сохранить версию области",exact=True).click()
        expect(setup.get_by_role("heading",name="Версия области №1 · текущая",exact=True)).to_be_visible(timeout=20000)
        scope=single(read(page,project_id,"scope-versions"))
        picker=drafts.locator(".s2c-rule-picker")
        for rule_id in ("M-22","M-29"):
            picker.get_by_role("checkbox",name=re.compile(rf"^{rule_id}(?:\s|$)")).check()
        drafts.get_by_role("button",name="Сохранить подготовительный черновик",exact=True).click()
        expect(drafts.get_by_text("Подготовлен",exact=True)).to_be_visible(timeout=20000)
        draft=single(read(page,project_id,"audit-drafts"))
        assert read(page,project_id,"live-runs")=={"items":[],"total":0}
        # Synthetic DTO only; backend actual live gate stays denied.
        uid=lambda:str(uuid.uuid4());sha="a"*64;now=datetime.now(timezone.utc);iso=lambda delta:(now+timedelta(seconds=delta)).isoformat().replace("+00:00","Z")
        v2=["M-01","M-02","M-03","M-04","M-08","M-10","M-26","M-27","M-28"];v3=sorted(v2+["X-01","M-X1","M-15","M-21","M-37","M-48a"]);v4=sorted(v3+["M-30","M-36","M-44","M-48b","M-54","M-55","M-72","M-73","X-02"]);v5=sorted(v4+["M-22","M-29","M-32","M-39","M-40","M-42","M-43","M-45","M-49","M-67","M-71"])
        preview_id,consent_id,run_id,evidence_id=uid(),uid(),uid(),uid()
        policy={"ruleId":"M-22","targets":[{"url":target_url,"expectedRelativeHrefTargets":{sha:"b"*64}}]}
        limit={"maxRequests":32,"maxDnsQueries":64,"maxBodyBytes":4194304,"maxHeaderBytes":32768,"maxRedirects":3,"maxConcurrency":1,"totalTimeoutMs":120000}
        fixture.update(project=project_id,capability={"dnsVerificationAvailable":False,"liveHttpAvailable":False,"v3LiveHttpAvailable":False,"v4LiveHttpAvailable":False,"v5LiveHttpAvailable":True,"blockers":[],"supportedRuleIds":["M-08"],"v2SupportedRuleIds":v2,"v3SupportedRuleIds":v3,"v4SupportedRuleIds":v4,"v5SupportedRuleIds":v5},
          preview={"previewId":preview_id,"previewSha256":sha,"draftId":draft["draftId"],"scopeVersionId":scope["scopeVersionId"],"scopeSha256":scope["scopeSha256"],"configVersionId":config_id,"catalogVersionId":"2026-12-23-v1","ruleIds":["M-22","M-29"],"supportedRuleIds":["M-22"],"unsupportedRuleIds":["M-29"],"targets":[target_url],"missingUrl":None,"proofs":[{"claimId":claim_id,"attemptId":uid(),"validUntil":iso(1800),"receiptSha256":sha}],"limits":limit,"expectedMaxRequests":1,"expectedMaxDnsQueries":2,"expiresAt":iso(240),"eligible":True,"blockers":[],"estimatedMaxCost":0,"currency":"USD","quotaRevision":"live-http-audit-v5","rulePolicy":[{"ruleId":"M-22","targetUrls":[target_url],"evaluatorRevision":"static-structure-evidence-v1","requiredSources":["ANCHOR_VALIDATION","HTTP","LINK_INVENTORY","RENDERED_DOM","TARGET_HTTP"],"policy":policy},{"ruleId":"M-29","targetUrls":[],"evaluatorRevision":"static-structure-evidence-v1","requiredSources":["EDITOR_REVIEW","HTTP","NAVIGATION_PATH","SECTION_INVENTORY","TARGET_HTTP"],"policy":None}],"acquisitionRoots":[{"ordinal":1,"rootUrl":target_url,"allowedUrls":[target_url],"maxRedirects":0}]},
          consent={"consentId":consent_id,"consentSha256":sha,"previewId":preview_id,"expiresAt":iso(1200),"status":"APPROVED"},
          run={"runId":run_id,"projectId":project_id,"status":"COMPLETED_PARTIAL","createdAt":iso(0),"configVersionId":config_id,"catalogVersionId":"2026-12-23-v1","selected":2,"executionCounts":{"COMPLETED":1,"SKIPPED":1},"verdictCounts":{"FAIL":1,"NO_DATA":1},"executionMode":"LIVE_HTTP_ONLY","informative":0,"coverage":{"numerator":0,"denominator":2,"value":0},"quality":None,"quotaRevision":"live-http-audit-v5","consentId":consent_id,"previewId":preview_id,"scopeVersionId":scope["scopeVersionId"],"supportedRuleIds":["M-22"],"unsupportedRuleIds":["M-29"]},
          rules=[{"ruleId":"M-22","status":"COMPLETED","verdict":"FAIL","reason":"RELATIVE_TARGET_MISMATCH","complete":False,"reasonCodes":["RELATIVE_TARGET_MISMATCH"],"evidenceIds":[evidence_id],"missingSources":["ANCHOR_VALIDATION","LINK_INVENTORY","RENDERED_DOM","TARGET_HTTP"]},{"ruleId":"M-29","status":"SKIPPED","verdict":"NO_DATA","reason":"POLICY_MISSING","complete":False,"reasonCodes":["POLICY_MISSING"],"evidenceIds":[],"missingSources":[]}])
        facts={"revision":"static-structure-evidence-v1","bodyState":"COMPLETE_UTF8_HTML","bodySha256":sha,"relative":{"relativeDeclarations":1,"matchedExpected":1,"matchedTarget":0,"mismatchedTarget":1,"unsupportedExpected":0,"baseAmbiguous":False},"htmlSitemap":{"declarations":1,"classified":1,"distinctMatchedSections":0,"expectedSections":0,"unsupported":0},"urlPath":{"pathChars":0,"tokenCount":0,"distinctTokens":0,"maxOccurrences":0,"repeatedOverPolicy":False,"longerThanPolicy":False,"excludedOccurrences":0},"anchors":{"internalAnchors":1,"emptySourceText":0,"genericSourceText":0,"withAriaLabel":0,"withAriaLabelledby":0,"withImageAlt":0,"unsupported":0},"breadcrumbs":{"blocks":0,"applicableLists":0,"expectedItems":0,"comparableItems":0,"matchingItems":0,"mismatchingItems":0,"unsupportedItems":0,"invalidJson":0,"jsonCapped":False},"imageAttributes":{"imageDeclarations":0,"excludedImages":0,"attributeSamples":0,"repeatCandidates":0,"listCandidates":0,"unsupportedAttributes":0},"hidden":{"hiddenAttributeElements":0,"displayNoneDeclarations":0,"visibilityHiddenDeclarations":0,"ariaHiddenTrueElements":0,"unsupportedStyle":0},"external":{"externalDeclarations":0,"registeredMatches":0,"matchingRel":0,"mismatchingRel":0,"unsupported":0},"hreflang":{"htmlDeclarations":0,"headerDeclarations":0,"matchedLanguage":0,"matchingTarget":0,"mismatchingTarget":0,"duplicateLanguage":0,"unsupported":0},"snippets":{"metaDeclarations":0,"headerDeclarations":0,"noindexObserved":False,"nosnippetObserved":False,"minMaxSnippet":None,"unlimitedObserved":False,"dataNosnippetElements":0,"unsupported":0,"policyMismatchCandidate":False},"contentSignals":{"groups":0,"signalLines":0,"knownFields":0,"matchingExpected":0,"mismatchingExpected":0,"conflictingExpected":0,"unspecifiedExpected":0,"experimentalUseFields":0,"unsupported":0},"findings":{"M-22":{"verdict":"FAIL","complete":False,"reasons":["RELATIVE_TARGET_MISMATCH"],"missingSources":["ANCHOR_VALIDATION","LINK_INVENTORY","RENDERED_DOM","TARGET_HTTP"]}},"parentMetricPassAuthorized":False}
        fixture["evidence"]={"evidenceId":evidence_id,"ruleId":"M-22","ruleIds":["M-22"],"source":"HTTP_STATIC_STRUCTURE","observedAt":iso(0),"fetchedAt":iso(0),"artifactSha256":sha,"artifactType":"JSON","artifactBytes":1000,"normalizerRevision":"static-structure-evidence-v1","structureFacts":{"rootOrdinal":1,"hopIndex":0,"walkId":uid(),"dialIntentId":uid(),"targetUrl":target_url,"bodySha256":sha,"bodyBytes":100,"status":200,"tlsVerified":True,"bodyComplete":True,"facts":facts}}
        page.reload(wait_until="domcontentloaded")
        page.get_by_role("combobox",name="Рабочая область",exact=True).select_option(value=workspace_id)
        page.get_by_role("combobox",name="Проект",exact=True).select_option(value=project_id)
        pilot=page.get_by_role("region",name="Пилот фактической HTTP-проверки",exact=True)
        mode=pilot.get_by_role("combobox",name="Режим HTTP-проверки",exact=True)
        expect(mode.locator('option[value="live-http-audit-v5"]')).to_be_enabled(timeout=20000)
        mode.select_option(value="live-http-audit-v5")
        pilot.get_by_role("combobox",name="Текущий подготовительный черновик с правилами v5",exact=True).select_option(value=draft["draftId"])
        pilot.get_by_role("checkbox",name="Задать явную политику структуры M-22",exact=True).check()
        prepare=pilot.get_by_role("button",name="Сформировать серверный HTTP-предпросмотр v5",exact=True)
        expect(prepare).to_be_disabled()
        pilot.get_by_role("combobox",name="URL первого ответа M-22 #1",exact=True).select_option(value=target_url)
        pilot.get_by_label("SHA-256 исходного относительного href и SHA-256 ожидаемого канонического URL (два хеша в строке)",exact=True).fill(sha+" "+"b"*64)
        expect(prepare).to_be_enabled()
        prepare.click()
        expect(pilot.get_by_text("HTTP-аудит v5 · 1 корней получения.",exact=True)).to_be_visible(timeout=20000)
        expect(pilot.get_by_role("button",name="Дать согласие на этот HTTP-пилот",exact=True)).to_be_disabled()
        # Explicit consent checkbox and distinct launch.
        pilot.get_by_role("checkbox",name=re.compile(r"^Разрешаю получение")).check()
        pilot.get_by_role("button",name="Дать согласие на этот HTTP-пилот",exact=True).click()
        launch=pilot.get_by_role("button",name="Запустить HTTP-аудит по предпросмотру (v5)",exact=True)
        expect(launch).to_be_visible(timeout=20000)
        launch.click()
        expect(pilot.get_by_role("heading",name="HTTP-пилот "+run_id,exact=True)).to_be_visible(timeout=20000)
        expect(pilot.get_by_text("HTTP_STATIC_STRUCTURE",exact=False)).to_be_visible()
        expect(pilot.get_by_text(re.compile(r"Охват: 0/2.*качество информативных результатов: нет данных"))).to_be_visible()
        assert mutations==["preview","consent","launch"] and not blocked
        # APIRequestContext bypasses route mocks; actual gate remained unused.
        assert read(page,project_id,"live-runs")=={"items":[],"total":0}
        print("Browser S2h synthetic UI contract PASS (independent v5 gate, explicit preview/consent/launch, incomplete FAIL, no real HTTP or DNS calls)")
    finally:
        browser.close()
