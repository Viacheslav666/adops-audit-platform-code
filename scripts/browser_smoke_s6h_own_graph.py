"""S6h UI-only positive graph fixture. Local real project/session, only selected graph/detail and stored-plan/run DTOs mocked; no provider traffic."""
import os,re,time,uuid
from datetime import datetime,timedelta,timezone
from urllib.parse import urlparse
from playwright.sync_api import sync_playwright,expect
if os.environ.get("ADOPS_SMOKE")!="fixture" or os.environ.get("ADOPS_OWN_GRAPH_UI_MOCK")!="fixture" or os.environ.get("ADOPS_DEV_USERNAME")!="fixture-owner":
    raise SystemExit("Explicit isolated fixture opt-in required")
base=os.environ.get("ADOPS_SMOKE_WEB_URL","http://127.0.0.1:13000").rstrip("/")
origin=urlparse(base)
if not (origin.scheme=="http" and origin.hostname=="127.0.0.1" and origin.port and not(origin.path or origin.username or origin.password or origin.query or origin.fragment)):
    raise SystemExit("Loopback fixture only")
workspace="d5c0b9d8-4a56-37cd-bc1b-6d0c1306575b"
project_name="UI-S6h-synthetic-"+str(time.time_ns())
browser_path=os.environ.get("ADOPS_CHROMIUM")
with sync_playwright() as pw:
    browser=pw.chromium.launch(**({"executable_path":browser_path} if browser_path else {}),timeout=20000)
    try:
        context=browser.new_context(viewport={"width":1440,"height":900},service_workers="block")
        page=context.new_page();fixture={};mutations=[];blocked=[];graph_detail_reads=[]
        def local_only(route):
            req=route.request;u=urlparse(req.url)
            if (u.scheme,u.hostname,u.port)!=(origin.scheme,origin.hostname,origin.port):
                blocked.append("external origin");route.abort();return
            prefix=fixture.get("prefix")
            if prefix:
                endpoint=u.path.removeprefix(prefix) if u.path.startswith(prefix+"/") else ""
                if endpoint=="/canonry-graph-imports" and req.method=="GET":
                    route.fulfill(json={"items":[fixture["graph"]],"total":1});return
                if endpoint=="/canonry-graph-imports/"+fixture["graph"]["importId"] and req.method=="GET":
                    graph_detail_reads.append(endpoint);route.fulfill(json=fixture["graph"]);return
                if endpoint=="/stored-import-plans" and req.method=="POST":
                    assert not mutations and req.headers.get("x-workspace-id")==workspace and {**req.post_data_json,"ruleIds":sorted(req.post_data_json["ruleIds"])}=={**fixture["planRequest"],"ruleIds":sorted(fixture["planRequest"]["ruleIds"])}
                    mutations.append("plan");route.fulfill(status=201,json=fixture["plan"]);return
                if endpoint=="/stored-import-plans/"+fixture["plan"]["planId"] and req.method=="GET":
                    route.fulfill(json=fixture["plan"]);return
                if endpoint=="/stored-import-runs":
                    if req.method=="GET":route.fulfill(json={"items":[fixture["run"]] if "run" in mutations else [],"total":int("run" in mutations)});return
                    assert req.method=="POST" and mutations==["plan"] and req.headers.get("idempotency-key") and req.post_data_json=={"planId":fixture["plan"]["planId"],"planHash":fixture["plan"]["planHash"]}
                    mutations.append("run");route.fulfill(status=201,json=fixture["run"]);return
                run_path="/stored-import-runs/"+fixture["run"]["runId"]
                if endpoint==run_path and req.method=="GET":route.fulfill(json=fixture["run"]);return
                if endpoint==run_path+"/rules" and req.method=="GET":route.fulfill(json={"items":fixture["rules"],"total":2});return
                if endpoint==run_path+"/evidence" and req.method=="GET":route.fulfill(json={"items":fixture["evidence"],"total":6});return
            if req.method!="GET" and any(x in u.path for x in ("/canonry-graph-imports","/canonry-imports","/crawlseo-imports","/openseo-imports","/elmo-imports","/stored-import-plans","/stored-import-runs","/live-runs","/verify")):
                blocked.append("unexpected mutation");route.abort();return
            route.continue_()
        context.route("**/*",local_only)
        page.goto(base+"/",wait_until="domcontentloaded")
        page.get_by_role("link",name="Войти",exact=True).click()
        page.locator("input[name=username]").fill("fixture-owner")
        page.locator("input[name=password]").fill(os.environ["ADOPS_DEV_PASSWORD"])
        page.locator("button[type=submit]").click()
        expect(page.get_by_text("Версия каталога: 2026-12-23-v1",exact=True)).to_be_visible(timeout=20000)
        ws=page.get_by_role("combobox",name="Рабочая область",exact=True);ws.select_option(value=workspace)
        page.get_by_label("Название",exact=True).fill(project_name)
        page.get_by_label("Адрес сайта",exact=True).fill("https://example.com/")
        page.get_by_role("button",name="Создать проект",exact=True).click()
        expect(page.get_by_role("heading",name=project_name,exact=True)).to_be_visible(timeout=20000)
        project=page.get_by_role("combobox",name="Проект",exact=True)
        option=project.locator("option").filter(has_text=re.compile(rf"^{re.escape(project_name)} · версия 1$"));expect(option).to_have_count(1)
        p=option.get_attribute("value");assert p and re.fullmatch(r"[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}",p)
        expect(project).to_have_value(p)
        prefix="/api/v1/projects/"+p;headers={"Accept":"application/json","X-Workspace-Id":workspace}
        def read(endpoint):
            response=page.request.get(base+prefix+endpoint,headers=headers,max_redirects=0,timeout=20000);assert response.status==200
            return response.json()
        cv=read("")["configVersionId"];assert read("/canonry-graph-imports")=={"items":[],"total":0} and read("/stored-import-runs")=={"items":[],"total":0}
        uid=lambda:str(uuid.uuid4());h=lambda n:format(n,"064x");sha="a"*64;now=datetime.now(timezone.utc);iso=lambda delta:(now+timedelta(seconds=delta)).isoformat().replace("+00:00","Z")
        connector,iid,pid,rid=uid(),uid(),uid(),uid()
        observed,imported,created=iso(-3600),iso(-10),iso(0)
        shared={"connectorId":connector,"sourceVersion":"v7.200.0","providerProjectId":"project_123","providerProjectName":"fixture_project","expectedDomain":"example.com","providerSiteKey":"example.com","configVersionId":cv,"bindingRevision":sha}
        def node(n):return {"ordinal":n,"nodeKeySha256":h(n),"urlSha256":h(100+n),"pathSha256":h(200+n),"parentPathSha256":h(300+n),"pathDepth":n-1,"hasQuery":False,"finalUrlSha256":None,"finalUrlSameDomain":None,"canonicalUrlSha256":h(101) if n==3 else None,"canonicalSameDomain":True if n==3 else None,"urlVersionOfSha256":None,"urlVersionOfSameDomain":None,"discoverySourceKnown":"ROOT" if n==1 else "LINK","fetchStateKnown":"HTML","httpStatus":200,"indexabilityStateKnown":"INDEXABLE","inventoryEligible":True,"depth":n-1,"inboundUniqueEdges":1,"outboundUniqueEdges":1,"inboundOccurrences":1,"outboundOccurrences":1}
        def edge(i,a,b):return {"ordinal":i,"edgeKeySha256":h(500+i),"sourceNodeKeySha256":h(a),"sourceUrlSha256":h(100+a),"targetNodeKeySha256":h(b),"targetUrlSha256":h(100+b),"relation":"ANCHOR","internal":True,"followable":True,"occurrences":1,"followableOccurrences":1,"nofollowOccurrences":0,"anchorSamplesCount":0,"isTemplate":None,"templateRatio":None,"templateSource":"UNMEASURED","placementCounts":None}
        pages=[node(i) for i in (1,2,3)];edges=[edge(1,1,2),edge(2,2,3),edge(3,3,2)]
        result={"providerConfigRevision":1,"runStatus":"PARTIAL","fetchedAt":iso(-12),"observedAt":observed,"observationBasis":"SELECTED_RUN_CREATED_AT","crawl":{"complete":False,"detailsAvailable":True,"termination":None,"rootUrlSha256":h(101),"requestedRootUrlSha256":h(101),"rootNodeSha256":h(1),"versions":{"crawlSchemaSha256":None,"engineSha256":sha,"normalizationSha256":None,"indexabilitySha256":None,"linkScoreSha256":None},"effectiveOptionsSha256":sha,"counts":{"pagesDiscovered":3,"pagesFetched":3,"pagesEligible":3,"edges":3,"internalLinks":3,"findings":0},"inventory":None,"siteRecorded":False,"site":None,"selectedDate":observed[:10]},"pagesCoverage":{"state":"COMPLETE_RETAINED","total":3,"returned":3},"pages":pages,"edgesCoverage":{"state":"COMPLETE_RETAINED","total":3,"returned":3},"templateDetection":"UNAVAILABLE_LEGACY_SCAN","edges":edges,"sources":[{"endpoint":ep,"requestSha256":sha,"rawResponseSha256":sha,"rawResponseBytes":100,"fetchedAt":iso(-12)} for ep in ("PROJECT","CRAWL","PAGES","EDGES","CRAWL_RECHECK","PROJECT_RECHECK")],"normalizerRevision":"canonry-stored-graph-v1","normalizedSha256":sha}
        graph={**shared,"importId":iid,"projectId":p,"providerRunId":"run_123","status":"COMPLETED","createdAt":iso(-15),"startedAt":iso(-14),"finishedAt":imported,"reason":None,"authorizesMetricPass":False,"result":result}
        selected=["N-17","F-07"]
        policies=[{"ruleId":"F-07","pairs":[{"hubUrlSha256":h(102),"childUrlSha256":h(103)}]},{"ruleId":"N-17","ownTargetUrlSha256":[h(103)]}]
        source={"source":"CANONRY_GRAPH","importId":iid,"configVersionId":cv,"sourceVersion":"v7.200.0","normalizerRevision":"canonry-stored-graph-v1","bindingRevision":sha,"normalizedSha256":sha,"importedAt":imported,"observationAt":observed,"ageBasis":"SELECTED_RUN_CREATED_AT","freshness":"FRESH"}
        payload={"configVersionId":cv,"catalogVersionId":"2026-12-23-v1","ruleIds":selected,"sourceImports":[{"source":"CANONRY_GRAPH","importId":iid}],"maxAgeDays":7,"importantUrlSha256":[],"graphPolicies":policies}
        plan={"planId":pid,"planHash":sha,"projectId":p,"configVersionId":cv,"catalogVersionId":"2026-12-23-v1","createdAt":created,"expiresAt":iso(900),"mode":"STORED_IMPORT_ONLY","ruleIds":selected,"sources":[source],"maxAgeDays":7,"importantUrlSha256":[],"supportedRuleIds":selected,"unsupportedRuleIds":[],"evaluatorRevision":"stored-import-evaluator-v6","graphPolicies":policies}
        run={"runId":rid,"projectId":p,"planId":pid,"mode":"STORED_IMPORT_ONLY","status":"COMPLETED_PARTIAL","configVersionId":cv,"catalogVersionId":"2026-12-23-v1","createdAt":created,"finishedAt":created,"selected":2,"executionCounts":{"COMPLETED":2},"verdictCounts":{"PARTIAL":2},"coverage":{"numerator":0,"denominator":2,"value":0},"informative":0,"quality":None,"evaluatorRevision":"stored-import-evaluator-v6"}
        evidence=[{"evidenceId":uid(),"source":"CANONRY_GRAPH","importId":iid,"normalizedSha256":sha,"kind":kind,"ordinal":row["ordinal"],"graphRow":row} for kind,group in (("EDGE",edges),("PAGE",pages)) for row in group]
        def rule(rid,reasons,missing,group):
            refs={(x["kind"],x["ordinal"]) for x in group["refs"]}
            ids=[e["evidenceId"] for e in evidence if (e["kind"],e["ordinal"]) in refs]
            return {"ruleId":rid,"status":"COMPLETED","verdict":"PARTIAL","complete":False,"reasonCodes":reasons,"missingSources":missing,"evidenceIds":ids,"matchedEvidenceCount":len(ids),"omittedEvidenceCount":0,"authorizesMetricPass":False,"witnessGroups":[group]}
        refs=lambda *pairs:[{"kind":kind,"ordinal":ordinal} for kind,ordinal in pairs]
        rules=[rule("F-07",["RETAINED_RECIPROCAL_ANCHOR_PAIR"],["CMS_FACT_FRESHNESS","EDITOR_REVIEW","TOPIC_MAP"],{"hubUrlSha256":h(102),"childUrlSha256":h(103),"refs":refs(("PAGE",2),("EDGE",2),("PAGE",3),("EDGE",3))}),rule("N-17",["RETAINED_OWN_NAVIGATION_PATH"],["COMPETITOR_NAVIGATION","NAVIGATION_LABELS_EDITOR_REVIEW","TASK_MAPPING"],{"targetUrlSha256":h(103),"refs":refs(("PAGE",1),("EDGE",1),("PAGE",2),("EDGE",2),("PAGE",3))})]
        fixture.update(prefix=prefix,graph=graph,planRequest=payload,plan=plan,run=run,evidence=evidence,rules=rules)
        panel=page.get_by_role("region",name="Локальная оценка сохранённых импортов",exact=True)
        panel.get_by_role("button",name="Открыть локальную оценку",exact=True).click()
        graph_select=panel.get_by_role("combobox",name="Сохранённый импорт Canonry Graph (сохранённый граф)",exact=True)
        expect(graph_select).to_have_value("");graph_select.select_option(value=iid)
        panel.get_by_label("Максимальный возраст источника (дней)",exact=True).fill("7")
        panel.get_by_role("button",name="Добавить 2 правила собственных наблюдений графа",exact=True).click()
        editor=panel.get_by_role("region",name="Явные политики собственного графа v6",exact=True)
        for id in selected:editor.get_by_role("checkbox",name="Задать явную политику графа "+id,exact=True).check()
        prepare=panel.get_by_role("button",name="Подготовить неизменяемый локальный план",exact=True)
        expect(prepare).to_be_disabled()
        editor.get_by_label("Выбрать точную сохранённую цель N-17",exact=True).select_option(h(103))
        editor.get_by_role("button",name="Добавить цель N-17",exact=True).click()
        graph_select.select_option(value="");graph_select.select_option(value=iid)
        for id in selected:
            check=editor.get_by_role("checkbox",name="Задать явную политику графа "+id,exact=True);expect(check).not_to_be_checked();check.check()
        expect(prepare).to_be_disabled();assert not mutations
        editor.get_by_label("Выбрать точную сохранённую цель N-17",exact=True).select_option(h(103))
        editor.get_by_role("button",name="Добавить цель N-17",exact=True).click()
        editor.get_by_label("Выбрать сохранённый hub F-07",exact=True).select_option(h(102))
        editor.get_by_label("Выбрать сохранённый child F-07",exact=True).select_option(h(102))
        pair=editor.get_by_role("button",name="Добавить явную пару F-07",exact=True);expect(pair).to_be_disabled()
        editor.get_by_label("Выбрать сохранённый child F-07",exact=True).select_option(h(103));pair.click()
        expect(prepare).to_be_enabled();prepare.click()
        plan_panel=panel.get_by_role("region",name="Неизменяемый локальный план",exact=True)
        expect(plan_panel.get_by_text("stored-import-evaluator-v6",exact=True)).to_be_visible(timeout=20000)
        expect(plan_panel.get_by_text("2 / 2 / 0",exact=True)).to_be_visible()
        launch=panel.get_by_role("button",name="Выполнить локальную оценку сохранённых импортов",exact=True)
        expect(launch).to_be_disabled();assert mutations==["plan"] and not graph_detail_reads
        panel.get_by_role("checkbox",name=re.compile(r"^Подтверждаю локальную оценку")).check()
        launch.click()
        result_panel=panel.get_by_role("region",name="Результаты локальной оценки",exact=True)
        expect(result_panel.get_by_text("Завершено частично (COMPLETED_PARTIAL)",exact=True)).to_be_visible(timeout=20000)
        expect(result_panel.locator("dt").filter(has_text=re.compile(r"^Охват выбранных правил$")).locator("xpath=following-sibling::dd[1]")).to_have_text("0/2 · 0%")
        expect(result_panel.locator("dt").filter(has_text=re.compile(r"^Качество среди информативных$")).locator("xpath=following-sibling::dd[1]")).to_have_text("Нет данных")
        for rule_id,caption,expected in [("N-17","Наблюдаемый путь по сохранённому графу своего сайта (1)",["PAGE №1","EDGE №1","PAGE №2","EDGE №2","PAGE №3"]),("F-07","Две сохранённые ссылки в заданной паре (1)",["PAGE №2","EDGE №2","PAGE №3","EDGE №3"])]:
            row=result_panel.locator("ul.run-rules > li").filter(has=page.locator("strong").filter(has_text=re.compile(r"^"+rule_id+r" ·")))
            expect(row).to_have_count(1)
            summary=row.get_by_text(caption,exact=True);expect(summary).to_be_visible();summary.click()
            expect(row.locator("details > ol > li > ol > li > a")).to_have_text(expected)
        assert mutations==["plan","run"] and len(graph_detail_reads)==1 and not blocked
        assert read("/canonry-graph-imports")=={"items":[],"total":0} and read("/stored-import-runs")=={"items":[],"total":0}
        print("Browser S6h synthetic UI contract PASS (explicit selected graph+policies, full positive retained path; no provider or actual import/evaluation dispatched)")
    finally:
        browser.close()
