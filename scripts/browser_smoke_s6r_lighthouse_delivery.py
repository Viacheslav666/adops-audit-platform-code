"""V049 actual loopback local API/Chromium: synthetic offline native adapter, local
V045 preview/confirm, explicit V16 stored source, positive/empty/stale/missing.
No provider, target navigation or new collection. Only viewer UI role mocked."""
import base64,hashlib,json,os,re,time,subprocess,tempfile,sys,uuid
from pathlib import Path
from datetime import datetime,timedelta,timezone
from urllib.parse import urlparse
from playwright.sync_api import sync_playwright,expect,TimeoutError as PlaywrightTimeoutError
if os.environ.get("ADOPS_SMOKE")!="fixture" or os.environ.get("ADOPS_LIGHTHOUSE_DELIVERY_STORED_EVAL_UI_SMOKE")!="fixture" or os.environ.get("ADOPS_DEV_USERNAME")!="fixture-owner":
    raise SystemExit("Explicit isolated fixture opt-in required")
base=os.environ.get("ADOPS_SMOKE_WEB_URL","http://127.0.0.1:13000").rstrip("/")
origin=urlparse(base)
if not (origin.scheme=="http" and origin.hostname=="127.0.0.1" and origin.port and not(origin.path or origin.username or origin.password or origin.query or origin.fragment)):raise SystemExit("Loopback fixture only")
workspace="d5c0b9d8-4a56-37cd-bc1b-6d0c1306575b";project_name="UI-S6r-"+str(time.time_ns())
query="synthetic-private-serp-query";target="https://example.com/synthetic-serp-"+str(time.time_ns());third="https://example.org/synthetic-serp-other";filename="synthetic-serp-private-name.json"
consents=("alreadyHeldNativeReport","authorizedProjectScope","noPersonalSecretsOrRestrictedData","acknowledgeUnverifiedAndNoCoverage")
adapter=Path(__file__).resolve().parent/"normalize_saved_serp_advanced.py"
def build(age,variant):
    native_id=str(uuid.uuid4());keyword=query+"-"+variant
    def block(t,n,**kw):return {**dict(type=t,rank_group=1,rank_absolute=n,page=1,position="left"),**kw}
    unsafe="https://example.com/private";positive=variant!="empty"
    a=target if positive else unsafe;b=third if positive else unsafe
    result={"type":"organic","keyword":keyword,"location_code":2840,"language_code":"en","se_domain":"google.com","datetime":(datetime.now(timezone.utc)-timedelta(days=age)).strftime("%Y-%m-%d %H:%M:%S +00:00"),"spell":{"type":"did_you_mean","keyword":"synthetic-private-corrected"} if variant=="corrected" else None,"items_count":6,"item_types":["organic","featured_snippet","people_also_ask","ai_overview","images"],"items":[
        block("organic",1,url=target if positive else unsafe,title="synthetic-private-title",rank_group=3,rank_absolute=8,page=2,position="right"),
        block("images",2,title="discarded-fixture"),
        block("featured_snippet",3,url=a),
        block("featured_snippet",4,url=b),
        block("people_also_ask",5,items=[{"type":"people_also_ask_element","title":"synthetic-private-question","expanded_element":None}] if positive else []),
        block("ai_overview",6,asynchronous_ai_overview=True,markdown=None,items=[{"type":"ai_overview_element","text":"synthetic-private-AIO","references":[{"type":"ai_overview_reference","url":b}]}],references=[{"type":"ai_overview_reference","url":a},{"type":"ai_overview_reference","url":unsafe}])]}
    native={"version":"0.1.20240101","status_code":20000,"tasks_count":1,"tasks_error":0,"tasks":[{"id":native_id,"status_code":20000,"result_count":1,"path":["v3","serp","google","organic","task_get","advanced",native_id],"data":{"api":"serp","function":"task_get","se":"google","se_type":"organic","device":"desktop","os":"windows","keyword":keyword},"result":[result]}]}
    with tempfile.TemporaryDirectory(prefix="s6r-fixture-") as tmp:
        inp=Path(tmp)/"source.json";out=Path(tmp)/"masked.json";inp.write_bytes(json.dumps(native,separators=(",",":"),ensure_ascii=False).encode("utf-8"))
        proc=subprocess.run([sys.executable,str(adapter),"--input",str(inp),"--output",str(out),"--project-origin","https://example.com"],capture_output=True,timeout=30)
        assert proc.returncode==0 and out.is_file(),"Offline synthetic fixture normalization failed"
        raw=out.read_bytes()
    for term in (query,native_id,target,third,"synthetic-private-title","synthetic-private-question","google.com"):assert term.encode() not in raw
    return raw
def build_delivery(age,variant):
    native_id=str(uuid.uuid4())
    now=datetime.now(timezone.utc)-timedelta(days=age)
    native={"lighthouseVersion":"12.8.2","gatherMode":"navigation","runtimeError":None,"runWarnings":[],"requestedUrl":target,"mainDocumentUrl":target,"finalDisplayedUrl":target,"finalUrl":target,"fetchTime":now.strftime("%Y-%m-%dT%H:%M:%S.%fZ"),"configSettings":{"formFactor":"mobile","screenEmulation":{"disabled":False,"mobile":True,"width":412,"height":823,"deviceScaleFactor":1.75}},"audits":{
        "uses-text-compression":{"id":"uses-text-compression","scoreDisplayMode":"metricSavings","score":0.4,"details":{"type":"opportunity","items":[{"url":target,"totalBytes":1000,"wastedBytes":300},{"url":target,"totalBytes":1000,"wastedBytes":0},{"url":"https://example.com/private","totalBytes":1000,"wastedBytes":100},{"url":target,"totalBytes":1000,"wastedBytes":250}]}},
        "uses-long-cache-ttl":{"id":"uses-long-cache-ttl","scoreDisplayMode":"metricSavings","score":0.5,"details":{"type":"table","items":[{"url":third,"totalBytes":1000,"wastedBytes":1000,"cacheLifetimeMs":0},{"url":target+"?secret=fixture","totalBytes":200,"wastedBytes":100,"cacheLifetimeMs":123},{"url":target,"totalBytes":500,"wastedBytes":500,"cacheLifetimeMs":315360000000}]}}
    },"ignoredNative":{"title":query,"nativeId":native_id,"headers":{"X-Synthetic-Secret":"synthetic-private-title"},"snippet":"synthetic-private-question"}}
    if variant=="empty":
        native["audits"]["uses-text-compression"]["details"]["items"]=[]
        native["audits"]["uses-long-cache-ttl"]={"id":"uses-long-cache-ttl","scoreDisplayMode":"notApplicable","score":None}
    raw_native=json.dumps(native,separators=(",",":"),ensure_ascii=False).encode("utf-8")
    script=Path(__file__).resolve().parent/"normalize_saved_lighthouse_delivery.py"
    with tempfile.TemporaryDirectory(prefix="s6r-delivery-fixture-") as tmp:
        inp=Path(tmp)/"source.json";out=Path(tmp)/"masked.json";inp.write_bytes(raw_native)
        proc=subprocess.run([sys.executable,str(script),"--input",str(inp),"--output",str(out),"--project-origin","https://example.com"],capture_output=True,timeout=30)
        assert proc.returncode==0 and out.is_file(),"Offline synthetic delivery normalization failed"
        raw=out.read_bytes()
    for term in (query,native_id,target,third,"synthetic-private-title","synthetic-private-question"):assert term.encode() not in raw
    return raw
with sync_playwright() as pw:
    path=os.environ.get("ADOPS_CHROMIUM");browser=pw.chromium.launch(**({"executable_path":path} if path else {}),timeout=20000)
    try:
        context=browser.new_context(viewport={"width":1440,"height":900},service_workers="block")
        blocked,uploads,commits,plans,runs,leaks=[],[],[],[],[],[]
        preview_path=commit_path=serp_preview=serp_commit=plan_path=run_path=config_path=None;raw=None;viewer=False
        def local_only(route):
            req=route.request;u=urlparse(req.url)
            if (u.scheme,u.hostname,u.port)!=(origin.scheme,origin.hostname,origin.port):blocked.append("external origin");route.abort();return
            if viewer and u.path=="/api/v1/workspaces" and req.method=="GET":
                response=route.fetch(max_redirects=0);assert response.status==200;body=response.json()
                for item in body["items"]:
                    if item["id"]==workspace:item["role"]="VIEWER"
                route.fulfill(response=response,json=body);return
            if req.method=="GET" and preview_path and u.path.startswith(preview_path+"/"):
                blocked.append("unexpected historical owner-only preview lookup");route.abort();return
            if req.method=="POST" and u.path in (preview_path,serp_preview):
                assert not viewer and req.headers.get("x-workspace-id")==workspace and all(req.post_data_json[k] is True for k in consents)
                assert base64.b64decode(req.post_data_json["fileBase64"],validate=True)==raw;uploads.append(u.path);route.continue_();return
            if req.method=="POST" and u.path in (commit_path,serp_commit):
                assert not viewer and req.headers.get("idempotency-key") and req.post_data_json["confirmImport"] is True
                commits.append(u.path);route.continue_();return
            if req.method=="POST" and u.path==plan_path:
                assert req.headers.get("x-workspace-id")==workspace and not u.query
                plans.append(req.post_data_json);route.continue_();return
            if req.method=="POST" and u.path==run_path:
                key=req.headers.get("idempotency-key");assert key
                runs.append((key,req.post_data_json))
                if len(runs)==1:
                    response=route.fetch(max_redirects=0);assert response.status==201;route.abort();return
                if len(runs)==2:assert runs[1]==runs[0]
                route.continue_();return
            if req.method!="GET" and u.path not in ("/login","/api/v1/projects",config_path):
                blocked.append("unexpected mutation");route.abort();return
            route.continue_()
        context.route("**/*",local_only);page=context.new_page()
        def guard(text):
            if any(term in text for term in (query,target,third,filename,"synthetic-private-title","synthetic-private-question")):leaks.append("raw fixture log")
        page.on("console",lambda m:guard(m.text));page.on("pageerror",lambda e:guard(str(e)))
        page.goto(base+"/",wait_until="domcontentloaded");page.get_by_role("link",name="Войти",exact=True).click()
        page.locator("input[name=username]").fill("fixture-owner");page.locator("input[name=password]").fill(os.environ["ADOPS_DEV_PASSWORD"]);page.locator("button[type=submit]").click()
        expect(page.get_by_text("Версия каталога: 2026-12-23-v1",exact=True)).to_be_visible(timeout=20000);page.get_by_role("combobox",name="Рабочая область",exact=True).select_option(value=workspace)
        page.get_by_label("Название",exact=True).fill(project_name);page.get_by_label("Адрес сайта",exact=True).fill("https://example.com/")
        page.get_by_role("button",name="Создать проект",exact=True).click();expect(page.get_by_role("heading",name=project_name,exact=True)).to_be_visible(timeout=20000)
        selector=page.get_by_role("combobox",name="Проект",exact=True);option=selector.locator("option").filter(has_text=re.compile(rf"^{re.escape(project_name)} · версия 1$"));expect(option).to_have_count(1)
        p=option.get_attribute("value");assert p and re.fullmatch(r"[a-f0-9-]{36}",p);project_path="/api/v1/projects/"+p;preview_path=project_path+"/lighthouse-delivery-import-previews";commit_path=project_path+"/lighthouse-delivery-imports";serp_preview=project_path+"/serp-advanced-import-previews";serp_commit=project_path+"/serp-advanced-imports";plan_path=project_path+"/stored-import-plans";run_path=project_path+"/stored-import-runs";config_path=project_path+"/config-versions"
        def read(endpoint):
            response=page.request.get(base+endpoint,headers={"Accept":"application/json","X-Workspace-Id":workspace},max_redirects=0,timeout=20000);assert response.status==200;return response.json()
        cfg=read(project_path)["configVersionId"];assert read(commit_path)=={"items":[],"total":0}
        def upload(kind,age,variant):
            global raw
            raw=build_delivery(age,variant) if kind=="Lighthouse Delivery" else build(age,variant)
            uploader=page.get_by_role("region",name="Существующий маскированный отчёт "+kind,exact=True)
            pv_path=preview_path if kind=="Lighthouse Delivery" else serp_preview;cm_path=commit_path if kind=="Lighthouse Delivery" else serp_commit
            opener=uploader.get_by_role("button",name="Открыть импорт "+kind,exact=True)
            if opener.count():opener.click()
            chooser=uploader.get_by_label("Выбрать локальный маскированный JSON "+kind,exact=True);chooser.set_input_files({"name":filename,"mimeType":"application/json","buffer":raw})
            expect(uploader.get_by_text("Дайджест выбранного файла: "+hashlib.sha256(raw).hexdigest()[:12],exact=False)).to_be_visible(timeout=20000)
            prepare=uploader.get_by_role("button",name="Подготовить предпросмотр "+kind,exact=True);expect(prepare).to_be_disabled()
            for pattern in ("^Подтверждаю, что исходный отчёт","^Подтверждаю, что имею разрешение","^Подтверждаю отсутствие","^Подтверждаю, что происхождение"):uploader.get_by_role("checkbox",name=re.compile(pattern)).check()
            with page.expect_response(lambda r:r.url==base+pv_path and r.request.method=="POST",timeout=30000) as response:prepare.click()
            assert response.value.status==201;preview=response.value.json()
            expect(uploader.get_by_role("region",name="Неизменяемый предпросмотр "+kind,exact=True)).to_be_visible(timeout=20000)
            submit=uploader.get_by_role("button",name="Сохранить импорт "+kind,exact=True);expect(submit).to_be_disabled()
            uploader.get_by_role("checkbox",name=re.compile("^Подтверждаю сохранение именно этого нормализованного отчёта "+re.escape(kind))).check()
            with page.expect_response(lambda r:r.url==base+cm_path and r.request.method=="POST",timeout=30000) as response:submit.click()
            assert response.value.status==201;result=response.value.json();assert result["receipt"]==preview["receipt"] and result["configVersionId"]==read(project_path)["configVersionId"]
            expect(uploader.get_by_role("heading",name="Сохранённый импорт "+kind+" "+result["importId"],exact=True)).to_be_visible(timeout=20000);return result
        actual=upload("Lighthouse Delivery",1,"fresh");did=actual["importId"];delivery_receipt=actual["receipt"];prior=upload("SERP",1,"fresh");iid=prior["importId"];receipt=prior["receipt"]
        stored=page.get_by_role("region",name="Локальная оценка сохранённых импортов",exact=True)
        def open_stored():
            opener=stored.get_by_role("button",name="Открыть локальную оценку",exact=True)
            if opener.count():opener.click()
        def close_stored():
            close=stored.get_by_role("button",name="Закрыть локальную оценку",exact=True)
            if close.count():close.click()
        open_stored();chooser=stored.get_by_label("Подтверждённый локальный импорт Lighthouse Delivery",exact=True);serp_chooser=stored.get_by_label("Подтверждённый локальный импорт SERP",exact=True);expect(chooser).to_have_count(0);expect(serp_chooser).to_have_count(0)
        def select_rules(mixed=False):
            stored.get_by_role("button",name="Добавить M-X8: сохранённая диагностика доставки",exact=True).click()
            if mixed:
                stored.get_by_role("button",name="Добавить S-12: сохранённая органическая позиция",exact=True).click()
                stored.get_by_role("button",name="Добавить 3 правила сохранённых наблюдений SERP",exact=True).click()
        select_rules(mixed=True);expect(chooser).to_have_value("");assert chooser.locator("option[value='__manual']").count()==0
        prepare=stored.get_by_role("button",name="Подготовить неизменяемый локальный план",exact=True);expect(prepare).to_be_disabled()
        chooser.select_option(did);expect(stored.get_by_text("Закрепляемый локальный импорт Lighthouse Delivery проверен.",exact=True)).to_be_visible(timeout=20000);expect(prepare).to_be_disabled();serp_chooser.select_option(iid);expect(stored.get_by_text("Закрепляемый локальный импорт SERP проверен.",exact=True)).to_be_visible(timeout=20000)
        stored.get_by_text("Выбор правил каталога",exact=True).click();search=stored.get_by_label("Поиск правил локальной оценки",exact=True);search.fill("M-12");extra=stored.get_by_role("checkbox",name=re.compile(r"^M-12 ·"));extra.check();expect(prepare).to_be_disabled();extra.uncheck();expect(prepare).to_be_enabled()
        def prepare_plan():
            with page.expect_response(lambda r:r.url==base+plan_path and r.request.method=="POST",timeout=30000) as response:prepare.click()
            assert response.value.status==201;plan=response.value.json();assert plan["evaluatorRevision"]=="stored-import-evaluator-v16"
            expect(stored.get_by_role("region",name="Неизменяемый локальный план",exact=True)).to_be_visible(timeout=20000);return plan
        frozen=prepare_plan();assert set(frozen["ruleIds"])==set(frozen["supportedRuleIds"])=={"M-X8","S-12","N-44","N-45","N-46"} and not frozen["unsupportedRuleIds"]
        assert len(frozen["sources"])==2;source=next(x for x in frozen["sources"] if x["source"]=="SERP_ADVANCED_OWNER");dsource=next(x for x in frozen["sources"] if x["source"]=="LIGHTHOUSE_DELIVERY_OWNER");assert len(dsource)==15 and dsource["importId"]==did and dsource["freshness"]=="FRESH" and dsource["receiptSummary"]["audits"]==[{k:v for k,v in a.items() if k!="items"} for a in delivery_receipt["audits"]]
        assert len(source)==14 and source["source"]=="SERP_ADVANCED_OWNER" and source["importId"]==iid and source["freshness"]=="FRESH" and source["receipt"]=={k:v for k,v in receipt.items() if k!="items"}
        assert source["declaredProjectHostSha256"]==hashlib.sha256(b"example.com").hexdigest()
        submit=stored.get_by_role("button",name="Выполнить локальную оценку сохранённых импортов",exact=True);expect(submit).to_be_disabled()
        page.evaluate("expiry=>{const original=Date.now.bind(Date);const shift=Date.parse(expiry)+86400000-original();Date.now=()=>original()+shift}",frozen["expiresAt"])
        def acknowledge():stored.get_by_role("checkbox",name=re.compile("^Подтверждаю локальную оценку только закреплённых")).check()
        acknowledge();expect(stored.get_by_text("По часам браузера срок плана мог истечь;",exact=False)).to_be_visible();expect(submit).to_be_enabled();submit.click()
        expect(stored.get_by_text("Исход регистрации требует проверки.",exact=False)).to_be_visible(timeout=30000)
        first=read(run_path);assert first["total"]==1;rid=first["items"][0]["runId"]
        stored_ref=page.evaluate("Object.entries(sessionStorage).filter(([k])=>k.startsWith('adops:s6a:stored:')).map(([,v])=>JSON.parse(v))")
        assert len(stored_ref)==1 and set(stored_ref[0])=={"planId","planHash","key"} and stored_ref[0]["planId"]==frozen["planId"]
        for term in (query,target,third,filename,receipt["querySha256"],receipt["nativeFileSha256"],delivery_receipt["pageUrlSha256"],delivery_receipt["nativeFileSha256"]):assert page.evaluate("t=>!JSON.stringify({...sessionStorage,...localStorage}).includes(t)",term)
        def reselect():
            page.reload(wait_until="domcontentloaded");expect(page.get_by_text("Версия каталога: 2026-12-23-v1",exact=True)).to_be_visible(timeout=20000)
            page.get_by_role("combobox",name="Рабочая область",exact=True).select_option(value=workspace);page.get_by_role("combobox",name="Проект",exact=True).select_option(value=p)
            expect(page.get_by_role("heading",name=project_name,exact=True)).to_be_visible(timeout=20000)
        reselect();page.get_by_role("button",name="Создать новую версию настроек",exact=True).click()
        pages=page.get_by_label("Лимит страниц",exact=True);old=pages.input_value();pages.fill("123" if old!="123" else "124")
        page.get_by_role("button",name="Сохранить новую версию",exact=True).click();expect(page.get_by_text(re.compile("^Версия настроек №2 ·"))).to_be_visible(timeout=20000)
        new_cfg=read(project_path)["configVersionId"];assert new_cfg!=cfg;expect(page.get_by_text("Версия настроек №2 · "+new_cfg,exact=True)).to_be_visible(timeout=20000)
        recover=stored.get_by_role("button",name="Проверить попытку / повторить тот же локальный запуск",exact=True);opener=stored.get_by_role("button",name="Открыть локальную оценку",exact=True);deadline=time.monotonic()+30
        while not recover.is_visible() and time.monotonic()<deadline:
            if opener.is_visible():
                try:opener.click(timeout=1000)
                except PlaywrightTimeoutError:pass
            page.wait_for_timeout(100)
        expect(recover).to_be_visible(timeout=1000)
        with page.expect_response(lambda r:r.url==base+run_path and r.request.method=="POST",timeout=30000) as response:recover.click()
        assert response.value.status==201 and response.value.json()["runId"]==rid
        result=stored.get_by_role("region",name="Результаты локальной оценки",exact=True);expect(result.get_by_role("heading",name="Доказательства (12)",exact=True)).to_be_visible(timeout=20000)
        for label in ("Сохранённый Featured Snippet с допустимым маскированным источником.","Сохранённый вопрос People Also Ask №1.","Сохранённое вхождение ссылки AI Overview №1, верхний уровень."):
            expect(result.get_by_text(label,exact=False).first).to_be_visible(timeout=20000)
        rr=read(run_path+"/"+rid+"/rules")["items"];ev=read(run_path+"/"+rid+"/evidence")["items"];byrule={r["ruleId"]:r for r in rr};byid={e["evidenceId"]:e for e in ev}
        assert set(byrule)=={"M-X8","S-12","N-44","N-45","N-46"} and {e["ordinal"] for e in ev if e["source"]=="SERP_ADVANCED_OWNER"}=={1,2,3,4,5,6,7,9}
        assert all(r["verdict"]=="PARTIAL" and r["complete"] is False and r["authorizesMetricPass"] is False and r["omittedEvidenceCount"]==0 for r in rr)
        organic=byrule["S-12"];assert len(organic)==10 and "serpWitnessGroups" not in organic and organic["reasonCodes"]==["RETAINED_DECLARED_ORGANIC_POSITION"] and organic["matchedEvidenceCount"]==1 and len(organic["evidenceIds"])==1
        row=byid[organic["evidenceIds"][0]]["serpRow"];assert row["itemOrdinal"]==row["flatOrdinal"]==1 and row["rowKind"]=="BLOCK" and row["block"]["type"]=="ORGANIC" and (row["block"]["rankGroup"],row["block"]["rankAbsolute"],row["block"]["page"],row["block"]["position"])==(3,8,2,"RIGHT")
        s12=result.get_by_label("Сохранённая органическая позиция S-12",exact=True);expect(s12.get_by_text("Одно сохранённое заявленное наблюдение, не проверенный мониторинг.",exact=False)).to_be_visible(timeout=20000);expect(s12.get_by_text("заявленная позиция группы (rankGroup) 3; заявленная абсолютная позиция (rankAbsolute) 8;",exact=False)).to_be_visible()
        a=byrule["N-44"]["serpWitnessGroups"];q=byrule["N-45"]["serpWitnessGroups"];z=byrule["N-46"]["serpWitnessGroups"]
        assert len(a)==2 and [g["declaredProjectHostHashMatch"] for g in a]==[True,False] and all(len(g)==5 for g in a)
        assert len(q)==1 and len(q[0])==9 and q[0]["retainedAnswerCount"]==q[0]["usableAnswerCount"]==0
        assert len(z)==2 and all(len(g)==9 for g in z) and z[0]["referenceLocation"]=="TOP_LEVEL" and z[1]["referenceLocation"]=="DIRECT_ELEMENT" and z[0]["blockEvidenceId"]==z[1]["blockEvidenceId"]
        for r in rr:assert [byid[key]["ordinal"] for key in r["evidenceIds"]]==sorted(byid[key]["ordinal"] for key in r["evidenceIds"])
        assert all(e["normalizedSha256"]==source["normalizedSha256"] and e["kind"]=="SERP_ROW" and len(e)==8 and e["serpRow"]["flatOrdinal"]==e["ordinal"] for e in ev if e["source"]=="SERP_ADVANCED_OWNER")
        delivery=byrule["M-X8"];assert len(delivery)==10 and delivery["reasonCodes"]==["RETAINED_DELIVERY_DIAGNOSTIC_CANDIDATE"] and delivery["matchedEvidenceCount"]==4 and len(delivery["evidenceIds"])==4
        de=[byid[x] for x in delivery["evidenceIds"]];assert [e["ordinal"] for e in de]==[1,4,501,503] and all(e["source"]=="LIGHTHOUSE_DELIVERY_OWNER" and e["kind"]=="LIGHTHOUSE_DELIVERY_ROW" and len(e)==8 and len(e["lighthouseDeliveryRow"])==6 and e["normalizedSha256"]==dsource["normalizedSha256"] for e in de)
        assert [e["lighthouseDeliveryRow"]["cacheLifetimeMs"] for e in de]==[None,None,0,315360000000]
        mx8=result.get_by_label("Сохранённая диагностика доставки M-X8",exact=True);expect(mx8.get_by_text("CACHE_TTL · Исходная строка №1.",exact=True)).to_be_visible();expect(mx8.get_by_text("Заявлено cacheLifetimeMs 0 мс;",exact=False)).to_be_visible()
        assert all(term not in result.inner_text() for term in (query,target,third,filename,receipt["querySha256"],receipt["searchDomainSha256"],source["declaredProjectHostSha256"],delivery_receipt["pageUrlSha256"],delivery_receipt["nativeFileSha256"]))
        select_rules();expect(chooser).to_have_value("");assert chooser.locator("option[value='"+did+"']").count()==0
        for age,variant,reason in ((40,"stale","FRESH_COMPATIBLE_LIGHTHOUSE_DELIVERY_REQUIRED"),(1,"empty","NO_RETAINED_DELIVERY_DIAGNOSTIC")):
            close_stored();other=upload("Lighthouse Delivery",age,variant);open_stored();stored.get_by_role("button",name="Снять выбор правил",exact=True).click();select_rules();chooser.select_option(other["importId"]);expect(stored.get_by_text("Закрепляемый локальный импорт Lighthouse Delivery проверен.",exact=True)).to_be_visible(timeout=20000)
            stored.get_by_label("Максимальный возраст источника (дней)",exact=True).fill("90")
            old_plan=prepare_plan();assert old_plan["sources"][0]["freshness"]==("STALE" if variant=="stale" else "FRESH")
            acknowledge()
            with page.expect_response(lambda r:r.url==base+run_path and r.request.method=="POST",timeout=30000) as response:submit.click()
            assert response.value.status==201;other_run=response.value.json()["runId"];expect(result.get_by_role("heading",name="Доказательства (0)",exact=True)).to_be_visible(timeout=20000)
            assert all(r["verdict"]=="NO_DATA" and r["ruleId"]=="M-X8" and r["reasonCodes"]==[reason] and r["matchedEvidenceCount"]==0 and r["omittedEvidenceCount"]==0 and len(r)==10 for r in read(run_path+"/"+other_run+"/rules")["items"])
        close_stored();current_serp=upload("SERP",1,"missing-delivery")
        open_stored();stored.get_by_role("button",name="Снять выбор правил",exact=True).click();select_rules();expect(chooser).to_have_value("")
        stored.get_by_role("button",name="Добавить S-12: сохранённая органическая позиция",exact=True).click();serp_chooser.select_option(current_serp["importId"]);expect(stored.get_by_text("Закрепляемый локальный импорт SERP проверен.",exact=True)).to_be_visible(timeout=20000)
        missing_plan=prepare_plan();assert len(missing_plan["sources"])==1 and missing_plan["sources"][0]["source"]=="SERP_ADVANCED_OWNER"
        acknowledge()
        with page.expect_response(lambda r:r.url==base+run_path and r.request.method=="POST",timeout=30000) as response:submit.click()
        assert response.value.status==201;missing_run=response.value.json()["runId"];mr={r["ruleId"]:r for r in read(run_path+"/"+missing_run+"/rules")["items"]};assert mr["M-X8"]["verdict"]=="NO_DATA" and mr["M-X8"]["reasonCodes"]==["FRESH_COMPATIBLE_LIGHTHOUSE_DELIVERY_REQUIRED"] and mr["S-12"]["verdict"]=="PARTIAL"
        viewer=True;reselect();open_stored();expect(stored.get_by_text("Режим чтения: локальные планы и запуски создаёт только владелец.",exact=True)).to_be_visible(timeout=20000);expect(chooser).to_have_count(0);expect(prepare).to_have_count(0)
        stored.get_by_role("button",name=re.compile(re.escape(rid)+"$")).click();expect(result.get_by_role("heading",name="Доказательства (12)",exact=True)).to_be_visible(timeout=20000)
        assert len(uploads)==len(commits)==5 and len(plans)==4 and len(runs)==5 and runs[0]==runs[1] and read(run_path)["total"]==4 and not blocked and not leaks
        print("Browser S6r actual local API V16 synthetic offline Lighthouse delivery + V15/V14 SERP residual: positive, stale/empty/missing, frozen F5, exact local history; mocked viewer UI only; no provider or target navigation.")
    finally:browser.close()
