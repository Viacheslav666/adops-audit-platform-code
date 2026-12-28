"""Actual local S3p Lighthouse delivery source import + F5 after config rotation, synthetic offline adapter output only.
No target navigation, capture, provider, or external traffic. Viewer UI projection mocked separately; DB auth tested independently.
"""
import base64,hashlib,json,os,re,time,subprocess,tempfile,sys,uuid
from pathlib import Path
from datetime import datetime,timedelta,timezone
from urllib.parse import urlparse
from playwright.sync_api import sync_playwright,expect,TimeoutError as PlaywrightTimeoutError
if os.environ.get("ADOPS_SMOKE")!="fixture" or os.environ.get("ADOPS_LIGHTHOUSE_DELIVERY_IMPORT_UI_SMOKE")!="fixture" or os.environ.get("ADOPS_DEV_USERNAME")!="fixture-owner":
    raise SystemExit("Explicit isolated fixture opt-in required")
base=os.environ.get("ADOPS_SMOKE_WEB_URL","http://127.0.0.1:13000").rstrip("/")
origin=urlparse(base)
if not (origin.scheme=="http" and origin.hostname=="127.0.0.1" and origin.port and not(origin.path or origin.username or origin.password or origin.query or origin.fragment)):
    raise SystemExit("Loopback fixture only")
workspace="d5c0b9d8-4a56-37cd-bc1b-6d0c1306575b"
project_name="UI-S3p-offline-"+str(time.time_ns())
def h(s):return hashlib.sha256(s.encode("utf-8")).hexdigest()
consents=("alreadyHeldNativeReport","authorizedProjectScope","noPersonalSecretsOrRestrictedData","acknowledgeUnverifiedAndNoCoverage")
native_id=str(uuid.uuid4());query="synthetic-private-diagnostic-"+str(time.time_ns());target="https://example.com/synthetic-delivery-"+str(time.time_ns());third="https://example.org/synthetic-resource";filename="synthetic-native-private-name-"+str(time.time_ns())+".json"
now=datetime.now(timezone.utc)-timedelta(days=40)
native={"lighthouseVersion":"12.8.2","gatherMode":"navigation","runtimeError":None,"runWarnings":[],"requestedUrl":target,"mainDocumentUrl":target,"finalDisplayedUrl":target,"finalUrl":target,"fetchTime":now.strftime("%Y-%m-%dT%H:%M:%S.%fZ"),"configSettings":{"formFactor":"mobile","screenEmulation":{"disabled":False,"mobile":True,"width":412,"height":823,"deviceScaleFactor":1.75}},"audits":{
    "uses-text-compression":{"id":"uses-text-compression","scoreDisplayMode":"metricSavings","score":0.4,"details":{"type":"opportunity","items":[{"url":target,"totalBytes":1000,"wastedBytes":300},{"url":target,"totalBytes":1000,"wastedBytes":0},{"url":"https://example.com/private","totalBytes":1000,"wastedBytes":100},{"url":target,"totalBytes":1000,"wastedBytes":250}]}},
    "uses-long-cache-ttl":{"id":"uses-long-cache-ttl","scoreDisplayMode":"metricSavings","score":0.5,"details":{"type":"table","items":[{"url":third,"totalBytes":1000,"wastedBytes":1000,"cacheLifetimeMs":0},{"url":target+"?secret=fixture","totalBytes":200,"wastedBytes":100,"cacheLifetimeMs":123},{"url":target,"totalBytes":500,"wastedBytes":500,"cacheLifetimeMs":315360000000}]}}
},"ignoredNative":{"title":query,"nativeId":native_id,"headers":{"X-Synthetic-Secret":"synthetic-private-title"},"snippet":"synthetic-private-question"}}
native_raw=json.dumps(native,separators=(",",":"),ensure_ascii=False).encode("utf-8")
script=Path(__file__).resolve().parent/"normalize_saved_lighthouse_delivery.py"
with tempfile.TemporaryDirectory(prefix="s3p-fixture-") as tmp:
    inp=Path(tmp)/"source.json";out=Path(tmp)/"masked.json";inp.write_bytes(native_raw)
    proc=subprocess.run([sys.executable,str(script),"--input",str(inp),"--output",str(out),"--project-origin","https://example.com"],capture_output=True,timeout=30)
    assert proc.returncode==0 and out.is_file(),"Offline synthetic fixture normalization failed"
    raw=out.read_bytes()
masked=json.loads(raw);raw_sha=hashlib.sha256(raw).hexdigest();expected_payload=raw
dupe=raw.replace(('"pageUrlSha256":"'+masked["pageUrlSha256"]+'"').encode(),('"pageUrlSha256":"'+query+'","pageUrlSha256":"'+masked["pageUrlSha256"]+'"').encode(),1);assert dupe!=raw
unknown=raw.replace(b'"schema":',b'"rawUrl":"'+target.encode()+b'","schema":',1);assert unknown!=raw
for term in (query,native_id,target,third,"synthetic-private-title","synthetic-private-question"):assert term.encode() not in raw
with sync_playwright() as pw:
    path=os.environ.get("ADOPS_CHROMIUM");browser=pw.chromium.launch(**({"executable_path":path} if path else {}),timeout=20000)
    try:
        context=browser.new_context(viewport={"width":1440,"height":900},service_workers="block")
        blocked,uploads,commits,recovery_reads,leaks=[],[],[],[],[];preview_path=commit_path=preview_id=config_path=None;viewer=False
        def local_only(route):
            req=route.request;u=urlparse(req.url)
            if (u.scheme,u.hostname,u.port)!=(origin.scheme,origin.hostname,origin.port):
                blocked.append("unexpected external origin");route.abort();return
            if viewer and u.path=="/api/v1/workspaces" and req.method=="GET":
                response=route.fetch(max_redirects=0);assert response.status==200;body=response.json()
                for item in body["items"]:
                    if item["id"]==workspace:item["role"]="VIEWER"
                route.fulfill(response=response,json=body);return
            if req.method=="POST" and u.path==preview_path:
                assert not viewer and req.headers.get("x-workspace-id")==workspace and not u.query and not req.headers.get("idempotency-key")
                b=req.post_data_json;assert set(b)=={"configVersionId","catalogVersionId","fileBase64",*consents} and all(b[k] is True for k in consents)
                assert base64.b64decode(b["fileBase64"],validate=True)==expected_payload;uploads.append(u.path);route.continue_();return
            if req.method=="POST" and u.path==commit_path:
                assert not viewer and req.headers.get("x-workspace-id")==workspace and not u.query and req.headers.get("idempotency-key")
                key=req.headers["idempotency-key"];body=req.post_data_json;assert set(body)=={"previewId","previewHash","confirmImport"} and body["confirmImport"] is True and body["previewId"]==preview_id
                commits.append((key,body))
                if len(commits)==1:
                    response=route.fetch(max_redirects=0);assert response.status==201;route.abort();return
                assert len(commits)==2 and commits[1]==commits[0];route.continue_();return
            if preview_id and u.path==preview_path+"/"+preview_id and req.method=="GET":recovery_reads.append(u.path)
            if req.method!="GET" and u.path not in ("/login","/api/v1/projects",config_path):
                blocked.append("unexpected mutation");route.abort();return
            route.continue_()
        context.route("**/*",local_only);page=context.new_page()
        def guard(text):
            if any(term in text for term in (target,third,filename,query,native_id,"synthetic-private-title","synthetic-private-question")):leaks.append("raw browser log")
        page.on("console",lambda m:guard(m.text));page.on("pageerror",lambda e:guard(str(e)))
        page.goto(base+"/",wait_until="domcontentloaded");page.get_by_role("link",name="Войти",exact=True).click()
        page.locator("input[name=username]").fill("fixture-owner");page.locator("input[name=password]").fill(os.environ["ADOPS_DEV_PASSWORD"]);page.locator("button[type=submit]").click()
        expect(page.get_by_text("Версия каталога: 2026-12-23-v1",exact=True)).to_be_visible(timeout=20000)
        page.get_by_role("combobox",name="Рабочая область",exact=True).select_option(value=workspace)
        page.get_by_label("Название",exact=True).fill(project_name);page.get_by_label("Адрес сайта",exact=True).fill("https://example.com/")
        page.get_by_role("button",name="Создать проект",exact=True).click();expect(page.get_by_role("heading",name=project_name,exact=True)).to_be_visible(timeout=20000)
        project=page.get_by_role("combobox",name="Проект",exact=True);option=project.locator("option").filter(has_text=re.compile(rf"^{re.escape(project_name)} · версия 1$"));expect(option).to_have_count(1)
        p=option.get_attribute("value");assert p and re.fullmatch(r"[a-f0-9-]{36}",p);project_path="/api/v1/projects/"+p;preview_path=project_path+"/lighthouse-delivery-import-previews";commit_path=project_path+"/lighthouse-delivery-imports";config_path=project_path+"/config-versions"
        def read(endpoint):
            response=page.request.get(base+endpoint,headers={"Accept":"application/json","X-Workspace-Id":workspace},max_redirects=0,timeout=20000);assert response.status==200
            if endpoint.startswith(preview_path) or endpoint.startswith(commit_path):assert "no-store" in response.headers.get("cache-control","") and "etag" not in response.headers
            return response.json()
        cfg=read(project_path)["configVersionId"];assert read(commit_path)=={"items":[],"total":0};assert read(project_path+"/lighthouse-report-imports")=={"items":[],"total":0}
        panel=page.get_by_role("region",name="Существующий маскированный отчёт Lighthouse Delivery",exact=True)
        opener=panel.get_by_role("button",name="Открыть импорт Lighthouse Delivery",exact=True);opener.click()
        expect(panel.get_by_text("Импортов Lighthouse Delivery пока нет.",exact=True)).to_be_visible(timeout=20000)
        prepare=panel.get_by_role("button",name="Подготовить предпросмотр Lighthouse Delivery",exact=True)
        chooser=panel.get_by_label("Выбрать локальный маскированный JSON Lighthouse Delivery",exact=True);expect(prepare).to_be_disabled()
        chooser.set_input_files({"name":"oversize-synthetic.json","mimeType":"application/json","buffer":b" "*131073});expect(panel.get_by_text("Файл отклонён локально:",exact=False)).to_be_visible(timeout=20000);expect(prepare).to_be_disabled()
        chooser.set_input_files({"name":"bom-synthetic.json","mimeType":"application/json","buffer":b"\xef\xbb\xbf{}"});expect(panel.get_by_text("Файл отклонён локально:",exact=False)).to_be_visible(timeout=20000);expect(prepare).to_be_disabled()
        for disallowed in (native_raw,dupe,unknown):
            chooser.set_input_files({"name":filename,"mimeType":"application/json","buffer":disallowed});expect(panel.get_by_text("Файл отклонён локально:",exact=False)).to_be_visible(timeout=20000);expect(prepare).to_be_disabled();assert not uploads and not commits and chooser.input_value()==""
        chooser.set_input_files({"name":filename,"mimeType":"application/json","buffer":raw});expect(panel.get_by_text("Дайджест выбранного файла: "+raw_sha[:12],exact=False)).to_be_visible(timeout=20000);expect(prepare).to_be_disabled();assert chooser.input_value()==""
        for pattern in ("^Подтверждаю, что исходный отчёт","^Подтверждаю, что имею разрешение","^Подтверждаю отсутствие","^Подтверждаю, что происхождение"):
            panel.get_by_role("checkbox",name=re.compile(pattern)).check()
        expect(prepare).to_be_enabled();assert not uploads and not commits
        with page.expect_response(lambda r:r.url==base+preview_path and r.request.method=="POST",timeout=30000) as response:prepare.click()
        assert response.value.status==201;durable=response.value.json();receipt=durable["receipt"];preview_id=durable["previewId"]
        assert receipt["fileSha256"]==raw_sha and receipt["fileBytes"]==len(raw) and receipt["expectedOriginSha256"]==h("https://example.com") and receipt["configVersionId"]==cfg
        assert receipt["audits"]==masked["audits"] and receipt["source"]=="LIGHTHOUSE_DELIVERY_OWNER" and receipt["authorizesMetricPass"] is False and receipt["populationCoverageKnown"] is False
        assert [a["retainedItemCount"] for a in receipt["audits"]]==[2,2] and [i["ordinal"] for i in receipt["audits"][0]["items"]]==[1,4] and [i["cacheLifetimeMs"] for i in receipt["audits"][1]["items"]]==[0,315360000000]
        assert target not in json.dumps(durable) and filename not in json.dumps(durable)
        pv=panel.get_by_role("region",name="Неизменяемый предпросмотр Lighthouse Delivery",exact=True);expect(pv).to_be_visible(timeout=20000)
        expect(pv.get_by_text("Исходная строка №4",exact=True)).to_be_visible();expect(pv.get_by_text("Заявлено cacheLifetimeMs 0 мс;",exact=False)).to_be_visible()
        submit=panel.get_by_role("button",name="Сохранить импорт Lighthouse Delivery",exact=True);expect(submit).to_be_disabled()
        page.evaluate("expires=>{Date.now=()=>Date.parse(expires)+86400000}",durable["expiresAt"])
        panel.get_by_role("checkbox",name=re.compile("^Подтверждаю сохранение именно этого нормализованного отчёта Lighthouse Delivery")).check()
        expect(panel.get_by_text("По часам браузера срок предпросмотра мог истечь.",exact=False)).to_be_visible();expect(submit).to_be_enabled();submit.click()
        expect(panel.get_by_text("Исход сохранения не проверен.",exact=False)).to_be_visible(timeout=30000)
        items=read(commit_path);assert items["total"]==1 and all("items" not in a for a in items["items"][0]["receipt"]["audits"]);iid=items["items"][0]["importId"]
        full=read(commit_path+"/"+iid);assert full["receipt"]==receipt
        stored=page.evaluate("Object.entries(sessionStorage).filter(([k])=>k.startsWith('adops:lighthouse-delivery-v1:')).map(([,v])=>JSON.parse(v))")
        assert len(stored)==1 and set(stored[0])=={"previewId","previewHash","key"} and stored[0]["previewId"]==preview_id
        for term in (target,filename,raw_sha,receipt["pageUrlSha256"],receipt["nativeFileSha256"],native_id,query):assert page.evaluate("t=>!JSON.stringify({...sessionStorage,...localStorage}).includes(t)",term)
        def reopen():
            page.reload(wait_until="domcontentloaded");expect(page.get_by_text("Версия каталога: 2026-12-23-v1",exact=True)).to_be_visible(timeout=20000)
            page.get_by_role("combobox",name="Рабочая область",exact=True).select_option(value=workspace);page.get_by_role("combobox",name="Проект",exact=True).select_option(value=p)
            expect(panel).to_be_visible(timeout=20000);opener.click()
        reopen();page.get_by_role("button",name="Создать новую версию настроек",exact=True).click();pages=page.get_by_label("Лимит страниц",exact=True);old=pages.input_value();pages.fill("123" if old!="123" else "124");page.get_by_role("button",name="Сохранить новую версию",exact=True).click();expect(page.get_by_text(re.compile("^Версия настроек №2 ·"))).to_be_visible(timeout=20000);new_cfg=read(project_path)["configVersionId"];assert new_cfg!=cfg
        expect(page.get_by_text("Версия настроек №2 · "+new_cfg,exact=True)).to_be_visible(timeout=20000)
        recover=panel.get_by_role("button",name="Проверить попытку / повторить то же сохранение Lighthouse Delivery",exact=True)
        deadline=time.monotonic()+30
        while not recover.is_visible() and time.monotonic()<deadline:
            if opener.is_visible():
                try:opener.click(timeout=1000)
                except PlaywrightTimeoutError:pass
            page.wait_for_timeout(100)
        expect(recover).to_be_visible(timeout=1000)
        with page.expect_response(lambda r:r.url==base+commit_path and r.request.method=="POST",timeout=30000) as replay:recover.click()
        assert replay.value.status==201 and replay.value.json()["importId"]==iid and recovery_reads==[preview_path+"/"+preview_id]
        heading=panel.get_by_role("heading",name="Сохранённый импорт Lighthouse Delivery "+iid,exact=True);expect(heading).to_be_visible(timeout=20000)
        reopen();expect(heading).to_have_count(0);panel.get_by_role("button",name=re.compile("^Открыть импорт Lighthouse Delivery "+re.escape(iid))).click();expect(heading).to_be_visible(timeout=20000)
        assert all(term not in panel.inner_text() for term in (target,filename,query,native_id,receipt['pageUrlSha256'],receipt['nativeFileSha256']))
        forbidden=page.request.get(base+commit_path+'/'+iid,headers={'Accept':'application/json','X-Workspace-Id':str(uuid.uuid4())},max_redirects=0,timeout=20000);assert forbidden.status in (403,404)
        assert read('/api/v1/catalog/versions/current/evaluation-paths/v2')['supportedEvaluationPathCount']==100 and read('/api/v1/catalog/versions/current/evaluation-paths')['supportedEvaluationPathCount']==62
        # Synthetic malformed future timestamp in otherwise canonical masked bytes: no import can result.
        future=dict(masked,observedAt=(datetime.now(timezone.utc)+timedelta(days=2)).strftime('%Y-%m-%dT%H:%M:%S.%fZ'));expected_payload=json.dumps(future,separators=(',',':'),ensure_ascii=True).encode('ascii')
        chooser.set_input_files({'name':filename,'mimeType':'application/json','buffer':expected_payload});expect(panel.get_by_text('Дайджест выбранного файла: '+hashlib.sha256(expected_payload).hexdigest()[:12],exact=False)).to_be_visible(timeout=20000)
        for pattern in ('^Подтверждаю, что исходный отчёт','^Подтверждаю, что имею разрешение','^Подтверждаю отсутствие','^Подтверждаю, что происхождение'):panel.get_by_role('checkbox',name=re.compile(pattern)).check()
        with page.expect_response(lambda r:r.url==base+preview_path and r.request.method=='POST',timeout=30000) as rejection:prepare.click()
        assert rejection.value.status==400;expect(panel.get_by_role('alert')).to_be_visible(timeout=20000);assert read(commit_path)==items
        viewer=True;reopen();expect(panel.get_by_text("Режим чтения: только владелец может загрузить и подтвердить файл.",exact=True)).to_be_visible(timeout=20000);expect(chooser).to_have_count(0);expect(prepare).to_have_count(0)
        expect(heading).to_have_count(0);panel.get_by_role("button",name=re.compile("^Открыть импорт Lighthouse Delivery "+re.escape(iid))).click();expect(heading).to_be_visible(timeout=20000)
        assert read(project_path+'/lighthouse-report-imports')=={'items':[],'total':0};assert read(commit_path)==items and len(uploads)==2 and len(commits)==2 and commits[0]==commits[1] and not blocked and not leaks
        print("Browser S3p actual local API source-only older-than-30-days diagnostics, masked history, F5 exact-key replay, mocked viewer UI read-only PASS; no provider or target navigation.")
    finally:browser.close()
