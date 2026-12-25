"""V12 actual local API browser evaluation: synthetic V041 reports, explicit local source,
exact F5 replay after config rotation, stale and missing-source NO_DATA. No target/provider requests."""
import base64,hashlib,json,os,re,time
from datetime import datetime,timedelta,timezone
from zoneinfo import ZoneInfo
from urllib.parse import urlparse
from playwright.sync_api import sync_playwright,expect,TimeoutError as PlaywrightTimeoutError
if os.environ.get("ADOPS_SMOKE")!="fixture" or os.environ.get("ADOPS_CROSS_PAGE_MAIN_TEXT_STORED_EVAL_UI_SMOKE")!="fixture" or os.environ.get("ADOPS_DEV_USERNAME")!="fixture-owner":
    raise SystemExit("Explicit isolated fixture opt-in required")
base=os.environ.get("ADOPS_SMOKE_WEB_URL","http://127.0.0.1:13000").rstrip("/")
origin=urlparse(base)
if not (origin.scheme=="http" and origin.hostname=="127.0.0.1" and origin.port and not(origin.path or origin.username or origin.password or origin.query or origin.fragment)):raise SystemExit("Loopback fixture only")
workspace="d5c0b9d8-4a56-37cd-bc1b-6d0c1306575b";project_name="UI-S6n-"+str(time.time_ns())
h=lambda s:hashlib.sha256(s.encode("utf-8")).hexdigest()
iso=lambda t:t.isoformat(timespec="microseconds").replace("+00:00","Z")
target="https://example.com/s6n-synthetic-public-"+str(time.time_ns())
def measured(txt):return {"state":"MEASURED_NONEMPTY" if txt else "MEASURED_EMPTY","codePointCount":len(txt),"sha256":h(txt)}
def file_bytes(age,tag):
    start=datetime.now(timezone.utc)-timedelta(days=age,hours=2);end=start+timedelta(minutes=10)
    desktop={"profile":"DESKTOP_JS_ON","state":"CAPTURED","capturedAt":iso(start),"finalUrl":target,"httpStatus":200,"userAgentSha256":h("synthetic-desktop-ua"),"documentClientWidthCssPx":1280,"documentScrollWidthCssPx":1280,"title":measured("fixture-title"),"mainText":measured("fixture-text"),"h1Count":1,"canonical":{"state":"SINGLE","hrefSha256":h(target)}}
    mobile=dict(desktop,profile="MOBILE_360_JS_ON",capturedAt=iso(end),userAgentSha256=h("synthetic-mobile-ua"),documentClientWidthCssPx=360,documentScrollWidthCssPx=362,title=measured("other-title"),mainText=measured("other-text"),h1Count=0,canonical={"state":"ABSENT","hrefSha256":None})
    missing={k:None for k in desktop if k not in ("profile","state")};timed_out=dict(missing,profile="MOBILE_390_JS_ON",state="TIMEOUT",capturedAt=iso(end))
    off=dict(desktop,profile="DESKTOP_JS_OFF",capturedAt=iso(end),documentClientWidthCssPx=None,documentScrollWidthCssPx=None,mainText=measured(""))
    file={"schema":"browser-comparison-file-v1","capturedStartAt":iso(start),"capturedEndAt":iso(end),"browserFamily":"CHROMIUM","browserVersion":"130.1","runSha256":h(project_name+tag),"releaseSha256":h("release-synthetic"),"locale":"ru-RU","region":"RU","contextSha256":h("context-synthetic"),"groups":[{"targetUrl":target,"mainSelectorSha256":h("selector-synthetic"),"profiles":[desktop,mobile,timed_out,off]}]}
    second=target+"-second"
    file["groups"].append({"targetUrl":second,"mainSelectorSha256":h("selector-synthetic"),"profiles":[dict(p,finalUrl=second) if p["state"]=="CAPTURED" else p.copy() for p in (desktop,mobile,timed_out,off)]})
    if tag=="unknown":file["contextSha256"]=None
    return json.dumps(file,separators=(",",":"),ensure_ascii=False).encode("utf-8")
with sync_playwright() as pw:
    path=os.environ.get("ADOPS_CHROMIUM");browser=pw.chromium.launch(**({"executable_path":path} if path else {}),timeout=20000)
    try:
        context=browser.new_context(viewport={"width":1440,"height":900},service_workers="block")
        blocked,uploads,commits,plans,runs,leaks=[],[],[],[],[],[]
        preview_path=commit_path=plan_path=run_path=config_path=gsc_preview=gsc_commit=None;raw=None;viewer=False
        def local_only(route):
            req=route.request;u=urlparse(req.url)
            if (u.scheme,u.hostname,u.port)!=(origin.scheme,origin.hostname,origin.port):blocked.append("external origin");route.abort();return
            if viewer and u.path=="/api/v1/workspaces" and req.method=="GET":
                response=route.fetch(max_redirects=0);assert response.status==200;body=response.json()
                for item in body["items"]:
                    if item["id"]==workspace:item["role"]="VIEWER"
                route.fulfill(response=response,json=body);return
            if req.method=="POST" and u.path==preview_path:
                assert req.headers.get("x-workspace-id")==workspace and base64.b64decode(req.post_data_json["fileBase64"],validate=True)==raw
                uploads.append(u.path);route.continue_();return
            if req.method=="POST" and u.path==commit_path:
                assert req.headers.get("idempotency-key") and req.post_data_json["confirmExistingReport"] is True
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
            if req.method!="GET" and u.path not in ("/login","/api/v1/projects",config_path,gsc_preview,gsc_commit):
                blocked.append("unexpected mutation");route.abort();return
            route.continue_()
        context.route("**/*",local_only);page=context.new_page()
        def guard(text):
            if any(term in text for term in (target,"synthetic-desktop-ua","selector-synthetic","fixture-title","other-text")):leaks.append("raw browser log")
        page.on("console",lambda m:guard(m.text));page.on("pageerror",lambda e:guard(str(e)))
        page.goto(base+"/",wait_until="domcontentloaded");page.get_by_role("link",name="Войти",exact=True).click()
        page.locator("input[name=username]").fill("fixture-owner");page.locator("input[name=password]").fill(os.environ["ADOPS_DEV_PASSWORD"]);page.locator("button[type=submit]").click()
        expect(page.get_by_text("Версия каталога: 2026-12-23-v1",exact=True)).to_be_visible(timeout=20000);page.get_by_role("combobox",name="Рабочая область",exact=True).select_option(value=workspace)
        page.get_by_label("Название",exact=True).fill(project_name);page.get_by_label("Адрес сайта",exact=True).fill("https://example.com/")
        page.get_by_role("button",name="Создать проект",exact=True).click();expect(page.get_by_role("heading",name=project_name,exact=True)).to_be_visible(timeout=20000)
        selector=page.get_by_role("combobox",name="Проект",exact=True);option=selector.locator("option").filter(has_text=re.compile(rf"^{re.escape(project_name)} · версия 1$"));expect(option).to_have_count(1)
        p=option.get_attribute("value");assert p and re.fullmatch(r"[a-f0-9-]{36}",p);project_path="/api/v1/projects/"+p;preview_path=project_path+"/browser-comparison-import-previews";commit_path=project_path+"/browser-comparison-imports";plan_path=project_path+"/stored-import-plans";run_path=project_path+"/stored-import-runs";config_path=project_path+"/config-versions";gsc_preview=project_path+"/gsc-page-import-previews";gsc_commit=project_path+"/gsc-page-imports"
        def read(endpoint):
            response=page.request.get(base+endpoint,headers={"Accept":"application/json","X-Workspace-Id":workspace},max_redirects=0,timeout=20000);assert response.status==200;return response.json()
        cfg=read(project_path)["configVersionId"];assert read(commit_path)=={"items":[],"total":0}
        uploader=page.get_by_role("region",name="Существующие браузерные наблюдения",exact=True)
        def upload(age,tag):
            global raw
            raw=file_bytes(age,tag)
            opener=uploader.get_by_role("button",name="Открыть импорт браузерных наблюдений",exact=True)
            if opener.count():opener.click()
            chooser=uploader.get_by_label("Выбрать локальный JSON браузерных наблюдений",exact=True);chooser.set_input_files({"name":"s6n-safe-synthetic.json","mimeType":"application/json","buffer":raw})
            expect(uploader.get_by_text("SHA-256 выбранного файла: "+hashlib.sha256(raw).hexdigest(),exact=False)).to_be_visible(timeout=20000)
            prepare=uploader.get_by_role("button",name="Подготовить предпросмотр браузерных наблюдений",exact=True);expect(prepare).to_be_disabled()
            for pattern in ("^Подтверждаю существующий отчёт","^Подтверждаю публичные несекретные цели","^Подтверждаю, что новый сбор","^Подтверждаю точность заявленных условий"):
                uploader.get_by_role("checkbox",name=re.compile(pattern)).check()
            with page.expect_response(lambda r:r.url==base+preview_path and r.request.method=="POST",timeout=30000) as response:prepare.click()
            assert response.value.status==201;preview=response.value.json()
            expect(uploader.get_by_role("region",name="Неизменяемый предпросмотр браузерных наблюдений",exact=True)).to_be_visible(timeout=20000)
            submit=uploader.get_by_role("button",name="Сохранить импорт браузерных наблюдений",exact=True);expect(submit).to_be_disabled()
            uploader.get_by_role("checkbox",name=re.compile("^Подтверждаю сохранение именно этого нормализованного отчёта браузерных наблюдений")).check()
            with page.expect_response(lambda r:r.url==base+commit_path and r.request.method=="POST",timeout=30000) as response:submit.click()
            assert response.value.status==201;result=response.value.json();assert result["receipt"]==preview["receipt"] and result["configVersionId"]==read(project_path)["configVersionId"]
            expect(uploader.get_by_role("heading",name="Сохранённый импорт браузерных наблюдений "+result["importId"],exact=True)).to_be_visible(timeout=20000)
            return result
        actual=upload(0,"fresh");iid=actual["importId"];receipt=actual["receipt"]
        stored=page.get_by_role("region",name="Локальная оценка сохранённых импортов",exact=True)
        def open_stored():
            opener=stored.get_by_role("button",name="Открыть локальную оценку",exact=True)
            if opener.count():opener.click()
        def close_stored():
            close=stored.get_by_role("button",name="Закрыть локальную оценку",exact=True)
            if close.count():close.click()
        open_stored();chooser=stored.get_by_label("Подтверждённый импорт браузерных наблюдений",exact=True)
        expect(chooser).to_have_count(0)
        def select_rules():
            stored.get_by_role("button",name="Добавить 3 правила браузерных наблюдений",exact=True).click()
            stored.get_by_role("button",name="Добавить M-23 совпадающий отпечаток текста",exact=True).click()
        select_rules();expect(chooser).to_have_value("");assert chooser.locator("option[value='__manual']").count()==0
        prepare=stored.get_by_role("button",name="Подготовить неизменяемый локальный план",exact=True);expect(prepare).to_be_disabled()
        chooser.select_option(iid);expect(stored.get_by_text("Закрепляемый браузерный импорт проверен:",exact=False)).to_be_visible(timeout=20000)
        assert len(uploads)==len(commits)==1
        def prepare_plan():
            with page.expect_response(lambda r:r.url==base+plan_path and r.request.method=="POST",timeout=30000) as response:prepare.click()
            assert response.value.status==201;plan=response.value.json();assert plan["evaluatorRevision"]=="stored-import-evaluator-v12"
            expect(stored.get_by_role("region",name="Неизменяемый локальный план",exact=True)).to_be_visible(timeout=20000)
            return plan
        frozen=prepare_plan();assert set(frozen["ruleIds"])==set(frozen["supportedRuleIds"])=={"M-18","M-19","M-23","M-25"} and not frozen["unsupportedRuleIds"]
        source=frozen["sources"][0];assert len(source)==13 and source["source"]=="BROWSER_COMPARISON_REPORT" and source["importId"]==iid and source["freshness"]=="FRESH" and source["receipt"]=={k:v for k,v in receipt.items() if k!="groups"}
        submit=stored.get_by_role("button",name="Выполнить локальную оценку сохранённых импортов",exact=True);expect(submit).to_be_disabled()
        page.evaluate("expiry=>{const original=Date.now.bind(Date);const shift=Date.parse(expiry)+86400000-original();Date.now=()=>original()+shift}",frozen["expiresAt"])
        def acknowledge():stored.get_by_role("checkbox",name=re.compile("^Подтверждаю локальную оценку только закреплённых")).check()
        acknowledge();expect(stored.get_by_text("По часам браузера срок плана мог истечь;",exact=False)).to_be_visible();expect(submit).to_be_enabled();submit.click()
        expect(stored.get_by_text("Исход регистрации требует проверки.",exact=False)).to_be_visible(timeout=30000)
        first=read(run_path);assert first["total"]==1;ran=first["items"][0];rid=ran["runId"]
        stored_ref=page.evaluate("Object.entries(sessionStorage).filter(([k])=>k.startsWith('adops:s6a:stored:')).map(([,v])=>JSON.parse(v))")
        assert len(stored_ref)==1 and set(stored_ref[0])=={"planId","planHash","key"} and stored_ref[0]["planId"]==frozen["planId"]
        assert target not in json.dumps(first) and receipt["rawFileSha256"] not in json.dumps(stored_ref)
        for term in (target,receipt["rawFileSha256"],receipt["runSha256"],receipt["groups"][0]["pageUrlSha256"]):assert page.evaluate("t=>!JSON.stringify({...sessionStorage,...localStorage}).includes(t)",term)
        def reselect():
            page.reload(wait_until="domcontentloaded");expect(page.get_by_text("Версия каталога: 2026-12-23-v1",exact=True)).to_be_visible(timeout=20000)
            page.get_by_role("combobox",name="Рабочая область",exact=True).select_option(value=workspace);page.get_by_role("combobox",name="Проект",exact=True).select_option(value=p)
            expect(page.get_by_role("heading",name=project_name,exact=True)).to_be_visible(timeout=20000)
        reselect()
        page.get_by_role("button",name="Создать новую версию настроек",exact=True).click()
        pages=page.get_by_label("Лимит страниц",exact=True);old=pages.input_value();pages.fill("123" if old!="123" else "124")
        page.get_by_role("button",name="Сохранить новую версию",exact=True).click();expect(page.get_by_text(re.compile("^Версия настроек №2 ·"))).to_be_visible(timeout=20000)
        new_cfg=read(project_path)["configVersionId"];assert new_cfg!=cfg
        expect(page.get_by_text("Версия настроек №2 · "+new_cfg,exact=True)).to_be_visible(timeout=20000)
        recover=stored.get_by_role("button",name="Проверить попытку / повторить тот же локальный запуск",exact=True)
        opener=stored.get_by_role("button",name="Открыть локальную оценку",exact=True)
        # Config rollover remounts the keyed panel. Never mistake a transient old
        # expanded panel for the newly mounted state's explicit open control.
        deadline=time.monotonic()+30
        while not recover.is_visible() and time.monotonic()<deadline:
            if opener.is_visible():
                try:opener.click(timeout=1000)
                except PlaywrightTimeoutError:pass
            page.wait_for_timeout(100)
        expect(recover).to_be_visible(timeout=1000)
        with page.expect_response(lambda r:r.url==base+run_path and r.request.method=="POST",timeout=30000) as response:recover.click()
        assert response.value.status==201 and response.value.json()["runId"]==rid
        result=stored.get_by_role("region",name="Результаты локальной оценки",exact=True)
        expect(result.get_by_role("heading",name="Доказательства (6)",exact=True)).to_be_visible(timeout=20000)
        expect(result.get_by_text("Заявленное горизонтальное переполнение мобильного документа: 2 CSS px (360 / 362). Не проверка удобства.",exact=True)).to_have_count(2)
        expect(result.get_by_text("Заявленная пара desktop: измеренный пустой mainText без JS и непустой с JS. Это не доказательство причинности, SSR или индексации.",exact=True)).to_have_count(2)
        expect(result.get_by_text("Совпадающий отпечаток основного текста на двух заявленных страницах (кандидат):",exact=False)).to_be_visible(timeout=20000)
        rr=read(run_path+"/"+rid+"/rules")["items"];ev=read(run_path+"/"+rid+"/evidence")["items"];byrule={r["ruleId"]:r for r in rr};byid={e["evidenceId"]:e for e in ev}
        assert set(byrule)=={"M-18","M-19","M-23","M-25"} and {e["ordinal"] for e in ev}=={1,2,4,5,6,8}
        assert all(r["verdict"]=="PARTIAL" and r["complete"] is False and r["authorizesMetricPass"] is False and len(r["browserWitnessGroups"])==(1 if r["ruleId"]=="M-23" else 2) and r["omittedEvidenceCount"]==0 for r in rr)
        a,b,c=(byrule[id]["browserWitnessGroups"][0] for id in ("M-18","M-19","M-25"));assert a["deltaCssPx"]==2 and a["evidenceId"]==b["mobileEvidenceId"] and b["desktopEvidenceId"]==c["jsOnEvidenceId"] and b["differingFields"]==["CANONICAL","H1_COUNT","MAIN_TEXT","TITLE"]
        cross=byrule["M-23"]["browserWitnessGroups"][0]
        assert set(cross)=={"kind","leftGroupOrdinal","rightGroupOrdinal","leftProfileOrdinal","rightProfileOrdinal","leftEvidenceId","rightEvidenceId","codePointCount"}
        assert cross["kind"]=="CROSS_PAGE_MAIN_TEXT_EQUAL" and cross["leftGroupOrdinal"]==1 and cross["rightGroupOrdinal"]==2 and cross["leftProfileOrdinal"]==cross["rightProfileOrdinal"]==1
        assert cross["leftEvidenceId"]==b["desktopEvidenceId"]==c["jsOnEvidenceId"] and byid[cross["rightEvidenceId"]]["ordinal"]==5 and cross["codePointCount"]==len("fixture-text")
        assert byrule["M-23"]["matchedEvidenceCount"]==2 and byrule["M-23"]["evidenceIds"]==[cross["leftEvidenceId"],cross["rightEvidenceId"]]
        for r in rr:assert [byid[key]["ordinal"] for key in r["evidenceIds"]]==sorted(byid[key]["ordinal"] for key in r["evidenceIds"])
        assert all(e["source"]=="BROWSER_COMPARISON_REPORT" and e["normalizedSha256"]==source["normalizedSha256"] and e["kind"]=="BROWSER_PROFILE" for e in ev)
        select_rules();expect(chooser).to_have_value("");assert chooser.locator("option[value='"+iid+"']").count()==0
        close_stored();stale=upload(40,"stale");open_stored();select_rules();chooser.select_option(stale["importId"]);expect(stored.get_by_text("Закрепляемый браузерный импорт проверен:",exact=False)).to_be_visible(timeout=20000)
        stored.get_by_label("Максимальный возраст источника (дней)",exact=True).fill("90")
        old_plan=prepare_plan();assert old_plan["sources"][0]["freshness"]=="STALE"
        acknowledge()
        with page.expect_response(lambda r:r.url==base+run_path and r.request.method=="POST",timeout=30000) as response:submit.click()
        assert response.value.status==201;stale_run=response.value.json()["runId"];expect(result.get_by_role("heading",name="Доказательства (0)",exact=True)).to_be_visible(timeout=20000)
        assert all(r["verdict"]=="NO_DATA" and r["browserWitnessGroups"]==[] and r["reasonCodes"]==["BROWSER_COMPARISON_SOURCE_MISSING_OR_STALE"] for r in read(run_path+"/"+stale_run+"/rules")["items"])
        close_stored();unknown=upload(0,"unknown");open_stored();select_rules();chooser.select_option(unknown["importId"]);expect(stored.get_by_text("Закрепляемый браузерный импорт проверен:",exact=False)).to_be_visible(timeout=20000)
        unknown_plan=prepare_plan();assert unknown_plan["sources"][0]["freshness"]=="FRESH" and unknown_plan["sources"][0]["receipt"]["contextSha256"] is None
        acknowledge()
        with page.expect_response(lambda r:r.url==base+run_path and r.request.method=="POST",timeout=30000) as response:submit.click()
        assert response.value.status==201;unknown_run=response.value.json()["runId"]
        unknown_rule=next(r for r in read(run_path+"/"+unknown_run+"/rules")["items"] if r["ruleId"]=="M-23")
        assert unknown_rule["verdict"]=="NO_DATA" and unknown_rule["reasonCodes"]==["NO_ELIGIBLE_RETAINED_BROWSER_WITNESS"] and unknown_rule["browserWitnessGroups"]==[] and unknown_rule["matchedEvidenceCount"]==0
        close_stored()
        gsc=page.get_by_role("region",name="GSC — ручная загрузка отчёта PAGE",exact=True);gsc.get_by_role("button",name="Открыть ручной импорт GSC",exact=True).click()
        today=datetime.now(ZoneInfo("America/Los_Angeles")).date();gsc.get_by_label("Ресурс GSC (точная URL-prefix или sc-domain)",exact=True).fill("https://example.com/");gsc.get_by_label("Начало периода PT",exact=True).fill((today-timedelta(days=7)).isoformat());gsc.get_by_label("Конец периода PT",exact=True).fill((today-timedelta(days=1)).isoformat())
        gsc.get_by_role("checkbox",name=re.compile("^Подтверждаю, что отчёт содержит только")).check()
        gsc.get_by_label("Выбрать локальный CSV отчёта GSC",exact=True).set_input_files({"name":"s6n-synthetic.csv","mimeType":"text/csv","buffer":b"Page,Clicks,Impressions,CTR,Position\nhttps://example.com/synthetic-gsc,1,10,10%,2.3\n"})
        for label,index in (("Страница (URL)",0),("Клики",1),("Показы",2),("CTR",3),("Позиция",4)):gsc.get_by_role("combobox",name="Столбец: "+label,exact=True).select_option(value=str(index))
        gsc.get_by_role("button",name="Подготовить предпросмотр CSV GSC",exact=True).click();expect(gsc.get_by_role("region",name="Предпросмотр импорта GSC",exact=True)).to_be_visible(timeout=20000)
        gsc.get_by_role("checkbox",name=re.compile("^Подтверждаю ручную загрузку")).check()
        with page.expect_response(lambda r:r.url==base+gsc_commit and r.request.method=="POST",timeout=30000) as response:gsc.get_by_role("button",name="Сохранить ручной импорт GSC",exact=True).click()
        assert response.value.status==201;gid=response.value.json()["importId"];expect(gsc.get_by_text("Ручной отчёт сохранён как неподтверждённый источник.",exact=True)).to_be_visible(timeout=20000)
        open_stored();select_rules();expect(chooser).to_have_value("");expect(prepare).to_be_disabled()
        stored.get_by_label("Сохранённый импорт GSC PAGE CSV (ручной, неподтверждённый)",exact=True).select_option(gid)
        missing_plan=prepare_plan();assert len(missing_plan["sources"])==1 and missing_plan["sources"][0]["source"]=="GSC_PAGE_CSV"
        acknowledge()
        with page.expect_response(lambda r:r.url==base+run_path and r.request.method=="POST",timeout=30000) as response:submit.click()
        assert response.value.status==201;missing_run=response.value.json()["runId"]
        assert all(r["verdict"]=="NO_DATA" and r["reasonCodes"]==["BROWSER_COMPARISON_SOURCE_MISSING_OR_STALE"] and r["browserWitnessGroups"]==[] for r in read(run_path+"/"+missing_run+"/rules")["items"])
        viewer=True;reselect();open_stored();expect(stored.get_by_text("Режим чтения: локальные планы и запуски создаёт только владелец.",exact=True)).to_be_visible(timeout=20000);expect(chooser).to_have_count(0);expect(prepare).to_have_count(0)
        stored.get_by_role("button",name=re.compile(re.escape(rid)+"$")).click();expect(result.get_by_role("heading",name="Доказательства (6)",exact=True)).to_be_visible(timeout=20000)
        assert len(uploads)==len(commits)==3 and len(plans)==4 and len(runs)==5 and runs[0]==runs[1] and read(run_path)["total"]==4 and not blocked and not leaks
        print("Browser S6n actual local API V12: explicit saved selection, shared paired evidence, F5 exact replay after rollover, stale, unknown context and missing NO_DATA + mocked viewer UI read-only PASS; no provider or target navigation.")
    finally:browser.close()
