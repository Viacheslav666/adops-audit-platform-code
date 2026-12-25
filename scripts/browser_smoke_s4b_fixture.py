"""Hosted S4b browser UI fixture only. Synthetic Canonry, CrawlSEO and HTTP GET responses are not audit evidence."""
import os, re, time, json
from pathlib import Path
from urllib.parse import urlparse
from playwright.sync_api import sync_playwright, expect
if os.environ.get("ADOPS_SMOKE") != "fixture" or os.environ.get("ADOPS_DASHBOARD_CANONRY_UI_MOCK") != "fixture" or os.environ.get("ADOPS_DEV_USERNAME") != "fixture-owner":
    raise SystemExit("Explicit isolated dashboard fixture opt-in required")
base=os.environ.get("ADOPS_SMOKE_WEB_URL","http://127.0.0.1:13000").rstrip("/")
origin=urlparse(base)
if not (origin.scheme=="http" and origin.hostname=="127.0.0.1" and origin.port and not (origin.path or origin.username or origin.password or origin.query or origin.fragment)):
    raise SystemExit("Loopback development URL only")
workspace_id="d5c0b9d8-4a56-37cd-bc1b-6d0c1306575b"
uid=lambda n: f"{n:08x}-0000-0000-0000-000000000001"
project_name=f"UI-S4b-synthetic-fixture-{time.time_ns()}"
browser_path=os.environ.get("ADOPS_CHROMIUM")
with sync_playwright() as pw:
    browser=pw.chromium.launch(**({"executable_path":browser_path} if browser_path else {}),timeout=20000)
    try:
        context=browser.new_context(viewport={"width":1440,"height":900},service_workers="block",accept_downloads=True)
        blocked,seen=[],set()
        mocks={}
        def fixture_route(route):
            req=route.request; url=urlparse(req.url)
            if (url.scheme,url.hostname,url.port)!=(origin.scheme,origin.hostname,origin.port):
                blocked.append("external origin");route.abort();return
            if req.method!="GET" and any(x in url.path for x in ("/live-runs","/live-consents","/live-preview","/crawlseo-imports","/canonry-imports","/verify")):
                blocked.append("forbidden mutation");route.abort();return
            if url.path in mocks:
                if req.method!="GET" or url.query or req.headers.get("x-workspace-id")!=workspace_id:
                    blocked.append("unexpected fixture request");route.abort();return
                seen.add(url.path)
                route.fulfill(status=200,content_type="application/json",body=json.dumps(mocks[url.path]))
                return
            route.continue_()
        context.route("**/*", fixture_route)
        page=context.new_page()
        page.goto(base+"/",wait_until="domcontentloaded")
        page.get_by_role("link",name="Войти",exact=True).click()
        page.locator("input[name=username]").fill("fixture-owner")
        page.locator("input[name=password]").fill(os.environ["ADOPS_DEV_PASSWORD"])
        page.locator("button[type=submit]").click()
        expect(page.get_by_text("Версия каталога: 2026-12-23-v1",exact=True)).to_be_visible(timeout=20000)
        ws=page.get_by_role("combobox",name="Рабочая область",exact=True)
        expect(ws.locator("option").filter(has_text=re.compile(r"— OWNER$"))).to_have_count(1,timeout=20000)
        ws.select_option(value=workspace_id)
        page.get_by_label("Название",exact=True).fill(project_name)
        page.get_by_label("Адрес сайта",exact=True).fill("https://example.com/")
        page.get_by_role("button",name="Создать проект",exact=True).click()
        expect(page.get_by_role("heading",name=project_name,exact=True)).to_be_visible(timeout=20000)
        project=page.get_by_role("combobox",name="Проект",exact=True)
        option=project.locator("option").filter(has_text=re.compile(rf"^{re.escape(project_name)} · версия 1$"))
        expect(option).to_have_count(1)
        p=option.get_attribute("value")
        assert p and re.fullmatch(r"[a-fA-F0-9]{8}(?:-[a-fA-F0-9]{4}){3}-[a-fA-F0-9]{12}",p)
        expect(project).to_have_value(p)
        path="/api/v1/projects/"+p
        response=page.request.get(base+path,headers={"Accept":"application/json","X-Workspace-Id":workspace_id},max_redirects=0,timeout=10000)
        assert response.status==200
        cv=response.json()["configVersionId"]
        r,e,i=uid(8),uid(9),uid(10)
        run={"quotaRevision":"live-http-audit-v2","runId":r,"projectId":p,"status":"COMPLETED_PARTIAL","createdAt":"2026-12-23T12:32:00Z","configVersionId":cv,"catalogVersionId":"2026-12-23-v1","selected":4,"executionCounts":{"COMPLETED":3,"SKIPPED":1},"verdictCounts":{"PASS":1,"FAIL":1,"PARTIAL":0,"NO_DATA":1,"NOT_APPLICABLE":1,"MANUAL_REVIEW":0},"executionMode":"LIVE_HTTP_ONLY","informative":1,"coverage":{"numerator":1,"denominator":3,"value":1/3},"quality":1,"consentId":uid(6),"previewId":uid(5),"scopeVersionId":uid(4),"supportedRuleIds":["M-01","M-02","M-04"],"unsupportedRuleIds":["M-03"]}
        def row(id,status,verdict,complete,reason,refs,missing):
            return dict(ruleId=id,status=status,verdict=verdict,complete=complete,reason=reason,reasonCodes=[reason],evidenceIds=refs,missingSources=missing)
        rules=[row("M-01","COMPLETED","PASS",True,"MIRROR_POLICY_MATCH",[e],[]),row("M-02","COMPLETED","FAIL",False,"INCOMPLETE",[e],["CANONRY"]),row("M-04","COMPLETED","NOT_APPLICABLE",True,"NO_LEGACY_ALIAS_POLICY",[],[]),row("M-03","SKIPPED","NO_DATA",False,"POLICY_MISSING",[],[])]
        evidence=[dict(evidenceId=e,ruleId="M-01",ruleIds=["M-01","M-02"],source="HTTP",observedAt="2026-12-23T12:32:01Z",fetchedAt="2026-12-23T12:32:02Z",artifactSha256="c"*64,artifactType="JSON",artifactBytes=256,normalizerRevision="acquired-audit-v1")]
        issue={"severity":"CRITICAL","type":"BROKEN_LINK","urlSha256":"d"*64,"sameDomain":True}
        receipt={"fetchedAt":"2026-12-23T12:20:02Z","crawlStartedAt":"2026-12-22T11:00:00Z","crawlFinishedAt":"2026-12-22T11:30:00Z","pagesFound":42,"providerIssuesFound":7,"healthScore":88,"visibleTotal":2,"bySeverity":{"CRITICAL":2,"WARNING":0,"INFO":0},"noindexPages":5,"noindexWarning":None,"requestedLimit":500,"coverage":"COMPLETE_VISIBLE_ISSUE_LIST","issues":[issue,issue],"rawResponseSha256":"e"*64,"rawResponseBytes":2048,"normalizerRevision":"crawlseo-issues-v1"}
        provider={"importId":i,"projectId":p,"connectorId":uid(3),"configVersionId":uid(7),"siteId":"site_123","expectedDomain":"example.com","bindingRevision":"f"*64,"crawlId":"crawl_456","sourceVersion":"v0.4.0","status":"COMPLETED","createdAt":"2026-12-23T12:20:00Z","startedAt":"2026-12-23T12:20:01Z","finishedAt":"2026-12-23T12:20:03Z","reason":None,"authorizesMetricPass":False,"result":receipt}
        canonry_id=uid(11)
        canonry_issue={"idSha256":"a"*64,"stableIdentity":True,"code":"READINESS_TIMEOUT","source":"PAGE_FINDING","severity":None,"factorId":None,"findingType":"TIMEOUT","disposition":"UNVERIFIED","affectedPages":1,"exampleUrlSha256":["b"*64],"examplesTruncated":False}
        canonry_receipt={"fetchedAt":"2026-12-23T12:20:02Z","runStatus":"PARTIAL","score":{"hasData":False,"aggregateScore":None,"auditedAt":None,"pagesDiscovered":12,"pagesAudited":0,"pagesSkipped":4,"pagesErrored":1,"historicalDomainVerified":True},"crawl":{"hasCrawlData":True,"complete":False,"termination":"limit","detailsAvailable":False,"schemaVersion":"1","engineVersion":"1","pagesDiscovered":12,"pagesFetched":4,"pagesEligible":3,"findings":2,"inventoryTotal":None},"pageCoverage":{"state":"UNAVAILABLE","total":None,"returned":0},"pages":[],"issueListCoverage":{"state":"COMPLETE_RETAINED","total":1,"returned":1},"issueCoverage":{"state":"PARTIAL","pageFindings":"PARTIAL","crossPage":"UNAVAILABLE","auditedPages":3,"pagesWithFindingEvidence":1,"pagesWithoutFindingEvidence":2,"omittedFindings":1,"attemptIdSha256":"a"*64,"observedAt":"2026-12-22T11:00:00Z"},"issues":[canonry_issue],"sources":[{"endpoint":endpoint,"requestSha256":"a"*64,"rawResponseSha256":"b"*64,"rawResponseBytes":100,"fetchedAt":"2026-12-23T12:20:02Z"} for endpoint in ("PROJECT","SCORE","CRAWL","ISSUES","PROJECT_RECHECK")],"normalizerRevision":"canonry-readiness-v1"}
        canonry={"importId":canonry_id,"projectId":p,"connectorId":uid(12),"configVersionId":cv,"providerProjectId":"project-1","providerProjectName":"synthetic-fixture","expectedDomain":"example.com","bindingRevision":"a"*64,"providerRunId":"synthetic_run_1","sourceVersion":"v7.200.0","status":"COMPLETED","createdAt":"2026-12-23T12:20:00Z","startedAt":"2026-12-23T12:20:01Z","finishedAt":"2026-12-23T12:20:03Z","reason":None,"authorizesMetricPass":False,"result":canonry_receipt}
        assert provider["configVersionId"]!=cv
        mocks.update({path+"/live-runs":{"items":[run],"total":1},path+"/live-runs/"+r:run,path+"/live-runs/"+r+"/rules":{"items":rules,"total":4},path+"/live-runs/"+r+"/evidence":{"items":evidence,"total":1},path+"/crawlseo-imports":{"items":[provider],"total":1},path+"/crawlseo-imports/"+i:provider,path+"/canonry-imports":{"items":[canonry],"total":1},path+"/canonry-imports/"+canonry_id:canonry})
        dashboard=page.get_by_role("region",name="Сводный аудит",exact=True)
        dashboard.get_by_role("button",name="Открыть сводный аудит",exact=True).click()
        live=dashboard.get_by_role("combobox",name="Терминальный HTTP-запуск",exact=True)
        crawl=dashboard.get_by_role("combobox",name="Завершённый импорт CrawlSEO (необязательно)",exact=True)
        canonry_choice=dashboard.get_by_role("combobox",name="Завершённый импорт Canonry (необязательно)",exact=True)
        expect(canonry_choice).to_have_value("")
        expect(live).to_have_value("")
        expect(crawl).to_have_value("")
        go=dashboard.get_by_role("button",name="Собрать сводку из выбранных данных",exact=True)
        expect(go).to_be_disabled()
        live.select_option(value=r)
        crawl.select_option(value=i)
        canonry_choice.select_option(value=canonry_id)
        go.click()
        expect(dashboard.get_by_text("Разные версии конфигурации:",exact=False)).to_be_visible(timeout=20000)
        expect(dashboard.locator("dd").filter(has_text=re.compile(r"^4 из 184$"))).to_have_count(1)
        expect(dashboard.locator("dd").filter(has_text=re.compile(r"^1/3 ·"))).to_have_count(1)
        expect(dashboard.locator("dd").filter(has_text=re.compile(r"^1/1 ·"))).to_have_count(1)
        expect(dashboard.get_by_text("88 из 100 (не качество HTTP-аудита)",exact=True)).to_be_visible()
        expect(dashboard.get_by_role("alert").filter(has_text="Известное несоответствие при неполных данных")).to_be_visible()
        expect(dashboard.get_by_text("Показано 7 из 7 записей.",exact=False)).to_be_visible()
        canonry_card=dashboard.get_by_role("region",name="Исторический запуск Canonry",exact=True)
        expect(canonry_card.get_by_text("Состояние исторического запуска: Частичный (PARTIAL).",exact=False)).to_be_visible()
        expect(canonry_card.get_by_text("Нет данных (не качество HTTP-аудита)",exact=True)).to_be_visible()
        expect(canonry_card.get_by_text("Полнота не доказана / недоступно: получено 0 из Нет данных.",exact=True)).to_be_visible()
        expect(canonry_card.get_by_text("Полный сохранённый список источника: получено 1 из 1.",exact=True)).to_be_visible()
        expect(canonry_card.get_by_text("PARTIAL / UNAVAILABLE",exact=True)).to_be_visible()
        export=dashboard.get_by_role("button",name="Скачать JSON-снимок сводного аудита",exact=True)
        with page.expect_download() as downloading: export.click()
        first=Path(downloading.value.path()).read_bytes()
        dashboard.get_by_role("combobox",name="Источник",exact=True).select_option(value="CANONRY")
        expect(dashboard.get_by_text("Показано 1 из 7 записей.",exact=False)).to_be_visible()
        expect(dashboard.get_by_text("Canonry · READINESS_TIMEOUT",exact=True)).to_be_visible()
        expect(dashboard.get_by_text("серьёзность: Не указана;",exact=False)).to_be_visible()
        with page.expect_download() as downloading: export.click()
        second=Path(downloading.value.path()).read_bytes()
        assert first==second
        snapshot=json.loads(first)
        assert snapshot=={"schemaVersion":"adops-dashboard-v2","projectId":p,"assembledAt":snapshot["assembledAt"],"live":{"run":run,"rules":rules,"evidence":evidence},"crawlseo":{"import":provider},"catalogVersion":"2026-12-23-v1","comparison":"DIFFERENT_CONFIG","canonry":{"import":canonry}}, "Export must contain exactly the synthetic snapshot"
        assert not blocked and set(mocks)<=seen, "Unexpected network or missing fixture reads"
        canonry_choice.select_option(value="")
        expect(export).to_have_count(0)
        dashboard.get_by_role("button",name="Собрать сводку из выбранных данных",exact=True).click()
        expect(export).to_be_visible(timeout=20000)
        with page.expect_download() as downloading: export.click()
        legacy=json.loads(Path(downloading.value.path()).read_bytes())
        assert legacy=={"schemaVersion":"adops-dashboard-v1","projectId":p,"assembledAt":legacy["assembledAt"],"live":{"run":run,"rules":rules,"evidence":evidence},"crawlseo":{"import":provider},"catalogVersion":"2026-12-23-v1","comparison":"DIFFERENT_CONFIG"}
        expect(dashboard.get_by_role("region",name="Исторический запуск Canonry",exact=True)).to_have_count(0)
        assert not blocked
        print("Browser S4b positive UI fixture: PASS (synthetic Canonry + other read-only responses, separate scores/coverage, exact v2 and v1 export; no backend/live/provider claim)")
    finally:
        browser.close()


