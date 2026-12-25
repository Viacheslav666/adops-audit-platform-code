"""Actual local nginx Lighthouse native report upload smoke. Synthetic browser-selected bytes only; no Google calls."""
import os,re,time,hashlib,json
from datetime import datetime,timedelta,timezone
from zoneinfo import ZoneInfo
from urllib.parse import urlparse
from playwright.sync_api import sync_playwright,expect
if os.environ.get("ADOPS_SMOKE")!="fixture" or os.environ.get("ADOPS_LIGHTHOUSE_UI_SMOKE")!="fixture" or os.environ.get("ADOPS_DEV_USERNAME")!="fixture-owner":
    raise SystemExit("Explicit isolated-fixture opt-in required")
base=os.environ.get("ADOPS_SMOKE_WEB_URL","http://127.0.0.1:13000").rstrip("/")
origin=urlparse(base)
if not (origin.scheme=="http" and origin.hostname=="127.0.0.1" and origin.port and not (origin.path or origin.username or origin.password or origin.query or origin.fragment)):
    raise SystemExit("Loopback development URL only")
workspace_id="d5c0b9d8-4a56-37cd-bc1b-6d0c1306575b"
project_name=f"UI-S3l-synthetic-file-{time.time_ns()}"
browser_path=os.environ.get("ADOPS_CHROMIUM")
with sync_playwright() as pw:
    browser=pw.chromium.launch(**({"executable_path":browser_path} if browser_path else {}),timeout=20000)
    try:
        context=browser.new_context(viewport={"width":1440,"height":900},service_workers="block")
        blocked,uploads,commits=[],[],[]
        preview_path=commit_path=None
        def local_only(route):
            req=route.request;url=urlparse(req.url)
            if (url.scheme,url.hostname,url.port)!=(origin.scheme,origin.hostname,origin.port):
                blocked.append("external origin");route.abort();return
            if req.method=="POST" and url.path==preview_path:
                # Only record method and scoped header; never dump body or file bytes.
                assert req.headers.get("x-workspace-id")==workspace_id
                uploads.append(url.path);route.continue_();return
            if req.method=="POST" and url.path==commit_path:
                assert req.headers.get("x-workspace-id")==workspace_id and req.headers.get("idempotency-key")
                key=req.headers["idempotency-key"];commits.append(key)
                if len(commits)==1:
                    response=route.fetch(max_redirects=0);assert response.status==201
                    route.abort();return
                assert key==commits[0] if len(commits)==2 else key!=commits[0]
                route.continue_();return
            if req.method!="GET" and any(x in url.path for x in ("/live-runs","/live-consents","/live-preview","/crawlseo-imports","/canonry-imports","/openseo-imports","/elmo-imports","/stored-import-plans","/stored-import-runs","/gsc-page-import","/gsc-query-import","/gsc-query-page-day-import","/lighthouse-report-import","/verify")):
                blocked.append("unexpected mutation");route.abort();return
            route.continue_()
        context.route("**/*",local_only)
        page=context.new_page()
        page.goto(base+"/",wait_until="domcontentloaded")
        page.get_by_role("link",name="Войти",exact=True).click()
        page.locator("input[name=username]").fill("fixture-owner")
        page.locator("input[name=password]").fill(os.environ["ADOPS_DEV_PASSWORD"])
        page.locator("button[type=submit]").click()
        expect(page.get_by_text("Версия каталога: 2026-12-23-v1",exact=True)).to_be_visible(timeout=20000)
        ws=page.get_by_role("combobox",name="Рабочая область",exact=True)
        expect(ws.locator("option").filter(has_text=re.compile(r"— OWNER$"))).to_have_count(1,timeout=20000)
        ws.select_option(value=workspace_id)
        page.get_by_label("Название",exact=True).fill(project_name)
        page.get_by_label("Адрес сайта",exact=True).fill("https://example.com/")
        page.get_by_role("button",name="Создать проект",exact=True).click()
        expect(page.get_by_role("heading",name=project_name,exact=True)).to_be_visible(timeout=20000)
        project=page.get_by_role("combobox",name="Проект",exact=True)
        option=project.locator("option").filter(has_text=re.compile(rf"^{re.escape(project_name)} · версия 1$"))
        expect(option).to_have_count(1)
        p=option.get_attribute("value")
        assert p and re.fullmatch(r"[a-fA-F0-9]{8}(?:-[a-fA-F0-9]{4}){3}-[a-fA-F0-9]{12}",p)
        expect(project).to_have_value(p)
        path="/api/v1/projects/"+p
        preview_path=path+"/lighthouse-report-import-previews";commit_path=path+"/lighthouse-report-imports"
        def read(endpoint):
            response=page.request.get(base+endpoint,headers={"Accept":"application/json","X-Workspace-Id":workspace_id},max_redirects=0,timeout=20000)
            assert response.status==200,f"Expected successful local GET, got {response.status}"
            return response.json()
        cfg=read(path)["configVersionId"]
        assert read(commit_path)=={"items":[],"total":0}
        panel=page.get_by_role("region",name="Lighthouse — ранее сохранённый нативный отчёт",exact=True)
        opener=panel.get_by_role("button",name="Открыть ручной импорт Lighthouse",exact=True);opener.click()
        expect(panel.get_by_text("Ручных импортов Lighthouse пока нет.",exact=True)).to_be_visible(timeout=20000)
        prepare=panel.get_by_role("button",name="Подготовить предпросмотр нативного Lighthouse",exact=True)
        file=panel.get_by_label("Выбрать локальный нативный JSON Lighthouse",exact=True)
        origin_select=panel.get_by_role("combobox",name="Заявленное происхождение Lighthouse",exact=True)
        auth=panel.get_by_role("checkbox",name=re.compile(r"^Подтверждаю, что это уже полученный подлинный"))
        expect(prepare).to_be_disabled();origin_select.select_option("NATIVE_LOCAL")
        file.set_input_files({"name":"oversize-synthetic.json","mimeType":"application/json","buffer":b"X"*4194305})
        expect(panel.get_by_text("Файл отклонён:",exact=False)).to_be_visible(timeout=20000);expect(prepare).to_be_disabled();assert not uploads and not commits
        unsupported=b'{"lighthouseVersion":"13.0.0","gatherMode":"navigation"}'
        file.set_input_files({"name":"unsupported-synthetic.json","mimeType":"application/json","buffer":unsupported})
        expect(panel.get_by_text("SHA-256 выбранного файла: "+hashlib.sha256(unsupported).hexdigest(),exact=False)).to_be_visible(timeout=20000)
        expect(prepare).to_be_disabled();auth.check()
        with page.expect_response(lambda r:r.url==base+preview_path and r.request.method=="POST",timeout=30000) as response:
            prepare.click()
        assert response.value.status==400
        expect(panel.get_by_text("Эта версия отчёта не поддерживается",exact=False)).to_be_visible(timeout=20000)
        assert len(uploads)==1 and not commits and read(commit_path)=={"items":[],"total":0}
        # Synthetic source-shaped fixture only, not a genuine report or a new Lighthouse run.
        target="https://example.com/synthetic-private-page?fixture=1"
        resource="https://cdn.example.com/synthetic-private-resource.js?x=1"
        other_resource="https://example.com/synthetic-zero.js"
        snippet="synthetic-inline-secret-never-render"
        observed=(datetime.now(timezone.utc)-timedelta(days=1)).isoformat(timespec="microseconds").replace("+00:00","Z")
        report={"lighthouseVersion":"12.8.2","gatherMode":"navigation","requestedUrl":target,"mainDocumentUrl":target,
                "finalDisplayedUrl":target,"finalUrl":target,"fetchTime":observed,"runWarnings":[],"runtimeError":None,
                "configSettings":{"formFactor":"mobile","screenEmulation":{"disabled":False,"mobile":True,"width":412,"height":823,"deviceScaleFactor":1.75}},
                "audits":{"unused-javascript":{"id":"unused-javascript","scoreDisplayMode":"metricSavings","score":0.5,
                  "details":{"type":"opportunity","items":[{"url":resource,"totalBytes":10000,"wastedBytes":5000},{"url":other_resource,"totalBytes":100,"wastedBytes":0},
                  {"url":snippet,"totalBytes":100,"wastedBytes":0},{"url":resource,"totalBytes":1000,"wastedBytes":250}]}},
                  "unused-css-rules":{"id":"unused-css-rules","scoreDisplayMode":"metricSavings","score":1,"details":{"type":"opportunity","items":[]}}},
                "categories":{"performance":{"score":0.52}},"fullPageScreenshot":{"screenshot":{"data":snippet}}}
        data=json.dumps(report,separators=(",",":")).encode()
        rawsha=hashlib.sha256(data).hexdigest();h=lambda v:hashlib.sha256(v.encode()).hexdigest()
        file.set_input_files({"name":"scoped-synthetic.json","mimeType":"application/json","buffer":data})
        expect(panel.get_by_text("SHA-256 выбранного файла: "+rawsha,exact=False)).to_be_visible(timeout=20000)
        expect(prepare).to_be_disabled();expect(auth).not_to_be_checked();auth.check()
        with page.expect_response(lambda r:r.url==base+preview_path and r.request.method=="POST",timeout=30000) as response:
            prepare.click()
        assert response.value.status==201
        preview_panel=panel.get_by_role("region",name="Неизменяемый предпросмотр Lighthouse",exact=True)
        expect(preview_panel).to_be_visible(timeout=20000)
        expect(preview_panel.get_by_text("OWNER_UPLOADED_UNVERIFIED · источник заявлен владельцем, не проверен Lighthouse или провайдером",exact=True)).to_be_visible()
        expect(preview_panel.get_by_text("412 × 823 · DPR 1.75 (не измерено независимо)",exact=True)).to_be_visible()
        expect(preview_panel.get_by_text("Измеренный в файле пустой список (0 строк).",exact=False)).to_be_visible()
        expect(preview_panel.get_by_text("Отсутствует категория (MISSING). Количество строк неизвестно, не ноль.",exact=True)).to_be_visible()
        for term in (target,resource,other_resource,snippet):
            expect(preview_panel.get_by_text(term,exact=False)).to_have_count(0)
        expect(file).to_have_value("")
        preview_line=preview_panel.get_by_text(re.compile(r"^ID [a-f0-9-]+; SHA-256")).inner_text()
        pid=re.search(r"^ID ([a-f0-9-]{36});",preview_line).group(1)
        durable=read(preview_path+"/"+pid);receipt=durable["receipt"]
        assert durable["configVersionId"]==cfg and durable["previewHash"]==receipt["normalizedSha256"]
        assert receipt["rawFileSha256"]==rawsha and receipt["rawFileBytes"]==len(data) and receipt["sourceVersion"]=="12.8.2"
        assert receipt["pageUrlSha256"]==h(target) and receipt["populationCoverageKnown"] is False and receipt["authorizesMetricPass"] is False
        assert receipt["configuredViewport"]=={"width":412,"height":823,"dprMilli":1750}
        js,css,image=receipt["audits"]
        assert js=={"auditKind":"JS_UNUSED","state":"MEASURED","reportedItemCount":4,"retainedItemCount":2,"omittedZeroCount":1,"omittedUnsupportedCount":1,"omittedLimitCount":0,
                    "items":[{"ordinal":1,"resourceUrlSha256":h(resource),"totalBytes":10000,"wastedBytes":5000},{"ordinal":4,"resourceUrlSha256":h(resource),"totalBytes":1000,"wastedBytes":250}]}
        assert css=={"auditKind":"CSS_UNUSED","state":"MEASURED","reportedItemCount":0,"retainedItemCount":0,"omittedZeroCount":0,"omittedUnsupportedCount":0,"omittedLimitCount":0,"items":[]}
        assert image=={"auditKind":"IMAGE_RESPONSIVE","state":"MISSING","reportedItemCount":None,"retainedItemCount":None,"omittedZeroCount":None,"omittedUnsupportedCount":None,"omittedLimitCount":None,"items":[]}
        commit=panel.get_by_role("button",name="Сохранить ручной импорт Lighthouse",exact=True);expect(commit).to_be_disabled()
        assert len(uploads)==2 and not commits
        panel.get_by_role("checkbox",name=re.compile(r"^Подтверждаю сохранение именно этого нормализованного отчёта")).check()
        commit.click()  # actual DB commit response is deliberately lost by the isolated route
        expect(panel.get_by_text("Исход сохранения не проверен.",exact=False)).to_be_visible(timeout=30000)
        assert len(commits)==1
        history=read(commit_path);assert history["total"]==len(history["items"])==1
        imported=history["items"][0]
        assert imported["previewId"]==pid and imported["configVersionId"]==cfg and imported["status"]=="COMMITTED"
        masked={**receipt,"audits":[{k:v for k,v in a.items() if k!="items"} for a in receipt["audits"]]}
        assert imported["receipt"]==masked
        assert read(commit_path+"/"+imported["importId"])=={**imported,"receipt":receipt}
        page.reload(wait_until="domcontentloaded")
        expect(page.get_by_text("Версия каталога: 2026-12-23-v1",exact=True)).to_be_visible(timeout=20000)
        page.get_by_role("combobox",name="Рабочая область",exact=True).select_option(value=workspace_id)
        project=page.get_by_role("combobox",name="Проект",exact=True);expect(project.locator("option").filter(has_text=re.compile(rf"^{re.escape(project_name)} · версия 1$"))).to_have_count(1)
        project.select_option(value=p)
        expect(panel).to_be_visible(timeout=20000);opener.click()
        recover=panel.get_by_role("button",name="Проверить попытку / повторить то же сохранение Lighthouse",exact=True)
        expect(recover).to_be_visible(timeout=20000);expect(prepare).to_be_disabled();assert len(uploads)==2 and len(commits)==1
        with page.expect_response(lambda r:r.url==base+commit_path and r.request.method=="POST",timeout=30000) as response:
            recover.click()
        assert response.value.status==201
        expect(panel.get_by_text("Ручной отчёт Lighthouse сохранён как неподтверждённый источник.",exact=True)).to_be_visible(timeout=20000)
        expect(panel.get_by_role("heading",name="Сохранённый ручной импорт Lighthouse "+imported["importId"],exact=True)).to_be_visible(timeout=20000)
        for term in (target,resource,other_resource,snippet):
            expect(panel.get_by_text(term,exact=False)).to_have_count(0)
        assert read(commit_path)==history and read(path+"/stored-import-runs")=={"items":[],"total":0}
        assert len(uploads)==2 and len(commits)==2 and commits[0]==commits[1] and not blocked
        # A distinct preview and key for this same raw file must not create another import.
        origin_select.select_option("NATIVE_LOCAL")
        file.set_input_files({"name":"duplicate-synthetic.json","mimeType":"application/json","buffer":data})
        expect(panel.get_by_text("SHA-256 выбранного файла: "+rawsha,exact=False)).to_be_visible(timeout=20000)
        expect(auth).not_to_be_checked();auth.check()
        with page.expect_response(lambda r:r.url==base+preview_path and r.request.method=="POST",timeout=30000) as response:
            prepare.click()
        assert response.value.status==201
        expect(preview_panel).to_be_visible(timeout=20000)
        expect(commit).to_be_disabled()
        panel.get_by_role("checkbox",name=re.compile(r"^Подтверждаю сохранение именно этого нормализованного отчёта")).check()
        with page.expect_response(lambda r:r.url==base+commit_path and r.request.method=="POST",timeout=30000) as response:
            commit.click()
        assert response.value.status==409 and response.value.json().get("code")=="LIGHTHOUSE_FILE_ALREADY_IMPORTED"
        expect(panel.get_by_text("Этот файл уже был сохранён для текущей конфигурации.",exact=False)).to_be_visible(timeout=20000)
        expect(recover).to_have_count(0);assert read(commit_path)==history
        assert len(uploads)==3 and len(commits)==3 and commits[0]==commits[1] and commits[2]!=commits[0] and not blocked
        print("Browser S3l actual local nginx upload PASS: synthetic native version gate, masked receipt, exact F5 same-key replay; no new run or provider request.")
    finally:
        browser.close()
