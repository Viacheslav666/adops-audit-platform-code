"""Actual local S3w Canonry Agent Journey source import + F5 after config rotation, synthetic offline adapter output only.
No target navigation, capture, provider, or external traffic. Viewer UI projection mocked separately; DB auth tested independently.
"""
import base64,hashlib,json,os,re,time,subprocess,tempfile,sys,uuid
from pathlib import Path
from datetime import datetime,timedelta,timezone
from urllib.parse import urlparse
from playwright.sync_api import sync_playwright,expect,TimeoutError as PlaywrightTimeoutError
if os.environ.get("ADOPS_SMOKE")!="fixture" or os.environ.get("ADOPS_CANONRY_AGENT_JOURNEY_IMPORT_UI_SMOKE")!="fixture" or os.environ.get("ADOPS_DEV_USERNAME")!="fixture-owner":
    raise SystemExit("Explicit isolated fixture opt-in required")
base=os.environ.get("ADOPS_SMOKE_WEB_URL","http://127.0.0.1:13000").rstrip("/")
origin=urlparse(base)
if not (origin.scheme=="http" and origin.hostname=="127.0.0.1" and origin.port and not(origin.path or origin.username or origin.password or origin.query or origin.fragment)):
    raise SystemExit("Loopback fixture only")
workspace="d5c0b9d8-4a56-37cd-bc1b-6d0c1306575b"
project_name="UI-S3w-offline-"+str(time.time_ns())
def h(s):return hashlib.sha256(s.encode("utf-8")).hexdigest()
consents=("alreadyHeldNativeReport","authorizedProjectScope","noPersonalSecretsOrRestrictedData","acknowledgeUnverifiedAndNoCoverage")
# All native fixtures are sealed synthetic output of actual pinned Canonry detail producer, no acquisition.
resource=Path(__file__).resolve().parents[1]/"adops-api/src/test/resources/canonry-v7.200.0"
script=Path(__file__).resolve().parent/"normalize_saved_canonry_agent_journey.py"
filename="synthetic-native-private-name-"+str(time.time_ns())+".json"
target="/synthetic-home";third="/synthetic-guide";query="synthetic-source";native_id="positive-a"
def canonical(v):return json.dumps(v,separators=(",",":"),ensure_ascii=True).encode("ascii")
fixtures={};invalid_native=[]
pins={
    "positive": [
        4873,
        "3cbbcc7964140446cc7ff3830bf380235d51b274813fcf00f49b8e2539f4e3d9",
        2463,
        "2a1386e35fac80527e0d1c978c766656598b2bbb788b5b1105ab55b0da42841f"
    ],
    "ordinary": [
        4340,
        "c47ecec0115802afed68a45ed488ee01ba635affe040b3d3accde0f91bf514be",
        2047,
        "8056fc9e0c1aa8ce2d102def78cf39ab49f261391d56d38f0faa9f708852c6e8"
    ],
    "mixed": [
        4265,
        "725ad6750bdb3726cba5df81b14b37bc981555b3437ececade795d2ea6208ca2",
        2257,
        "6cecf2a02e6d986466c52c19bf54e96b2405f88e8d9218f64496afecad381496"
    ],
    "paginated": [
        3805,
        "9c841d7ecfafbeddabe8f86c92fad0be972400f9bc46ef5c9408eb5444ec4ccf"
    ],
    "unlinked": [
        3078,
        "584755630df4e4f47af4a778fb39e959382a4368c823700899d06ca5e6398fa9"
    ],
    "foreign": [
        3820,
        "c24fceb458c9eb525ec6594083b4ef040849d6507d2b8fa835cc8ee3942b2a17"
    ]
}
with tempfile.TemporaryDirectory(prefix="s3w-fixture-") as tmp:
    for name,pin in pins.items():
        inp=resource/("synthetic-agent-journey-"+name+".json");out=Path(tmp)/(name+".masked.json")
        native=inp.read_bytes()
        assert (len(native),hashlib.sha256(native).hexdigest())==tuple(pin[:2])
        proc=subprocess.run([sys.executable,str(script),"--input",str(inp),"--output",str(out),"--project-origin","https://example.com","--project-name","synthetic-project","--source-id","synthetic-source","--native-release","v7.200.0"],capture_output=True,timeout=30)
        if len(pin)==2:
            assert proc.returncode==2 and not out.exists() and proc.stderr.strip()==b"INVALID_CANONRY_AGENT_JOURNEY_SCOPE"
            invalid_native.append(native);continue
        assert proc.returncode==0 and out.is_file(),"Offline synthetic pinned Canonry normalization failed"
        data=out.read_bytes();m=json.loads(data)
        assert (len(data),hashlib.sha256(data).hexdigest())==tuple(pin[2:])
        assert data==(resource/("synthetic-agent-journey-"+name+".masked.json")).read_bytes()
        assert len(m)==18 and m["nativeFileSha256"]==pin[1] and m["nativeFileBytes"]==pin[0]
        assert [r["ordinal"] for r in m["rows"]]==list(range(1,m["reportedEventCount"]+1))
        assert m["reportedErrorCount"]==sum(400<=r["reportedStatus"]<=599 for r in m["rows"])
        assert all(t.encode() not in data for t in (target,third,"/synthetic-note",native_id,"synthetic-source","synthetic-project","https://"))
        fixtures[name]=(native,data,m)
assert len(invalid_native)==3
first_name="positive"
native_raw,raw,masked=fixtures[first_name];raw_sha=hashlib.sha256(raw).hexdigest();expected_payload=raw
dupe=raw.replace(b'"schema":',b'"schema":"wrong","schema":',1)
unknown=raw.replace(b'"schema":',b'"rawUrl":"/synthetic-home","schema":',1)
mut=json.loads(raw);mut["expectedOriginSha256"]=h("wrong origin");wrong_origin=canonical(mut)
mut=json.loads(raw);mut["rows"].reverse();wrong_order=canonical(mut)
mut=json.loads(raw);mut["rows"][0]["reportedStatus"]=600;wrong_status=canonical(mut)
mut=json.loads(raw);mut["rows"][0]["reportedTrust"]="unknown";wrong_trust=canonical(mut)
mut=json.loads(raw);mut["rows"][0]["verificationManifestSha256"]="bad";wrong_manifest=canonical(mut)
mut=json.loads(raw);mut["reportedErrorCount"]=0;wrong_count=canonical(mut)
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
            if any(term in text for term in (target,third,"/synthetic-note",filename,native_id,"synthetic-source","synthetic-project","https://openai.com/chatgpt-user.json","synthetic-v1","synthetic-private-title","synthetic-private-question")):leaks.append("raw browser log")
        page.on("console",lambda m:guard(m.text));page.on("pageerror",lambda e:guard(str(e)))
        page.goto(base+"/",wait_until="domcontentloaded");page.get_by_role("link",name="Войти",exact=True).click()
        page.locator("input[name=username]").fill("fixture-owner");page.locator("input[name=password]").fill(os.environ["ADOPS_DEV_PASSWORD"]);page.locator("button[type=submit]").click()
        expect(page.get_by_text("Версия каталога: 2026-12-23-v1",exact=True)).to_be_visible(timeout=20000)
        page.get_by_role("combobox",name="Рабочая область",exact=True).select_option(value=workspace)
        page.get_by_label("Название",exact=True).fill(project_name);page.get_by_label("Адрес сайта",exact=True).fill("https://example.com/")
        page.get_by_role("button",name="Создать проект",exact=True).click();expect(page.get_by_role("heading",name=project_name,exact=True)).to_be_visible(timeout=20000)
        project=page.get_by_role("combobox",name="Проект",exact=True);option=project.locator("option").filter(has_text=re.compile(rf"^{re.escape(project_name)} · версия 1$"));expect(option).to_have_count(1)
        p=option.get_attribute("value");assert p and re.fullmatch(r"[a-f0-9-]{36}",p);project_path="/api/v1/projects/"+p;preview_path=project_path+"/canonry-agent-journey-import-previews";commit_path=project_path+"/canonry-agent-journey-imports";config_path=project_path+"/config-versions"
        def read(endpoint):
            response=page.request.get(base+endpoint,headers={"Accept":"application/json","X-Workspace-Id":workspace},max_redirects=0,timeout=20000);assert response.status==200
            if endpoint.startswith(preview_path) or endpoint.startswith(commit_path):assert "no-store" in response.headers.get("cache-control","") and "etag" not in response.headers
            return response.json()
        cfg=read(project_path)["configVersionId"];assert read(commit_path)=={"items":[],"total":0};assert read(project_path+"/canonry-traffic-events-imports")=={"items":[],"total":0};assert read(project_path+"/elmo-audit-manifest-imports")=={"items":[],"total":0}
        panel=page.get_by_role("region",name="Существующий маскированный отчёт Canonry Agent Journey",exact=True)
        opener=panel.get_by_role("button",name="Открыть импорт Canonry Agent Journey",exact=True);opener.click()
        expect(panel.get_by_text("Импортов Canonry Agent Journey пока нет.",exact=True)).to_be_visible(timeout=20000)
        expect(panel.get_by_text("НИКОГДА не загружайте исходный JSON Canonry, логи или JSONL.",exact=True)).to_be_visible()
        prepare=panel.get_by_role("button",name="Подготовить предпросмотр Canonry Agent Journey",exact=True)
        chooser=panel.get_by_label("Выбрать локальный маскированный JSON Canonry Agent Journey",exact=True);expect(prepare).to_be_disabled()
        chooser.set_input_files({"name":"oversize-synthetic.json","mimeType":"application/json","buffer":b" "*65537});expect(panel.get_by_text("Файл отклонён локально:",exact=False)).to_be_visible(timeout=20000);expect(prepare).to_be_disabled()
        chooser.set_input_files({"name":"bom-synthetic.json","mimeType":"application/json","buffer":b"\xef\xbb\xbf{}"});expect(panel.get_by_text("Файл отклонён локально:",exact=False)).to_be_visible(timeout=20000);expect(prepare).to_be_disabled()
        for disallowed in (native_raw,dupe,unknown,*invalid_native,wrong_origin,wrong_order,wrong_status,wrong_trust,wrong_manifest,wrong_count):
            chooser.set_input_files({"name":filename,"mimeType":"application/json","buffer":disallowed});expect(panel.get_by_text("Файл отклонён локально:",exact=False)).to_be_visible(timeout=20000);expect(prepare).to_be_disabled();assert not uploads and not commits and chooser.input_value()==""
        chooser.set_input_files({"name":filename,"mimeType":"application/json","buffer":raw});expect(panel.get_by_text("Дайджест выбранного файла: "+raw_sha[:12],exact=False)).to_be_visible(timeout=20000);expect(prepare).to_be_disabled();assert chooser.input_value()==""
        for pattern in ("^Подтверждаю, что исходный","^Подтверждаю разрешённый текущий проект","^Подтверждаю отсутствие","^Подтверждаю, что происхождение"):
            panel.get_by_role("checkbox",name=re.compile(pattern)).check()
        expect(prepare).to_be_enabled();assert not uploads and not commits
        with page.expect_response(lambda r:r.url==base+preview_path and r.request.method=="POST",timeout=30000) as response:prepare.click()
        assert response.value.status==201;durable=response.value.json();receipt=durable["receipt"];preview_id=durable["previewId"]
        assert receipt["fileSha256"]==raw_sha and receipt["fileBytes"]==len(raw) and receipt["expectedOriginSha256"]==h("https://example.com") and receipt["configVersionId"]==cfg
        assert len(receipt)==35 and receipt["rows"]==masked["rows"] and receipt["reportedEventCount"]==4 and receipt["reportedErrorCount"]==2 and receipt["source"]=="CANONRY_AGENT_JOURNEY_OWNER" and receipt["sourceTrust"]=="OWNER_UPLOADED_UNVERIFIED" and receipt["authorizesMetricPass"] is False and receipt["populationCoverageKnown"] is False
        assert [r["ordinal"] for r in receipt["rows"]]==[1,2,3,4] and [r["reportedStatus"] for r in receipt["rows"]]==[200,404,200,500]
        assert all(term not in json.dumps(durable) for term in (target,filename,native_id,third,"/synthetic-note","synthetic-source","synthetic-project","https://openai.com/chatgpt-user.json","synthetic-v1"))
        pv=panel.get_by_role("region",name="Неизменяемый предпросмотр Canonry Agent Journey",exact=True);expect(pv).to_be_visible(timeout=20000)
        sequence=pv.get_by_role("region",name="Сохранённая заявленная последовательность Canonry Agent Journey",exact=True)
        for row in masked["rows"]:
            expect(sequence.get_by_text(f"Исходная строка №{row['ordinal']} · заявленное время UTC {row['observedAt']} · заявленный метод GET · заявленный HTTP-статус {row['reportedStatus']}.",exact=True)).to_be_visible(timeout=20000)
        expect(pv.get_by_text("Сохранено заявленных строк 4; заявленных статусов 400–599 2. Это значения выбранной последовательности, не число фактических ошибок или всех событий. Нулевое количество не подтверждает отсутствие проблемы или успешность.",exact=True)).to_be_visible()
        expect(pv.get_by_text("openai-chatgpt-user · generic-log (не проверено)",exact=True)).to_be_visible()
        expect(pv.get_by_text("ip-ua · inferred (не реальная сессия или задача)",exact=True)).to_be_visible()
        submit=panel.get_by_role("button",name="Сохранить импорт Canonry Agent Journey",exact=True);expect(submit).to_be_disabled()
        page.evaluate("expires=>{Date.now=()=>Date.parse(expires)+86400000}",durable["expiresAt"])
        panel.get_by_role("checkbox",name=re.compile("^Подтверждаю сохранение именно этого нормализованного отчёта Canonry Agent Journey")).check()
        expect(panel.get_by_text("По часам браузера срок предпросмотра мог истечь.",exact=False)).to_be_visible();expect(submit).to_be_enabled();submit.click()
        expect(panel.get_by_text("Исход сохранения не проверен.",exact=False)).to_be_visible(timeout=30000)
        items=read(commit_path);assert items["total"]==1 and len(items["items"][0]["receipt"])==34 and not ({"rows"} & set(items["items"][0]["receipt"]));iid=items["items"][0]["importId"]
        full=read(commit_path+"/"+iid);assert full["receipt"]==receipt
        stored=page.evaluate("Object.entries(sessionStorage).filter(([k])=>k.startsWith('adops:canonry-agent-journey-v1:')).map(([,v])=>JSON.parse(v))")
        assert len(stored)==1 and set(stored[0])=={"previewId","previewHash","key"} and stored[0]["previewId"]==preview_id
        for term in (target,filename,raw_sha,receipt["nativeFileSha256"],native_id,"synthetic-source","synthetic-project","https://openai.com/chatgpt-user.json","synthetic-v1"):assert page.evaluate("t=>!JSON.stringify({...sessionStorage,...localStorage}).includes(t)",term)
        def reopen():
            page.reload(wait_until="domcontentloaded");expect(page.get_by_text("Версия каталога: 2026-12-23-v1",exact=True)).to_be_visible(timeout=20000)
            page.get_by_role("combobox",name="Рабочая область",exact=True).select_option(value=workspace);page.get_by_role("combobox",name="Проект",exact=True).select_option(value=p)
            expect(panel).to_be_visible(timeout=20000);opener.click()
        reopen();page.get_by_role("button",name="Создать новую версию настроек",exact=True).click();pages=page.get_by_label("Лимит страниц",exact=True);old=pages.input_value();pages.fill("123" if old!="123" else "124");page.get_by_role("button",name="Сохранить новую версию",exact=True).click();expect(page.get_by_text(re.compile("^Версия настроек №2 ·"))).to_be_visible(timeout=20000);new_cfg=read(project_path)["configVersionId"];assert new_cfg!=cfg
        expect(page.get_by_text("Версия настроек №2 · "+new_cfg,exact=True)).to_be_visible(timeout=20000)
        recover=panel.get_by_role("button",name="Проверить попытку / повторить то же сохранение Canonry Agent Journey",exact=True)
        deadline=time.monotonic()+30
        while not recover.is_visible() and time.monotonic()<deadline:
            if opener.is_visible():
                try:opener.click(timeout=1000)
                except PlaywrightTimeoutError:pass
            page.wait_for_timeout(100)
        expect(recover).to_be_visible(timeout=1000)
        with page.expect_response(lambda r:r.url==base+commit_path and r.request.method=="POST",timeout=30000) as replay:recover.click()
        assert replay.value.status==201 and replay.value.json()["importId"]==iid and recovery_reads==[preview_path+"/"+preview_id]
        heading=panel.get_by_role("heading",name="Сохранённый импорт Canonry Agent Journey "+iid,exact=True);expect(heading).to_be_visible(timeout=20000)
        reopen();expect(heading).to_have_count(0);panel.get_by_role("button",name=re.compile("^Открыть импорт Canonry Agent Journey "+re.escape(iid))).click();expect(heading).to_be_visible(timeout=20000)
        assert all(term not in panel.inner_text() for term in (target,filename,native_id,third,"/synthetic-note","synthetic-source","synthetic-project","https://openai.com/chatgpt-user.json","synthetic-v1"))
        forbidden=page.request.get(base+commit_path+'/'+iid,headers={'Accept':'application/json','X-Workspace-Id':str(uuid.uuid4())},max_redirects=0,timeout=20000);assert forbidden.status in (403,404)
        assert read('/api/v1/catalog/versions/current/evaluation-paths/v2')['supportedEvaluationPathCount']==100 and read('/api/v1/catalog/versions/current/evaluation-paths')['supportedEvaluationPathCount']==62
        # Synthetic malformed future timestamp in otherwise canonical masked bytes: no import can result.
        future=json.loads(raw);anchor=(datetime.now(timezone.utc)+timedelta(days=2)).replace(microsecond=0)
        parse=lambda t:datetime.fromisoformat(t.replace("Z","+00:00"))
        delta=anchor-parse(future["windowStart"])
        fixed=lambda t:(parse(t)+delta).strftime('%Y-%m-%dT%H:%M:%S.%fZ')
        for k in ("windowStart","windowEnd","reportedStartedAt","reportedEndedAt"):future[k]=fixed(future[k])
        for r in future["rows"]:r["observedAt"]=fixed(r["observedAt"])
        expected_payload=json.dumps(future,separators=(',',':'),ensure_ascii=True).encode('ascii')
        chooser.set_input_files({'name':filename,'mimeType':'application/json','buffer':expected_payload});expect(panel.get_by_text('Дайджест выбранного файла: '+hashlib.sha256(expected_payload).hexdigest()[:12],exact=False)).to_be_visible(timeout=20000)
        for pattern in ('^Подтверждаю, что исходный','^Подтверждаю разрешённый текущий проект','^Подтверждаю отсутствие','^Подтверждаю, что происхождение'):panel.get_by_role('checkbox',name=re.compile(pattern)).check()
        with page.expect_response(lambda r:r.url==base+preview_path and r.request.method=='POST',timeout=30000) as rejection:prepare.click()
        assert rejection.value.status==400;expect(panel.get_by_role('alert')).to_be_visible(timeout=20000);assert read(commit_path)==items
        # Remaining exact native synthetic variants each pass the same offline adapter and actual
        # local masked preview/confirm; no platform PASS/FAIL or absence inference.
        for variant in ("ordinary","mixed"):
            reopen()
            native_variant,expected_payload,expected_mask=fixtures[variant]
            chooser.set_input_files({"name":filename,"mimeType":"application/json","buffer":expected_payload})
            expect(panel.get_by_text("Дайджест выбранного файла: "+hashlib.sha256(expected_payload).hexdigest()[:12],exact=False)).to_be_visible(timeout=20000)
            for pattern in ("^Подтверждаю, что исходный","^Подтверждаю разрешённый текущий проект","^Подтверждаю отсутствие","^Подтверждаю, что происхождение"):panel.get_by_role("checkbox",name=re.compile(pattern)).check()
            with page.expect_response(lambda r:r.url==base+preview_path and r.request.method=="POST",timeout=30000) as vr:prepare.click()
            assert vr.value.status==201;v=vr.value.json();preview_id=v["previewId"]
            assert len(v["receipt"])==35 and v["receipt"]["rows"]==expected_mask["rows"] and v["receipt"]["reportedErrorCount"]==expected_mask["reportedErrorCount"] and v["receipt"]["authorizesMetricPass"] is False
            count_text=f"Сохранено заявленных строк {expected_mask['reportedEventCount']}; заявленных статусов 400–599 {expected_mask['reportedErrorCount']}. Это значения выбранной последовательности, не число фактических ошибок или всех событий. Нулевое количество не подтверждает отсутствие проблемы или успешность."
            expect(panel.get_by_role("region",name="Неизменяемый предпросмотр Canonry Agent Journey",exact=True).get_by_text(count_text,exact=True)).to_be_visible()
            if variant=="mixed":
                expect(panel.get_by_text("Маскированный SHA-256 манифеста: не сохранён (без вывода о подлинности)",exact=True).first).to_be_visible()
            panel.get_by_role("checkbox",name=re.compile("^Подтверждаю сохранение именно этого нормализованного отчёта Canonry Agent Journey")).check()
            with page.expect_response(lambda r:r.url==base+commit_path and r.request.method=="POST",timeout=30000) as cr:submit.click()
            assert cr.value.status==201
            assert read(commit_path+"/"+cr.value.json()["importId"])["receipt"]==v["receipt"]
        all_items=read(commit_path);assert all_items["total"]==3 and all(len(x["receipt"])==34 and not ({"rows"}&set(x["receipt"])) for x in all_items["items"])
        viewer=True;reopen();expect(panel.get_by_text("Режим чтения: только владелец может загрузить и подтвердить файл.",exact=True)).to_be_visible(timeout=20000);expect(chooser).to_have_count(0);expect(prepare).to_have_count(0)
        expect(heading).to_have_count(0);panel.get_by_role("button",name=re.compile("^Открыть импорт Canonry Agent Journey "+re.escape(iid))).click();expect(heading).to_be_visible(timeout=20000)
        assert read(project_path+'/canonry-traffic-events-imports')=={'items':[],'total':0};assert read(project_path+'/elmo-audit-manifest-imports')=={'items':[],'total':0};assert read(commit_path)==all_items and len(uploads)==4 and len(commits)==4 and commits[0]==commits[1] and not blocked and not leaks
        print("Browser S3w actual local API source-only three sealed synthetic Canonry detail variants, masked history and F5 exact-key replay, mocked viewer UI read-only PASS; no provider or target navigation.")
    finally:browser.close()
