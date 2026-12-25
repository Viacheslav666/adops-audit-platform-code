"""S3i UI contract fixture only. Real local project/session; mocked graph read/registration/results. No provider traffic."""
import os,re,time,uuid
from datetime import datetime,timedelta,timezone
from urllib.parse import urlparse
from playwright.sync_api import sync_playwright,expect
if os.environ.get("ADOPS_SMOKE")!="fixture" or os.environ.get("ADOPS_GRAPH_UI_MOCK")!="fixture" or os.environ.get("ADOPS_DEV_USERNAME")!="fixture-owner":
    raise SystemExit("Explicit isolated fixture opt-in required")
base=os.environ.get("ADOPS_SMOKE_WEB_URL","http://127.0.0.1:13000").rstrip("/")
origin=urlparse(base)
if not (origin.scheme=="http" and origin.hostname=="127.0.0.1" and origin.port and not(origin.path or origin.username or origin.password or origin.query or origin.fragment)):
    raise SystemExit("Loopback fixture only")
workspace="d5c0b9d8-4a56-37cd-bc1b-6d0c1306575b"
project_name="UI-S3i-synthetic-"+str(time.time_ns())
browser_path=os.environ.get("ADOPS_CHROMIUM")
with sync_playwright() as pw:
    browser=pw.chromium.launch(**({"executable_path":browser_path} if browser_path else {}),timeout=20000)
    try:
        context=browser.new_context(viewport={"width":1440,"height":900},service_workers="block")
        page=context.new_page()
        fixture={};mutations=[];blocked=[]
        def local_only(route):
            req=route.request;u=urlparse(req.url)
            if (u.scheme,u.hostname,u.port)!=(origin.scheme,origin.hostname,origin.port):
                blocked.append("external origin");route.abort();return
            prefix=fixture.get("prefix")
            if prefix and u.path==prefix+"/canonry-graph-connection" and req.method=="GET":
                route.fulfill(json=fixture["connection"]);return
            if prefix and u.path==prefix+"/canonry-graph-imports":
                if req.method=="GET":
                    route.fulfill(json={"items":[fixture["run"]] if mutations else [],"total":int(bool(mutations))});return
                assert req.method=="POST" and req.headers.get("x-workspace-id")==workspace and req.headers.get("idempotency-key")
                assert not mutations and req.post_data_json==fixture["body"]
                mutations.append(req.post_data_json);route.fulfill(status=202,json=fixture["run"]);return
            if prefix and u.path==prefix+"/canonry-graph-imports/"+fixture["run"]["importId"] and req.method=="GET":
                route.fulfill(json=fixture["run"]);return
            if req.method!="GET" and any(x in u.path for x in ("/canonry-graph-imports","/canonry-imports","/crawlseo-imports","/openseo-imports","/elmo-imports","/stored-import-runs","/live-runs","/verify")):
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
        page.get_by_label("Адрес сайта",exact=True).fill("https://www.example.com/")
        page.get_by_role("button",name="Создать проект",exact=True).click()
        expect(page.get_by_role("heading",name=project_name,exact=True)).to_be_visible(timeout=20000)
        project=page.get_by_role("combobox",name="Проект",exact=True)
        option=project.locator("option").filter(has_text=re.compile(rf"^{re.escape(project_name)} · версия 1$"));expect(option).to_have_count(1)
        p=option.get_attribute("value");assert p and re.fullmatch(r"[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}",p)
        expect(project).to_have_value(p)
        prefix="/api/v1/projects/"+p;headers={"Accept":"application/json","X-Workspace-Id":workspace}
        def read(endpoint):
            response=page.request.get(base+prefix+endpoint,headers=headers,max_redirects=0,timeout=20000)
            assert response.status==200
            return response.json()
        cv=read("")["configVersionId"]
        assert read("/canonry-graph-connection")["available"] is False and read("/canonry-graph-imports")=={"items":[],"total":0}
        uid=lambda:str(uuid.uuid4());sha="a"*64;b="b"*64;c="c"*64;d="d"*64
        now=datetime.now(timezone.utc);iso=lambda delta:(now+timedelta(seconds=delta)).isoformat().replace("+00:00","Z")
        connector,iid=uid(),uid()
        shared={"connectorId":connector,"sourceVersion":"v7.200.0","providerProjectId":"project_123","providerProjectName":"fixture_project","expectedDomain":"www.example.com","providerSiteKey":"example.com","configVersionId":cv,"bindingRevision":sha}
        node={"ordinal":1,"nodeKeySha256":b,"urlSha256":c,"pathSha256":d,"parentPathSha256":d,"pathDepth":0,"hasQuery":False,"finalUrlSha256":c,"finalUrlSameDomain":True,"canonicalUrlSha256":None,"canonicalSameDomain":None,"urlVersionOfSha256":None,"urlVersionOfSameDomain":None,"discoverySourceKnown":"ROOT","fetchStateKnown":"HTML","httpStatus":200,"indexabilityStateKnown":"INDEXABLE","inventoryEligible":True,"depth":0,"inboundUniqueEdges":0,"outboundUniqueEdges":1,"inboundOccurrences":0,"outboundOccurrences":2}
        edge={"ordinal":1,"edgeKeySha256":d,"sourceNodeKeySha256":b,"sourceUrlSha256":c,"targetNodeKeySha256":None,"targetUrlSha256":sha,"relation":"ANCHOR","internal":True,"followable":True,"occurrences":2,"followableOccurrences":1,"nofollowOccurrences":1,"anchorSamplesCount":1,"isTemplate":None,"templateRatio":None,"templateSource":"UNMEASURED","placementCounts":None}
        result={"providerConfigRevision":1,"runStatus":"PARTIAL","fetchedAt":iso(0),"observedAt":None,"observationBasis":"UNKNOWN","crawl":{"complete":False,"detailsAvailable":True,"termination":None,"rootUrlSha256":c,"requestedRootUrlSha256":c,"rootNodeSha256":b,"versions":{"crawlSchemaSha256":None,"engineSha256":sha,"normalizationSha256":None,"indexabilitySha256":None,"linkScoreSha256":None},"effectiveOptionsSha256":sha,"counts":{"pagesDiscovered":2,"pagesFetched":1,"pagesEligible":1,"edges":2,"internalLinks":None,"findings":0},"inventory":None,"siteRecorded":False,"site":None,"selectedDate":now.date().isoformat()},"pagesCoverage":{"state":"COMPLETE_RETAINED","total":1,"returned":1},"pages":[node],"edgesCoverage":{"state":"COMPLETE_RETAINED","total":1,"returned":1},"templateDetection":"UNAVAILABLE_LEGACY_SCAN","edges":[edge],"sources":[{"endpoint":ep,"requestSha256":sha,"rawResponseSha256":b,"rawResponseBytes":100,"fetchedAt":iso(0)} for ep in ("PROJECT","CRAWL","PAGES","EDGES","CRAWL_RECHECK","PROJECT_RECHECK")],"normalizerRevision":"canonry-stored-graph-v1","normalizedSha256":sha}
        fixture.update(prefix=prefix,connection={**shared,"available":True,"blockers":[]},body={k:v for k,v in shared.items() if k!="sourceVersion"}|{"providerRunId":"run_123","confirmReadExisting":True},run={**shared,"importId":iid,"projectId":p,"providerRunId":"run_123","status":"COMPLETED","createdAt":iso(-2),"startedAt":iso(-1),"finishedAt":iso(0),"reason":None,"authorizesMetricPass":False,"result":result})
        panel=page.get_by_role("region",name="Canonry Graph — импорт сохранённого графа",exact=True)
        panel.get_by_role("button",name="Обновить статус подключения Canonry Graph",exact=True).click()
        expect(panel.get_by_text("Подключение доступно для чтения",exact=True)).to_be_visible(timeout=20000)
        id_field=panel.get_by_label("Точный ID запуска Canonry Graph",exact=True)
        prepare=panel.get_by_role("button",name="Подготовить чтение сохранённого графа",exact=True)
        id_field.fill("latest");expect(prepare).to_be_disabled()
        id_field.fill("run_123");expect(prepare).to_be_enabled();prepare.click()
        launch=panel.get_by_role("button",name="Импортировать сохранённый граф Canonry",exact=True)
        expect(launch).to_be_disabled();assert not mutations
        expect(panel.get_by_text("fixture_project (project_123) · www.example.com; siteKey example.com",exact=True)).to_be_visible()
        panel.get_by_role("checkbox",name=re.compile(r"^Подтверждаю чтение сохранённого графа")).check()
        launch.click()
        history=panel.get_by_role("region",name="Исторические данные графа Canonry",exact=True)
        expect(history.get_by_role("heading",name="Сохранённые узлы страниц (1)",exact=True)).to_be_visible(timeout=20000)
        expect(history.get_by_role("heading",name="Сохранённые рёбра (1)",exact=True)).to_be_visible()
        expect(history.get_by_text("Инвентарь не передан: нет данных, не ноль.",exact=True)).to_be_visible()
        expect(history.get_by_text(re.compile(r"COMPLETE_RETAINED · Полный сохранённый отфильтрованный список: получено 1 из 1\."))).to_have_count(2)
        history.get_by_text("Рёбра (хеши)",exact=True).click()
        expect(history.get_by_text(re.compile(r"Целевой узел Нет данных \(нет сохранённого узла, состояние неизвестно\)"))).to_be_visible()
        expect(history.get_by_text(re.compile(r"Примеры анкора: 1 \(только количество, без текста или хешей\)"))).to_be_visible()
        assert len(mutations)==1 and not blocked and read("/canonry-graph-imports")=={"items":[],"total":0}
        print("Browser S3i synthetic UI contract PASS (actual local project/session, mocked explicit read-existing graph receipt, no provider or real import dispatched)")
    finally:
        browser.close()
