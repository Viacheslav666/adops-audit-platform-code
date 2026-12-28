"""Actual local S3v Elmo Audit Manifest source import + F5 after config rotation, synthetic offline adapter output only.
No target navigation, capture, provider, or external traffic. Viewer UI projection mocked separately; DB auth tested independently.
"""
import base64,hashlib,json,os,re,time,subprocess,tempfile,sys,uuid
from pathlib import Path
from datetime import datetime,timedelta,timezone
from urllib.parse import urlparse
from playwright.sync_api import sync_playwright,expect,TimeoutError as PlaywrightTimeoutError
if os.environ.get("ADOPS_SMOKE")!="fixture" or os.environ.get("ADOPS_ELMO_AUDIT_MANIFEST_IMPORT_UI_SMOKE")!="fixture" or os.environ.get("ADOPS_DEV_USERNAME")!="fixture-owner":
    raise SystemExit("Explicit isolated fixture opt-in required")
base=os.environ.get("ADOPS_SMOKE_WEB_URL","http://127.0.0.1:13000").rstrip("/")
origin=urlparse(base)
if not (origin.scheme=="http" and origin.hostname=="127.0.0.1" and origin.port and not(origin.path or origin.username or origin.password or origin.query or origin.fragment)):
    raise SystemExit("Loopback fixture only")
workspace="d5c0b9d8-4a56-37cd-bc1b-6d0c1306575b"
project_name="UI-S3v-offline-"+str(time.time_ns())
def h(s):return hashlib.sha256(s.encode("utf-8")).hexdigest()
consents=("alreadyHeldNativeReport","authorizedProjectScope","noPersonalSecretsOrRestrictedData","acknowledgeUnverifiedAndNoCoverage")
# All native fixtures are sealed synthetic output of actual pinned Elmo producer, no acquisition.
resource=Path(__file__).resolve().parents[1]/"adops-api/src/test/resources/elmo-v0.8.2"
script=Path(__file__).resolve().parent/"normalize_saved_elmo_audit_manifest.py"
filename="synthetic-native-private-name-"+str(time.time_ns())+".json"
target="/synthetic-one";third="/synthetic-two";query="citable-passages";native_id="ElmoBot/1.0"
def canonical(v):return json.dumps(v,separators=(",",":"),ensure_ascii=True).encode("ascii")
fixtures={}
pins={
    "synthetic-agent-readiness-fail.json": [
        14109,
        "cce980e925e8cf0a0cf8556a341b49f9b97e2bc9d2668299dc0bd2b90de742f7",
        4053,
        "33d6612cf1366e2bdde85ba62eb52e2a8902bda0175d7f40e90fcb1a938b0f86"
    ],
    "synthetic-agent-readiness-not_checked.json": [
        11858,
        "c862658a97c902b5c53f94ca1aff7e536fb01fd870dff1147cbf9529213a8752",
        4144,
        "0b41eed59bb74d6236e84dd87252a1d7cd03d31623472200eb084d90e09c0758"
    ],
    "synthetic-agent-readiness-pass.json": [
        13649,
        "cfefc1f474a352296e0b5a07d0d0d462e8a2b34eb4e9580fad75ab5e853b9c94",
        4053,
        "f58c08929ce3919d4a32f43be5627a56184d318bb2174167dab771e729a632ef"
    ],
    "synthetic-agent-readiness-warn.json": [
        14109,
        "2f3b1320a23efd2d7ceff96a19b17d06d5466f9a1eb3b4e74b17ea38f536193e",
        4053,
        "d2dd74033ffa60e00d34290e0c1f008bf5c1d1f55c10ef7605d7dd29b8bccea1"
    ],
    "synthetic-article-passages-fail.json": [
        14541,
        "c261e3c3bc23038e3b982202b0f2b4fa8ba7a178e86742209f6029eac12b597d",
        4136,
        "a4f8b20d4e309871bc503808ecaf200233ffc49ebf6037865dc9236c83f530e7"
    ],
    "synthetic-article-passages-not_checked.json": [
        13903,
        "52b5cd41a59fb3ccb06e5d19df3e0a28c8a5d454c0047e9cb16b8337625c3fb6",
        4150,
        "de9102f5c9848bab932db21f71db52b69dfeed34da5644981aa165c4b2035396"
    ],
    "synthetic-article-passages-pass.json": [
        14196,
        "8d61abe6d62ca18c66e69c72a3ba791a5bb503d78e4f2d8fbc3224a3b39b737e",
        4136,
        "18d0b1cffcd3f3b00a86a5f2793c8d060e81a5a89dde6d0b2437e1bec9c8e132"
    ],
    "synthetic-article-passages-warn.json": [
        14505,
        "2c007c22abdc6c435c6125cff597389917ea6164a95f6142fd5f256442653d49",
        4136,
        "f477b6e4c03ce0a3e1834129891f9e88433cbb28f826440ff29d174c1932cf80"
    ]
}
with tempfile.TemporaryDirectory(prefix="s3v-fixture-") as tmp:
    for name,(in_size,in_sha,out_size,out_sha) in pins.items():
        inp=resource/name;out=Path(tmp)/name.replace(".json",".masked.json")
        native=inp.read_bytes()
        assert (len(native),hashlib.sha256(native).hexdigest())==(in_size,in_sha)
        proc=subprocess.run([sys.executable,str(script),"--input",str(inp),"--output",str(out),"--project-origin","https://example.com","--native-release","v0.8.2"],capture_output=True,timeout=30)
        assert proc.returncode==0 and out.is_file(),"Offline synthetic pinned Elmo normalization failed"
        data=out.read_bytes();m=json.loads(data)
        assert (len(data),hashlib.sha256(data).hexdigest())==(out_size,out_sha)
        assert data==(resource/name.replace(".json",".audit-manifest.masked.json")).read_bytes()
        assert len(m)==13 and m["nativeFileSha256"]==in_sha and m["nativeFileBytes"]==in_size
        assert [r["ordinal"] for r in m["checks"]]==list(range(1,40)) and len(m["pages"])==m["sampledPageCount"]
        assert m["reportedBudgetExhausted"] is False and m["reportedRequestUsed"]<=m["reportedRequestLimit"]
        assert all(t.encode() not in data for t in (target,third,"/synthetic-technical",native_id))
        fixtures[name]=(native,data,m)
first_name="synthetic-agent-readiness-warn.json"
native_raw,raw,masked=fixtures[first_name];raw_sha=hashlib.sha256(raw).hexdigest();expected_payload=raw
dupe=raw.replace(b'"schema":',b'"schema":"wrong","schema":',1)
unknown=raw.replace(b'"schema":',b'"rawUrl":"/synthetic-one","schema":',1)
mut=json.loads(raw);mut["pages"][0]["pageUrlSha256"]=h("wrong root");wrong_root=canonical(mut)
mut=json.loads(raw);mut["checks"][0]["checkId"]="wrong-check";wrong_matrix=canonical(mut)
mut=json.loads(raw);mut["checks"].reverse();wrong_order=canonical(mut)
mut=json.loads(raw);mut["checks"][0]["reportedStatus"]="PASS";wrong_status=canonical(mut)
mut=json.loads(raw);mut["reportedBudgetExhausted"]=True;wrong_budget=canonical(mut)
mut=json.loads(raw);mut["reportedRequestUsed"]=mut["reportedRequestLimit"]+1;wrong_request=canonical(mut)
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
            if any(term in text for term in (target,third,"/synthetic-technical",filename,native_id,"synthetic-private-title","synthetic-private-question")):leaks.append("raw browser log")
        page.on("console",lambda m:guard(m.text));page.on("pageerror",lambda e:guard(str(e)))
        page.goto(base+"/",wait_until="domcontentloaded");page.get_by_role("link",name="Войти",exact=True).click()
        page.locator("input[name=username]").fill("fixture-owner");page.locator("input[name=password]").fill(os.environ["ADOPS_DEV_PASSWORD"]);page.locator("button[type=submit]").click()
        expect(page.get_by_text("Версия каталога: 2026-12-23-v1",exact=True)).to_be_visible(timeout=20000)
        page.get_by_role("combobox",name="Рабочая область",exact=True).select_option(value=workspace)
        page.get_by_label("Название",exact=True).fill(project_name);page.get_by_label("Адрес сайта",exact=True).fill("https://example.com/")
        page.get_by_role("button",name="Создать проект",exact=True).click();expect(page.get_by_role("heading",name=project_name,exact=True)).to_be_visible(timeout=20000)
        project=page.get_by_role("combobox",name="Проект",exact=True);option=project.locator("option").filter(has_text=re.compile(rf"^{re.escape(project_name)} · версия 1$"));expect(option).to_have_count(1)
        p=option.get_attribute("value");assert p and re.fullmatch(r"[a-f0-9-]{36}",p);project_path="/api/v1/projects/"+p;preview_path=project_path+"/elmo-audit-manifest-import-previews";commit_path=project_path+"/elmo-audit-manifest-imports";config_path=project_path+"/config-versions"
        def read(endpoint):
            response=page.request.get(base+endpoint,headers={"Accept":"application/json","X-Workspace-Id":workspace},max_redirects=0,timeout=20000);assert response.status==200
            if endpoint.startswith(preview_path) or endpoint.startswith(commit_path):assert "no-store" in response.headers.get("cache-control","") and "etag" not in response.headers
            return response.json()
        cfg=read(project_path)["configVersionId"];assert read(commit_path)=={"items":[],"total":0};assert read(project_path+"/elmo-agent-readiness-imports")=={"items":[],"total":0};assert read(project_path+"/elmo-article-passages-imports")=={"items":[],"total":0}
        panel=page.get_by_role("region",name="Существующий маскированный отчёт Elmo Audit Manifest",exact=True)
        opener=panel.get_by_role("button",name="Открыть импорт Elmo Audit Manifest",exact=True);opener.click()
        expect(panel.get_by_text("Импортов Elmo Audit Manifest пока нет.",exact=True)).to_be_visible(timeout=20000)
        expect(panel.get_by_text("НИКОГДА не загружайте исходный JSON Elmo.",exact=True)).to_be_visible()
        prepare=panel.get_by_role("button",name="Подготовить предпросмотр Elmo Audit Manifest",exact=True)
        chooser=panel.get_by_label("Выбрать локальный маскированный JSON Elmo Audit Manifest",exact=True);expect(prepare).to_be_disabled()
        chooser.set_input_files({"name":"oversize-synthetic.json","mimeType":"application/json","buffer":b" "*65537});expect(panel.get_by_text("Файл отклонён локально:",exact=False)).to_be_visible(timeout=20000);expect(prepare).to_be_disabled()
        chooser.set_input_files({"name":"bom-synthetic.json","mimeType":"application/json","buffer":b"\xef\xbb\xbf{}"});expect(panel.get_by_text("Файл отклонён локально:",exact=False)).to_be_visible(timeout=20000);expect(prepare).to_be_disabled()
        for disallowed in (native_raw,dupe,unknown,wrong_root,wrong_matrix,wrong_order,wrong_status,wrong_budget,wrong_request):
            chooser.set_input_files({"name":filename,"mimeType":"application/json","buffer":disallowed});expect(panel.get_by_text("Файл отклонён локально:",exact=False)).to_be_visible(timeout=20000);expect(prepare).to_be_disabled();assert not uploads and not commits and chooser.input_value()==""
        chooser.set_input_files({"name":filename,"mimeType":"application/json","buffer":raw});expect(panel.get_by_text("Дайджест выбранного файла: "+raw_sha[:12],exact=False)).to_be_visible(timeout=20000);expect(prepare).to_be_disabled();assert chooser.input_value()==""
        for pattern in ("^Подтверждаю, что исходный","^Подтверждаю разрешённый текущий проект","^Подтверждаю отсутствие","^Подтверждаю, что происхождение"):
            panel.get_by_role("checkbox",name=re.compile(pattern)).check()
        expect(prepare).to_be_enabled();assert not uploads and not commits
        with page.expect_response(lambda r:r.url==base+preview_path and r.request.method=="POST",timeout=30000) as response:prepare.click()
        assert response.value.status==201;durable=response.value.json();receipt=durable["receipt"];preview_id=durable["previewId"]
        assert receipt["fileSha256"]==raw_sha and receipt["fileBytes"]==len(raw) and receipt["expectedOriginSha256"]==h("https://example.com") and receipt["configVersionId"]==cfg
        assert len(receipt)==30 and receipt["checks"]==masked["checks"] and receipt["pages"]==masked["pages"] and receipt["source"]=="ELMO_AUDIT_MANIFEST_OWNER" and receipt["sourceTrust"]=="OWNER_UPLOADED_UNVERIFIED" and receipt["authorizesMetricPass"] is False and receipt["populationCoverageKnown"] is False
        assert [r["ordinal"] for r in receipt["checks"]]==list(range(1,40))
        assert all(term not in json.dumps(durable) for term in (target,filename,native_id,third,"/synthetic-technical"))
        pv=panel.get_by_role("region",name="Неизменяемый предпросмотр Elmo Audit Manifest",exact=True);expect(pv).to_be_visible(timeout=20000)
        checks=pv.get_by_role("region",name="Заявленный инвентарь статусов Elmo Audit Manifest",exact=True)
        expect(checks.get_by_text("Исходная проверка №1 · reach · robots-valid · метка fail (не результат платформы)",exact=False)).to_be_visible()
        expect(checks.get_by_text("Исходная проверка №39 · understand · schema-feeds · метка not_checked (не результат платформы)",exact=False)).to_be_visible()
        expect(pv.get_by_text("Только заявленные статусы: pass 13; warn 9; fail 8; not_checked 5; info 4. Это количества меток, не показатели качества или охвата.",exact=True)).to_be_visible()
        expect(pv.get_by_text("Заявленный инвентарь страниц 3. Это исходные выборочные ссылки, не количество проверенных страниц, дефектов или охват.",exact=True)).to_be_visible()
        expect(pv.get_by_text("19 из лимита 75 (не доказательство выполнения или успеха)",exact=True)).to_be_visible()
        expect(pv.get_by_text("false (не проверено)",exact=True)).to_be_visible()
        submit=panel.get_by_role("button",name="Сохранить импорт Elmo Audit Manifest",exact=True);expect(submit).to_be_disabled()
        page.evaluate("expires=>{Date.now=()=>Date.parse(expires)+86400000}",durable["expiresAt"])
        panel.get_by_role("checkbox",name=re.compile("^Подтверждаю сохранение именно этого нормализованного отчёта Elmo Audit Manifest")).check()
        expect(panel.get_by_text("По часам браузера срок предпросмотра мог истечь.",exact=False)).to_be_visible();expect(submit).to_be_enabled();submit.click()
        expect(panel.get_by_text("Исход сохранения не проверен.",exact=False)).to_be_visible(timeout=30000)
        items=read(commit_path);assert items["total"]==1 and len(items["items"][0]["receipt"])==28 and not ({"checks","pages"} & set(items["items"][0]["receipt"]));iid=items["items"][0]["importId"]
        full=read(commit_path+"/"+iid);assert full["receipt"]==receipt
        stored=page.evaluate("Object.entries(sessionStorage).filter(([k])=>k.startsWith('adops:elmo-audit-manifest-v1:')).map(([,v])=>JSON.parse(v))")
        assert len(stored)==1 and set(stored[0])=={"previewId","previewHash","key"} and stored[0]["previewId"]==preview_id
        for term in (target,filename,raw_sha,receipt["nativeFileSha256"],native_id):assert page.evaluate("t=>!JSON.stringify({...sessionStorage,...localStorage}).includes(t)",term)
        def reopen():
            page.reload(wait_until="domcontentloaded");expect(page.get_by_text("Версия каталога: 2026-12-23-v1",exact=True)).to_be_visible(timeout=20000)
            page.get_by_role("combobox",name="Рабочая область",exact=True).select_option(value=workspace);page.get_by_role("combobox",name="Проект",exact=True).select_option(value=p)
            expect(panel).to_be_visible(timeout=20000);opener.click()
        reopen();page.get_by_role("button",name="Создать новую версию настроек",exact=True).click();pages=page.get_by_label("Лимит страниц",exact=True);old=pages.input_value();pages.fill("123" if old!="123" else "124");page.get_by_role("button",name="Сохранить новую версию",exact=True).click();expect(page.get_by_text(re.compile("^Версия настроек №2 ·"))).to_be_visible(timeout=20000);new_cfg=read(project_path)["configVersionId"];assert new_cfg!=cfg
        expect(page.get_by_text("Версия настроек №2 · "+new_cfg,exact=True)).to_be_visible(timeout=20000)
        recover=panel.get_by_role("button",name="Проверить попытку / повторить то же сохранение Elmo Audit Manifest",exact=True)
        deadline=time.monotonic()+30
        while not recover.is_visible() and time.monotonic()<deadline:
            if opener.is_visible():
                try:opener.click(timeout=1000)
                except PlaywrightTimeoutError:pass
            page.wait_for_timeout(100)
        expect(recover).to_be_visible(timeout=1000)
        with page.expect_response(lambda r:r.url==base+commit_path and r.request.method=="POST",timeout=30000) as replay:recover.click()
        assert replay.value.status==201 and replay.value.json()["importId"]==iid and recovery_reads==[preview_path+"/"+preview_id]
        heading=panel.get_by_role("heading",name="Сохранённый импорт Elmo Audit Manifest "+iid,exact=True);expect(heading).to_be_visible(timeout=20000)
        reopen();expect(heading).to_have_count(0);panel.get_by_role("button",name=re.compile("^Открыть импорт Elmo Audit Manifest "+re.escape(iid))).click();expect(heading).to_be_visible(timeout=20000)
        assert all(term not in panel.inner_text() for term in (target,filename,native_id,third,"/synthetic-technical"))
        forbidden=page.request.get(base+commit_path+'/'+iid,headers={'Accept':'application/json','X-Workspace-Id':str(uuid.uuid4())},max_redirects=0,timeout=20000);assert forbidden.status in (403,404)
        assert read('/api/v1/catalog/versions/current/evaluation-paths/v2')['supportedEvaluationPathCount']==101 and read('/api/v1/catalog/versions/current/evaluation-paths')['supportedEvaluationPathCount']==62
        # Synthetic malformed future timestamp in otherwise canonical masked bytes: no import can result.
        future=json.loads(raw);anchor=(datetime.now(timezone.utc)+timedelta(days=2)).replace(microsecond=0)
        fixed=lambda dt:dt.strftime('%Y-%m-%dT%H:%M:%S.%fZ')
        future["auditedAt"]=fixed(anchor)
        expected_payload=json.dumps(future,separators=(',',':'),ensure_ascii=True).encode('ascii')
        chooser.set_input_files({'name':filename,'mimeType':'application/json','buffer':expected_payload});expect(panel.get_by_text('Дайджест выбранного файла: '+hashlib.sha256(expected_payload).hexdigest()[:12],exact=False)).to_be_visible(timeout=20000)
        for pattern in ('^Подтверждаю, что исходный','^Подтверждаю разрешённый текущий проект','^Подтверждаю отсутствие','^Подтверждаю, что происхождение'):panel.get_by_role('checkbox',name=re.compile(pattern)).check()
        with page.expect_response(lambda r:r.url==base+preview_path and r.request.method=='POST',timeout=30000) as rejection:prepare.click()
        assert rejection.value.status==400;expect(panel.get_by_role('alert')).to_be_visible(timeout=20000);assert read(commit_path)==items
        # Remaining exact native synthetic variants each pass the same offline adapter and actual
        # local masked preview/confirm; no platform PASS/FAIL or absence inference.
        for variant in (name for name in pins if name!=first_name):
            reopen()
            native_variant,expected_payload,expected_mask=fixtures[variant]
            chooser.set_input_files({"name":filename,"mimeType":"application/json","buffer":expected_payload})
            expect(panel.get_by_text("Дайджест выбранного файла: "+hashlib.sha256(expected_payload).hexdigest()[:12],exact=False)).to_be_visible(timeout=20000)
            for pattern in ("^Подтверждаю, что исходный","^Подтверждаю разрешённый текущий проект","^Подтверждаю отсутствие","^Подтверждаю, что происхождение"):panel.get_by_role("checkbox",name=re.compile(pattern)).check()
            with page.expect_response(lambda r:r.url==base+preview_path and r.request.method=="POST",timeout=30000) as vr:prepare.click()
            assert vr.value.status==201;v=vr.value.json();preview_id=v["previewId"]
            assert len(v["receipt"])==30 and v["receipt"]["pages"]==expected_mask["pages"] and v["receipt"]["checks"]==expected_mask["checks"] and v["receipt"]["authorizesMetricPass"] is False
            status=[r["reportedStatus"] for r in expected_mask["checks"]]
            count_text="Только заявленные статусы: "+"; ".join(k+" "+str(status.count(k)) for k in ("pass","warn","fail","not_checked","info"))+". Это количества меток, не показатели качества или охвата."
            expect(panel.get_by_role("region",name="Неизменяемый предпросмотр Elmo Audit Manifest",exact=True).get_by_text(count_text,exact=True)).to_be_visible()
            panel.get_by_role("checkbox",name=re.compile("^Подтверждаю сохранение именно этого нормализованного отчёта Elmo Audit Manifest")).check()
            with page.expect_response(lambda r:r.url==base+commit_path and r.request.method=="POST",timeout=30000) as cr:submit.click()
            assert cr.value.status==201
            assert read(commit_path+"/"+cr.value.json()["importId"])["receipt"]==v["receipt"]
        all_items=read(commit_path);assert all_items["total"]==8 and all(len(x["receipt"])==28 and not ({"pages","checks"}&set(x["receipt"])) for x in all_items["items"])
        viewer=True;reopen();expect(panel.get_by_text("Режим чтения: только владелец может загрузить и подтвердить файл.",exact=True)).to_be_visible(timeout=20000);expect(chooser).to_have_count(0);expect(prepare).to_have_count(0)
        expect(heading).to_have_count(0);panel.get_by_role("button",name=re.compile("^Открыть импорт Elmo Audit Manifest "+re.escape(iid))).click();expect(heading).to_be_visible(timeout=20000)
        assert read(project_path+'/elmo-agent-readiness-imports')=={'items':[],'total':0};assert read(project_path+'/elmo-article-passages-imports')=={'items':[],'total':0};assert read(commit_path)==all_items and len(uploads)==9 and len(commits)==9 and commits[0]==commits[1] and not blocked and not leaks
        print("Browser S3v actual local API source-only eight sealed synthetic Elmo variants, masked history and F5 exact-key replay, mocked viewer UI read-only PASS; no provider or target navigation.")
    finally:browser.close()
