"""Actual local S6b browser smoke. Synthetic owner-uploaded GSC receipt, hosted disposable PostgreSQL backend. No Google calls."""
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
project_name=f"UI-S6b-synthetic-{time.time_ns()}"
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
            if req.method!="GET" and any(x in url.path for x in ("/live-runs","/live-consents","/live-preview","/crawlseo-imports","/canonry-imports","/openseo-imports","/elmo-imports","/gsc-page-import","/stored-import-plans","/stored-import-runs","/verify")):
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
            assert endpoint in (path+"/gsc-page-import-previews",path+"/gsc-page-imports")
            csrf=read("/api/v1/csrf");h={**headers,csrf["headerName"]:csrf["token"],"Content-Type":"application/json"}
            if key:h["Idempotency-Key"]=key
            response=page.request.post(base+endpoint,headers=h,data=body,max_redirects=0,timeout=20000)
            assert response.status==201,f"Expected fixture setup success, got {response.status}"
            return response.json()
        cv=read(path)["configVersionId"];assert read(run_path)=={"items":[],"total":0}
        # Synthetic exact stored GSC sample only. No file on the user's computer, no network to report URLs.
        today=datetime.now(ZoneInfo("America/Los_Angeles")).date()
        start=(today-timedelta(days=7)).isoformat();end=(today-timedelta(days=1)).isoformat()
        csv=b"Page,Clicks,Impressions,CTR,Position\nhttps://example.com/synthetic,5,200,2.5%,8\n"
        preview=local_post(path+"/gsc-page-import-previews",{"configVersionId":cv,"property":"https://example.com/","searchType":"WEB","scope":"OVERALL","startDate":start,"endDate":end,"country":None,"device":None,"pageEquals":None,"ownerDeclaredFinal":False,"confirmOnlyDeclaredFilters":True,"locale":"EN","delimiter":"COMMA","decimalSeparator":"DOT","ctrFormat":"PERCENT_SUFFIX","columnMap":{"page":0,"clicks":1,"impressions":2,"ctr":3,"position":4},"fileBase64":base64.b64encode(csv).decode("ascii")})
        assert preview["result"]["sourceTrust"]=="OWNER_UPLOADED_UNVERIFIED" and preview["result"]["rawFileSha256"]==hashlib.sha256(csv).hexdigest()
        imported=local_post(path+"/gsc-page-imports",{"previewId":preview["previewId"],"previewHash":preview["previewHash"],"confirmOwnerUpload":True},str(uuid.uuid4()))
        iid=imported["importId"];assert imported["result"]==preview["result"]
        panel=page.get_by_role("region",name="Локальная оценка сохранённых импортов",exact=True)
        panel.get_by_role("button",name="Открыть локальную оценку",exact=True).click()
        prepare=panel.get_by_role("button",name="Подготовить неизменяемый локальный план",exact=True)
        selector=panel.get_by_role("combobox",name="Сохранённый импорт GSC PAGE CSV (ручной, неподтверждённый)",exact=True)
        expect(selector).to_have_value("");expect(prepare).to_be_disabled()
        selector.select_option(value=iid)
        expect(panel.get_by_role("button",name="Выбрать 11 поддерживаемых правил",exact=True)).to_be_visible()
        panel.get_by_text("Выбор правил каталога",exact=True).click()
        selected=["M-X7","M-06","A-16","M-01"]
        for rule in selected:panel.get_by_role("checkbox",name=re.compile(r"^"+re.escape(rule)+r" ·")).check()
        expect(prepare).to_be_enabled()
        with page.expect_response(lambda r:r.url==base+plan_path and r.request.method=="POST") as response:
            prepare.click()
        assert response.value.status==201
        plan_panel=panel.get_by_role("region",name="Неизменяемый локальный план",exact=True)
        expect(plan_panel.get_by_text("stored-import-evaluator-v2",exact=True)).to_be_visible(timeout=20000)
        expect(plan_panel.get_by_text("OWNER_UPLOADED_UNVERIFIED",exact=True)).to_be_visible()
        expect(plan_panel.get_by_text("4 / 3 / 1",exact=True)).to_be_visible()
        pid=plan_panel.locator("dt").filter(has_text=re.compile(r"^ID плана$")).locator("xpath=following-sibling::dd[1]").inner_text()
        plan=read(plan_path+"/"+pid)
        assert plan["evaluatorRevision"]=="stored-import-evaluator-v2" and plan["importantUrlSha256"]==[] and set(plan["supportedRuleIds"])==set(selected[:3])
        source=plan["sources"][0]
        assert source["source"]=="GSC_PAGE_CSV" and source["importId"]==iid and source["sourceTrust"]=="OWNER_UPLOADED_UNVERIFIED"
        assert source["bindingRevision"]==preview["previewHash"] and source["ageBasis"]=="OWNER_DECLARED_REPORT_END" and source["freshness"]=="FRESH"
        assert source["startDate"]==start and source["endDate"]==end and source["ownerDeclaredFinal"] is False
        launch=panel.get_by_role("button",name="Выполнить локальную оценку сохранённых импортов",exact=True)
        expect(launch).to_be_disabled();panel.get_by_role("checkbox",name=re.compile(r"^Подтверждаю локальную оценку")).check()
        with page.expect_response(lambda r:r.url==base+run_path and r.request.method=="POST",timeout=30000) as response:
            launch.click()
        assert response.value.status==201
        result=panel.get_by_role("region",name="Результаты локальной оценки",exact=True)
        expect(result.get_by_text("Завершено частично (COMPLETED_PARTIAL)",exact=True)).to_be_visible(timeout=20000)
        expect(result.locator("dt").filter(has_text=re.compile(r"^Охват выбранных правил$")).locator("xpath=following-sibling::dd[1]")).to_have_text("0/4 · 0%")
        expect(result.locator("dt").filter(has_text=re.compile(r"^Качество среди информативных$")).locator("xpath=following-sibling::dd[1]")).to_have_text("Нет данных")
        for rule,label in (("M-X7","Неполные данные"),("M-06","Неполные данные"),("A-16","Неполные данные"),("M-01","Нет данных")):
            expect(result.locator("ul.run-rules > li > strong").filter(has_text=re.compile(r"^"+re.escape(rule)+r" · [\s\S]+ · "+re.escape(label)+r"$"))).to_be_visible()
        history=read(run_path);assert history["total"]==len(history["items"])==1
        run=history["items"][0];rid=run["runId"]
        assert run["evaluatorRevision"]=="stored-import-evaluator-v2" and run["verdictCounts"]["PARTIAL"]==3 and run["verdictCounts"]["NO_DATA"]==1 and run["verdictCounts"]["FAIL"]==run["verdictCounts"]["PASS"]==0 and run["quality"] is None
        rules={r["ruleId"]:r for r in read(run_path+"/"+rid+"/rules")["items"]}
        assert "OWNER_DECLARED_PAGE_OPPORTUNITY" in rules["M-X7"]["reasonCodes"] and "OWNER_DECLARED_HISTORICAL_LANDING" in rules["M-06"]["reasonCodes"] and "OWNER_DECLARED_REPORT_FRESH" in rules["A-16"]["reasonCodes"]
        assert all(r["complete"] is False for r in rules.values())
        evidence=read(run_path+"/"+rid+"/evidence")["items"]
        assert len(evidence)==2 and {e["kind"] for e in evidence}=={"PAGE","SUMMARY"} and all(e["sourceTrust"]=="OWNER_UPLOADED_UNVERIFIED" and e["importId"]==iid and e["normalizedSha256"]==source["normalizedSha256"] for e in evidence)
        assert len(plans)==len(launches)==1 and plans[0]["sourceImports"]==[{"source":"GSC_PAGE_CSV","importId":iid}] and launches[0]=={"planId":pid,"planHash":plan["planHash"]} and not blocked
        print("Browser S6b actual local stored manual source: PASS (synthetic unverified GSC receipt, v2 plan, partial-only results/evidence, no Google/other provider traffic)")
    finally:
        browser.close()
