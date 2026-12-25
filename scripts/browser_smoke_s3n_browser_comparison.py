"""Actual local S3n browser import + F5 exact-key replay, synthetic safe file only.
No target navigation, capture, provider, or external traffic. Viewer UI projection mocked separately; DB auth tested independently.
"""
import base64,hashlib,json,os,re,struct,time
from datetime import datetime,timedelta,timezone
from urllib.parse import urlparse
from playwright.sync_api import sync_playwright,expect
if os.environ.get("ADOPS_SMOKE")!="fixture" or os.environ.get("ADOPS_BROWSER_COMPARISON_UI_SMOKE")!="fixture" or os.environ.get("ADOPS_DEV_USERNAME")!="fixture-owner":
    raise SystemExit("Explicit isolated fixture opt-in required")
base=os.environ.get("ADOPS_SMOKE_WEB_URL","http://127.0.0.1:13000").rstrip("/")
origin=urlparse(base)
if not (origin.scheme=="http" and origin.hostname=="127.0.0.1" and origin.port and not(origin.path or origin.username or origin.password or origin.query or origin.fragment)):
    raise SystemExit("Loopback fixture only")
workspace="d5c0b9d8-4a56-37cd-bc1b-6d0c1306575b"
project_name="UI-S3n-offline-"+str(time.time_ns())
def h(s):return hashlib.sha256(s.encode("utf-8")).hexdigest()
def iso(t):return t.isoformat(timespec="microseconds").replace("+00:00","Z")
def tokens_sha(tokens):
    result=bytearray()
    for x in tokens:
        if x is None:result.extend(struct.pack(">i",-1));continue
        val=("true" if x is True else "false" if x is False else str(x)).encode("utf-8");result.extend(struct.pack(">i",len(val)));result.extend(val)
    return hashlib.sha256(result).hexdigest()
consents=("confirmExistingOwnerReport","confirmPublicNonSensitiveTargetsAndNoCredentials","confirmNoLiveCollectionRequested","confirmDeclaredCaptureConditionsAccurateAndUnknownExplicit")
count_keys=("groupsReturned","capturedProfiles","notCapturedProfiles","failedProfiles","navigationErrorProfiles","timeoutProfiles","blockedProfiles","redirectedProfiles","pairDesktopMobile360Eligible","pairDesktopMobile390Eligible","pairDesktopJsToggleEligible","mobileWidthMeasuredProfiles","titleMeasuredProfiles","mainTextMeasuredProfiles","h1MeasuredProfiles","canonicalMeasuredProfiles")
summary_keys=("workspaceId","projectId","configVersionId","catalogVersionId","receiptId","sourceTrust","normalizerRevision","bindingRevision","expectedOriginSha256","bindingSha256","rawFileSha256","rawFileBytes","declarationSha256","normalizedSha256","parsedAt",*consents,"capturedStartAt","capturedEndAt","browserFamily","browserVersion","runSha256","releaseSha256","locale","region","contextSha256",*count_keys,"populationCoverageKnown","authorizesMetricPass","historicalReleaseVerified","captureProvenanceVerified")
group_keys=("groupOrdinal","pageUrlSha256","mainSelectorSha256","pairDesktopMobile360Eligible","pairDesktopMobile390Eligible","pairDesktopJsToggleEligible","profiles")
profile_keys=("profileOrdinal","profile","state","capturedAt","finalMatchesTarget","httpStatus","userAgentSha256","documentClientWidthCssPx","documentScrollWidthCssPx","title","mainText","h1Count","canonical")
def verify_digests(r):
    assert set(r)==set((*summary_keys,"groups"))
    assert tokens_sha(["browser-comparison-binding-v1",*[r[k] for k in ("workspaceId","projectId","configVersionId","catalogVersionId","expectedOriginSha256","bindingRevision","normalizerRevision","sourceTrust")]])==r["bindingSha256"]
    assert tokens_sha(["browser-comparison-declaration-v1",*[r[k] for k in ("bindingSha256",*consents,"capturedStartAt","capturedEndAt","browserFamily","browserVersion","runSha256","releaseSha256","locale","region","contextSha256")]])==r["declarationSha256"]
    ts=["browser-comparison-normalized-receipt-v1",*[r[k] for k in summary_keys if k!="normalizedSha256"],len(r["groups"])]
    for g in r["groups"]:
        assert set(g)==set(group_keys);ts.extend(g[k] for k in group_keys[:-1]);ts.append(len(g["profiles"]))
        for p in g["profiles"]:
            assert set(p)==set(profile_keys)
            for k in profile_keys:
                v=p[k]
                if k in ("title","mainText","canonical"):
                    ts.extend([None] if v is None else ["PRESENT",v["state"],*([v["hrefSha256"]] if k=="canonical" else [v["codePointCount"],v["sha256"]])])
                else:ts.append(v)
    assert tokens_sha(ts)==r["normalizedSha256"]
now=datetime.now(timezone.utc);start=now-timedelta(hours=2);end=start+timedelta(minutes=10)
target="https://example.com/s3n-public-fixture-"+str(time.time_ns());filename="s3n-synthetic-file-"+str(time.time_ns())+".json"
def measured(text):return {"state":"MEASURED_NONEMPTY" if text else "MEASURED_EMPTY","codePointCount":len(text),"sha256":h(text)}
not_measured={"state":"NOT_MEASURED","codePointCount":None,"sha256":None}
desktop={"profile":"DESKTOP_JS_ON","state":"CAPTURED","capturedAt":iso(start),"finalUrl":target,"httpStatus":200,"userAgentSha256":h("synthetic-desktop-ua"),"documentClientWidthCssPx":1280,"documentScrollWidthCssPx":1280,"title":measured("fixture"),"mainText":measured("synthetic"),"h1Count":1,"canonical":{"state":"SINGLE","hrefSha256":h(target)}}
mobile=dict(desktop,profile="MOBILE_360_JS_ON",capturedAt=iso(end),userAgentSha256=h("synthetic-mobile-ua"),documentClientWidthCssPx=360,documentScrollWidthCssPx=362)
missing={k:None for k in desktop if k not in ("profile","state")};timed_out=dict(missing,profile="MOBILE_390_JS_ON",state="TIMEOUT",capturedAt=iso(end))
off=dict(desktop,profile="DESKTOP_JS_OFF",capturedAt=iso(end),documentClientWidthCssPx=None,documentScrollWidthCssPx=None,title=not_measured,mainText=measured(""),h1Count=0,canonical={"state":"ABSENT","hrefSha256":None})
file={"schema":"browser-comparison-file-v1","capturedStartAt":iso(start),"capturedEndAt":iso(end),"browserFamily":"CHROMIUM","browserVersion":"130.1","runSha256":h(project_name),"releaseSha256":h("release-synthetic"),"locale":"ru-RU","region":"RU","contextSha256":h("context-synthetic"),"groups":[{"targetUrl":target,"mainSelectorSha256":h("selector-synthetic"),"profiles":[desktop,mobile,timed_out,off]}]}
raw=json.dumps(file,separators=(",",":"),ensure_ascii=False).encode("utf-8");raw_sha=hashlib.sha256(raw).hexdigest()
with sync_playwright() as pw:
    path=os.environ.get("ADOPS_CHROMIUM");browser=pw.chromium.launch(**({"executable_path":path} if path else {}),timeout=20000)
    try:
        context=browser.new_context(viewport={"width":1440,"height":900},service_workers="block")
        blocked,uploads,commits,recovery_reads,leaks=[],[],[],[],[];preview_path=commit_path=preview_id=None;viewer=False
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
                assert base64.b64decode(b["fileBase64"],validate=True)==raw;uploads.append(u.path);route.continue_();return
            if req.method=="POST" and u.path==commit_path:
                assert not viewer and req.headers.get("x-workspace-id")==workspace and not u.query and req.headers.get("idempotency-key")
                key=req.headers["idempotency-key"];body=req.post_data_json;assert set(body)=={"previewId","previewHash","confirmExistingReport"} and body["confirmExistingReport"] is True and body["previewId"]==preview_id
                commits.append((key,body))
                if len(commits)==1:
                    response=route.fetch(max_redirects=0);assert response.status==201;route.abort();return
                assert len(commits)==2 and commits[1]==commits[0];route.continue_();return
            if preview_id and u.path==preview_path+"/"+preview_id and req.method=="GET":recovery_reads.append(u.path)
            if req.method!="GET" and u.path not in ("/login","/api/v1/projects"):
                blocked.append("unexpected mutation");route.abort();return
            route.continue_()
        context.route("**/*",local_only);page=context.new_page()
        def guard(text):
            if any(term in text for term in (target,filename,"synthetic-desktop-ua")):leaks.append("raw browser log")
        page.on("console",lambda m:guard(m.text));page.on("pageerror",lambda e:guard(str(e)))
        page.goto(base+"/",wait_until="domcontentloaded");page.get_by_role("link",name="Войти",exact=True).click()
        page.locator("input[name=username]").fill("fixture-owner");page.locator("input[name=password]").fill(os.environ["ADOPS_DEV_PASSWORD"]);page.locator("button[type=submit]").click()
        expect(page.get_by_text("Версия каталога: 2026-12-23-v1",exact=True)).to_be_visible(timeout=20000)
        page.get_by_role("combobox",name="Рабочая область",exact=True).select_option(value=workspace)
        page.get_by_label("Название",exact=True).fill(project_name);page.get_by_label("Адрес сайта",exact=True).fill("https://example.com/")
        page.get_by_role("button",name="Создать проект",exact=True).click();expect(page.get_by_role("heading",name=project_name,exact=True)).to_be_visible(timeout=20000)
        project=page.get_by_role("combobox",name="Проект",exact=True);option=project.locator("option").filter(has_text=re.compile(rf"^{re.escape(project_name)} · версия 1$"));expect(option).to_have_count(1)
        p=option.get_attribute("value");assert p and re.fullmatch(r"[a-f0-9-]{36}",p);project_path="/api/v1/projects/"+p;preview_path=project_path+"/browser-comparison-import-previews";commit_path=project_path+"/browser-comparison-imports"
        def read(endpoint):
            response=page.request.get(base+endpoint,headers={"Accept":"application/json","X-Workspace-Id":workspace},max_redirects=0,timeout=20000);assert response.status==200
            if endpoint.startswith(preview_path) or endpoint.startswith(commit_path):assert "no-store" in response.headers.get("cache-control","") and "etag" not in response.headers
            return response.json()
        cfg=read(project_path)["configVersionId"];assert read(commit_path)=={"items":[],"total":0}
        panel=page.get_by_role("region",name="Существующие браузерные наблюдения",exact=True)
        opener=panel.get_by_role("button",name="Открыть импорт браузерных наблюдений",exact=True);opener.click()
        expect(panel.get_by_text("Импортов браузерных наблюдений пока нет.",exact=True)).to_be_visible(timeout=20000)
        prepare=panel.get_by_role("button",name="Подготовить предпросмотр браузерных наблюдений",exact=True)
        chooser=panel.get_by_label("Выбрать локальный JSON браузерных наблюдений",exact=True);expect(prepare).to_be_disabled()
        chooser.set_input_files({"name":"oversize-synthetic.json","mimeType":"application/json","buffer":b" "*524289});expect(panel.get_by_text("Файл отклонён:",exact=False)).to_be_visible(timeout=20000);expect(prepare).to_be_disabled()
        chooser.set_input_files({"name":"bom-synthetic.json","mimeType":"application/json","buffer":b"\xef\xbb\xbf{}"});expect(panel.get_by_text("Файл отклонён:",exact=False)).to_be_visible(timeout=20000);expect(prepare).to_be_disabled()
        chooser.set_input_files({"name":filename,"mimeType":"application/json","buffer":raw});expect(panel.get_by_text("SHA-256 выбранного файла: "+raw_sha,exact=False)).to_be_visible(timeout=20000);expect(prepare).to_be_disabled()
        for pattern in ("^Подтверждаю существующий отчёт","^Подтверждаю публичные несекретные цели","^Подтверждаю, что новый сбор","^Подтверждаю точность заявленных условий"):
            panel.get_by_role("checkbox",name=re.compile(pattern)).check()
        expect(prepare).to_be_enabled();assert not uploads and not commits
        with page.expect_response(lambda r:r.url==base+preview_path and r.request.method=="POST",timeout=30000) as response:prepare.click()
        assert response.value.status==201;durable=response.value.json();receipt=durable["receipt"];preview_id=durable["previewId"];verify_digests(receipt)
        assert receipt["rawFileSha256"]==raw_sha and receipt["rawFileBytes"]==len(raw) and receipt["expectedOriginSha256"]==h("https://example.com") and receipt["configVersionId"]==cfg
        assert receipt["capturedProfiles"]==3 and receipt["failedProfiles"]==1 and receipt["notCapturedProfiles"]==0 and receipt["pairDesktopMobile360Eligible"]==1 and receipt["pairDesktopMobile390Eligible"]==0 and receipt["pairDesktopJsToggleEligible"]==1 and receipt["mobileWidthMeasuredProfiles"]==1
        assert target not in json.dumps(durable) and filename not in json.dumps(durable)
        pv=panel.get_by_role("region",name="Неизменяемый предпросмотр браузерных наблюдений",exact=True);expect(pv).to_be_visible(timeout=20000)
        expect(pv.get_by_text("Ширина документа (client/scroll CSS px): 360 / 362",exact=True)).to_be_visible();expect(pv.get_by_text("Title: Не измерено. MainText: Измерено: пусто (0 кодовых точек).",exact=True)).to_be_visible()
        submit=panel.get_by_role("button",name="Сохранить импорт браузерных наблюдений",exact=True);expect(submit).to_be_disabled()
        page.evaluate("expires=>{Date.now=()=>Date.parse(expires)+86400000}",durable["expiresAt"])
        panel.get_by_role("checkbox",name=re.compile("^Подтверждаю сохранение именно этого нормализованного отчёта браузерных наблюдений")).check()
        expect(panel.get_by_text("По часам браузера срок предпросмотра мог истечь.",exact=False)).to_be_visible();expect(submit).to_be_enabled();submit.click()
        expect(panel.get_by_text("Исход сохранения не проверен.",exact=False)).to_be_visible(timeout=30000)
        items=read(commit_path);assert items["total"]==1 and "groups" not in items["items"][0]["receipt"];iid=items["items"][0]["importId"]
        full=read(commit_path+"/"+iid);assert full["receipt"]==receipt
        stored=page.evaluate("Object.entries(sessionStorage).filter(([k])=>k.startsWith('adops:browser-comparison-v1:')).map(([,v])=>JSON.parse(v))")
        assert len(stored)==1 and set(stored[0])=={"previewId","previewHash","key"} and stored[0]["previewId"]==preview_id
        for term in (target,filename,raw_sha,receipt["runSha256"],receipt["groups"][0]["pageUrlSha256"]):assert page.evaluate("t=>!JSON.stringify({...sessionStorage,...localStorage}).includes(t)",term)
        def reopen():
            page.reload(wait_until="domcontentloaded");expect(page.get_by_text("Версия каталога: 2026-12-23-v1",exact=True)).to_be_visible(timeout=20000)
            page.get_by_role("combobox",name="Рабочая область",exact=True).select_option(value=workspace);page.get_by_role("combobox",name="Проект",exact=True).select_option(value=p)
            expect(panel).to_be_visible(timeout=20000);opener.click()
        reopen();recover=panel.get_by_role("button",name="Проверить попытку / повторить то же сохранение браузерных наблюдений",exact=True);expect(recover).to_be_visible(timeout=20000)
        with page.expect_response(lambda r:r.url==base+commit_path and r.request.method=="POST",timeout=30000) as replay:recover.click()
        assert replay.value.status==201 and replay.value.json()["importId"]==iid and recovery_reads==[preview_path+"/"+preview_id]
        heading=panel.get_by_role("heading",name="Сохранённый импорт браузерных наблюдений "+iid,exact=True);expect(heading).to_be_visible(timeout=20000)
        reopen();expect(heading).to_have_count(0);panel.get_by_role("button",name=re.compile("^Открыть импорт браузерных наблюдений "+re.escape(iid))).click();expect(heading).to_be_visible(timeout=20000)
        assert target not in panel.inner_text() and filename not in panel.inner_text()
        viewer=True;reopen();expect(panel.get_by_text("Режим чтения: только владелец может загрузить и подтвердить файл.",exact=True)).to_be_visible(timeout=20000);expect(chooser).to_have_count(0);expect(prepare).to_have_count(0)
        expect(heading).to_have_count(0);panel.get_by_role("button",name=re.compile("^Открыть импорт браузерных наблюдений "+re.escape(iid))).click();expect(heading).to_be_visible(timeout=20000)
        assert read(commit_path)==items and len(uploads)==1 and len(commits)==2 and commits[0]==commits[1] and not blocked and not leaks
        print("Browser S3n actual local API source-only import, masked history, F5 exact-key replay, mocked viewer UI read-only PASS; no provider or target navigation.")
    finally:browser.close()
