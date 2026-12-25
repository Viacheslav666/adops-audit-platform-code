"""Actual local nginx Lighthouse upload, V8 plan, launch/replay and history. Synthetic bytes only; no provider calls."""
import os,re,time,hashlib,json
from datetime import datetime,timedelta,timezone
from urllib.parse import urlparse
from playwright.sync_api import sync_playwright,expect
if os.environ.get("ADOPS_SMOKE")!="fixture" or os.environ.get("ADOPS_LIGHTHOUSE_STORED_EVAL_UI_SMOKE")!="fixture" or os.environ.get("ADOPS_DEV_USERNAME")!="fixture-owner":
    raise SystemExit("Explicit isolated-fixture opt-in required")
base=os.environ.get("ADOPS_SMOKE_WEB_URL","http://127.0.0.1:13000").rstrip("/")
origin=urlparse(base)
if not (origin.scheme=="http" and origin.hostname=="127.0.0.1" and origin.port and not(origin.path or origin.username or origin.password or origin.query or origin.fragment)):
    raise SystemExit("Loopback development URL only")
workspace_id="d5c0b9d8-4a56-37cd-bc1b-6d0c1306575b"
project_name=f"UI-S6j-synthetic-file-{time.time_ns()}"
browser_path=os.environ.get("ADOPS_CHROMIUM")
with sync_playwright() as pw:
    browser=pw.chromium.launch(**({"executable_path":browser_path} if browser_path else {}),timeout=20000)
    try:
        context=browser.new_context(viewport={"width":1440,"height":900},service_workers="block")
        blocked,mutations,run_keys=[],[],[]
        preview_path=commit_path=plan_path=run_path=None
        def local_only(route):
            req=route.request;url=urlparse(req.url)
            if (url.scheme,url.hostname,url.port)!=(origin.scheme,origin.hostname,origin.port):
                blocked.append("external origin");route.abort();return
            if req.method=="POST" and url.path in (preview_path,commit_path,plan_path,run_path):
                assert req.headers.get("x-workspace-id")==workspace_id
                if url.path in (commit_path,run_path):assert req.headers.get("idempotency-key")
                mutations.append(url.path)
                if url.path==run_path:
                    run_keys.append(req.headers["idempotency-key"])
                    if len(run_keys)==1:
                        # Commit once and deliberately lose only the local response; no log/body dump.
                        response=route.fetch(max_redirects=0);assert response.status==201
                        route.abort();return
                    assert len(run_keys)==2 and run_keys[1]==run_keys[0]
                route.continue_();return
            if req.method!="GET" and any(x in url.path for x in ("/live-runs","/live-consents","/live-preview","/crawlseo-imports","/canonry-imports","/openseo-imports","/elmo-imports","/stored-import-plans","/stored-import-runs","/gsc-page-import","/gsc-query-import","/gsc-query-page-day-import","/lighthouse-report-import","/verify")):
                blocked.append("unexpected mutation");route.abort();return
            route.continue_()
        context.route("**/*",local_only);page=context.new_page()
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
        expect(option).to_have_count(1);p=option.get_attribute("value")
        assert p and re.fullmatch(r"[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}",p)
        expect(project).to_have_value(p)
        path="/api/v1/projects/"+p
        preview_path=path+"/lighthouse-report-import-previews";commit_path=path+"/lighthouse-report-imports";plan_path=path+"/stored-import-plans";run_path=path+"/stored-import-runs"
        def read(endpoint):
            response=page.request.get(base+endpoint,headers={"Accept":"application/json","X-Workspace-Id":workspace_id},max_redirects=0,timeout=20000)
            assert response.status==200,f"Expected successful local GET, got {response.status}"
            return response.json()
        cfg=read(path)["configVersionId"];assert read(commit_path)=={"items":[],"total":0} and read(run_path)=={"items":[],"total":0}
        panel=page.get_by_role("region",name="Lighthouse — ранее сохранённый нативный отчёт",exact=True)
        panel.get_by_role("button",name="Открыть ручной импорт Lighthouse",exact=True).click()
        expect(panel.get_by_text("Ручных импортов Lighthouse пока нет.",exact=True)).to_be_visible(timeout=20000)
        target="https://example.com/synthetic-lighthouse-stored-page?fixture=1"
        resource="https://cdn.example.com/synthetic-lighthouse-script.js?x=1"
        image="https://cdn.example.com/synthetic-lighthouse-image.png"
        zero="https://example.com/synthetic-lighthouse-zero"
        snippet="synthetic-inline-never-render"
        observed=(datetime.now(timezone.utc)-timedelta(days=1)).isoformat(timespec="microseconds").replace("+00:00","Z")
        report={"lighthouseVersion":"12.8.2","gatherMode":"navigation","requestedUrl":target,"mainDocumentUrl":target,"finalDisplayedUrl":target,"finalUrl":target,
                "fetchTime":observed,"runWarnings":[],"runtimeError":None,
                "configSettings":{"formFactor":"mobile","screenEmulation":{"disabled":False,"mobile":True,"width":412,"height":823,"deviceScaleFactor":1.75}},
                "audits":{"unused-javascript":{"id":"unused-javascript","scoreDisplayMode":"metricSavings","score":0.5,
                  "details":{"type":"opportunity","items":[{"url":resource,"totalBytes":10000,"wastedBytes":5000},{"url":zero,"totalBytes":100,"wastedBytes":0},
                  {"url":snippet,"totalBytes":100,"wastedBytes":0},{"url":resource,"totalBytes":1000,"wastedBytes":250}]}},
                  "unused-css-rules":{"id":"unused-css-rules","scoreDisplayMode":"metricSavings","score":1,"details":{"type":"opportunity","items":[]}},
                  "uses-responsive-images":{"id":"uses-responsive-images","scoreDisplayMode":"metricSavings","score":0.5,"details":{"type":"opportunity","items":[
                  {"url":zero,"totalBytes":100,"wastedBytes":0},{"url":image,"totalBytes":900,"wastedBytes":300}]}}},
                "categories":{"performance":{"score":0.52}},"fullPageScreenshot":{"screenshot":{"data":snippet}}}
        data=json.dumps(report,separators=(",",":")).encode()
        h=lambda v:hashlib.sha256(v.encode()).hexdigest()
        panel.get_by_role("combobox",name="Заявленное происхождение Lighthouse",exact=True).select_option("NATIVE_LOCAL")
        panel.get_by_label("Выбрать локальный нативный JSON Lighthouse",exact=True).set_input_files({"name":"stored-eval-synthetic.json","mimeType":"application/json","buffer":data})
        expect(panel.get_by_text("SHA-256 выбранного файла: "+hashlib.sha256(data).hexdigest(),exact=False)).to_be_visible(timeout=20000)
        prepare=panel.get_by_role("button",name="Подготовить предпросмотр нативного Lighthouse",exact=True);expect(prepare).to_be_disabled()
        panel.get_by_role("checkbox",name=re.compile(r"^Подтверждаю, что это уже полученный подлинный")).check()
        with page.expect_response(lambda r:r.url==base+preview_path and r.request.method=="POST",timeout=30000) as response:
            prepare.click()
        assert response.value.status==201
        preview=panel.get_by_role("region",name="Неизменяемый предпросмотр Lighthouse",exact=True);expect(preview).to_be_visible(timeout=20000)
        commit=panel.get_by_role("button",name="Сохранить ручной импорт Lighthouse",exact=True);expect(commit).to_be_disabled()
        panel.get_by_role("checkbox",name=re.compile(r"^Подтверждаю сохранение именно этого нормализованного отчёта")).check()
        with page.expect_response(lambda r:r.url==base+commit_path and r.request.method=="POST",timeout=30000) as response:
            commit.click()
        assert response.value.status==201
        expect(panel.get_by_text("Ручной отчёт Lighthouse сохранён как неподтверждённый источник.",exact=True)).to_be_visible(timeout=20000)
        imported=response.value.json();iid=imported["importId"];detail=read(commit_path+"/"+iid);receipt=detail["receipt"]
        assert detail["status"]=="COMMITTED" and receipt["normalizedSha256"]==detail["previewHash"] and receipt["pageUrlSha256"]==h(target)
        assert [x["state"] for x in receipt["audits"]]==["MEASURED","MEASURED","MEASURED"]
        assert [a["retainedItemCount"] for a in receipt["audits"]]==[2,0,1] and [i["ordinal"] for i in receipt["audits"][0]["items"]]==[1,4] and receipt["audits"][2]["items"][0]["ordinal"]==2
        assert read(run_path)=={"items":[],"total":0}
        stored=page.get_by_role("region",name="Локальная оценка сохранённых импортов",exact=True)
        opener=stored.get_by_role("button",name="Открыть локальную оценку",exact=True);opener.click()
        chooser=stored.get_by_role("combobox",name="Подтверждённый импорт Lighthouse",exact=True)
        expect(chooser).to_have_count(0)
        stored.get_by_role("button",name="Добавить 4 правила сохранённого Lighthouse",exact=True).click()
        expect(chooser).to_have_value("")
        plan_button=stored.get_by_role("button",name="Подготовить неизменяемый локальный план",exact=True);expect(plan_button).to_be_disabled()
        chooser.select_option(value=iid)
        expect(stored.get_by_text("Закрепляемый импорт Lighthouse проверен:",exact=False)).to_be_visible(timeout=20000)
        selected_meta=stored.get_by_label("Метаданные выбранного Lighthouse",exact=True)
        expect(selected_meta.get_by_text("Доступность диагностик в одном отчёте: 3/3 (не охват сайта).",exact=True)).to_be_visible()
        expect(selected_meta.get_by_text(h(target),exact=False)).to_be_visible()
        assert mutations==[preview_path,commit_path]
        with page.expect_response(lambda r:r.url==base+plan_path and r.request.method=="POST",timeout=30000) as response:
            plan_button.click()
        assert response.value.status==201
        frozen=response.value.json();plan_panel=stored.get_by_role("region",name="Неизменяемый локальный план",exact=True);expect(plan_panel.get_by_text("stored-import-evaluator-v8",exact=True)).to_be_visible(timeout=20000)
        expect(plan_panel.get_by_text("4 / 4 / 0",exact=True)).to_be_visible()
        expected_ids={"M-13","M-14","M-17","S-04"}
        assert set(frozen["ruleIds"])==set(frozen["supportedRuleIds"])==expected_ids and frozen["unsupportedRuleIds"]==[] and "graphPolicies" not in frozen and "jointPolicies" not in frozen and "lighthousePolicies" not in frozen
        assert len(frozen["sources"])==1
        source=frozen["sources"][0]
        assert set(source)=={"source","importId","configVersionId","sourceVersion","normalizerRevision","bindingRevision","normalizedSha256","importedAt","observationAt","ageBasis","freshness","sourceTrust","expectedDomain","declaredOrigin","pageUrlSha256","rawFileSha256","rawFileBytes","formFactor","configuredViewport","lighthouseAudits","populationCoverageKnown","authorizesMetricPass"}
        assert source["source"]=="LIGHTHOUSE_REPORT" and source["importId"]==iid and source["configVersionId"]==cfg and source["normalizedSha256"]==receipt["normalizedSha256"] and source["freshness"]=="FRESH" and source["ageBasis"]=="OWNER_DECLARED_LIGHTHOUSE_FETCH_TIME" and source["sourceTrust"]=="OWNER_UPLOADED_UNVERIFIED"
        assert source["lighthouseAudits"]==[{k:v for k,v in a.items() if k!="items"} for a in receipt["audits"]]
        launch=stored.get_by_role("button",name="Выполнить локальную оценку сохранённых импортов",exact=True);expect(launch).to_be_disabled()
        stored.get_by_role("checkbox",name=re.compile(r"^Подтверждаю локальную оценку")).check()
        launch.click()  # deliberately lost response after verified local commit
        expect(stored.get_by_text("Исход регистрации требует проверки.",exact=False)).to_be_visible(timeout=30000)
        first=read(run_path);assert first["total"]==len(first["items"])==1 and len(run_keys)==1
        run=first["items"][0];assert run["evaluatorRevision"]=="stored-import-evaluator-v8" and run["coverage"]=={"numerator":0,"denominator":4,"value":0} and run["quality"] is None and run["informative"]==0 and run["selected"]==4
        rp=run_path+"/"+run["runId"]
        rules={x["ruleId"]:x for x in read(rp+"/rules")["items"]};ev=read(rp+"/evidence")["items"];byid={x["evidenceId"]:x for x in ev}
        assert len(ev)==6 and set(rules)==expected_ids
        assert all(r["status"]=="COMPLETED" and r["complete"] is False and r["authorizesMetricPass"] is False and r["omittedEvidenceCount"]==0 and "witnessGroups" not in r and "jointWitnessGroups" not in r for r in rules.values())
        assert {k:(r["verdict"],r["matchedEvidenceCount"]) for k,r in rules.items()}=={"M-13":("PARTIAL",2),"M-14":("NO_DATA",0),"M-17":("PARTIAL",1),"S-04":("PARTIAL",3)}
        assert rules["M-14"]["reasonCodes"]==["NO_RETAINED_LIGHTHOUSE_RESOURCE"] and not rules["M-14"]["evidenceIds"]
        assert [byid[x]["ordinal"] for x in rules["M-13"]["evidenceIds"]]==[1,4] and [byid[x]["ordinal"] for x in rules["M-17"]["evidenceIds"]]==[1002] and [byid[x]["ordinal"] for x in rules["S-04"]["evidenceIds"]]==[1,2,3]
        common={"evidenceId","source","importId","normalizedSha256","kind","ordinal","sourceTrust"}
        for row in ev:
            assert row["source"]=="LIGHTHOUSE_REPORT" and row["importId"]==iid and row["normalizedSha256"]==source["normalizedSha256"] and row["sourceTrust"]=="OWNER_UPLOADED_UNVERIFIED"
            if row["kind"]=="LIGHTHOUSE_RESOURCE":
                assert set(row)==common|{"lighthouseResource"}
                a=receipt["audits"][(row["ordinal"]-1)//500];original=next(x for x in a["items"] if x["ordinal"]==(row["ordinal"]-1)%500+1)
                assert row["lighthouseResource"]=={"auditKind":a["auditKind"],**original}
            else:
                assert row["kind"]=="LIGHTHOUSE_AUDIT" and set(row)==common|{"lighthouseAudit"}
                assert row["lighthouseAudit"]==source["lighthouseAudits"][row["ordinal"]-1]
        def reopen_stored():
            page.reload(wait_until="domcontentloaded")
            expect(page.get_by_text("Версия каталога: 2026-12-23-v1",exact=True)).to_be_visible(timeout=20000)
            page.get_by_role("combobox",name="Рабочая область",exact=True).select_option(value=workspace_id)
            project=page.get_by_role("combobox",name="Проект",exact=True)
            expect(project.locator("option").filter(has_text=re.compile(rf"^{re.escape(project_name)} · версия 1$"))).to_have_count(1)
            project.select_option(value=p)
            expect(stored).to_be_visible(timeout=20000);opener.click()
        reopen_stored()
        recover=stored.get_by_role("button",name="Проверить попытку / повторить тот же локальный запуск",exact=True)
        expect(recover).to_be_visible(timeout=20000)
        with page.expect_response(lambda r:r.url==base+run_path and r.request.method=="POST",timeout=30000) as response:
            recover.click()
        assert response.value.status==201 and response.value.json()["runId"]==run["runId"]
        results=stored.get_by_role("region",name="Результаты локальной оценки",exact=True)
        expect(results.get_by_text("Завершено частично (COMPLETED_PARTIAL)",exact=True)).to_be_visible(timeout=20000)
        expect(results.get_by_text("0/4 · 0%",exact=True)).to_be_visible()
        expect(results.get_by_text("IMAGE_RESPONSIVE · Оригинальная позиция в отчёте №2.",exact=True)).to_be_visible()
        expect(results.get_by_text("Заявленные totalBytes: 900 байт; оценка wastedBytes: 300 байт. Не фактический сетевой объём или гарантированная экономия.",exact=True)).to_be_visible()
        expect(results.get_by_text("№1002",exact=False)).to_have_count(0)
        expect(results.get_by_text("Доказательства (6)",exact=True)).to_be_visible()
        for term in (target,resource,image,zero,snippet):
            expect(stored.get_by_text(term,exact=False)).to_have_count(0)
        reopen_stored()
        prior=stored.get_by_role("button",name=re.compile(re.escape(run["runId"])+"$"));expect(prior).to_be_visible(timeout=20000);prior.click()
        expect(results.get_by_text("Завершено частично (COMPLETED_PARTIAL)",exact=True)).to_be_visible(timeout=20000)
        expect(results.get_by_text("IMAGE_RESPONSIVE · Оригинальная позиция в отчёте №2.",exact=True)).to_be_visible()
        assert read(run_path)==first and mutations==[preview_path,commit_path,plan_path,run_path,run_path] and len(run_keys)==2 and run_keys[0]==run_keys[1] and not blocked
        print("Browser S6j actual local Lighthouse upload + V8 positive resource/availability evidence + F5 exact-key replay/history PASS; no provider calls.")
    finally:
        browser.close()
