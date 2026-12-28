"""Actual local S3u HAR video response source import + F5 after config rotation, synthetic offline adapter output only.
No target navigation, capture, provider, or external traffic. Viewer UI projection mocked separately; DB auth tested independently.
"""
import base64,hashlib,json,os,re,time,subprocess,tempfile,sys,uuid
from pathlib import Path
from datetime import datetime,timedelta,timezone
from urllib.parse import urlparse
from playwright.sync_api import sync_playwright,expect,TimeoutError as PlaywrightTimeoutError
if os.environ.get("ADOPS_SMOKE")!="fixture" or os.environ.get("ADOPS_HAR_VIDEO_RESPONSE_IMPORT_UI_SMOKE")!="fixture" or os.environ.get("ADOPS_DEV_USERNAME")!="fixture-owner":
    raise SystemExit("Explicit isolated fixture opt-in required")
base=os.environ.get("ADOPS_SMOKE_WEB_URL","http://127.0.0.1:13000").rstrip("/")
origin=urlparse(base)
if not (origin.scheme=="http" and origin.hostname=="127.0.0.1" and origin.port and not(origin.path or origin.username or origin.password or origin.query or origin.fragment)):
    raise SystemExit("Loopback fixture only")
workspace="d5c0b9d8-4a56-37cd-bc1b-6d0c1306575b"
project_name="UI-S3u-offline-"+str(time.time_ns())
def h(s):return hashlib.sha256(s.encode("utf-8")).hexdigest()
consents=("alreadyHeldNativeReport","authorizedProjectScope","noPersonalSecretsOrRestrictedData","acknowledgeUnverifiedAndNoCoverage")
# Sealed actual pinned Writer output, synthetic local model inputs only.
resource=Path(__file__).resolve().parents[1]/"adops-api/src/test/resources/har/devtools-ea72e560"
fixture=resource/"synthetic-video-writer-output.har.json"
ordinary=resource/"synthetic-video-ordinary-writer-output.har.json"
wrong=resource/"synthetic-video-wrong-group-writer-output.har.json"
inventory=resource/"synthetic-video-targets.json"
native_raw=fixture.read_bytes();owner_raw=inventory.read_bytes()
pins=((fixture,30661,"e8c30809a6fefdad99532b1f1ad50c360d2624c2f9621ea3b6ab10186529f9e4"),(ordinary,3011,"0da5d3c2ba068f12e688dd806baededd57e44f666bb9c0d1dd8089a155c6453d"),(wrong,4587,"3cd25e5c3fe75ee33fe58ce4cc7824a20aa073c6a3b40e728ecf92875d2e7b43"),(inventory,1773,"4d0ddec32fb2941d28fd5280474a66600b100bb870a713cc959ff73e891074b6"))
for file,size,sha in pins:
    data=file.read_bytes();assert (len(data),hashlib.sha256(data).hexdigest())==(size,sha)
target="https://example.com/fixture";third="https://example.com/fixture-video-404.mp4";query="synthetic-failure";native_id="page_1";filename="synthetic-native-private-name-"+str(time.time_ns())+".json"
script=Path(__file__).resolve().parent/"normalize_saved_har_video_response.py"
with tempfile.TemporaryDirectory(prefix="s3u-fixture-") as tmp:
    def adapt(inp,out,ok=True):
        proc=subprocess.run([sys.executable,str(script),"--input",str(inp),"--approved-video-list",str(inventory),"--output",str(out),"--project-origin","https://example.com"],capture_output=True,timeout=30)
        if ok:assert proc.returncode==0 and out.is_file(),"Offline synthetic pinned Writer normalization failed";return out.read_bytes()
        assert proc.returncode!=0 and not out.exists(),"Wrong native page group must reject"
    raw=adapt(fixture,Path(tmp)/"masked.json");ordinary_raw=adapt(ordinary,Path(tmp)/"ordinary.json");adapt(wrong,Path(tmp)/"wrong.json",False)
masked=json.loads(raw);ordinary_masked=json.loads(ordinary_raw);raw_sha=hashlib.sha256(raw).hexdigest();expected_payload=raw
assert (len(raw),raw_sha)==(4629,"fe345cc1e59b46ada3dbc7d3f5db3074b76f6861fd31a19707f94b8549683376")
assert (len(ordinary_raw),hashlib.sha256(ordinary_raw).hexdigest())==(3533,"44736c833d89aaf93a3398f4efbe57bd7a01bb8a95834990ab3547c23ce1695b")
assert len(masked)==16 and masked["nativeFileSha256"]==hashlib.sha256(native_raw).hexdigest() and masked["nativeFileBytes"]==len(native_raw)
assert masked["approvedInventoryFileSha256"]==hashlib.sha256(owner_raw).hexdigest() and masked["approvedInventoryFileBytes"]==len(owner_raw)
assert masked["counts"]=={"nativeEntriesCount":23,"approvedMediaCount":21,"retainedCount":4,"omittedUnknownCount":7,"omittedUnsupportedCount":2,"omittedUnselectedCount":1,"omittedNoneligibleCount":8,"omittedLimitCount":0}
assert [r["ordinal"] for r in masked["rows"]]==[3,4,5,6] and [r["reportedStatus"] for r in masked["rows"]]==[404,410,200,200]
assert [r["reportedMime"] for r in masked["rows"]]==["video/mp4","UNRETAINED","text/html","application/json"]
assert [r["candidateKind"] for r in masked["rows"]]==["REPORTED_HTTP_NOT_FOUND","REPORTED_HTTP_NOT_FOUND","REPORTED_NONVIDEO_MIME_HTTP200","REPORTED_NONVIDEO_MIME_HTTP200"]
assert ordinary_masked["rows"]==[] and ordinary_masked["counts"]=={"nativeEntriesCount":2,"approvedMediaCount":21,"retainedCount":0,"omittedUnknownCount":0,"omittedUnsupportedCount":0,"omittedUnselectedCount":0,"omittedNoneligibleCount":1,"omittedLimitCount":0} and ordinary_masked["approvedMedia"]==masked["approvedMedia"]
assert masked["documentOrdinal"]==2 and masked["pageStartedAt"]=="2026-01-01T00:00:00.001000Z" and masked["documentStartedAt"]=="2026-01-01T00:00:00.000000Z"
def canonical(x):return json.dumps(x,separators=(",",":"),ensure_ascii=True).encode("ascii")
dupe=raw.replace(('"pageUrlSha256":"'+masked["pageUrlSha256"]+'"').encode(),('"pageUrlSha256":"'+query+'","pageUrlSha256":"'+masked["pageUrlSha256"]+'"').encode(),1);assert dupe!=raw
unknown=raw.replace(b'"schema":',b'"rawUrl":"'+target.encode()+b'","schema":',1);assert unknown!=raw
mut=json.loads(raw);mut["rows"][0]["resourceUrlSha256"]=h("not approved");wrong_member=canonical(mut)
mut=json.loads(raw);mut["rows"][0]["declaredExpectedMime"]="video/ogg";wrong_expected=canonical(mut)
mut=json.loads(raw);mut["rows"][2]["reportedMime"]="video/mp4";wrong_positive=canonical(mut)
mut=json.loads(raw);mut["approvedMedia"].reverse();wrong_order=canonical(mut)
for term in (query,native_id,target,third,"synthetic-private-title","synthetic-private-question"):assert term.encode() not in raw and term.encode() not in ordinary_raw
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
                if len(commits)==2:assert commits[1]==commits[0]
                route.continue_();return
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
        p=option.get_attribute("value");assert p and re.fullmatch(r"[a-f0-9-]{36}",p);project_path="/api/v1/projects/"+p;preview_path=project_path+"/har-video-response-import-previews";commit_path=project_path+"/har-video-response-imports";config_path=project_path+"/config-versions"
        def read(endpoint):
            response=page.request.get(base+endpoint,headers={"Accept":"application/json","X-Workspace-Id":workspace},max_redirects=0,timeout=20000);assert response.status==200
            if endpoint.startswith(preview_path) or endpoint.startswith(commit_path):assert "no-store" in response.headers.get("cache-control","") and "etag" not in response.headers
            return response.json()
        cfg=read(project_path)["configVersionId"];assert read(commit_path)=={"items":[],"total":0};assert read(project_path+"/har-image-response-imports")=={"items":[],"total":0}
        panel=page.get_by_role("region",name="Существующий маскированный отчёт HAR Video Response",exact=True)
        opener=panel.get_by_role("button",name="Открыть импорт HAR Video Response",exact=True);opener.click()
        expect(panel.get_by_text("Импортов HAR Video Response пока нет.",exact=True)).to_be_visible(timeout=20000)
        expect(panel.get_by_text("НИКОГДА не загружайте исходный HAR или исходный список важных видео.",exact=True)).to_be_visible()
        prepare=panel.get_by_role("button",name="Подготовить предпросмотр HAR Video Response",exact=True)
        chooser=panel.get_by_label("Выбрать локальный маскированный JSON HAR Video Response",exact=True);expect(prepare).to_be_disabled()
        chooser.set_input_files({"name":"oversize-synthetic.json","mimeType":"application/json","buffer":b" "*65537});expect(panel.get_by_text("Файл отклонён локально:",exact=False)).to_be_visible(timeout=20000);expect(prepare).to_be_disabled()
        chooser.set_input_files({"name":"bom-synthetic.json","mimeType":"application/json","buffer":b"\xef\xbb\xbf{}"});expect(panel.get_by_text("Файл отклонён локально:",exact=False)).to_be_visible(timeout=20000);expect(prepare).to_be_disabled()
        for disallowed in (native_raw,owner_raw,dupe,unknown,wrong_member,wrong_expected,wrong_positive,wrong_order):
            chooser.set_input_files({"name":filename,"mimeType":"application/json","buffer":disallowed});expect(panel.get_by_text("Файл отклонён локально:",exact=False)).to_be_visible(timeout=20000);expect(prepare).to_be_disabled();assert not uploads and not commits and chooser.input_value()==""
        chooser.set_input_files({"name":filename,"mimeType":"application/json","buffer":raw});expect(panel.get_by_text("Дайджест выбранного файла: "+raw_sha[:12],exact=False)).to_be_visible(timeout=20000);expect(prepare).to_be_disabled();assert chooser.input_value()==""
        for pattern in ("^Подтверждаю, что исходный HAR","^Подтверждаю разрешённый текущий проект","^Подтверждаю отсутствие","^Подтверждаю, что происхождение"):
            panel.get_by_role("checkbox",name=re.compile(pattern)).check()
        expect(prepare).to_be_enabled();assert not uploads and not commits
        with page.expect_response(lambda r:r.url==base+preview_path and r.request.method=="POST",timeout=30000) as response:prepare.click()
        assert response.value.status==201;durable=response.value.json();receipt=durable["receipt"];preview_id=durable["previewId"]
        assert receipt["fileSha256"]==raw_sha and receipt["fileBytes"]==len(raw) and receipt["expectedOriginSha256"]==h("https://example.com") and receipt["configVersionId"]==cfg
        assert len(receipt)==33 and receipt["rows"]==masked["rows"] and receipt["approvedMedia"]==masked["approvedMedia"] and receipt["counts"]==masked["counts"] and receipt["source"]=="HAR_VIDEO_RESPONSE_OWNER" and receipt["authorizesMetricPass"] is False and receipt["populationCoverageKnown"] is False
        assert [r["ordinal"] for r in receipt["rows"]]==[3,4,5,6] and [r["reportedStatus"] for r in receipt["rows"]]==[404,410,200,200]
        assert target not in json.dumps(durable) and third not in json.dumps(durable) and filename not in json.dumps(durable)
        pv=panel.get_by_role("region",name="Неизменяемый предпросмотр HAR Video Response",exact=True);expect(pv).to_be_visible(timeout=20000)
        rr=pv.get_by_role("region",name="Сохранённые положительные кандидаты HAR Video Response",exact=True)
        expect(rr.get_by_text("Исходная строка №3",exact=False)).to_be_visible()
        expect(rr.get_by_text("Исходная строка №6",exact=False)).to_be_visible()
        expect(rr.get_by_text("REPORTED_HTTP_NOT_FOUND",exact=False).first).to_be_visible()
        expect(rr.get_by_text("REPORTED_NONVIDEO_MIME_HTTP200",exact=False).first).to_be_visible()
        expect(pv.get_by_text("Заявлено важных видео 21; сохранено положительных кандидатов 4. Всего исходных записей 23; документ 1.",exact=False)).to_be_visible()
        submit=panel.get_by_role("button",name="Сохранить импорт HAR Video Response",exact=True);expect(submit).to_be_disabled()
        page.evaluate("expires=>{Date.now=()=>Date.parse(expires)+86400000}",durable["expiresAt"])
        panel.get_by_role("checkbox",name=re.compile("^Подтверждаю сохранение именно этого нормализованного отчёта HAR Video Response")).check()
        expect(panel.get_by_text("По часам браузера срок предпросмотра мог истечь.",exact=False)).to_be_visible();expect(submit).to_be_enabled();submit.click()
        expect(panel.get_by_text("Исход сохранения не проверен.",exact=False)).to_be_visible(timeout=30000)
        items=read(commit_path);assert items["total"]==1 and len(items["items"][0]["receipt"])==31 and not ({"rows","approvedMedia"} & set(items["items"][0]["receipt"]));iid=items["items"][0]["importId"]
        full=read(commit_path+"/"+iid);assert full["receipt"]==receipt
        stored=page.evaluate("Object.entries(sessionStorage).filter(([k])=>k.startsWith('adops:har-video-response-v1:')).map(([,v])=>JSON.parse(v))")
        assert len(stored)==1 and set(stored[0])=={"previewId","previewHash","key"} and stored[0]["previewId"]==preview_id
        for term in (target,filename,raw_sha,receipt["pageUrlSha256"],receipt["nativeFileSha256"],receipt["approvedInventoryFileSha256"],receipt["approvedMedia"][0]["resourceUrlSha256"],native_id,query):assert page.evaluate("t=>!JSON.stringify({...sessionStorage,...localStorage}).includes(t)",term)
        def reopen():
            page.reload(wait_until="domcontentloaded");expect(page.get_by_text("Версия каталога: 2026-12-23-v1",exact=True)).to_be_visible(timeout=20000)
            page.get_by_role("combobox",name="Рабочая область",exact=True).select_option(value=workspace);page.get_by_role("combobox",name="Проект",exact=True).select_option(value=p)
            expect(panel).to_be_visible(timeout=20000);opener.click()
        reopen();page.get_by_role("button",name="Создать новую версию настроек",exact=True).click();pages=page.get_by_label("Лимит страниц",exact=True);old=pages.input_value();pages.fill("123" if old!="123" else "124");page.get_by_role("button",name="Сохранить новую версию",exact=True).click();expect(page.get_by_text(re.compile("^Версия настроек №2 ·"))).to_be_visible(timeout=20000);new_cfg=read(project_path)["configVersionId"];assert new_cfg!=cfg
        expect(page.get_by_text("Версия настроек №2 · "+new_cfg,exact=True)).to_be_visible(timeout=20000)
        recover=panel.get_by_role("button",name="Проверить попытку / повторить то же сохранение HAR Video Response",exact=True)
        deadline=time.monotonic()+30
        while not recover.is_visible() and time.monotonic()<deadline:
            if opener.is_visible():
                try:opener.click(timeout=1000)
                except PlaywrightTimeoutError:pass
            page.wait_for_timeout(100)
        expect(recover).to_be_visible(timeout=1000)
        with page.expect_response(lambda r:r.url==base+commit_path and r.request.method=="POST",timeout=30000) as replay:recover.click()
        assert replay.value.status==201 and replay.value.json()["importId"]==iid and recovery_reads==[preview_path+"/"+preview_id]
        heading=panel.get_by_role("heading",name="Сохранённый импорт HAR Video Response "+iid,exact=True);expect(heading).to_be_visible(timeout=20000)
        reopen();expect(heading).to_have_count(0);panel.get_by_role("button",name=re.compile("^Открыть импорт HAR Video Response "+re.escape(iid))).click();expect(heading).to_be_visible(timeout=20000)
        assert all(term not in panel.inner_text() for term in (target,third,filename,query,native_id))
        forbidden=page.request.get(base+commit_path+'/'+iid,headers={'Accept':'application/json','X-Workspace-Id':str(uuid.uuid4())},max_redirects=0,timeout=20000);assert forbidden.status in (403,404)
        assert read('/api/v1/catalog/versions/current/evaluation-paths/v2')['supportedEvaluationPathCount']==101 and read('/api/v1/catalog/versions/current/evaluation-paths')['supportedEvaluationPathCount']==62
        # Synthetic malformed future timestamp in otherwise canonical masked bytes: no import can result.
        future=json.loads(raw);anchor=(datetime.now(timezone.utc)+timedelta(days=2)).replace(microsecond=0)
        fixed=lambda dt:dt.strftime('%Y-%m-%dT%H:%M:%S.%fZ')
        future["documentStartedAt"]=fixed(anchor);future["pageStartedAt"]=fixed(anchor+timedelta(milliseconds=1))
        for i,row in enumerate(future["rows"],1):row["startedAt"]=fixed(anchor+timedelta(milliseconds=10*i))
        expected_payload=json.dumps(future,separators=(',',':'),ensure_ascii=True).encode('ascii')
        chooser.set_input_files({'name':filename,'mimeType':'application/json','buffer':expected_payload});expect(panel.get_by_text('Дайджест выбранного файла: '+hashlib.sha256(expected_payload).hexdigest()[:12],exact=False)).to_be_visible(timeout=20000)
        for pattern in ('^Подтверждаю, что исходный HAR','^Подтверждаю разрешённый текущий проект','^Подтверждаю отсутствие','^Подтверждаю, что происхождение'):panel.get_by_role('checkbox',name=re.compile(pattern)).check()
        with page.expect_response(lambda r:r.url==base+preview_path and r.request.method=='POST',timeout=30000) as rejection:prepare.click()
        assert rejection.value.status==400;expect(panel.get_by_role('alert')).to_be_visible(timeout=20000);assert read(commit_path)==items
        # Actual ordinary synthetic selected video200 report commits zero retained candidates, not PASS/absence.
        reopen();expected_payload=ordinary_raw;chooser.set_input_files({"name":filename,"mimeType":"application/json","buffer":ordinary_raw})
        expect(panel.get_by_text("Дайджест выбранного файла: "+hashlib.sha256(ordinary_raw).hexdigest()[:12],exact=False)).to_be_visible(timeout=20000)
        for pattern in ("^Подтверждаю, что исходный HAR","^Подтверждаю разрешённый текущий проект","^Подтверждаю отсутствие","^Подтверждаю, что происхождение"):panel.get_by_role("checkbox",name=re.compile(pattern)).check()
        with page.expect_response(lambda r:r.url==base+preview_path and r.request.method=="POST",timeout=30000) as vr:prepare.click()
        assert vr.value.status==201;v=vr.value.json();preview_id=v["previewId"]
        assert v["receipt"]["rows"]==[] and v["receipt"]["approvedMedia"]==ordinary_masked["approvedMedia"] and v["receipt"]["authorizesMetricPass"] is False
        expect(panel.get_by_text("Нет сохранённых положительных кандидатов; это не подтверждает доступность видео или отсутствие проблемы.",exact=True)).to_be_visible()
        panel.get_by_role("checkbox",name=re.compile("^Подтверждаю сохранение именно этого нормализованного отчёта HAR Video Response")).check()
        with page.expect_response(lambda r:r.url==base+commit_path and r.request.method=="POST",timeout=30000) as cr:submit.click()
        assert cr.value.status==201;assert read(commit_path+"/"+cr.value.json()["importId"])["receipt"]==v["receipt"]
        all_items=read(commit_path);assert all_items["total"]==2 and all(len(x["receipt"])==31 and not ({"approvedMedia","rows"}&set(x["receipt"])) for x in all_items["items"])
        viewer=True;reopen();expect(panel.get_by_text("Режим чтения: только владелец может загрузить и подтвердить файл.",exact=True)).to_be_visible(timeout=20000);expect(chooser).to_have_count(0);expect(prepare).to_have_count(0)
        expect(heading).to_have_count(0);panel.get_by_role("button",name=re.compile("^Открыть импорт HAR Video Response "+re.escape(iid))).click();expect(heading).to_be_visible(timeout=20000)
        assert read(project_path+'/har-image-response-imports')=={'items':[],'total':0};assert read(commit_path)==all_items and len(uploads)==3 and len(commits)==3 and commits[0]==commits[1] and recovery_reads[0]==preview_path+"/"+durable["previewId"] and not blocked and not leaks
        print("Browser S3u actual local API source-only sealed synthetic HAR video observations, positive and ordinary zero, masked history, F5 exact-key replay, mocked viewer UI read-only PASS; no provider or target navigation.")
    finally:browser.close()
