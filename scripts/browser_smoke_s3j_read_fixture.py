"""S3j B browser contract: actual default-off API and synthetic UI-only active responses.

No OAuth navigation, provider traffic, actual grant/read registration or real credentials.
"""
import os,re,time,uuid,hashlib
from datetime import datetime,timedelta,timezone
from urllib.parse import urlparse
from playwright.sync_api import sync_playwright,expect
if os.environ.get("ADOPS_SMOKE")!="fixture" or os.environ.get("ADOPS_GSC_READ_UI_MOCK")!="fixture" or os.environ.get("ADOPS_DEV_USERNAME")!="fixture-owner":
    raise SystemExit("Explicit isolated fixture opt-in required")
base=os.environ.get("ADOPS_SMOKE_WEB_URL","http://127.0.0.1:13000").rstrip("/")
origin=urlparse(base)
if not (origin.scheme=="http" and origin.hostname=="127.0.0.1" and origin.port and not(origin.path or origin.username or origin.password or origin.query or origin.fragment)):
    raise SystemExit("Loopback fixture only")
workspace="d5c0b9d8-4a56-37cd-bc1b-6d0c1306575b"
project_name="UI-S3jB-default-off-"+str(time.time_ns())
caps={"maxApprovedTargets":100,"maxInspectionTargets":20,"maxSitemapDetails":5,"maxLogicalReads":28,"maxRefreshCalls":1,"maxPhysicalCalls":29,"maxTotalBytes":4194304,"maxReadBytes":1048576,"maxRefreshBytes":16384,"maxRunSeconds":120,"maxCallSeconds":10,"inspectionReservationsPerPropertyClientUtcDay":100,"maxJobsPerHour":10,"maxJobHistory":1000,"planTtlSeconds":900}
trust={"sourceTrust":"FIXTURE_ONLY","productionEligible":False,"authorizesMetricPass":False}
def uid():return str(uuid.uuid4())
def h(n):return format(n,"064x")
def iso(delta=0):return (datetime.now(timezone.utc)+timedelta(seconds=delta)).isoformat(timespec="microseconds").replace("+00:00","Z")
def job(plan,status="QUEUED",when=None):
    created=when or iso()
    return dict(trust,jobId=uid(),planId=plan["planId"],planSha256=plan["planSha256"],status=status,reason=None,createdAt=created,startedAt=None,finishedAt=None,expectedReadCount=plan["expectedReadCount"],refreshReservedCount=0,refreshDispatchCount=0,refreshCompletionCount=0,readReservedCount=0,readDispatchCount=0,readCompletionCount=0,readUnknownCount=0,refreshUnknownCount=0)
with sync_playwright() as pw:
    path=os.environ.get("ADOPS_CHROMIUM");browser=pw.chromium.launch(**({"executable_path":path} if path else {}),timeout=20000)
    try:
        context=browser.new_context(viewport={"width":1440,"height":900},service_workers="block")
        page=context.new_page();fixture={};blocked=[];mutations=[];keys=[];scope_reads=[];actor="oidc:"+h(7)
        def local_only(route):
            req=route.request;u=urlparse(req.url)
            if (u.scheme,u.hostname,u.port)!=(origin.scheme,origin.hostname,origin.port) or "/gsc-grants/" in u.path or u.path=="/oauth/gsc/callback":
                blocked.append("unexpected external/grant traffic");route.abort();return
            # Actual local dev auth remains in force. Only the UI's synthetic actor
            # is presented as OIDC during the positive mocked contract.
            if fixture.get("mock") and u.path=="/api/v1/me" and req.method=="GET":
                res=route.fetch(max_redirects=0)
                if res.status==200:
                    session=res.json();session["username"]=actor;route.fulfill(status=200,json=session)
                else:route.fulfill(response=res)
                return
            prefix=fixture.get("prefix")
            if prefix and fixture.get("mock") and fixture.get("labelReadPending") and u.path==prefix+"/scope-versions" and req.method=="GET":
                assert req.headers.get("x-workspace-id")==workspace and not u.query
                scope_reads.append("scope");fixture["labelReadPending"]=False
                value=fixture["scope"] if not fixture.get("badScope") else dict(fixture["scope"],scopeSha256=h(999))
                route.fulfill(json={"items":[value],"total":1});return
            if prefix and u.path.startswith(prefix+"/gsc-read-"):
                endpoint=u.path.removeprefix(prefix)
                if not fixture.get("mock"):
                    if req.method!="GET":blocked.append("default-off mutation");route.abort();return
                    route.continue_();return
                assert req.headers.get("x-workspace-id")==workspace and not u.query
                if endpoint=="/gsc-read-capability" and req.method=="GET":
                    fixture["labelReadPending"]=True;route.fulfill(json=fixture["cap"]);return
                if endpoint=="/gsc-read-plans" and req.method=="POST":
                    assert req.headers.get("x-csrf-token") or req.headers.get("x-xsrf-token")
                    assert req.post_data_json==fixture["planRequest"]
                    created=datetime.now(timezone.utc)
                    plan=dict(trust,planId=uid(),planSha256=h(100+len(mutations)),createdAt=created.isoformat().replace("+00:00","Z"),expiresAt=(created+timedelta(seconds=900)).isoformat().replace("+00:00","Z"),grantId=fixture["cap"]["grantId"],generation=1,propertySha256=h(11),configVersionId=fixture["cap"]["configVersionId"],scopeVersionId=fixture["cap"]["scopeVersionId"],scopeSha256=h(12),grantBindingRevision=h(13),readBindingRevision=h(14),approvedInventorySha256=h(15),selectionSha256=h(16),inspectionTargets=[fixture["cap"]["approvedTargets"][0]],sitemapDetailTargets=[fixture["cap"]["approvedTargets"][1]],includeSitemapList=True,expectedReadCount=5,expectedRefreshCount=1,expectedMaxPhysicalCalls=6,caps=caps)
                    fixture["plan"]=plan;mutations.append("plan");route.fulfill(status=200,json=plan);return
                if endpoint=="/gsc-read-jobs":
                    if req.method=="GET":
                        jobs=fixture["jobs"];route.fulfill(json={"items":jobs,"total":len(jobs)});return
                    assert req.method=="POST" and mutations[-1:]==["plan"] and (req.headers.get("x-csrf-token") or req.headers.get("x-xsrf-token"))
                    assert req.post_data_json=={"planId":fixture["plan"]["planId"],"planSha256":fixture["plan"]["planSha256"],"confirmReadExistingFixture":True}
                    k=req.headers.get("idempotency-key");assert k and re.fullmatch(r"[A-Za-z0-9._:-]{16,128}",k) and k not in keys
                    keys.append(k);mutations.append("register")
                    if len(keys)==1:
                        # Server rejected after locked idempotency lookup and before INSERT.
                        # The same rejected plan/key must not strand future previews.
                        fixture["stalePlanId"]=fixture["plan"]["planId"]
                        route.fulfill(status=409,content_type="application/problem+json",json={"type":"about:blank","title":"Conflict","status":409,"detail":"GSC read fixture request unavailable or rejected","code":"GSC_READ_PLAN_STALE"});return
                    assert fixture["plan"]["planId"]!=fixture["stalePlanId"]
                    j=job(fixture["plan"]);fixture["jobs"].insert(0,j)
                    if len(keys)==3:
                        # Simulate lost registration response: only exact history may
                        # resolve pending attempt after F5, no repeat or new key.
                        j.update(status="UNKNOWN_OUTCOME",reason="REFRESH_UNKNOWN_OUTCOME",startedAt=j["createdAt"],finishedAt=iso(),refreshReservedCount=1,refreshDispatchCount=1,refreshUnknownCount=1)
                        a={"position":0,"endpoint":"REFRESH","requestSha256":h(18),"reservedAt":j["createdAt"],"dispatchedAt":j["createdAt"],"completedAt":None,"status":None,"rawResponseSha256":None,"rawResponseBytes":None,"fetchedAt":None,"reason":None}
                        fixture["details"][j["jobId"]]={"job":j,"result":None,"attempts":[a]};route.abort();return
                    fixture["details"][j["jobId"]]={"job":j,"result":None,"attempts":[]};route.fulfill(status=202,json=j);return
                for j in fixture["jobs"]:
                    path="/gsc-read-jobs/"+j["jobId"]
                    if endpoint==path and req.method=="GET":route.fulfill(json=fixture["details"][j["jobId"]]);return
                    if endpoint==path+"/cancel" and req.method=="POST":
                        assert j["status"]=="QUEUED" and req.post_data_json=={"confirmCancel":True} and (req.headers.get("x-csrf-token") or req.headers.get("x-xsrf-token"))
                        mutations.append("cancel");j.update(status="CANCELLED",reason="USER_CANCELLED",finishedAt=iso());route.fulfill(json=j);return
                blocked.append("unexpected fixture endpoint/method");route.abort();return
            if req.method!="GET" and any(x in u.path for x in ("/gsc-read-","/stored-import-runs","/canonry-graph-imports","/live-runs")):
                blocked.append("unexpected mutation");route.abort();return
            route.continue_()
        context.route("**/*",local_only)
        page.goto(base+"/",wait_until="domcontentloaded")
        page.get_by_role("link",name="Войти",exact=True).click()
        page.locator("input[name=username]").fill("fixture-owner");page.locator("input[name=password]").fill(os.environ["ADOPS_DEV_PASSWORD"]);page.locator("button[type=submit]").click()
        expect(page.get_by_text("Версия каталога: 2026-12-23-v1",exact=True)).to_be_visible(timeout=20000)
        page.get_by_role("combobox",name="Рабочая область",exact=True).select_option(value=workspace)
        page.get_by_label("Название",exact=True).fill(project_name);page.get_by_label("Адрес сайта",exact=True).fill("https://example.com/")
        page.get_by_role("button",name="Создать проект",exact=True).click()
        expect(page.get_by_role("heading",name=project_name,exact=True)).to_be_visible(timeout=20000)
        project=page.get_by_role("combobox",name="Проект",exact=True)
        option=project.locator("option").filter(has_text=re.compile(rf"^{re.escape(project_name)} · версия 1$"));expect(option).to_have_count(1)
        p=option.get_attribute("value");assert p and re.fullmatch(r"[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}",p)
        expect(project).to_have_value(p);prefix="/api/v1/projects/"+p;fixture["prefix"]=prefix
        headers={"Accept":"application/json","X-Workspace-Id":workspace}
        def real_get(endpoint):
            response=page.request.get(base+prefix+endpoint,headers=headers,max_redirects=0,timeout=20000);assert response.status==200
            return response.json()
        cv=real_get("")["configVersionId"]
        panel=page.get_by_role("region",name="Тестовое чтение Search Console",exact=True)
        expect(panel.get_by_role("button",name="Сформировать точный тестовый план чтения",exact=True)).to_have_count(0)
        panel.get_by_role("button",name="Прочитать возможность тестового чтения",exact=True).click()
        expect(panel.get_by_text("Недоступно",exact=True)).to_be_visible(timeout=20000)
        expect(panel.get_by_text("GSC_READ_FIXTURE_DISABLED",exact=False)).to_be_visible()
        panel.get_by_role("button",name="Обновить историю тестового чтения",exact=True).click()
        expect(panel.get_by_text(re.compile(r"^Показано 0 из 0\."))).to_be_visible(timeout=20000)
        assert not mutations and real_get("/gsc-read-jobs")=={"items":[],"total":0}
        # Synthetic immutable active capability and one completed fixture receipt.
        grant,scope=uid(),uid()
        urls=["https://example.com/","https://example.com/a","https://example.com/z.xml"]
        target_hashes=[hashlib.sha256(url.encode("ascii")).hexdigest() for url in urls]
        scope_data={"scopeVersionId":scope,"version":1,"canonicalPolicyRevision":"scope-url-v1","scopeSha256":h(12),"quotaPolicyRevision":"s2a-fixed-v1","limits":{"maxRequests":10,"maxDnsQueries":10,"maxBodyBytes":1048576,"maxHeaderBytes":32768,"maxRedirects":3,"maxConcurrency":1,"totalTimeoutMs":30000},"targets":[{"url":url,"claimId":uid(),"proofId":None} for url in reversed(urls)],"createdAt":iso(-3600),"productionEligible":False}
        cap=dict(trust,available=True,configVersionId=cv,scopeVersionId=scope,scopeSha256=h(12),propertyType="DOMAIN",propertySha256=h(11),grantId=grant,grantGeneration=1,grantStatus="ACTIVE",grantPermissionLevel="SITE_OWNER",grantVerifiedAt=iso(-3600),grantEffectiveExpiresAt=iso(3600),grantBindingRevision=h(13),readBindingRevision=h(14),approvedTargets=[{"scopeOrdinal":i+1,"urlSha256":digest} for i,digest in enumerate(target_hashes)],blockers=[],caps=caps)
        selection={"configVersionId":cv,"scopeVersionId":scope,"scopeSha256":h(12),"grantId":grant,"grantGeneration":1,"propertySha256":h(11),"grantBindingRevision":h(13),"readBindingRevision":h(14),"inspectionTargetOrdinals":[1],"includeSitemapList":True,"sitemapDetailTargetOrdinals":[2]}
        historical_plan={"planId":uid(),"planSha256":h(80),"expectedReadCount":3}
        ct=iso(-120);done=job(historical_plan,"COMPLETED",ct);done.update(startedAt=ct,finishedAt=ct,refreshReservedCount=1,refreshDispatchCount=1,refreshCompletionCount=1,readReservedCount=3,readDispatchCount=3,readCompletionCount=3)
        sources=[{"position":i+1,"endpoint":e,"requestSha256":h(81+i),"rawResponseSha256":h(91+i),"status":200,"rawResponseBytes":10,"fetchedAt":ct} for i,e in enumerate(("PROPERTY","INSPECT","PROPERTY_RECHECK"))]
        ev={"known":None,"unknownSha256":None};absent={"present":False,"reportedCount":None,"retained":[],"omittedCount":None,"exhaustive":False}
        row={"ordinal":1,"inspectionUrlSha256":target_hashes[0],"sourceOrdinal":2,"inspectionResultPresent":True,"indexStatusPresent":True,"providerVerdict":{"known":"PASS","unknownSha256":None},"coverageStateSha256":None,"robotsTxtState":ev,"indexingState":ev,"pageFetchState":ev,"lastCrawlTime":None,"googleCanonical":None,"userCanonical":None,"crawledAs":ev,"sitemaps":absent,"referrers":absent,"richResultsPresent":False,"richResultsProviderVerdict":None}
        binding={"workspaceId":workspace,"projectId":p,"configVersionId":cv,"scopeVersionId":scope,"propertyType":"DOMAIN","propertySha256":h(11),"approvedInventorySha256":h(15),"selectionSha256":h(16),"permissionLevel":"SITE_OWNER"}
        receipt=dict(binding,mode="FIXTURE_ONLY",normalizerRevision="gsc-index-sitemaps-v1",productionEligible=False,authorizesMetricPass=False,startedAt=ct,finishedAt=ct,inspectionRows=[row],sitemapList=None,sitemapDetails=[],sources=sources)
        result=dict(trust,**binding,revision="gsc-index-read-fixture-result-v1",jobId=done["jobId"],planId=done["planId"],planSha256=done["planSha256"],scopeSha256=h(12),catalogVersionId="2026-12-23-v1",grantId=grant,generation=1,grantBindingRevision=h(13),readBindingRevision=h(14),clientIdSha256=h(71),logicalReadCount=3,receiptSha256=h(72),resultSha256=h(73),receipt=receipt)
        refresh={"position":0,"endpoint":"REFRESH","requestSha256":h(74),"reservedAt":ct,"dispatchedAt":ct,"completedAt":ct,"status":200,"rawResponseSha256":None,"rawResponseBytes":20,"fetchedAt":ct,"reason":None}
        attempts=[refresh]+[dict(s,reservedAt=ct,dispatchedAt=ct,completedAt=ct,reason=None) for s in sources]
        fixture.update(mock=True,cap=cap,scope=scope_data,badScope=True,planRequest=selection,jobs=[done],details={done["jobId"]:{"job":done,"result":result,"attempts":attempts}})
        def reselect():
            expect(page.get_by_text("Версия каталога: 2026-12-23-v1",exact=True)).to_be_visible(timeout=20000)
            page.get_by_role("combobox",name="Рабочая область",exact=True).select_option(value=workspace)
            project=page.get_by_role("combobox",name="Проект",exact=True);project.select_option(value=p)
            expect(page.get_by_role("heading",name=project_name,exact=True)).to_be_visible(timeout=20000)
        page.reload(wait_until="domcontentloaded");reselect()
        panel=page.get_by_role("region",name="Тестовое чтение Search Console",exact=True)
        panel.get_by_role("button",name="Прочитать возможность тестового чтения",exact=True).click()
        expect(panel.get_by_text(re.compile(r"^Маскированные цели не сверены"))).to_be_visible(timeout=20000)
        expect(panel.get_by_role("button",name="Сформировать точный тестовый план чтения",exact=True)).to_have_count(0)
        fixture["badScope"]=False
        pending_storage_id="adops-gsc-read-pending:"+workspace+":"+p+":"+actor
        def pending_record():
            return page.evaluate("(key) => JSON.parse(sessionStorage.getItem(key))",pending_storage_id)
        def freeze():
            panel.get_by_role("button",name="Прочитать возможность тестового чтения",exact=True).click()
            expect(panel.get_by_text("Доступно для регистрации теста",exact=True)).to_be_visible(timeout=20000)
            preview=panel.get_by_role("button",name="Сформировать точный тестовый план чтения",exact=True)
            expect(preview).to_be_disabled(timeout=20000)
            expect(panel.get_by_text("№ 1 · локальная разрешённая цель: "+urls[0],exact=True)).to_be_visible()
            panel.get_by_role("checkbox",name="Инспекция № 1",exact=True).check()
            panel.get_by_role("checkbox",name="Детали sitemap № 2",exact=True).check()
            panel.get_by_role("checkbox",name="Включить тестовое чтение списка sitemap",exact=True).check()
            preview.click();plan_panel=panel.locator('[aria-label="Неизменяемый тестовый план GSC"]')
            expect(plan_panel.get_by_text("5 / 1 / 6",exact=True)).to_be_visible(timeout=20000)
            launch=panel.get_by_role("button",name="Зарегистрировать тестовое чтение",exact=True)
            expect(launch).to_be_disabled()
            panel.get_by_role("checkbox",name=re.compile(r"^Подтверждаю только этот неизменяемый план")).check();launch.click()
        freeze()
        expect(panel.get_by_text(re.compile(r"^Сервер отклонил регистрацию до создания задания для этого ключа"))).to_be_visible(timeout=20000)
        expect(panel.get_by_text("Регистрация не проверена",exact=True)).to_have_count(0)
        expect(panel.get_by_role("button",name="Сформировать точный тестовый план чтения",exact=True)).to_have_count(0)
        assert mutations==["plan","register"] and len(fixture["jobs"])==1 and pending_record() is None
        # F5 retains no pending key after a definitive pre-insert rejection. A new
        # masked plan requires explicit scope read and confirmation, not auto retry.
        page.reload(wait_until="domcontentloaded");reselect()
        expect(panel.get_by_text("Регистрация не проверена",exact=True)).to_have_count(0)
        assert mutations==["plan","register"] and pending_record() is None
        freeze()
        expect(panel.get_by_text(re.compile(r"^Получен точный ответ регистрации"))).to_be_visible(timeout=20000)
        assert pending_record() is None and len(keys)==2 and len(set(keys))==2
        expect(panel.get_by_role("button",name="Обновить статус выбранного задания GSC",exact=True)).to_be_enabled(timeout=20000)
        panel.get_by_role("button",name="Обновить статус выбранного задания GSC",exact=True).click()
        cancel=panel.get_by_role("button",name="Отменить тестовое чтение",exact=True)
        expect(cancel).to_be_disabled(timeout=20000)
        panel.get_by_role("checkbox",name=re.compile(r"^Подтверждаю отмену только этого задания")).check();cancel.click()
        expect(panel.get_by_text("CANCELLED / USER_CANCELLED",exact=True)).to_be_visible(timeout=20000)
        expect(panel.get_by_role("button",name="Прочитать возможность тестового чтения",exact=True)).to_be_enabled(timeout=20000)
        freeze()
        # The pending banner is rendered immediately when saving the local key,
        # before CSRF + POST complete. Wait for the actual failed registration
        # response handling, then prove the intercepted POST used the saved key.
        expect(panel.get_by_text(re.compile(r"^Регистрация не подтверждена\. Сначала проверьте историю\."))).to_be_visible(timeout=20000)
        expect(panel.get_by_text("Регистрация не проверена",exact=True)).to_be_visible(timeout=20000)
        expect(panel.get_by_role("button",name="Обновить историю тестового чтения",exact=True)).to_be_enabled(timeout=20000)
        assert mutations==["plan","register","plan","register","cancel","plan","register"] and len(keys)==3 and len(set(keys))==3
        third_pending={"planId":fixture["plan"]["planId"],"planSha256":fixture["plan"]["planSha256"],"key":keys[2]}
        assert pending_record()==third_pending and fixture["jobs"][0]["planId"]==third_pending["planId"] and fixture["jobs"][0]["status"]=="UNKNOWN_OUTCOME"
        page.reload(wait_until="domcontentloaded");reselect()
        expect(panel.get_by_text("Регистрация не проверена",exact=True)).to_be_visible(timeout=20000)
        assert pending_record()==third_pending and len(keys)==3
        panel.get_by_role("button",name="Обновить историю тестового чтения",exact=True).click()
        expect(panel.get_by_text(re.compile(r"^Найдена точная зарегистрированная попытка"))).to_be_visible(timeout=20000)
        expect(panel.get_by_text("Регистрация не проверена",exact=True)).to_have_count(0)
        assert pending_record() is None and len(keys)==3
        panel.get_by_role("button",name="Обновить статус выбранного задания GSC",exact=True).click()
        expect(panel.get_by_text("UNKNOWN_OUTCOME / REFRESH_UNKNOWN_OUTCOME",exact=True)).to_be_visible(timeout=20000)
        expect(panel.get_by_text(re.compile(r"^Исход неизвестен;"))).to_be_visible()
        panel.get_by_role("button",name=re.compile(r"^COMPLETED ·")).click()
        result_panel=panel.get_by_role("region",name="Нормализованный тестовый ответ GSC",exact=True)
        expect(result_panel.get_by_text("Нормализованный тестовый ответ · FIXTURE_ONLY",exact=True)).to_be_visible(timeout=20000)
        result_panel.locator("details > summary").filter(has_text=re.compile(r"^Наблюдения инспекции \(1\)$")).click()
        expect(result_panel.get_by_text("PASS",exact=True)).to_be_visible()
        expect(result_panel.get_by_text("Метка тестового ответа (не результат аудита)",exact=True)).to_be_visible()
        assert len(keys)==3 and len(scope_reads)==4 and not blocked and mutations==["plan","register","plan","register","cancel","plan","register"] and real_get("/gsc-read-jobs")=={"items":[],"total":0}
        print("Browser S3j B actual default-off + synthetic OWNER stale-plan rejection/F5/fresh plan + masked register/cancel/ambiguous-F5/history PASS; no actual grant/read job or provider traffic")
    finally:browser.close()
