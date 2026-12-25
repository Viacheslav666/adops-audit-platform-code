"""S6a hosted browser UI fixture only. Synthetic plans/evaluation responses; no actual provider calls."""
import os,re,time,json
from datetime import datetime,timezone,timedelta
from urllib.parse import urlparse
from playwright.sync_api import sync_playwright,expect
if os.environ.get("ADOPS_SMOKE")!="fixture" or os.environ.get("ADOPS_STORED_UI_MOCK")!="fixture" or os.environ.get("ADOPS_DEV_USERNAME")!="fixture-owner":
    raise SystemExit("Explicit isolated-fixture opt-in required")
base=os.environ.get("ADOPS_SMOKE_WEB_URL","http://127.0.0.1:13000").rstrip("/")
origin=urlparse(base)
if not (origin.scheme=="http" and origin.hostname=="127.0.0.1" and origin.port and not (origin.path or origin.username or origin.password or origin.query or origin.fragment)):
    raise SystemExit("Loopback development URL only")
workspace_id="d5c0b9d8-4a56-37cd-bc1b-6d0c1306575b"
uid=lambda n:f"{n:08x}-0000-0000-0000-000000000001"
project_name=f"UI-S6a-synthetic-{time.time_ns()}"
browser_path=os.environ.get("ADOPS_CHROMIUM")
with sync_playwright() as pw:
    browser=pw.chromium.launch(**({"executable_path":browser_path} if browser_path else {}),timeout=20000)
    try:
        context=browser.new_context(viewport={"width":1440,"height":900},service_workers="block")
        blocked,seen=[],set()
        reads={}
        plan_posts,launch_posts=[],[]
        plan_path=run_path=None
        plan_body=plan=run=None
        def handler(route):
            req=route.request;url=urlparse(req.url)
            if (url.scheme,url.hostname,url.port)!=(origin.scheme,origin.hostname,origin.port):
                blocked.append("external origin");route.abort();return
            if req.method=="POST" and url.path==plan_path:
                if req.headers.get("x-workspace-id")!=workspace_id or req.post_data_json!=plan_body or plan_posts:
                    blocked.append("invalid immutable plan request");route.abort();return
                plan_posts.append(req.post_data_json)
                route.fulfill(status=201,content_type="application/json",body=json.dumps(plan));return
            if req.method=="POST" and url.path==run_path:
                key=req.headers.get("idempotency-key")
                body=req.post_data_json
                if req.headers.get("x-workspace-id")!=workspace_id or not key or not re.fullmatch(r"[A-Za-z0-9._:-]{16,128}",key) or body!={"planId":plan["planId"],"planHash":plan["planHash"]} or launch_posts and launch_posts[0]!=(key,body) or len(launch_posts)>=2:
                    blocked.append("unexpected launch/idempotency");route.abort();return
                launch_posts.append((key,body))
                # Simulated committed outcome followed by response loss. UI must use original request/key.
                if len(launch_posts)==1:route.abort();return
                route.fulfill(status=201,content_type="application/json",body=json.dumps(run));return
            if req.method!="GET" and any(x in url.path for x in ("/live-runs","/live-consents","/live-preview","/crawlseo-imports","/canonry-imports","/openseo-imports","/elmo-imports","/stored-import-plans","/stored-import-runs","/verify")):
                blocked.append("forbidden real mutation");route.abort();return
            if url.path in reads:
                if req.method!="GET" or url.query or req.headers.get("x-workspace-id")!=workspace_id:
                    blocked.append("unexpected fixture request");route.abort();return
                seen.add(url.path)
                value=reads[url.path]
                if url.path==run_path and not launch_posts:value={"items":[],"total":0}
                route.fulfill(status=200,content_type="application/json",body=json.dumps(value));return
            route.continue_()
        context.route("**/*",handler)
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
        now=datetime.now(timezone.utc).replace(microsecond=0)
        iso=lambda t:t.isoformat().replace("+00:00","Z")
        created=iso(now);imported=iso(now-timedelta(hours=1));observed=iso(now-timedelta(days=1));import_start=iso(now-timedelta(hours=1,minutes=1))
        iid,pid,rid,e1,e2=uid(2),uid(3),uid(4),uid(5),uid(6)
        sha="a"*64;norm="b"*64
        source_issues=[{"issueType":"redirect-chain","severity":"CRITICAL","urlSha256":sha,"sameDomain":True},{"issueType":"broken-page","severity":"WARNING","urlSha256":"c"*64,"sameDomain":True}]
        receipt={"metadata":{"auditId":"synthetic_audit","startUrlSha256":sha,"status":"COMPLETED","trigger":"manual","scheduledFor":None,"startedAt":iso(now-timedelta(days=1,minutes=20)),"completedAt":observed,"pagesCrawled":0,"pagesTotal":2,"ranLighthouse":False,"renderedJavaScript":False},"auditCoverage":"COMPLETED_SITE_COVERAGE_UNKNOWN","crawlStopTypes":[],"pagesCoverage":{"state":"COMPLETE_RETAINED","total":0,"returned":0},"pages":[],"issuesCoverage":{"state":"COMPLETE_RETAINED","total":2,"returned":2},"summary":[{"issueType":"broken-page","severity":"WARNING","count":1},{"issueType":"redirect-chain","severity":"CRITICAL","count":1}],"issues":source_issues,"sources":[{"phase":phase,"tool":tool,"ordinal":ordinal,"requestSha256":sha,"rawResponseSha256":norm,"rawResponseBytes":100,"fetchedAt":import_start} for ordinal,(phase,tool) in enumerate((("LIST","LIST_SITE_AUDITS"),("PAGES","GET_AUDIT_PAGES"),("ISSUES","GET_AUDIT_ISSUES"),("RECHECK","LIST_SITE_AUDITS")),1)],"normalizerRevision":"openseo-stored-audit-v1"}
        provider={"importId":iid,"projectId":p,"connectorId":uid(7),"configVersionId":cv,"providerProjectId":"project-1","providerAuditId":"synthetic_audit","expectedDomain":"example.com","bindingRevision":sha,"sourceVersion":"v0.1.37","status":"COMPLETED","createdAt":import_start,"startedAt":import_start,"finishedAt":imported,"reason":None,"authorizesMetricPass":False,"result":receipt}
        rules=["M-05","M-06","M-01"]
        plan_body={"configVersionId":cv,"catalogVersionId":"2026-12-23-v1","ruleIds":rules,"sourceImports":[{"source":"OPENSEO","importId":iid}],"maxAgeDays":7,"importantUrlSha256":[sha]}
        plan={"planId":pid,"planHash":sha,"projectId":p,"configVersionId":cv,"catalogVersionId":"2026-12-23-v1","createdAt":created,"expiresAt":iso(now+timedelta(minutes=15)),"mode":"STORED_IMPORT_ONLY","ruleIds":rules,"sources":[{"source":"OPENSEO","importId":iid,"configVersionId":cv,"sourceVersion":"v0.1.37","normalizerRevision":"openseo-stored-audit-v1","bindingRevision":sha,"normalizedSha256":norm,"importedAt":imported,"observationAt":observed,"ageBasis":"AUDIT_COMPLETED","freshness":"FRESH"}],"maxAgeDays":7,"importantUrlSha256":[sha],"supportedRuleIds":["M-05","M-06"],"unsupportedRuleIds":["M-01"]}
        run={"runId":rid,"projectId":p,"planId":pid,"mode":"STORED_IMPORT_ONLY","status":"COMPLETED_PARTIAL","configVersionId":cv,"catalogVersionId":"2026-12-23-v1","createdAt":created,"finishedAt":created,"selected":3,"executionCounts":{"QUEUED":0,"RUNNING":0,"COMPLETED":2,"SKIPPED":1,"ERROR":0,"CANCELLED":0},"verdictCounts":{"PASS":0,"FAIL":1,"PARTIAL":1,"NO_DATA":1,"NOT_APPLICABLE":0,"MANUAL_REVIEW":0},"coverage":{"numerator":0,"denominator":3,"value":0},"informative":0,"quality":None}
        rows=[{"ruleId":"M-05","status":"COMPLETED","verdict":"FAIL","complete":False,"reasonCodes":["REDIRECT_CHAIN_OR_LOOP"],"missingSources":["INTERNAL_LINK_REFERRERS","REDIRECT_TARGETS"],"evidenceIds":[e1],"matchedEvidenceCount":1,"omittedEvidenceCount":0},{"ruleId":"M-06","status":"COMPLETED","verdict":"PARTIAL","complete":False,"reasonCodes":["HTTP_ERROR_CANDIDATE"],"missingSources":["GSC","FULL_URL_INVENTORY"],"evidenceIds":[e2],"matchedEvidenceCount":1,"omittedEvidenceCount":0},{"ruleId":"M-01","status":"SKIPPED","verdict":"NO_DATA","complete":False,"reasonCodes":["RULE_UNSUPPORTED"],"missingSources":[],"evidenceIds":[],"matchedEvidenceCount":0,"omittedEvidenceCount":0}]
        evidence=[{"evidenceId":eid,"source":"OPENSEO","importId":iid,"normalizedSha256":norm,"kind":"ISSUE","ordinal":n} for n,eid in enumerate((e1,e2),1)]
        plan_path=path+"/stored-import-plans";run_path=path+"/stored-import-runs"
        reads.update({path+"/openseo-imports":{"items":[provider],"total":1},run_path:{"items":[run],"total":1},plan_path+"/"+pid:plan,run_path+"/"+rid:run,run_path+"/"+rid+"/rules":{"items":rows,"total":3},run_path+"/"+rid+"/evidence":{"items":evidence,"total":2}})
        panel=page.get_by_role("region",name="Локальная оценка сохранённых импортов",exact=True)
        expect(panel.get_by_role("button",name="Открыть локальную оценку",exact=True)).to_be_visible()
        panel.get_by_role("button",name="Открыть локальную оценку",exact=True).click()
        prepare=panel.get_by_role("button",name="Подготовить неизменяемый локальный план",exact=True)
        expect(prepare).to_be_disabled()
        selector=panel.get_by_role("combobox",name="Сохранённый импорт OpenSEO",exact=True)
        expect(selector).to_have_value("")
        selector.select_option(value=iid)
        panel.get_by_label("Максимальный возраст источника (дней)",exact=True).fill("7")
        panel.get_by_label("SHA-256 важных точных URL (необязательно, до 100)",exact=True).fill(sha)
        panel.get_by_text("Выбор правил каталога",exact=True).click()
        for rule in rules:panel.get_by_role("checkbox",name=re.compile(r"^"+re.escape(rule)+r" ·")).check()
        expect(prepare).to_be_enabled()
        prepare.click()
        plan_panel=panel.get_by_role("region",name="Неизменяемый локальный план",exact=True)
        expect(plan_panel.get_by_text("OpenSEO · В пределах срока свежести",exact=True)).to_be_visible(timeout=20000)
        expect(plan_panel.get_by_text("3 / 2 / 1",exact=True)).to_be_visible()
        launch=panel.get_by_role("button",name="Выполнить локальную оценку сохранённых импортов",exact=True)
        expect(launch).to_be_disabled()
        panel.get_by_role("checkbox",name=re.compile(r"^Подтверждаю локальную оценку")).check()
        launch.click()
        expect(panel.get_by_text("Сохранена непроверенная попытка локальной оценки",exact=True)).to_be_visible(timeout=20000)
        retry=panel.get_by_role("button",name="Проверить попытку / повторить тот же локальный запуск",exact=True)
        expect(retry).to_be_enabled(timeout=20000)
        retry.click()
        result=panel.get_by_role("region",name="Результаты локальной оценки",exact=True)
        expect(result.get_by_text("Завершено частично (COMPLETED_PARTIAL)",exact=True)).to_be_visible(timeout=20000)
        # Check the exact summary term/value association, not the equally named filter option.
        coverage=result.locator("dt").filter(has_text=re.compile(r"^Охват выбранных правил$")).locator("xpath=following-sibling::dd[1]")
        quality=result.locator("dt").filter(has_text=re.compile(r"^Качество среди информативных$")).locator("xpath=following-sibling::dd[1]")
        expect(coverage).to_have_text("0/3 · 0%")
        expect(quality).to_have_text("Нет данных")
        expect(quality).to_be_visible()
        for rule_id,label,completion in (("M-05","Известное несоответствие при неполных данных","Локально обработано"),("M-06","Неполные данные","Локально обработано"),("M-01","Нет данных","Пропущено (не поддерживается)")):
            title=result.locator("ul.run-rules > li > strong").filter(has_text=re.compile(r"^"+re.escape(rule_id)+r" · [\s\S]+ · "+re.escape(label)+r"$"))
            expect(title).to_be_visible()
            expect(title.locator("xpath=..").get_by_text(completion+" · полный результат: нет.",exact=True)).to_be_visible()
        expect(result.get_by_role("heading",name="Доказательства (2)",exact=True)).to_be_visible()
        for ordinal in (1,2):
            expect(result.locator("ul.run-rules > li > strong").filter(has_text=re.compile(r"^OpenSEO · ISSUE №"+str(ordinal)+r"$"))).to_be_visible()
        assert len(plan_posts)==1 and len(launch_posts)==2 and launch_posts[0]==launch_posts[1]
        assert not blocked and set(reads)<=seen
        print("Browser S6a positive UI fixture: PASS (synthetic stored source and evaluation DTOs, response loss/replay same key; no actual backend evaluator or provider claim)")
    finally:
        browser.close()

