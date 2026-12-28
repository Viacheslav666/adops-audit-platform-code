"""V051 actual loopback local API/Chromium: synthetic offline native adapter, local
V050 preview/confirm, explicit V17 stored source, positive/empty/stale/missing.
No provider, target navigation or new collection. Only viewer UI role mocked."""
import base64,hashlib,json,os,re,time,subprocess,tempfile,sys,uuid
from pathlib import Path
from datetime import datetime,timedelta,timezone
from urllib.parse import urlparse
from playwright.sync_api import sync_playwright,expect,TimeoutError as PlaywrightTimeoutError
if os.environ.get("ADOPS_SMOKE")!="fixture" or os.environ.get("ADOPS_HAR_IMAGE_RESPONSE_STORED_EVAL_UI_SMOKE")!="fixture" or os.environ.get("ADOPS_DEV_USERNAME")!="fixture-owner":
    raise SystemExit("Explicit isolated fixture opt-in required")
base=os.environ.get("ADOPS_SMOKE_WEB_URL","http://127.0.0.1:13000").rstrip("/")
origin=urlparse(base)
if not (origin.scheme=="http" and origin.hostname=="127.0.0.1" and origin.port and not(origin.path or origin.username or origin.password or origin.query or origin.fragment)):raise SystemExit("Loopback fixture only")
workspace="d5c0b9d8-4a56-37cd-bc1b-6d0c1306575b";project_name="UI-S6s-"+str(time.time_ns())
query="synthetic-private-serp-query";target="https://example.com/synthetic-serp-"+str(time.time_ns());third="https://example.org/synthetic-serp-other";filename="synthetic-serp-private-name.json"
consents=("alreadyHeldNativeReport","authorizedProjectScope","noPersonalSecretsOrRestrictedData","acknowledgeUnverifiedAndNoCoverage")
# Exact sealed Writer output is a stale observation; positive/empty are
# explicitly test-only derivatives retiming native UTC milliseconds, not a
# real capture or unchanged upstream Writer output. No browser capture.
sealed=(Path(__file__).resolve().parents[1]/"adops-api/src/test/resources/har/devtools-ea72e560/synthetic-writer-output.har.json").read_bytes()
assert len(sealed)==16053 and hashlib.sha256(sealed).hexdigest()=="84da9d48e4871cf634fa72b19dad7715b043985944a4bd67aadf074ba7caa0a9"
def build_har(age,variant):
    native=json.loads(sealed);raw_native=sealed
    if variant!="stale":
        anchor=datetime.now(timezone.utc)-timedelta(days=age)
        anchor=anchor.replace(microsecond=anchor.microsecond//1000*1000)
        old=datetime.fromisoformat(native["log"]["entries"][0]["startedDateTime"].replace("Z","+00:00"))
        for e in native["log"]["pages"]+native["log"]["entries"]:
            original=datetime.fromisoformat(e["startedDateTime"].replace("Z","+00:00"))
            shifted=anchor+(original-old);e["startedDateTime"]=shifted.isoformat(timespec="milliseconds").replace("+00:00","Z")
        if variant=="empty": # Test-only alteration: no positive status.
            native["log"]["entries"][1]["response"]["status"]=403
            native["log"]["entries"][2]["response"]["status"]=429
        raw_native=json.dumps(native,separators=(",",":"),ensure_ascii=False).encode("utf-8")
    script=Path(__file__).resolve().parent/"normalize_saved_har_image_response.py"
    with tempfile.TemporaryDirectory(prefix="s6s-har-fixture-") as tmp:
        inp=Path(tmp)/"source.json";out=Path(tmp)/"masked.json";inp.write_bytes(raw_native)
        proc=subprocess.run([sys.executable,str(script),"--input",str(inp),"--output",str(out),"--project-origin","https://example.com"],capture_output=True,timeout=30)
        assert proc.returncode==0 and out.is_file(),"Offline synthetic HAR normalization failed"
        raw=out.read_bytes()
    masked=json.loads(raw)
    assert masked["nativeFileSha256"]==hashlib.sha256(raw_native).hexdigest() and masked["nativeFileBytes"]==len(raw_native)
    assert masked["documentOrdinal"]==1 and masked["counts"]["nativeEntriesCount"]==12
    if variant=="empty":assert masked["rows"]==[] and masked["counts"]["retainedCount"]==0
    else:assert [r["ordinal"] for r in masked["rows"]]==[2,3] and [r["reportedStatus"] for r in masked["rows"]]==[404,410]
    for term in ("https://example.com/fixture","page_1","synthetic-failure"):assert term.encode() not in raw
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
    with tempfile.TemporaryDirectory(prefix="s6s-delivery-fixture-") as tmp:
        inp=Path(tmp)/"source.json";out=Path(tmp)/"masked.json";inp.write_bytes(raw_native)
        proc=subprocess.run([sys.executable,str(script),"--input",str(inp),"--output",str(out),"--project-origin","https://example.com"],capture_output=True,timeout=30)
        assert proc.returncode==0 and out.is_file(),"Offline synthetic delivery normalization failed"
        raw=out.read_bytes()
    for term in (query,native_id,target,third,"synthetic-private-title","synthetic-private-question"):assert term.encode() not in raw
    return raw
with sync_playwright() as pw:
    path=os.environ.get("ADOPS_CHROMIUM");browser=pw.chromium.launch(**({"executable_path":path} if path else {}),timeout=20000)
    try:
        context=browser.new_context(viewport={"width":1440,"height":900},service_workers="block",accept_downloads=True)
        blocked,uploads,commits,plans,runs,leaks=[],[],[],[],[],[]
        preview_path=commit_path=har_preview=har_commit=plan_path=run_path=config_path=None;raw=None;viewer=False
        def local_only(route):
            req=route.request;u=urlparse(req.url)
            if (u.scheme,u.hostname,u.port)!=(origin.scheme,origin.hostname,origin.port):blocked.append("external origin");route.abort();return
            if viewer and u.path=="/api/v1/workspaces" and req.method=="GET":
                response=route.fetch(max_redirects=0);assert response.status==200;body=response.json()
                for item in body["items"]:
                    if item["id"]==workspace:item["role"]="VIEWER"
                route.fulfill(response=response,json=body);return
            if req.method=="GET" and any(path and u.path.startswith(path+"/") for path in (preview_path,har_preview)):
                blocked.append("unexpected historical owner-only preview lookup");route.abort();return
            if req.method=="POST" and u.path in (preview_path,har_preview):
                assert not viewer and req.headers.get("x-workspace-id")==workspace and all(req.post_data_json[k] is True for k in consents)
                assert base64.b64decode(req.post_data_json["fileBase64"],validate=True)==raw;uploads.append(u.path);route.continue_();return
            if req.method=="POST" and u.path in (commit_path,har_commit):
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
        p=option.get_attribute("value");assert p and re.fullmatch(r"[a-f0-9-]{36}",p);project_path="/api/v1/projects/"+p;preview_path=project_path+"/lighthouse-delivery-import-previews";commit_path=project_path+"/lighthouse-delivery-imports";har_preview=project_path+"/har-image-response-import-previews";har_commit=project_path+"/har-image-response-imports";plan_path=project_path+"/stored-import-plans";run_path=project_path+"/stored-import-runs";config_path=project_path+"/config-versions"
        def read(endpoint):
            response=page.request.get(base+endpoint,headers={"Accept":"application/json","X-Workspace-Id":workspace},max_redirects=0,timeout=20000);assert response.status==200;return response.json()
        cfg=read(project_path)["configVersionId"];assert read(commit_path)=={"items":[],"total":0}
        def upload(kind,age,variant):
            global raw
            raw=build_delivery(age,variant) if kind=="Lighthouse Delivery" else build_har(age,variant)
            uploader=page.get_by_role("region",name="Существующий маскированный отчёт "+kind,exact=True)
            pv_path=preview_path if kind=="Lighthouse Delivery" else har_preview;cm_path=commit_path if kind=="Lighthouse Delivery" else har_commit
            opener=uploader.get_by_role("button",name="Открыть импорт "+kind,exact=True)
            if opener.count():opener.click()
            chooser=uploader.get_by_label("Выбрать локальный маскированный JSON "+kind,exact=True);chooser.set_input_files({"name":filename,"mimeType":"application/json","buffer":raw})
            expect(uploader.get_by_text("Дайджест выбранного файла: "+hashlib.sha256(raw).hexdigest()[:12],exact=False)).to_be_visible(timeout=20000)
            prepare=uploader.get_by_role("button",name="Подготовить предпросмотр "+kind,exact=True);expect(prepare).to_be_disabled()
            for pattern in (("^Подтверждаю, что исходный отчёт" if kind=="Lighthouse Delivery" else "^Подтверждаю, что исходный HAR"),"^Подтверждаю, что имею разрешение","^Подтверждаю отсутствие","^Подтверждаю, что происхождение"):uploader.get_by_role("checkbox",name=re.compile(pattern)).check()
            with page.expect_response(lambda r:r.url==base+pv_path and r.request.method=="POST",timeout=30000) as response:prepare.click()
            assert response.value.status==201;preview=response.value.json()
            expect(uploader.get_by_role("region",name="Неизменяемый предпросмотр "+kind,exact=True)).to_be_visible(timeout=20000)
            submit=uploader.get_by_role("button",name="Сохранить импорт "+kind,exact=True);expect(submit).to_be_disabled()
            uploader.get_by_role("checkbox",name=re.compile("^Подтверждаю сохранение именно этого нормализованного отчёта "+re.escape(kind))).check()
            with page.expect_response(lambda r:r.url==base+cm_path and r.request.method=="POST",timeout=30000) as response:submit.click()
            assert response.value.status==201;result=response.value.json();assert result["receipt"]==preview["receipt"] and result["configVersionId"]==read(project_path)["configVersionId"]
            expect(uploader.get_by_role("heading",name="Сохранённый импорт "+kind+" "+result["importId"],exact=True)).to_be_visible(timeout=20000);return result
        prior=upload("Lighthouse Delivery",1,"fresh");did=prior["importId"];delivery_receipt=prior["receipt"]
        actual=upload("HAR Image Response",1,"fresh");hid=actual["importId"];har_receipt=actual["receipt"]
        stored=page.get_by_role("region",name="Локальная оценка сохранённых импортов",exact=True)
        opener=stored.get_by_role("button",name="Открыть локальную оценку",exact=True)
        def open_stored():
            if opener.is_visible():opener.click()
        def close_stored():
            close=stored.get_by_role("button",name="Закрыть локальную оценку",exact=True)
            if close.is_visible():close.click()
        open_stored()
        chooser=stored.get_by_label("Подтверждённый локальный импорт HAR Image Response",exact=True)
        delivery_chooser=stored.get_by_label("Подтверждённый локальный импорт Lighthouse Delivery",exact=True)
        expect(chooser).to_have_count(0);expect(delivery_chooser).to_have_count(0)
        def select_rules(mixed=False):
            stored.get_by_role("button",name="Добавить M-07: сохранённые ответы HAR",exact=True).click()
            if mixed:stored.get_by_role("button",name="Добавить M-X8: сохранённая диагностика доставки",exact=True).click()
        select_rules(True);expect(chooser).to_have_value("");assert chooser.locator("option[value='__manual']").count()==0
        prepare=stored.get_by_role("button",name="Подготовить неизменяемый локальный план",exact=True)
        expect(prepare).to_be_disabled();chooser.select_option(hid);expect(stored.get_by_text("Закрепляемый локальный импорт HAR Image Response проверен.",exact=True)).to_be_visible(timeout=20000);expect(prepare).to_be_disabled()
        delivery_chooser.select_option(did);expect(stored.get_by_text("Закрепляемый локальный импорт Lighthouse Delivery проверен.",exact=True)).to_be_visible(timeout=20000);expect(prepare).to_be_enabled()
        def prepare_plan():
            with page.expect_response(lambda r:r.url==base+plan_path and r.request.method=="POST",timeout=30000) as response:prepare.click()
            assert response.value.status==201;plan=response.value.json();assert plan["evaluatorRevision"]=="stored-import-evaluator-v17"
            expect(stored.get_by_role("region",name="Неизменяемый локальный план",exact=True)).to_be_visible(timeout=20000);return plan
        frozen=prepare_plan();assert set(frozen["ruleIds"])==set(frozen["supportedRuleIds"])=={"M-07","M-X8"} and not frozen["unsupportedRuleIds"]
        assert len(frozen["sources"])==2;hs=next(x for x in frozen["sources"] if x["source"]=="HAR_IMAGE_RESPONSE_OWNER");ds=next(x for x in frozen["sources"] if x["source"]=="LIGHTHOUSE_DELIVERY_OWNER")
        assert len(hs)==15 and hs["importId"]==hid and hs["freshness"]=="FRESH" and hs["observationAt"]==har_receipt["documentStartedAt"] and hs["receiptSummary"]=={k:v for k,v in har_receipt.items() if k!="rows"}
        assert ds["importId"]==did and ds["freshness"]=="FRESH" and len(ds)==15
        submit=stored.get_by_role("button",name="Выполнить локальную оценку сохранённых импортов",exact=True);expect(submit).to_be_disabled()
        def acknowledge():stored.get_by_role("checkbox",name=re.compile("^Подтверждаю локальную оценку только закреплённых")).check()
        page.evaluate("expiry=>{const original=Date.now.bind(Date);const shift=Date.parse(expiry)+86400000-original();Date.now=()=>original()+shift}",frozen["expiresAt"])
        acknowledge();expect(stored.get_by_text("По часам браузера срок плана мог истечь;",exact=False)).to_be_visible();expect(submit).to_be_enabled();submit.click()
        expect(stored.get_by_text("Исход регистрации требует проверки.",exact=False)).to_be_visible(timeout=30000)
        first=read(run_path);assert first["total"]==1;rid=first["items"][0]["runId"]
        stored_ref=page.evaluate("Object.entries(sessionStorage).filter(([k])=>k.startsWith('adops:s6a:stored:')).map(([,v])=>JSON.parse(v))")
        assert len(stored_ref)==1 and set(stored_ref[0])=={"planId","planHash","key"} and stored_ref[0]["planId"]==frozen["planId"]
        for term in (target,filename,har_receipt["pageUrlSha256"],har_receipt["nativeFileSha256"],"https://example.com/fixture","page_1"):assert page.evaluate("t=>!JSON.stringify({...sessionStorage,...localStorage}).includes(t)",term)
        def reselect():
            page.reload(wait_until="domcontentloaded");expect(page.get_by_text("Версия каталога: 2026-12-23-v1",exact=True)).to_be_visible(timeout=20000)
            page.get_by_role("combobox",name="Рабочая область",exact=True).select_option(value=workspace);page.get_by_role("combobox",name="Проект",exact=True).select_option(value=p)
            expect(page.get_by_role("heading",name=project_name,exact=True)).to_be_visible(timeout=20000)
        reselect();page.get_by_role("button",name="Создать новую версию настроек",exact=True).click()
        pages=page.get_by_label("Лимит страниц",exact=True);old=pages.input_value();pages.fill("123" if old!="123" else "124")
        page.get_by_role("button",name="Сохранить новую версию",exact=True).click();expect(page.get_by_text(re.compile("^Версия настроек №2 ·"))).to_be_visible(timeout=20000)
        new_cfg=read(project_path)["configVersionId"];assert new_cfg!=cfg;expect(page.get_by_text("Версия настроек №2 · "+new_cfg,exact=True)).to_be_visible(timeout=20000)
        recover=stored.get_by_role("button",name="Проверить попытку / повторить тот же локальный запуск",exact=True);deadline=time.monotonic()+30
        while not recover.is_visible() and time.monotonic()<deadline:
            if opener.is_visible():
                try:opener.click(timeout=1000)
                except PlaywrightTimeoutError:pass
            page.wait_for_timeout(100)
        expect(recover).to_be_visible(timeout=1000)
        with page.expect_response(lambda r:r.url==base+run_path and r.request.method=="POST",timeout=30000) as response:recover.click()
        assert response.value.status==201 and response.value.json()["runId"]==rid
        result=stored.get_by_role("region",name="Результаты локальной оценки",exact=True);expect(result.get_by_role("heading",name="Доказательства (6)",exact=True)).to_be_visible(timeout=20000)
        rr=read(run_path+"/"+rid+"/rules")["items"];ev=read(run_path+"/"+rid+"/evidence")["items"];byrule={r["ruleId"]:r for r in rr};byid={e["evidenceId"]:e for e in ev}
        hr=byrule["M-07"];assert len(hr)==10 and hr["reasonCodes"]==["RETAINED_HAR_IMAGE_RESPONSE_CANDIDATE"] and hr["matchedEvidenceCount"]==2 and hr["omittedEvidenceCount"]==0
        he=[byid[x] for x in hr["evidenceIds"]];assert [e["ordinal"] for e in he]==[2,3] and all(len(e)==8 and e["kind"]=="HAR_IMAGE_RESPONSE_ROW" and e["source"]=="HAR_IMAGE_RESPONSE_OWNER" and e["normalizedSha256"]==hs["normalizedSha256"] and e["sourceTrust"]=="OWNER_UPLOADED_UNVERIFIED" for e in he)
        assert [e["harImageResponseRow"] for e in he]==har_receipt["rows"]
        dr=byrule["M-X8"];assert len(dr)==10 and dr["matchedEvidenceCount"]==4 and all(byid[e]["kind"]=="LIGHTHOUSE_DELIVERY_ROW" for e in dr["evidenceIds"])
        assert all(r["verdict"]=="PARTIAL" and r["complete"] is False and r["authorizesMetricPass"] is False for r in rr)
        m07=result.get_by_label("Сохранённые ответы HAR M-07",exact=True);expect(m07.get_by_text("Сохранённый заявленный HTTP 404/410 в image-запросе, не проверка визуальной поломки.",exact=False)).to_be_visible(timeout=20000)
        expect(m07.get_by_text("Исходная строка №2 · заявленный HTTP-статус 404",exact=False)).to_be_visible();expect(m07.get_by_text("Исходная строка №3 · заявленный HTTP-статус 410",exact=False)).to_be_visible()
        assert all(term not in result.inner_text() for term in ("https://example.com/fixture","page_1",filename,har_receipt["pageUrlSha256"],har_receipt["nativeFileSha256"]))
        # UI8 actual historical V17: generic masked index, no HAR row/status or native receipt.
        dash=page.get_by_role("region",name="Сводный аудит",exact=True);dash.get_by_role("button",name="Открыть сводный аудит",exact=True).click()
        sel=dash.locator("#summary-stored");expect(sel.locator("option[value='"+rid+"']")).to_have_count(1,timeout=20000);expect(sel).to_have_value("");sel.select_option(rid)
        dash.get_by_role("button",name="Собрать сводку из выбранных данных",exact=True).click();expect(dash.get_by_role("region",name="Собранная сводка аудита",exact=True)).to_be_visible(timeout=30000)
        with page.expect_download(timeout=20000) as downloaded:dash.get_by_role("button",name="Скачать JSON-снимок сводного аудита",exact=True).click()
        path=downloaded.value.path();assert path is not None;dump=path.read_text();snapshot=json.loads(dump);assert snapshot["schemaVersion"]=="adops-dashboard-v8"
        index=snapshot["stored"];assert index["run"]["coverage"]=={"numerator":0,"denominator":2,"value":0} and index["run"]["quality"] is None
        assert {e["ordinal"] for e in index["evidence"] if e["kind"]=="HAR_IMAGE_RESPONSE_ROW"}=={2,3}
        for forbidden in ("harImageResponseRow","reportedStatus","resourceUrlSha256","receiptSummary","nativeFileSha256","https://example.com/fixture"):assert forbidden not in dump
        dash.get_by_role("button",name="Закрыть сводный аудит",exact=True).click()
        select_rules();expect(chooser).to_have_value("");assert chooser.locator("option[value='"+hid+"']").count()==0
        for age,variant,reason in ((40,"stale","FRESH_COMPATIBLE_HAR_IMAGE_RESPONSE_REQUIRED"),(1,"empty","NO_RETAINED_HAR_IMAGE_RESPONSE")):
            close_stored();other=upload("HAR Image Response",age,variant);open_stored();stored.get_by_role("button",name="Снять выбор правил",exact=True).click();select_rules();chooser.select_option(other["importId"]);expect(stored.get_by_text("Закрепляемый локальный импорт HAR Image Response проверен.",exact=True)).to_be_visible(timeout=20000)
            stored.get_by_label("Максимальный возраст источника (дней)",exact=True).fill("90")
            old_plan=prepare_plan();assert old_plan["sources"][0]["freshness"]==("STALE" if variant=="stale" else "FRESH")
            acknowledge()
            with page.expect_response(lambda r:r.url==base+run_path and r.request.method=="POST",timeout=30000) as response:submit.click()
            assert response.value.status==201;other_run=response.value.json()["runId"];expect(result.get_by_role("heading",name="Доказательства (0)",exact=True)).to_be_visible(timeout=20000)
            assert all(r["verdict"]=="NO_DATA" and r["ruleId"]=="M-07" and r["reasonCodes"]==[reason] and r["matchedEvidenceCount"]==0 and r["omittedEvidenceCount"]==0 and len(r)==10 for r in read(run_path+"/"+other_run+"/rules")["items"])
        close_stored();current_delivery=upload("Lighthouse Delivery",1,"missing-har")
        open_stored();stored.get_by_role("button",name="Снять выбор правил",exact=True).click();select_rules(True);expect(chooser).to_have_value("")
        delivery_chooser.select_option(current_delivery["importId"]);expect(stored.get_by_text("Закрепляемый локальный импорт Lighthouse Delivery проверен.",exact=True)).to_be_visible(timeout=20000)
        missing_plan=prepare_plan();assert len(missing_plan["sources"])==1 and missing_plan["sources"][0]["source"]=="LIGHTHOUSE_DELIVERY_OWNER"
        acknowledge()
        with page.expect_response(lambda r:r.url==base+run_path and r.request.method=="POST",timeout=30000) as response:submit.click()
        assert response.value.status==201;missing_run=response.value.json()["runId"];mr={r["ruleId"]:r for r in read(run_path+"/"+missing_run+"/rules")["items"]};assert mr["M-07"]["verdict"]=="NO_DATA" and mr["M-07"]["reasonCodes"]==["FRESH_COMPATIBLE_HAR_IMAGE_RESPONSE_REQUIRED"] and mr["M-X8"]["verdict"]=="PARTIAL"
        foreign=page.request.get(base+har_commit+"/"+hid,headers={"Accept":"application/json","X-Workspace-Id":str(uuid.uuid4())},max_redirects=0,timeout=20000);assert foreign.status in (403,404)
        viewer=True;reselect();open_stored();expect(stored.get_by_text("Режим чтения: локальные планы и запуски создаёт только владелец.",exact=True)).to_be_visible(timeout=20000);expect(chooser).to_have_count(0);expect(prepare).to_have_count(0)
        stored.get_by_role("button",name=re.compile(re.escape(rid)+"$")).click();expect(result.get_by_role("heading",name="Доказательства (6)",exact=True)).to_be_visible(timeout=20000)
        assert len(uploads)==len(commits)==5 and len(plans)==4 and len(runs)==5 and runs[0]==runs[1] and read(run_path)["total"]==4 and not blocked and not leaks
        assert read("/api/v1/catalog/versions/current/evaluation-paths/v2")["supportedEvaluationPathCount"]==101 and read("/api/v1/catalog/versions/current/evaluation-paths")["supportedEvaluationPathCount"]==62
        print("Browser S6s actual local API V17 synthetic retimed HAR derivative + V16 delivery, exact sealed stale source, empty/missing, frozen F5, masked UI8 export; mocked viewer UI only; no provider or target navigation.")
    finally:browser.close()
