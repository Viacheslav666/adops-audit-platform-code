"""Actual local S6d browser smoke: explicit provider candidates without authenticated source remain NO_DATA. Synthetic owner-uploaded QUERY and GA4 receipts, hosted disposable PostgreSQL backend. No Google calls."""
import os,re,time,base64,hashlib,uuid
from datetime import datetime,timedelta
from zoneinfo import ZoneInfo
from urllib.parse import urlparse
from playwright.sync_api import sync_playwright,expect
if os.environ.get("ADOPS_SMOKE")!="fixture" or os.environ.get("ADOPS_DEV_USERNAME")!="fixture-owner":
    raise SystemExit("Explicit isolated-fixture opt-in required")
base=os.environ.get("ADOPS_SMOKE_WEB_URL","http://127.0.0.1:13000").rstrip("/")
origin=urlparse(base)
if not (origin.scheme=="http" and origin.hostname=="127.0.0.1" and origin.port and not (origin.path or origin.username or origin.password or origin.query or origin.fragment)):
    raise SystemExit("Loopback development URL only")
workspace_id="d5c0b9d8-4a56-37cd-bc1b-6d0c1306575b"
project_name=f"UI-S6d-synthetic-{time.time_ns()}"
browser_path=os.environ.get("ADOPS_CHROMIUM")
with sync_playwright() as pw:
    browser=pw.chromium.launch(**({"executable_path":browser_path} if browser_path else {}),timeout=20000)
    try:
        context=browser.new_context(viewport={"width":1440,"height":900},service_workers="block")
        blocked,plans,launches=[],[],[]
        plan_path=run_path=None
        def local_only(route):
            req=route.request;url=urlparse(req.url)
            if (url.scheme,url.hostname,url.port)!=(origin.scheme,origin.hostname,origin.port):
                blocked.append("external origin");route.abort();return
            if req.method=="POST" and url.path==plan_path:
                assert req.headers.get("x-workspace-id")==workspace_id
                plans.append(req.post_data_json);route.continue_();return
            if req.method=="POST" and url.path==run_path:
                assert req.headers.get("x-workspace-id")==workspace_id and req.headers.get("idempotency-key")
                launches.append(req.post_data_json);route.continue_();return
            if req.method!="GET" and any(x in url.path for x in ("/live-runs","/live-consents","/live-preview","/crawlseo-imports","/canonry-imports","/openseo-imports","/elmo-imports","/gsc-page-import","/gsc-query-import","/ga4-landing-import","/stored-import-plans","/stored-import-runs","/verify")):
                blocked.append("unexpected mutation");route.abort();return
            route.continue_()
        context.route("**/*",local_only)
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
        expect(option).to_have_count(1);p=option.get_attribute("value")
        assert p and re.fullmatch(r"[a-fA-F0-9]{8}(?:-[a-fA-F0-9]{4}){3}-[a-fA-F0-9]{12}",p)
        expect(project).to_have_value(p)
        path="/api/v1/projects/"+p;plan_path=path+"/stored-import-plans";run_path=path+"/stored-import-runs"
        headers={"Accept":"application/json","X-Workspace-Id":workspace_id}
        def read(endpoint):
            response=page.request.get(base+endpoint,headers=headers,max_redirects=0,timeout=20000)
            assert response.status==200,f"Expected successful local GET, got {response.status}"
            return response.json()
        def local_post(endpoint,body,key=None):
            assert endpoint in (path+"/gsc-query-import-previews",path+"/gsc-query-imports",path+"/ga4-landing-import-previews",path+"/ga4-landing-imports")
            csrf=read("/api/v1/csrf");h={**headers,csrf["headerName"]:csrf["token"],"Content-Type":"application/json"}
            if key:h["Idempotency-Key"]=key
            response=page.request.post(base+endpoint,headers=h,data=body,max_redirects=0,timeout=20000)
            assert response.status==201,f"Expected fixture setup success, got {response.status}"
            return response.json()
        cv=read(path)["configVersionId"];assert read(run_path)=={"items":[],"total":0}
        # Synthetic QUERY and two GA4 CSV reports. No user file, no network to report URLs.
        today=datetime.now(ZoneInfo("America/Los_Angeles")).date()
        start=(today-timedelta(days=28)).isoformat();end=(today-timedelta(days=1)).isoformat()
        csv=b"Query,Clicks,Impressions,CTR,Position\nsynthetic-a,5,100,5%,4\nsynthetic-b,1,99,1%,20\n"
        preview=local_post(path+"/gsc-query-import-previews",{"configVersionId":cv,"property":"https://example.com/","searchType":"WEB","scope":"OVERALL","startDate":start,"endDate":end,"country":None,"device":None,"ownerDeclaredFinal":True,"confirmOnlyDeclaredFilters":True,"locale":"EN","delimiter":"COMMA","decimalSeparator":"DOT","ctrFormat":"PERCENT_SUFFIX","columnMap":{"query":0,"clicks":1,"impressions":2,"ctr":3,"position":4},"fileBase64":base64.b64encode(csv).decode("ascii")})
        assert preview["result"]["sourceTrust"]=="OWNER_UPLOADED_UNVERIFIED" and preview["result"]["rawFileSha256"]==hashlib.sha256(csv).hexdigest()
        imported=local_post(path+"/gsc-query-imports",{"previewId":preview["previewId"],"previewHash":preview["previewHash"],"confirmOwnerUpload":True},str(uuid.uuid4()))
        qid=imported["importId"];assert imported["result"]==preview["result"]
        ga_today=datetime.now(ZoneInfo("UTC")).date()
        def ga4_import(period_start,period_end,csv):
            body={"configVersionId":cv,"propertyId":"123456789","propertyTimezone":"UTC","declaredOrigin":"https://example.com/","startDate":period_start.isoformat(),"endDate":period_end.isoformat(),"sessionSource":"google","sessionMedium":"organic","confirmSingleWebHostname":True,"confirmOnlyDeclaredFilters":True,"thresholding":"NOT_APPLIED","sampling":"NOT_APPLIED","locale":"EN","delimiter":"COMMA","columnMap":{"landingPage":0,"sessions":1,"engagedSessions":2},"fileBase64":base64.b64encode(csv).decode("ascii")}
            pv=local_post(path+"/ga4-landing-import-previews",body)
            out=local_post(path+"/ga4-landing-imports",{"previewId":pv["previewId"],"previewHash":pv["previewHash"],"confirmOwnerUpload":True},str(uuid.uuid4()))
            assert out["result"]==pv["result"] and out["result"]["sourceTrust"]=="OWNER_UPLOADED_UNVERIFIED"
            return out
        cur=ga4_import(ga_today-timedelta(days=28),ga_today-timedelta(days=1),b"Landing page,Sessions,Engaged sessions\n/synthetic?fixture=1,5,2\n(other),2,1\n")
        old=ga4_import(ga_today-timedelta(days=56),ga_today-timedelta(days=29),b"Landing page,Sessions,Engaged sessions\n/synthetic?fixture=1,10,3\n(other),20,1\n")
        cid,bid=cur["importId"],old["importId"];assert cid!=bid
        panel=page.get_by_role("region",name="Локальная оценка сохранённых импортов",exact=True)
        panel.get_by_role("button",name="Открыть локальную оценку",exact=True).click()
        prepare=panel.get_by_role("button",name="Подготовить неизменяемый локальный план",exact=True)
        query=panel.get_by_role("combobox",name="Сохранённый импорт GSC QUERY CSV (ручной, неподтверждённый)",exact=True)
        current=panel.get_by_role("combobox",name="Сохранённый импорт GA4 текущий период (ручной, неподтверждённый)",exact=True)
        baseline=panel.get_by_role("combobox",name="Сохранённый импорт GA4 базовый период (ручной, неподтверждённый)",exact=True)
        for choice in (query,current,baseline):expect(choice).to_have_value("")
        expect(prepare).to_be_disabled()
        query.select_option(value=qid);current.select_option(value=cid);baseline.select_option(value=cid)
        expect(panel.get_by_role("alert").filter(has_text="должны иметь разные идентификаторы")).to_be_visible()
        expect(panel.get_by_role("button",name="Выбрать 13 поддерживаемых правил",exact=True)).to_be_visible()
        panel.get_by_label("Максимальный возраст источника (дней)",exact=True).fill("7")
        panel.get_by_text("Выбор правил каталога",exact=True).click()
        legacy=["N-07","N-11","A-16","N-12"]
        candidates=["M-12","M-16","M-X2","F-03","M-V3","M-V4","N-36","N-40","N-42","A-10","S-09"]
        selected=legacy+candidates
        for rule in legacy:panel.get_by_role("checkbox",name=re.compile(r"^"+re.escape(rule)+r" ·")).check()
        panel.get_by_role("button",name="Добавить 11 правил наблюдений провайдеров",exact=True).click()
        expect(panel.get_by_role("button",name="Выбрать 24 поддерживаемых правил",exact=True)).to_be_visible()
        expect(prepare).to_be_disabled()
        baseline.select_option(value=bid)
        expect(prepare).to_be_enabled()
        with page.expect_response(lambda r:r.url==base+plan_path and r.request.method=="POST") as response:
            prepare.click()
        assert response.value.status==201
        plan_panel=panel.get_by_role("region",name="Неизменяемый локальный план",exact=True)
        expect(plan_panel.get_by_text("stored-import-evaluator-v4",exact=True)).to_be_visible(timeout=20000)
        expect(plan_panel.get_by_text("OWNER_UPLOADED_UNVERIFIED",exact=True)).to_have_count(1)
        expect(plan_panel.get_by_text("OWNER_UPLOADED_UNVERIFIED · GA4",exact=False)).to_have_count(2)
        expect(plan_panel.get_by_text("15 / 14 / 1",exact=True)).to_be_visible()
        pid=plan_panel.locator("dt").filter(has_text=re.compile(r"^ID плана$")).locator("xpath=following-sibling::dd[1]").inner_text()
        plan=read(plan_path+"/"+pid)
        assert plan["evaluatorRevision"]=="stored-import-evaluator-v4" and plan["importantUrlSha256"]==[] and set(plan["supportedRuleIds"])==set(legacy[:3]+candidates)
        sources={s["source"]:s for s in plan["sources"]}
        assert set(sources)=={"GSC_QUERY_CSV","GA4_LANDING_CURRENT_CSV","GA4_LANDING_BASELINE_CSV"}
        assert sources["GSC_QUERY_CSV"]["importId"]==qid and sources["GSC_QUERY_CSV"]["bindingRevision"]==preview["previewHash"] and sources["GSC_QUERY_CSV"]["ownerDeclaredFinal"] is True
        assert sources["GA4_LANDING_CURRENT_CSV"]["importId"]==cid and sources["GA4_LANDING_CURRENT_CSV"]["freshness"]=="FRESH"
        assert sources["GA4_LANDING_BASELINE_CSV"]["importId"]==bid and sources["GA4_LANDING_BASELINE_CSV"]["freshness"]=="STALE"
        assert all(s["sourceTrust"]=="OWNER_UPLOADED_UNVERIFIED" for s in sources.values())
        launch=panel.get_by_role("button",name="Выполнить локальную оценку сохранённых импортов",exact=True)
        expect(launch).to_be_disabled();panel.get_by_role("checkbox",name=re.compile(r"^Подтверждаю локальную оценку")).check()
        with page.expect_response(lambda r:r.url==base+run_path and r.request.method=="POST",timeout=30000) as response:
            launch.click()
        assert response.value.status==201
        result=panel.get_by_role("region",name="Результаты локальной оценки",exact=True)
        expect(result.get_by_text("Завершено частично (COMPLETED_PARTIAL)",exact=True)).to_be_visible(timeout=20000)
        expect(result.locator("dt").filter(has_text=re.compile(r"^Охват выбранных правил$")).locator("xpath=following-sibling::dd[1]")).to_have_text("0/15 · 0%")
        expect(result.locator("dt").filter(has_text=re.compile(r"^Качество среди информативных$")).locator("xpath=following-sibling::dd[1]")).to_have_text("Нет данных")
        for rule,label in (("N-07","Неполные данные"),("N-11","Неполные данные"),("A-16","Неполные данные"),("N-12","Нет данных")):
            expect(result.locator("ul.run-rules > li > strong").filter(has_text=re.compile(r"^"+re.escape(rule)+r" · [\s\S]+ · "+re.escape(label)+r"$"))).to_be_visible()
        history=read(run_path);assert history["total"]==len(history["items"])==1
        run=history["items"][0];rid=run["runId"]
        assert run["evaluatorRevision"]=="stored-import-evaluator-v4" and run["verdictCounts"]["PARTIAL"]==3 and run["verdictCounts"]["NO_DATA"]==12 and run["verdictCounts"]["FAIL"]==run["verdictCounts"]["PASS"]==0 and run["quality"] is None
        rules={r["ruleId"]:r for r in read(run_path+"/"+rid+"/rules")["items"]}
        assert "OWNER_DECLARED_QUERY_OPPORTUNITY" in rules["N-07"]["reasonCodes"] and "OWNER_DECLARED_GA4_LOWER_RETAINED_SESSIONS" in rules["N-11"]["reasonCodes"]
        assert set(rules["A-16"]["reasonCodes"])=={"OWNER_DECLARED_REPORT_FRESH","OWNER_DECLARED_BASELINE_PERIOD"}
        assert all(r["complete"] is False for r in rules.values())
        for rule in candidates:
            assert rules[rule]["status"]=="COMPLETED" and rules[rule]["verdict"]=="NO_DATA" and rules[rule]["reasonCodes"]==["SOURCE_MISSING_OR_STALE"] and rules[rule]["evidenceIds"]==[]
            expect(result.locator("ul.run-rules > li > strong").filter(has_text=re.compile(r"^"+re.escape(rule)+r" · [\s\S]+ · Нет данных$"))).to_be_visible()
        evidence=read(run_path+"/"+rid+"/evidence")["items"]
        assert len(evidence)==6 and {e["kind"] for e in evidence}=={"QUERY","LANDING","SUMMARY"} and all(e["sourceTrust"]=="OWNER_UPLOADED_UNVERIFIED" and e["normalizedSha256"]==sources[e["source"]]["normalizedSha256"] for e in evidence)
        query_e=next(e for e in evidence if e["kind"]=="QUERY");assert query_e["analyticsRow"]["impressions"]==100 and query_e["analyticsRow"]["position"]==4
        pairs=[e for e in evidence if e["kind"]=="LANDING"];assert len(pairs)==2 and len({e["analyticsRow"]["landingPathSha256"] for e in pairs})==1 and {e["analyticsRow"]["sessions"] for e in pairs}=={5,10}
        expect(result.get_by_text("Сравнимые сохранённые пары (1)",exact=True)).to_be_visible()
        result.get_by_text("Сравнимые сохранённые пары (1)",exact=True).click()
        expect(result.get_by_text("Текущий период: 5 сеансов; базовый период: 10 сеансов.",exact=True)).to_be_visible()
        expect(result.get_by_text("synthetic-a",exact=False)).to_have_count(0)
        expect(result.get_by_text("/synthetic?fixture=1",exact=False)).to_have_count(0)
        assert len(plans)==len(launches)==1 and {e["source"]:e["importId"] for e in plans[0]["sourceImports"]}=={"GSC_QUERY_CSV":qid,"GA4_LANDING_CURRENT_CSV":cid,"GA4_LANDING_BASELINE_CSV":bid} and launches[0]=={"planId":pid,"planHash":plan["planHash"]} and not blocked
        print("Browser S6d actual local stored source: PASS (manual QUERY and GA4 retain prior outcomes; all eleven authenticated-provider candidates NO_DATA without provider receipt, no provider traffic)")
    finally:
        browser.close()
