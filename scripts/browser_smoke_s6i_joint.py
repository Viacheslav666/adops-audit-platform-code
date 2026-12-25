"""Actual local nginx joint GSC CSV and stored evaluator smoke. Synthetic browser-selected bytes only; no Google calls."""
import os,re,time,hashlib
from datetime import datetime,timedelta
from zoneinfo import ZoneInfo
from urllib.parse import urlparse
from playwright.sync_api import sync_playwright,expect
if os.environ.get("ADOPS_SMOKE")!="fixture" or os.environ.get("ADOPS_JOINT_EVAL_UI_SMOKE")!="fixture" or os.environ.get("ADOPS_DEV_USERNAME")!="fixture-owner":
    raise SystemExit("Explicit isolated-fixture opt-in required")
base=os.environ.get("ADOPS_SMOKE_WEB_URL","http://127.0.0.1:13000").rstrip("/")
origin=urlparse(base)
if not (origin.scheme=="http" and origin.hostname=="127.0.0.1" and origin.port and not (origin.path or origin.username or origin.password or origin.query or origin.fragment)):
    raise SystemExit("Loopback development URL only")
workspace_id="d5c0b9d8-4a56-37cd-bc1b-6d0c1306575b"
project_name=f"UI-S6i-synthetic-file-{time.time_ns()}"
browser_path=os.environ.get("ADOPS_CHROMIUM")
with sync_playwright() as pw:
    browser=pw.chromium.launch(**({"executable_path":browser_path} if browser_path else {}),timeout=20000)
    try:
        context=browser.new_context(viewport={"width":1440,"height":900},service_workers="block")
        blocked,mutations=[],[]
        preview_path=commit_path=plan_path=run_path=None
        def local_only(route):
            req=route.request;url=urlparse(req.url)
            if (url.scheme,url.hostname,url.port)!=(origin.scheme,origin.hostname,origin.port):
                blocked.append("external origin");route.abort();return
            if req.method=="POST" and url.path in (preview_path,commit_path,plan_path,run_path):
                assert req.headers.get("x-workspace-id")==workspace_id
                if url.path in (commit_path,run_path):assert req.headers.get("idempotency-key")
                mutations.append(url.path);route.continue_();return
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
        preview_path=path+"/gsc-query-page-day-import-previews";commit_path=path+"/gsc-query-page-day-imports";plan_path=path+"/stored-import-plans";run_path=path+"/stored-import-runs"
        def read(endpoint):
            response=page.request.get(base+endpoint,headers={"Accept":"application/json","X-Workspace-Id":workspace_id},max_redirects=0,timeout=20000)
            assert response.status==200,f"Expected successful local GET, got {response.status}"
            return response.json()
        cfg=read(path)["configVersionId"]
        assert read(commit_path)=={"items":[],"total":0}
        panel=page.get_by_role("region",name="GSC — совместный ручной отчёт QUERY × PAGE × DAY",exact=True)
        panel.get_by_role("button",name="Открыть совместный ручной импорт GSC",exact=True).click()
        expect(panel.get_by_text("Совместных ручных импортов GSC пока нет.",exact=True)).to_be_visible(timeout=20000)
        today=datetime.now(ZoneInfo("America/Los_Angeles")).date();first=today-timedelta(days=56)
        start=first.isoformat();end=(today-timedelta(days=1)).isoformat()
        header="date,query,page,country,device,clicks,impressions,ctr,position"
        q="synthetic-joint-query-positive";other="=synthetic-formula-inventory-only"
        ua="https://example.com/synthetic-a";ub="https://example.com/synthetic-b";uc="https://example.com/synthetic-c"
        rows=[header]
        for k in (0,1,2):
            rows.append(f"{(first+timedelta(days=k*7)).isoformat()},{q},{ua},USA,DESKTOP,1,10,0.2,4")
            rows.append(f"{(first+timedelta(days=k*7+1)).isoformat()},{q},{ub},USA,DESKTOP,1,20,0.1,5")
        rows.append(f"{start},{other},{uc},USA,DESKTOP,0,0,0,0")
        data=("\n".join(rows)+"\n").encode()
        h=lambda v:hashlib.sha256(v.encode()).hexdigest()
        panel.get_by_role("combobox",name="Тип ресурса GSC",exact=True).select_option("DOMAIN")
        panel.get_by_label("Точный ресурс GSC",exact=True).fill("sc-domain:example.com")
        panel.get_by_label("Начало совместного периода PT",exact=True).fill(start)
        panel.get_by_label("Конец совместного периода PT",exact=True).fill(end)
        panel.get_by_label("Объявленная страна ISO3",exact=True).fill("USA")
        panel.get_by_role("combobox",name="Объявленное устройство",exact=True).select_option("DESKTOP")
        panel.get_by_role("checkbox",name=re.compile(r"^Объявляю выгрузку FINAL")).check()
        panel.get_by_role("checkbox",name=re.compile(r"^Подтверждаю только объявленные фильтры")).check()
        panel.get_by_label("Выбрать локальный совместный CSV GSC",exact=True).set_input_files({"name":"joint-synthetic.csv","mimeType":"text/csv","buffer":data})
        expect(panel.get_by_text("SHA-256 выбранного файла: "+hashlib.sha256(data).hexdigest(),exact=False)).to_be_visible(timeout=20000)
        prepare=panel.get_by_role("button",name="Подготовить предпросмотр совместного CSV GSC",exact=True);expect(prepare).to_be_disabled()
        panel.get_by_role("checkbox",name=re.compile(r"^Подтверждаю право на этот конкретный локальный файл")).check()
        with page.expect_response(lambda r:r.url==base+preview_path and r.request.method=="POST",timeout=30000) as response:
            prepare.click()
        assert response.value.status==201
        preview=panel.get_by_role("region",name="Неизменяемый предпросмотр совместного GSC",exact=True);expect(preview).to_be_visible(timeout=20000)
        expect(preview.get_by_text("7 / 1000",exact=True)).to_be_visible()
        confirm=panel.get_by_role("button",name="Сохранить совместный ручной импорт GSC",exact=True);expect(confirm).to_be_disabled()
        panel.get_by_role("checkbox",name=re.compile(r"^Подтверждаю сохранение именно этого нормализованного отчёта")).check()
        with page.expect_response(lambda r:r.url==base+commit_path and r.request.method=="POST",timeout=30000) as response:
            confirm.click()
        assert response.value.status==201
        expect(panel.get_by_text("Совместный ручной отчёт сохранён как неподтверждённый источник.",exact=True)).to_be_visible(timeout=20000)
        history=read(commit_path);assert history["total"]==1
        imported=history["items"][0];iid=imported["importId"];detail=read(commit_path+"/"+iid);receipt=detail["receipt"]
        assert detail["status"]=="COMMITTED" and receipt["normalizedSha256"]==detail["previewHash"] and receipt["rowCount"]==7
        assert read(run_path)=={"items":[],"total":0}
        stored=page.get_by_role("region",name="Локальная оценка сохранённых импортов",exact=True)
        stored.get_by_role("button",name="Открыть локальную оценку",exact=True).click()
        chooser=stored.get_by_role("combobox",name="Подтверждённый совместный импорт GSC",exact=True)
        expect(chooser).to_have_value("");chooser.select_option(value=iid)
        expect(stored.get_by_text("Закрепляемый совместный импорт проверен:",exact=False)).to_be_visible(timeout=20000)
        stored.get_by_role("button",name="Добавить 2 правила совместного GSC",exact=True).click()
        editor=stored.get_by_role("region",name="Явные политики совместного GSC v7",exact=True)
        expect(editor.get_by_text("Заявленный рынок: USA / DESKTOP",exact=False)).to_be_visible()
        def add_n():
            editor.get_by_role("combobox",name="Хеш запроса N-05",exact=True).select_option(h(q))
            editor.get_by_role("combobox",name="Ожидаемый хеш URL N-05",exact=True).select_option(h(uc))
            editor.get_by_label("Допустимые альтернативы N-05 (0–4)",exact=True).select_option([h(ua)])
            editor.get_by_role("button",name="Добавить явное соответствие N-05",exact=True).click()
        add_n();expect(editor.get_by_text("Выбрано 1 / 20 соответствий.",exact=True)).to_be_visible()
        chooser.select_option(value="");chooser.select_option(value=iid)
        expect(stored.get_by_text("Закрепляемый совместный импорт проверен:",exact=False)).to_be_visible(timeout=20000)
        expect(editor.get_by_text("Выбрано 0 / 20 соответствий.",exact=True)).to_be_visible();add_n()
        editor.get_by_role("combobox",name="Хеш запроса F-08",exact=True).select_option(h(q))
        editor.get_by_role("combobox",name="Хеш URL A F-08",exact=True).select_option(h(ub))
        editor.get_by_role("combobox",name="Хеш URL B F-08",exact=True).select_option(h(ub))
        pair=editor.get_by_role("button",name="Добавить явную пару F-08",exact=True);expect(pair).to_be_disabled()
        editor.get_by_role("combobox",name="Хеш URL B F-08",exact=True).select_option(h(ua));pair.click()
        plan_button=stored.get_by_role("button",name="Подготовить неизменяемый локальный план",exact=True)
        assert mutations==[preview_path,commit_path]
        with page.expect_response(lambda r:r.url==base+plan_path and r.request.method=="POST",timeout=30000) as response:
            plan_button.click()
        assert response.value.status==201
        plan_panel=stored.get_by_role("region",name="Неизменяемый локальный план",exact=True);expect(plan_panel.get_by_text("stored-import-evaluator-v7",exact=True)).to_be_visible(timeout=20000)
        expect(plan_panel.get_by_text("2 / 2 / 0",exact=True)).to_be_visible()
        frozen=response.value.json();assert set(frozen["ruleIds"])=={"N-05","F-08"} and set(frozen["supportedRuleIds"])=={"N-05","F-08"} and frozen["unsupportedRuleIds"]==[] and "graphPolicies" not in frozen
        assert len(frozen["sources"])==1 and frozen["sources"][0]["importId"]==iid and frozen["sources"][0]["normalizedSha256"]==receipt["normalizedSha256"]
        pair_a,pair_b=sorted([h(ua),h(ub)])
        assert frozen["jointPolicies"]==[{"ruleId":"F-08","pairs":[{"querySha256":h(q),"country":"USA","device":"DESKTOP","urlASha256":pair_a,"urlBSha256":pair_b}]},{"ruleId":"N-05","mappings":[{"querySha256":h(q),"country":"USA","device":"DESKTOP","expectedUrlSha256":h(uc),"allowedAlternativeUrlSha256":[h(ua)]}]}]
        launch=stored.get_by_role("button",name="Выполнить локальную оценку сохранённых импортов",exact=True);expect(launch).to_be_disabled()
        stored.get_by_role("checkbox",name=re.compile(r"^Подтверждаю локальную оценку")).check()
        with page.expect_response(lambda r:r.url==base+run_path and r.request.method=="POST",timeout=30000) as response:
            launch.click()
        assert response.value.status==201
        run=response.value.json();assert run["evaluatorRevision"]=="stored-import-evaluator-v7" and run["coverage"]=={"numerator":0,"denominator":2,"value":0} and run["quality"] is None
        rp=run_path+"/"+run["runId"]
        rules={x["ruleId"]:x for x in read(rp+"/rules")["items"]};ev=read(rp+"/evidence")["items"];byid={x["evidenceId"]:x for x in ev}
        assert len(ev)==6 and set(rules)=={"N-05","F-08"}
        assert all(r["verdict"]=="PARTIAL" and r["complete"] is False and r["authorizesMetricPass"] is False and r["omittedEvidenceCount"]==0 for r in rules.values())
        assert [byid[x]["ordinal"] for x in rules["N-05"]["evidenceIds"]]==[2]
        assert [byid[x]["ordinal"] for x in rules["F-08"]["evidenceIds"]]==[1,2,3,4,5,6]
        assert all(x["jointRow"]==receipt["rows"][x["ordinal"]-1] and x["sourceTrust"]=="OWNER_UPLOADED_UNVERIFIED" and x["kind"]=="QUERY_PAGE_DAY" for x in ev)
        group=rules["F-08"]["jointWitnessGroups"][0]
        expected_refs=[[k*2+1,k*2+2] if pair_a==h(ua) else [k*2+2,k*2+1] for k in range(3)]
        assert [w["weekIndex"] for w in group["weeks"]]==[0,1,2] and [[r["ordinal"] for r in w["refs"]] for w in group["weeks"]]==expected_refs
        results=stored.get_by_role("region",name="Результаты локальной оценки",exact=True)
        expect(results.get_by_text("Завершено частично (COMPLETED_PARTIAL)",exact=True)).to_be_visible(timeout=20000)
        expect(results.get_by_text("0/2 · 0%",exact=True)).to_be_visible()
        for rule_id,label,count in [("N-05","Наблюдаемое расхождение с заданным URL (1)",1),("F-08","Повторная видимость двух URL по одному запросу (1)",6)]:
            item=results.locator("ul.run-rules > li").filter(has=page.locator("strong").filter(has_text=re.compile(r"^"+rule_id+r" ·")))
            expect(item).to_have_count(1);summary=item.get_by_text(label,exact=True);expect(summary).to_be_visible();summary.click()
            expect(item.locator("details a[href^='#stored-evidence-']")).to_have_count(count)
        for term in (q,other,ua,ub,uc):
            expect(stored.get_by_text(term,exact=False)).to_have_count(0)
        assert read(path+"/gsc-page-imports")=={"items":[],"total":0} and read(path+"/gsc-query-imports")=={"items":[],"total":0}
        page.reload(wait_until="domcontentloaded")
        expect(page.get_by_text("Версия каталога: 2026-12-23-v1",exact=True)).to_be_visible(timeout=20000)
        page.get_by_role("combobox",name="Рабочая область",exact=True).select_option(value=workspace_id)
        project=page.get_by_role("combobox",name="Проект",exact=True);expect(project.locator("option").filter(has_text=re.compile(rf"^{re.escape(project_name)} · версия 1$"))).to_have_count(1)
        project.select_option(value=p)
        expect(stored).to_be_visible(timeout=20000)
        stored.get_by_role("button",name="Открыть локальную оценку",exact=True).click()
        prior=stored.get_by_role("button",name=re.compile(re.escape(run["runId"])+"$"));expect(prior).to_be_visible(timeout=20000);prior.click()
        expect(results.get_by_text("Завершено частично (COMPLETED_PARTIAL)",exact=True)).to_be_visible(timeout=20000)
        expect(results.get_by_text("Повторная видимость двух URL по одному запросу (1)",exact=True)).to_be_visible()
        assert mutations==[preview_path,commit_path,plan_path,run_path] and not blocked
        print("Browser S6i actual local joint upload + v7 evaluation PASS: owner-declared positive immutable groups only; no provider request.")
    finally:
        browser.close()
