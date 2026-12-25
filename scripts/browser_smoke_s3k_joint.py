"""Actual local nginx joint GSC CSV upload smoke. Synthetic browser-selected bytes only; no Google calls."""
import os,re,time,hashlib
from datetime import datetime,timedelta
from zoneinfo import ZoneInfo
from urllib.parse import urlparse
from playwright.sync_api import sync_playwright,expect
if os.environ.get("ADOPS_SMOKE")!="fixture" or os.environ.get("ADOPS_GSC_JOINT_UI_SMOKE")!="fixture" or os.environ.get("ADOPS_DEV_USERNAME")!="fixture-owner":
    raise SystemExit("Explicit isolated-fixture opt-in required")
base=os.environ.get("ADOPS_SMOKE_WEB_URL","http://127.0.0.1:13000").rstrip("/")
origin=urlparse(base)
if not (origin.scheme=="http" and origin.hostname=="127.0.0.1" and origin.port and not (origin.path or origin.username or origin.password or origin.query or origin.fragment)):
    raise SystemExit("Loopback development URL only")
workspace_id="d5c0b9d8-4a56-37cd-bc1b-6d0c1306575b"
project_name=f"UI-S3k-synthetic-file-{time.time_ns()}"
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
                assert key==commits[0];route.continue_();return
            if req.method!="GET" and any(x in url.path for x in ("/live-runs","/live-consents","/live-preview","/crawlseo-imports","/canonry-imports","/openseo-imports","/elmo-imports","/stored-import-plans","/stored-import-runs","/gsc-page-import","/gsc-query-import","/gsc-query-page-day-import","/verify")):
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
        preview_path=path+"/gsc-query-page-day-import-previews";commit_path=path+"/gsc-query-page-day-imports"
        def read(endpoint):
            response=page.request.get(base+endpoint,headers={"Accept":"application/json","X-Workspace-Id":workspace_id},max_redirects=0,timeout=20000)
            assert response.status==200,f"Expected successful local GET, got {response.status}"
            return response.json()
        cfg=read(path)["configVersionId"]
        assert read(commit_path)=={"items":[],"total":0}
        panel=page.get_by_role("region",name="GSC — совместный ручной отчёт QUERY × PAGE × DAY",exact=True)
        opener=panel.get_by_role("button",name="Открыть совместный ручной импорт GSC",exact=True);opener.click()
        expect(panel.get_by_text("Совместных ручных импортов GSC пока нет.",exact=True)).to_be_visible(timeout=20000)
        prepare=panel.get_by_role("button",name="Подготовить предпросмотр совместного CSV GSC",exact=True)
        expect(prepare).to_be_disabled()
        file=panel.get_by_label("Выбрать локальный совместный CSV GSC",exact=True)
        file.set_input_files({"name":"oversize-synthetic.csv","mimeType":"text/csv","buffer":b"X"*1048577})
        expect(panel.get_by_text("Файл отклонён:",exact=False)).to_be_visible(timeout=20000)
        expect(prepare).to_be_disabled();assert not uploads and not commits
        today=datetime.now(ZoneInfo("America/Los_Angeles")).date()
        start=(today-timedelta(days=56)).isoformat();end=(today-timedelta(days=1)).isoformat()
        header="date,query,page,country,device,clicks,impressions,ctr,position"
        query1="=synthetic-formula-only";query2="synthetic-joint-query"
        url1="https://example.com/private-synthetic?x=1";url2="https://example.com/private-synthetic?x=2"
        rows=[header,f"{start},{query1},{url1},USA,DESKTOP,0,0,0,0",f"{end},{query2},{url2},USA,DESKTOP,1,10,0.7,4.00000001"]
        data=("\n".join(rows)+"\n").encode("utf-8")
        rawsha=hashlib.sha256(data).hexdigest()
        panel.get_by_role("combobox",name="Тип ресурса GSC",exact=True).select_option("DOMAIN")
        panel.get_by_label("Точный ресурс GSC",exact=True).fill("sc-domain:example.com")
        panel.get_by_label("Начало совместного периода PT",exact=True).fill(start)
        panel.get_by_label("Конец совместного периода PT",exact=True).fill(end)
        panel.get_by_label("Объявленная страна ISO3",exact=True).fill("USA")
        panel.get_by_role("combobox",name="Объявленное устройство",exact=True).select_option("DESKTOP")
        panel.get_by_role("checkbox",name=re.compile(r"^Объявляю выгрузку FINAL")).check()
        panel.get_by_role("checkbox",name=re.compile(r"^Подтверждаю только объявленные фильтры")).check()
        file.set_input_files({"name":"joint-synthetic.csv","mimeType":"text/csv","buffer":data})
        expect(panel.get_by_text("SHA-256 выбранного файла: "+rawsha,exact=False)).to_be_visible(timeout=20000)
        expect(prepare).to_be_disabled();assert not uploads and not commits
        panel.get_by_role("checkbox",name=re.compile(r"^Подтверждаю право на этот конкретный локальный файл")).check()
        expect(prepare).to_be_enabled()
        with page.expect_response(lambda r:r.url==base+preview_path and r.request.method=="POST",timeout=30000) as response:
            prepare.click()
        assert response.value.status==201
        preview_panel=panel.get_by_role("region",name="Неизменяемый предпросмотр совместного GSC",exact=True)
        expect(preview_panel).to_be_visible(timeout=20000)
        expect(preview_panel.get_by_text("OWNER_UPLOADED_UNVERIFIED · источник заявлен владельцем, не подтверждён Google",exact=True)).to_be_visible()
        expect(preview_panel.get_by_text("2 / 1000",exact=True)).to_be_visible()
        expect(preview_panel.get_by_text("Выгружен 0 (явный маркер)",exact=True)).to_have_count(3)
        expect(preview_panel.get_by_text("Выгружен 0 — позиция неизвестна",exact=True)).to_have_count(1)
        expect(preview_panel.get_by_text("согласованность отношения кликов и показов не проверена",exact=False)).to_be_visible()
        for term in (query1,query2,url1,url2):
            expect(preview_panel.get_by_text(term,exact=False)).to_have_count(0)
        expect(file).to_have_value("")
        preview_line=preview_panel.get_by_text(re.compile(r"^ID [a-f0-9-]+; SHA-256")).inner_text()
        pid=re.search(r"^ID ([a-f0-9-]{36});",preview_line).group(1)
        durable=read(preview_path+"/"+pid);receipt=durable["receipt"]
        assert durable["configVersionId"]==cfg and durable["previewHash"]==receipt["normalizedSha256"]
        assert receipt["rawFileSha256"]==rawsha and receipt["rawFileBytes"]==len(data)
        assert receipt["rowCount"]==receipt["retainedRowCount"]==2
        assert receipt["populationCoverageKnown"] is False and receipt["authorizesMetricPass"] is False and receipt["reportedCtrConsistencyVerified"] is False
        assert receipt["rows"][0]["zeroEncoded"]==["CLICKS","IMPRESSIONS","CTR","POSITION"] and receipt["rows"][1]["ctr"]==0.7
        assert receipt["rows"][0]["querySha256"]==hashlib.sha256(query1.encode()).hexdigest()
        assert receipt["rows"][0]["urlSha256"]==hashlib.sha256(url1.encode()).hexdigest()
        assert receipt["rows"][1]["urlSha256"]==hashlib.sha256(url2.encode()).hexdigest()
        assert all(set(row)=={"ordinal","date","querySha256","urlSha256","country","device","clicks","impressions","ctr","position","zeroEncoded"} for row in receipt["rows"])
        commit=panel.get_by_role("button",name="Сохранить совместный ручной импорт GSC",exact=True);expect(commit).to_be_disabled()
        assert len(uploads)==1 and not commits
        panel.get_by_role("checkbox",name=re.compile(r"^Подтверждаю сохранение именно этого нормализованного отчёта")).check()
        commit.click()  # actual DB commit response is deliberately lost by the isolated route
        expect(panel.get_by_text("Исход сохранения не проверен.",exact=False)).to_be_visible(timeout=30000)
        assert len(commits)==1
        history=read(commit_path);assert history["total"]==len(history["items"])==1
        imported=history["items"][0]
        assert imported["previewId"]==pid and imported["configVersionId"]==cfg and imported["status"]=="COMMITTED"
        masked={k:v for k,v in receipt.items() if k!="rows"}
        assert imported["receipt"]==masked
        assert read(commit_path+"/"+imported["importId"])=={**imported,"receipt":receipt}
        page.reload(wait_until="domcontentloaded")
        expect(page.get_by_text("Версия каталога: 2026-12-23-v1",exact=True)).to_be_visible(timeout=20000)
        page.get_by_role("combobox",name="Рабочая область",exact=True).select_option(value=workspace_id)
        project=page.get_by_role("combobox",name="Проект",exact=True);expect(project.locator("option").filter(has_text=re.compile(rf"^{re.escape(project_name)} · версия 1$"))).to_have_count(1)
        project.select_option(value=p)
        expect(panel).to_be_visible(timeout=20000)
        opener.click()
        recover=panel.get_by_role("button",name="Проверить попытку / повторить то же сохранение совместного GSC",exact=True)
        expect(recover).to_be_visible(timeout=20000);expect(prepare).to_be_disabled()
        assert len(uploads)==len(commits)==1
        with page.expect_response(lambda r:r.url==base+commit_path and r.request.method=="POST",timeout=30000) as response:
            recover.click()
        assert response.value.status==201
        expect(panel.get_by_text("Совместный ручной отчёт сохранён как неподтверждённый источник.",exact=True)).to_be_visible(timeout=20000)
        expect(panel.get_by_role("heading",name="Сохранённый совместный импорт GSC "+imported["importId"],exact=True)).to_be_visible(timeout=20000)
        for term in (query1,query2,url1,url2):
            expect(panel.get_by_text(term,exact=False)).to_have_count(0)
        assert read(commit_path)==history and read(path+"/gsc-page-imports")=={"items":[],"total":0} and read(path+"/gsc-query-imports")=={"items":[],"total":0}
        assert len(uploads)==1 and len(commits)==2 and commits[0]==commits[1] and not blocked
        print("Browser S3k actual local nginx upload PASS: synthetic joint rows, redacted receipt, exact F5 same-key replay; no Google request.")
    finally:
        browser.close()
