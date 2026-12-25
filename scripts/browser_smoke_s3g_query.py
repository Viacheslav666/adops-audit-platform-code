"""Actual local nginx GSC manual CSV upload smoke. Synthetic browser-selected bytes only; no Google calls."""
import os,re,time,hashlib
from datetime import datetime,timedelta
from zoneinfo import ZoneInfo
from urllib.parse import urlparse
from playwright.sync_api import sync_playwright,expect
if os.environ.get("ADOPS_SMOKE")!="fixture" or os.environ.get("ADOPS_DEV_USERNAME")!="fixture-owner":
    raise SystemExit("Explicit isolated-fixture opt-in required")
base=os.environ.get("ADOPS_SMOKE_WEB_URL","http://127.0.0.1:13000").rstrip("/")
origin=urlparse(base)
if not (origin.scheme=="http" and origin.hostname=="127.0.0.1" and origin.port and not (origin.path or origin.username or origin.password or origin.query or origin.fragment)):
    raise SystemExit("Loopback development URL only")
workspace_id="d5c0b9d8-4a56-37cd-bc1b-6d0c1306575b"
project_name=f"UI-S3g-synthetic-file-{time.time_ns()}"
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
                commits.append(url.path);route.continue_();return
            if req.method!="GET" and any(x in url.path for x in ("/live-runs","/live-consents","/live-preview","/crawlseo-imports","/canonry-imports","/openseo-imports","/elmo-imports","/stored-import-plans","/stored-import-runs","/gsc-page-import","/gsc-query-import","/verify")):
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
        preview_path=path+"/gsc-query-import-previews";commit_path=path+"/gsc-query-imports"
        def read(endpoint):
            response=page.request.get(base+endpoint,headers={"Accept":"application/json","X-Workspace-Id":workspace_id},max_redirects=0,timeout=20000)
            assert response.status==200,f"Expected successful local GET, got {response.status}"
            return response.json()
        cfg=read(path)["configVersionId"]
        assert read(commit_path)=={"items":[],"total":0}
        panel=page.get_by_role("region",name="GSC — ручная загрузка отчёта QUERY",exact=True)
        panel.get_by_role("button",name="Открыть ручной импорт QUERY GSC",exact=True).click()
        expect(panel.get_by_text("Ручных импортов QUERY GSC пока нет.",exact=True)).to_be_visible(timeout=20000)
        prepare=panel.get_by_role("button",name="Подготовить предпросмотр CSV QUERY GSC",exact=True)
        expect(prepare).to_be_disabled()
        file=panel.get_by_label("Выбрать локальный CSV отчёта QUERY GSC",exact=True)
        file.set_input_files({"name":"oversize-synthetic.csv","mimeType":"text/csv","buffer":b"X"*1048577})
        expect(panel.get_by_role("alert").filter(has_text="не соответствует контракту")).to_be_visible(timeout=20000)
        expect(prepare).to_be_disabled()
        assert not uploads and not commits
        # Two synthetic query rows. No real search queries, no raw text displayed.
        rows=["Query,Clicks,Impressions,CTR,Position","synthetic-query-zero,0,0,0%,-","synthetic-query-candidate,1,10,10%,4"]
        data=("\n".join(rows)+"\n").encode("utf-8")
        rawsha=hashlib.sha256(data).hexdigest()
        today=datetime.now(ZoneInfo("America/Los_Angeles")).date()
        start=(today-timedelta(days=7)).isoformat();end=(today-timedelta(days=1)).isoformat()
        panel.get_by_label("Ресурс GSC (точная URL-prefix или sc-domain)",exact=True).fill("https://example.com/")
        panel.get_by_label("Начало периода PT",exact=True).fill(start)
        panel.get_by_label("Конец периода PT",exact=True).fill(end)
        panel.get_by_role("checkbox",name=re.compile(r"^Подтверждаю, что отчёт содержит только")).check()
        file.set_input_files({"name":"synthetic-large.csv","mimeType":"text/csv","buffer":data})
        expect(panel.get_by_text("SHA-256 выбранного файла: "+rawsha,exact=False)).to_be_visible(timeout=20000)
        for label,index in (("Запрос (текст не отображается)",0),("Клики",1),("Показы",2),("CTR",3),("Позиция",4)):
            panel.get_by_role("combobox",name="Столбец: "+label,exact=True).select_option(value=str(index))
        expect(prepare).to_be_enabled()
        with page.expect_response(lambda r:r.url==base+preview_path and r.request.method=="POST",timeout=30000) as response:
            prepare.click()
        assert response.value.status==201,"Actual GSC QUERY upload must pass nginx and bounded server parser"
        preview_panel=panel.get_by_role("region",name="Предпросмотр импорта QUERY GSC",exact=True)
        expect(preview_panel).to_be_visible(timeout=20000)
        expect(preview_panel.get_by_text("OWNER_UPLOADED_UNVERIFIED · загружено владельцем, источник не подтверждён Google",exact=True)).to_be_visible()
        expect(preview_panel.get_by_text("2 / 1000",exact=True)).to_be_visible()
        expect(preview_panel.get_by_text("Нет данных (выгружено 0, неоднозначно)",exact=True)).to_have_count(3)
        expect(preview_panel.get_by_text("Даже менее 1000 строк не доказывают полный охват.",exact=False)).to_be_visible()
        expect(preview_panel.get_by_text("synthetic-query-zero",exact=False)).to_have_count(0)
        expect(file).to_have_value("")
        preview_line=preview_panel.get_by_text(re.compile(r"^ID [a-f0-9-]+; SHA-256 плана")).inner_text()
        pid=re.search(r"^ID ([a-f0-9-]{36});",preview_line).group(1)
        durable=read(preview_path+"/"+pid)
        assert durable["configVersionId"]==cfg and durable["result"]["rawFileSha256"]==rawsha and durable["result"]["rawFileBytes"]==len(data)
        assert durable["result"]["rowCount"]==2 and durable["result"]["populationCoverageKnown"] is False and durable["result"]["authorizesMetricPass"] is False
        assert durable["result"]["rows"][0]["zeroEncoded"]==["CLICKS","IMPRESSIONS","CTR"]
        assert durable["result"]["rows"][0]["clicks"] is None and durable["result"]["rows"][0]["impressions"] is None
        assert durable["result"]["rows"][0]["querySha256"]==hashlib.sha256(rows[1].split(",")[0].encode("utf-8")).hexdigest()
        assert durable['result']['attribution']=='PROPERTY_LEVEL_ONLY' and durable['result']['rows'][0]['n07Candidate'] is False and durable['result']['rows'][1]['n07Candidate'] is True
        assert all(set(row)=={"ordinal","querySha256","clicks","impressions","ctr","position","n07Candidate","zeroEncoded"} for row in durable["result"]["rows"])
        commit=panel.get_by_role("button",name="Сохранить ручной импорт QUERY GSC",exact=True)
        expect(commit).to_be_disabled()
        panel.get_by_role("checkbox",name=re.compile(r"^Подтверждаю ручную загрузку")).check()
        with page.expect_response(lambda r:r.url==base+commit_path and r.request.method=="POST",timeout=30000) as response:
            commit.click()
        assert response.value.status==201
        expect(panel.get_by_text("Ручной отчёт сохранён как неподтверждённый источник.",exact=True)).to_be_visible(timeout=20000)
        history=read(commit_path);assert history["total"]==len(history["items"])==1
        imported=history["items"][0]
        assert imported["previewId"]==pid and imported["configVersionId"]==cfg and imported["status"]=="COMPLETED" and imported["result"]==durable["result"]
        assert read(commit_path+"/"+imported["importId"])==imported
        expect(panel.get_by_role("heading",name="Сохранённый ручной импорт QUERY "+imported["importId"],exact=True)).to_be_visible(timeout=20000)
        assert read(path+"/gsc-page-imports")=={"items":[],"total":0}
        expect(panel.get_by_text("synthetic-query-candidate",exact=False)).to_have_count(0)
        assert len(uploads)==len(commits)==1 and not blocked
        print("Browser S3g actual local nginx upload: PASS (synthetic QUERY, property-level only, exact candidate and zero ambiguity, distinct PAGE history, explicit preview/confirm; no Google request)")
    finally:
        browser.close()

