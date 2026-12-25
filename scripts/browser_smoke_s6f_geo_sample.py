"""S6f loopback browser contract: actual empty local history, synthetic stored-only GEO sample.
No provider/import calls or actual sample/plan mutation. Explicit fixture opt-in.
"""
import os,re,time,uuid
from datetime import datetime,timedelta,timezone
from urllib.parse import urlparse
from playwright.sync_api import sync_playwright,expect
if os.environ.get("ADOPS_SMOKE")!="fixture" or os.environ.get("ADOPS_GEO_SAMPLE_UI_MOCK")!="fixture" or os.environ.get("ADOPS_DEV_USERNAME")!="fixture-owner":
    raise SystemExit("Explicit isolated fixture opt-in required")
base=os.environ.get("ADOPS_SMOKE_WEB_URL","http://127.0.0.1:13000").rstrip("/")
origin=urlparse(base)
if not (origin.scheme=="http" and origin.hostname=="127.0.0.1" and origin.port and not(origin.path or origin.username or origin.password or origin.query or origin.fragment)):
    raise SystemExit("Loopback fixture only")
workspace="d5c0b9d8-4a56-37cd-bc1b-6d0c1306575b"
project_name="UI-S6f-"+str(time.time_ns())
def uid():return str(uuid.uuid4())
def h(n):return format(n,"064x")
def iso(d):return d.isoformat().replace("+00:00","Z")
now=datetime.now(timezone.utc).replace(second=0,microsecond=0)
start=now-timedelta(days=2);end=now-timedelta(days=1);observed=start+timedelta(hours=1);fetched=observed+timedelta(hours=1)
trust={"sourceTrust":"STORED_GEO_SAMPLE_ONLY","authorizesMetricPass":False};actor="oidc:"+h(7)
known={"model":"chatgpt","provider":"openai-api","country":"US","webSearchEnabled":False}
unknown=dict(known,country=None)
candidates=[{"importId":"20000000-0000-0000-0000-"+format(i,"012x"),"providerRunId":"30000000-0000-0000-0000-"+format(i,"012x"),"normalizedSha256":h(100+i),"observedAt":iso(observed),"fetchedAt":iso(fetched),"key":known,"answerState":"NO_EXTRACTED_TEXT" if i==50 else "TEXT_RETAINED","eligible":i!=50} for i in range(51)]
selected=[candidates[0],candidates[1],candidates[50]]
def reference(c,i):
    v={k:x for k,x in c.items() if k!="key"};v.update(reportedBrandMentioned=(i==0) if c["eligible"] else None,withOwnDomainCitation=(i==0) if c["eligible"] else None);return v
with sync_playwright() as pw:
    path=os.environ.get("ADOPS_CHROMIUM");browser=pw.chromium.launch(**({"executable_path":path} if path else {}),timeout=20000)
    try:
        context=browser.new_context(viewport={"width":1440,"height":900},service_workers="block")
        page=context.new_page();fixture={};blocked=[];mutations=[];keys=[];reads=[]
        def local_only(route):
            req=route.request;u=urlparse(req.url)
            if (u.scheme,u.hostname,u.port)!=(origin.scheme,origin.hostname,origin.port) or "/gsc-grants/" in u.path or u.path=="/oauth/gsc/callback":
                blocked.append("unexpected external/grant traffic");route.abort();return
            if fixture.get("mock") and u.path=="/api/v1/me" and req.method=="GET":
                res=route.fetch(max_redirects=0)
                if res.status==200:
                    sess=res.json();sess["username"]=actor;route.fulfill(status=200,json=sess)
                else:route.fulfill(response=res)
                return
            prefix=fixture.get("prefix")
            if prefix and u.path.startswith(prefix+"/geo-sample"):
                if not fixture.get("mock"):
                    if req.method!="GET":blocked.append("real GEO mutation");route.abort();return
                    route.continue_();return
                endpoint=u.path.removeprefix(prefix)
                assert req.headers.get("x-workspace-id")==workspace
                if endpoint=="/geo-sample-candidates" and req.method=="GET":
                    assert u.query in ("limit=50","limit=50&afterId="+candidates[49]["importId"])
                    reads.append(u.query);first=u.query=="limit=50"
                    route.fulfill(json={"available":True,"blockers":[],"binding":fixture["binding"],"items":candidates[:50] if first else candidates[50:],"nextAfterId":candidates[49]["importId"] if first else None});return
                assert not u.query
                if endpoint=="/geo-sample-plans" and req.method=="POST":
                    assert req.headers.get("x-csrf-token") or req.headers.get("x-xsrf-token")
                    assert req.post_data_json==fixture["selection"]
                    created=datetime.now(timezone.utc);d=fixture["selection"]["declarations"]
                    cell={"key":known,"expectedCount":5,"selectedCount":3,"eligibleCount":2,"noExtractedTextCount":1,"unselectedExpectedCount":2,"reportedBrandMentions":1,"withOwnDomainCitation":1,"selectionCoverage":{"numerator":3,"denominator":5},"observedMentionRate":{"numerator":1,"denominator":2},"observedOwnDomainCitationRate":{"numerator":1,"denominator":2},"selected":[reference(c,i) for i,c in enumerate(selected)]}
                    empty={"key":unknown,"expectedCount":1,"selectedCount":0,"eligibleCount":0,"noExtractedTextCount":0,"unselectedExpectedCount":1,"reportedBrandMentions":0,"withOwnDomainCitation":0,"selectionCoverage":{"numerator":0,"denominator":1},"observedMentionRate":None,"observedOwnDomainCitationRate":None,"selected":[]}
                    result=dict(trust,normalizerRevision="elmo-local-observed-sample-v1",binding=fixture["binding"],windowStart=iso(start),windowEnd=iso(end),plannedAt=iso(created),declarations=d,declarationTrust="OWNER_DECLARED_HISTORICAL_METADATA_UNVERIFIED",cells=[cell,empty],metric={"ruleId":"M-V1","verdict":"PARTIAL","reason":"REPEATED_OBSERVED_LABEL_SAMPLE","qualifyingCells":[known],"eligibleSourceImportIds":[selected[0]["importId"],selected[1]["importId"]],"complete":False},sampleCoverageKnown=False,historicalBrandDomainVerified=False,historicalPromptVersionVerified=False,historicalLanguageVerified=False,modelVersionVerified=False)
                    plan=dict(trust,planId=uid(),planSha256=h(500),createdAt=iso(created),expiresAt=iso(created+timedelta(seconds=900)),selection=fixture["selection"],result=result);fixture["plan"]=plan;mutations.append("plan");route.fulfill(json=plan);return
                if endpoint=="/geo-samples":
                    if req.method=="GET":
                        rows=fixture.get("summaries",[]);route.fulfill(json={"items":rows,"total":len(rows)});return
                    assert req.method=="POST" and mutations==["plan"] and (req.headers.get("x-csrf-token") or req.headers.get("x-xsrf-token"))
                    plan=fixture["plan"];assert req.post_data_json=={"planId":plan["planId"],"planSha256":plan["planSha256"],"confirmStoredGeoSample":True}
                    key=req.headers.get("idempotency-key");assert key and re.fullmatch(r"[a-z0-9-]{36}",key);keys.append(key);mutations.append("register")
                    summary=dict(trust,sampleId=uid(),planId=plan["planId"],planSha256=plan["planSha256"],resultSha256=h(501),createdAt=iso(datetime.now(timezone.utc)))
                    fixture["summaries"]=[summary];fixture["detail"]=dict(summary,result=plan["result"]);route.abort();return
                if endpoint=="/geo-sample-plans/"+fixture.get("plan",{}).get("planId","") and req.method=="GET":route.fulfill(json=fixture["plan"]);return
                if endpoint=="/geo-samples/"+fixture.get("detail",{}).get("sampleId","") and req.method=="GET":route.fulfill(json=fixture["detail"]);return
                blocked.append("unexpected GEO mock route");route.abort();return
            if req.method!="GET" and any(x in u.path for x in ("/geo-sample","/gsc-read-","/stored-import-runs","/canonry-graph-imports","/live-runs")):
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
        project=page.get_by_role("combobox",name="Проект",exact=True);option=project.locator("option").filter(has_text=re.compile(rf"^{re.escape(project_name)} · версия 1$"));expect(option).to_have_count(1)
        p=option.get_attribute("value");assert p and re.fullmatch(r"[a-f0-9-]{36}",p);prefix="/api/v1/projects/"+p;fixture["prefix"]=prefix
        def real_get(endpoint):
            response=page.request.get(base+prefix+endpoint,headers={"Accept":"application/json","X-Workspace-Id":workspace},max_redirects=0,timeout=20000);assert response.status==200;return response.json()
        cv=real_get("")["configVersionId"];assert real_get("/geo-samples")=={"items":[],"total":0}
        assert real_get("/geo-sample-candidates")=={"items":[],"blockers":["BINDING_UNAVAILABLE"],"binding":None,"nextAfterId":None,"available":False}
        binding={"workspaceId":workspace,"projectId":p,"configVersionId":cv,"catalogVersionId":"2026-12-23-v1","connectorId":uid(),"bindingRevision":h(200),"providerOrganizationId":"fixture-org","providerBrandId":"fixture-brand","providerPromptId":uid(),"expectedDomainSha256":h(201)}
        decl={"expectedPromptId":binding["providerPromptId"],"declaredPromptTextSha256":None,"declaredLanguage":"en","declaredBrandDictionarySha256":None}
        fixture.update(mock=True,binding=binding,selection={"configVersionId":cv,"connectorId":binding["connectorId"],"bindingRevision":binding["bindingRevision"],"windowStart":iso(start),"windowEnd":iso(end),"declarations":decl,"cells":[{"key":known,"expectedCount":5,"selectedImportIds":[c["importId"] for c in selected]},{"key":unknown,"expectedCount":1,"selectedImportIds":[]}]})
        def reselect():
            expect(page.get_by_text("Версия каталога: 2026-12-23-v1",exact=True)).to_be_visible(timeout=20000)
            page.get_by_role("combobox",name="Рабочая область",exact=True).select_option(value=workspace);page.get_by_role("combobox",name="Проект",exact=True).select_option(value=p)
            expect(page.get_by_role("heading",name=project_name,exact=True)).to_be_visible(timeout=20000)
        page.reload(wait_until="domcontentloaded");reselect()
        panel=page.get_by_role("region",name="Локальная GEO-выборка",exact=True)
        expect(panel.get_by_role("button",name="Сформировать точный локальный план",exact=True)).to_have_count(0)
        assert not mutations and not reads
        panel.get_by_role("button",name="Прочитать доступные локальные записи",exact=True).click()
        expect(panel.get_by_text("Доступность: локальные записи разрешены",exact=True)).to_be_visible(timeout=20000)
        panel.get_by_label("Начало окна UTC (включительно)",exact=True).fill(start.strftime("%Y-%m-%dT%H:%M"));panel.get_by_label("Конец окна UTC (исключительно)",exact=True).fill(end.strftime("%Y-%m-%dT%H:%M"));panel.get_by_label("Заявленный язык (необязательно)",exact=True).select_option(value="en")
        panel.get_by_label("Страна",exact=True).select_option(value="US");panel.get_by_label("Количество ожидаемых владельцем",exact=True).fill("5");panel.get_by_role("button",name="Добавить группу",exact=True).click()
        panel.get_by_label("Страна",exact=True).select_option(value="");panel.get_by_label("Количество ожидаемых владельцем",exact=True).fill("1");panel.get_by_role("button",name="Добавить группу",exact=True).click()
        panel.get_by_role("radio",name="chatgpt / openai-api / US / веб-поиск выключен · выбрано 0/5",exact=True).check()
        for c in selected[:2]:panel.get_by_role("checkbox",name="Выбрать импорт "+c["importId"],exact=True).check()
        panel.get_by_role("button",name="Следующая страница",exact=True).click()
        panel.get_by_role("checkbox",name="Выбрать импорт "+selected[2]["importId"],exact=True).check()
        preview=panel.get_by_role("button",name="Сформировать точный локальный план",exact=True);expect(preview).to_be_enabled(timeout=20000);preview.click()
        plan_panel=panel.get_by_role("region",name="Замороженный локальный план",exact=True)
        expect(plan_panel.get_by_text("3/5 (60.0%)",exact=True)).to_be_visible(timeout=20000)
        expect(plan_panel.get_by_text("1/2 (50.0%)",exact=False)).to_have_count(2)
        expect(plan_panel.get_by_text("0 наблюдений; UNKNOWN: доля не рассчитывается",exact=True)).to_have_count(2)
        register=panel.get_by_role("button",name="Зарегистрировать локальную выборку",exact=True);expect(register).to_be_disabled()
        panel.get_by_role("checkbox",name="Подтверждаю точный неизменяемый локальный план без внешних запросов",exact=True).check();register.click()
        expect(panel.get_by_text(re.compile(r"^Регистрация не подтверждена\. Сначала прочитайте историю"))).to_be_visible(timeout=20000)
        expect(panel.get_by_role("button",name="Обновить историю GEO-выборок",exact=True)).to_be_enabled(timeout=20000)
        assert mutations==["plan","register"] and len(keys)==1
        pending_id="geo-sample-pending:"+workspace+":"+p+":"+actor
        def pending():return page.evaluate("(key) => JSON.parse(sessionStorage.getItem(key))",pending_id)
        saved={"planId":fixture["plan"]["planId"],"planSha256":fixture["plan"]["planSha256"],"key":keys[0]};assert pending()==saved
        page.reload(wait_until="domcontentloaded");reselect()
        expect(panel.get_by_role("region",name="Неопределённая регистрация",exact=True)).to_be_visible(timeout=20000);assert pending()==saved and mutations==["plan","register"]
        panel.get_by_role("button",name="Прочитать прежний замороженный план",exact=True).click()
        expect(panel.get_by_text("3/5 (60.0%)",exact=True)).to_be_visible(timeout=20000)
        panel.get_by_role("button",name="Обновить историю GEO-выборок",exact=True).click()
        expect(panel.get_by_text(re.compile(r"^Точная зарегистрированная выборка найдена"))).to_be_visible(timeout=20000)
        assert pending() is None
        panel.get_by_role("button",name="Открыть локальную выборку "+fixture["detail"]["sampleId"],exact=True).click()
        expect(panel.get_by_role("region",name="Детали зарегистрированной выборки",exact=True).get_by_text("STORED_GEO_SAMPLE_ONLY · M-V1 PARTIAL",exact=True)).to_be_visible(timeout=20000)
        assert len(reads)==2 and len(keys)==1 and mutations==["plan","register"] and not blocked and real_get("/geo-samples")=={"items":[],"total":0}
        print("Browser S6f: actual empty local history + synthetic explicit paging/selection, observed denominators, ambiguous-F5 exact plan/history, no real sample/provider traffic")
    finally:browser.close()
