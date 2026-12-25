"""Actual local GA4 AI-referral upload, V9 plan and loss/replay. Synthetic bytes; no provider calls."""
import os,re,time,hashlib,json,struct
from datetime import datetime,timedelta,timezone
from urllib.parse import urlparse
from playwright.sync_api import sync_playwright,expect
if os.environ.get("ADOPS_SMOKE")!="fixture" or os.environ.get("ADOPS_GA4_AI_REFERRAL_STORED_EVAL_UI_SMOKE")!="fixture" or os.environ.get("ADOPS_DEV_USERNAME")!="fixture-owner":
    raise SystemExit("Explicit isolated-fixture opt-in required")
base=os.environ.get("ADOPS_SMOKE_WEB_URL","http://127.0.0.1:13000").rstrip("/")
origin=urlparse(base)
if not (origin.scheme=="http" and origin.hostname=="127.0.0.1" and origin.port and not (origin.path or origin.username or origin.password or origin.query or origin.fragment)):
    raise SystemExit("Loopback development URL only")
workspace_id="d5c0b9d8-4a56-37cd-bc1b-6d0c1306575b"
project_name=f"UI-S6k-synthetic-file-{time.time_ns()}"
browser_path=os.environ.get("ADOPS_CHROMIUM")
h=lambda v:hashlib.sha256(v.encode("utf-8")).hexdigest()
def canon(t):
    return datetime.fromisoformat(t.replace("Z","+00:00")).astimezone(timezone.utc).isoformat(timespec="microseconds").replace("+00:00","Z")
def tokens_sha(ts):
    result=bytearray()
    for value in ts:
        if value is None:
            result.extend(struct.pack(">i",-1))
            continue
        data=("true" if value is True else "false" if value is False else str(value)).encode("utf-8")
        result.extend(struct.pack(">i",len(data)));result.extend(data)
    return hashlib.sha256(result).hexdigest()
def verify_digests(r):
    decl_keys=("normalizerRevision","bindingRevision","hostListRevision","sourceTrust","workspaceId","projectId","configVersionId","catalogVersionId","expectedOriginSha256","propertyIdSha256","propertyTimezone","currentStartDate","currentEndDate","priorStartDate","priorEndDate","declaredExportedAt","currentEndExclusiveAt","sourceSelection","thresholding","sampling","dataLossFromOtherRow","declaredProviderRowCount","confirmSingleWebHostname","confirmSamePropertySessionScopeAndFilters","confirmLandingPathWithoutQueryAndNoSensitiveData","confirmExistingExportNoJoinedRows")
    decl=[canon(r[k]) if k in ("declaredExportedAt","currentEndExclusiveAt") else r[k] for k in decl_keys]
    assert tokens_sha(decl)==r["declarationSha256"]
    normalized_keys=("declarationSha256","receiptId","parsedAt","rawFileSha256","rawFileBytes","coverage","populationCoverageKnown","authorizesMetricPass","returnedRows","knownReferralPathRows","knownReferralNoPathRows","knownNonReferralRows","unrecognizedSourceRows")
    norm=[canon(r[k]) if k=="parsedAt" else r[k] for k in normalized_keys]
    row_keys=("ordinal","date","classification","sourceHost","landingKind","landingPathSha256","sessionsState","reportedSessions")
    for row in r["rows"]:
        assert set(row)==set(row_keys)
        norm.extend(row[k] for k in row_keys)
    assert tokens_sha(norm)==r["normalizedSha256"]
with sync_playwright() as pw:
    browser=pw.chromium.launch(**({"executable_path":browser_path} if browser_path else {}),timeout=20000)
    try:
        context=browser.new_context(viewport={"width":1440,"height":900},service_workers="block")
        blocked,uploads,commits,leaks,plans,runs=[],[],[],[],[],[]
        sensitive=[]
        preview_path=commit_path=plan_path=run_path=None
        def local_only(route):
            req=route.request;url=urlparse(req.url)
            if (url.scheme,url.hostname,url.port)!=(origin.scheme,origin.hostname,origin.port):
                blocked.append("external origin");route.abort();return
            if req.method=="POST" and url.path==preview_path:
                assert req.headers.get("x-workspace-id")==workspace_id and not url.query
                uploads.append(url.path);route.continue_();return
            if req.method=="POST" and url.path==commit_path:
                assert req.headers.get("x-workspace-id")==workspace_id and req.headers.get("idempotency-key") and not url.query
                commits.append(req.headers["idempotency-key"]);route.continue_();return
            if req.method=="POST" and url.path==plan_path:
                assert req.headers.get("x-workspace-id")==workspace_id and not url.query
                plans.append(req.post_data_json);route.continue_();return
            if req.method=="POST" and url.path==run_path:
                assert req.headers.get("x-workspace-id")==workspace_id and req.headers.get("idempotency-key") and not url.query
                key=req.headers["idempotency-key"];runs.append(key)
                if len(runs)==1:
                    response=route.fetch(max_redirects=0);assert response.status==201
                    route.abort();return
                assert len(runs)==2 and key==runs[0]
                route.continue_();return
            if req.method!="GET" and url.path not in ("/login","/api/v1/projects"):
                blocked.append("unexpected mutation");route.abort();return
            route.continue_()
        context.route("**/*",local_only)
        page=context.new_page()
        def guard_console(text):
            if any(term in text for term in sensitive):leaks.append('raw browser log')
        page.on('console',lambda message:guard_console(message.text))
        page.on('pageerror',lambda error:guard_console(str(error)))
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
        assert p and re.fullmatch(r"[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}",p)
        expect(project).to_have_value(p)
        path="/api/v1/projects/"+p
        preview_path=path+"/ga4-ai-referral-import-previews";commit_path=path+"/ga4-ai-referral-imports";plan_path=path+"/stored-import-plans";run_path=path+"/stored-import-runs"
        def read(endpoint):
            response=page.request.get(base+endpoint,headers={"Accept":"application/json","X-Workspace-Id":workspace_id},max_redirects=0,timeout=20000)
            assert response.status==200,"Expected successful local GET"
            if endpoint.startswith(preview_path) or endpoint.startswith(commit_path):
                assert "no-store" in response.headers.get("cache-control","") and "etag" not in response.headers
            return response.json()
        cfg=read(path)["configVersionId"]
        assert read(commit_path)=={"items":[],"total":0}
        panel=page.get_by_role("region",name="GA4 — существующая выгрузка AI-referral сеансов",exact=True)
        opener=panel.get_by_role("button",name="Открыть ручной импорт GA4 AI-referral",exact=True);opener.click()
        expect(panel.get_by_text("Ручных импортов GA4 AI-referral пока нет.",exact=True)).to_be_visible(timeout=20000)
        prepare=panel.get_by_role("button",name="Подготовить предпросмотр GA4 AI-referral",exact=True)
        file=panel.get_by_label("Выбрать локальный CSV GA4 AI-referral",exact=True)
        property_input=panel.get_by_label("Числовой ID свойства GA4 AI-referral",exact=True)
        property_id="9876543210987654321"
        sensitive.append(property_id)
        export=(datetime.now(timezone.utc)-timedelta(minutes=1))
        current_end=export.date()-timedelta(days=4);current_start=current_end-timedelta(days=27)
        prior_end=current_start-timedelta(days=1);prior_start=prior_end-timedelta(days=27)
        export_text=export.isoformat(timespec="microseconds").replace("+00:00","Z")
        header=b"date,sessionSource,sessionMedium,landingPage,sessions\n"
        expect(prepare).to_be_disabled()
        file.set_input_files({"name":"oversize-synthetic.csv","mimeType":"text/csv","buffer":b"X"*1048577})
        expect(panel.get_by_text("Файл отклонён:",exact=False)).to_be_visible(timeout=20000);expect(prepare).to_be_disabled();assert not uploads and not commits
        def choose(data):
            file.set_input_files({"name":"local-synthetic.csv","mimeType":"text/csv","buffer":data})
            expect(panel.get_by_text("SHA-256 выбранного файла: "+hashlib.sha256(data).hexdigest(),exact=False)).to_be_visible(timeout=20000)
            property_input.fill(property_id)
            panel.get_by_label("IANA часовой пояс свойства GA4 AI-referral",exact=True).fill("UTC")
            for label,value in (("Начало текущего периода GA4 AI-referral",current_start),("Конец текущего периода GA4 AI-referral",current_end),("Начало предыдущего периода GA4 AI-referral",prior_start),("Конец предыдущего периода GA4 AI-referral",prior_end)):
                panel.get_by_label(label,exact=True).fill(value.isoformat())
            panel.get_by_label("Время существующей выгрузки GA4 AI-referral UTC",exact=True).fill(export_text)
            panel.get_by_label("Состав выгрузки GA4 AI-referral",exact=True).select_option("OWNER_SELECTED_ROWS")
            panel.get_by_label("thresholding GA4 AI-referral",exact=True).select_option("YES")
            panel.get_by_label("sampling GA4 AI-referral",exact=True).select_option("NO")
            panel.get_by_label("dataLossFromOtherRow GA4 AI-referral",exact=True).select_option("UNKNOWN")
            expect(prepare).to_be_disabled()
            for pattern in ("^Заявляю, что данные относятся","^Заявляю одно свойство","^Заявляю landingPage","^Подтверждаю существующую выгрузку"):
                panel.get_by_role("checkbox",name=re.compile(pattern)).check()
            expect(prepare).to_be_enabled()
        path_positive="/s6k-fixture-current";path_prior="/s6k-fixture-prior";path_zero="/s6k-fixture-zero";path_unknown="/s6k-fixture-unknown"
        terms=(property_id,path_positive,path_prior,path_zero,path_unknown)
        sensitive.extend(terms)
        date_text=current_start.strftime("%Y%m%d");prior_text=prior_end.strftime("%Y%m%d")
        data=header+("\n".join([date_text+",ChatGPT.COM,referral,"+path_positive+",9",prior_text+",claude.ai,referral,"+path_prior+",4",date_text+",claude.ai,referral,"+path_zero+",0",date_text+",copilot.microsoft.com,referral,"+path_unknown+",~",date_text+",perplexity.ai,referral,(not set),8"])+"\n").encode()
        choose(data)
        with page.expect_response(lambda r:r.url==base+preview_path and r.request.method=="POST",timeout=30000) as response:
            prepare.click()
        assert response.value.status==201
        durable=response.value.json();receipt=durable["receipt"];verify_digests(receipt)
        assert receipt["returnedRows"]==5 and receipt["knownReferralPathRows"]==4 and receipt["knownReferralNoPathRows"]==1
        panel.get_by_role("checkbox",name=re.compile(r"^Подтверждаю сохранение именно этого нормализованного GA4 AI-referral")).check()
        with page.expect_response(lambda r:r.url==base+commit_path and r.request.method=="POST",timeout=30000) as response:
            panel.get_by_role("button",name="Сохранить ручной импорт GA4 AI-referral",exact=True).click()
        assert response.value.status==201;imported=response.value.json();iid=imported["importId"]
        expect(panel.get_by_role("heading",name="Сохранённый ручной импорт GA4 AI-referral "+iid,exact=True)).to_be_visible(timeout=20000)
        stored=page.get_by_role("region",name="Локальная оценка сохранённых импортов",exact=True)
        opener=stored.get_by_role("button",name="Открыть локальную оценку",exact=True);opener.click()
        chooser=stored.get_by_role("combobox",name="Подтверждённый импорт GA4 AI-referral",exact=True)
        expect(chooser).to_have_count(0)
        stored.get_by_role("button",name="Добавить M-V7 наблюдения GA4 AI-referral",exact=True).click()
        expect(chooser).to_have_value("")
        plan_button=stored.get_by_role("button",name="Подготовить неизменяемый локальный план",exact=True);expect(plan_button).to_be_disabled()
        chooser.select_option(value=iid)
        expect(stored.get_by_text("Закрепляемый GA4 AI-referral проверен:",exact=False)).to_be_visible(timeout=20000)
        expect(stored.get_by_label("Метаданные выбранного GA4 AI-referral",exact=True).get_by_text(receipt["declarationSha256"],exact=False)).to_be_visible()
        with page.expect_response(lambda r:r.url==base+plan_path and r.request.method=="POST",timeout=30000) as response:
            plan_button.click()
        assert response.value.status==201;frozen=response.value.json()
        plan_panel=stored.get_by_role("region",name="Неизменяемый локальный план",exact=True);expect(plan_panel.get_by_text("stored-import-evaluator-v9",exact=True)).to_be_visible(timeout=20000)
        assert frozen["ruleIds"]==frozen["supportedRuleIds"]==["M-V7"] and frozen["unsupportedRuleIds"]==[] and "graphPolicies" not in frozen and "jointPolicies" not in frozen
        assert len(frozen["sources"])==1
        source=frozen["sources"][0]
        assert len(source)==39 and source["source"]=="GA4_AI_REFERRAL_CSV" and source["importId"]==iid and source["configVersionId"]==cfg and source["normalizedSha256"]==receipt["normalizedSha256"] and source["declarationSha256"]==receipt["declarationSha256"] and source["freshness"]=="FRESH" and source["ageBasis"]=="OWNER_DECLARED_CURRENT_PERIOD_END" and source["sourceTrust"]=="OWNER_UPLOADED_UNVERIFIED"
        assert canon(source["observationAt"])==canon(receipt["currentEndExclusiveAt"]) and canon(source["importedAt"])==canon(imported["createdAt"])
        launch=stored.get_by_role("button",name="Выполнить локальную оценку сохранённых импортов",exact=True);expect(launch).to_be_disabled()
        stored.get_by_role("checkbox",name=re.compile(r"^Подтверждаю локальную оценку")).check()
        launch.click()
        expect(stored.get_by_text("Исход регистрации требует проверки.",exact=False)).to_be_visible(timeout=30000)
        first=read(run_path);assert first["total"]==len(first["items"])==1 and len(runs)==1
        run=first["items"][0];assert run["evaluatorRevision"]=="stored-import-evaluator-v9" and run["coverage"]=={"numerator":0,"denominator":1,"value":0} and run["quality"] is None and run["informative"]==0 and run["selected"]==1
        rp=run_path+"/"+run["runId"]
        rules=read(rp+"/rules")["items"];ev=read(rp+"/evidence")["items"];byid={x["evidenceId"]:x for x in ev}
        assert len(rules)==1 and len(ev)==2
        rule=rules[0];assert rule["ruleId"]=="M-V7" and rule["status"]=="COMPLETED" and rule["verdict"]=="PARTIAL" and rule["complete"] is False and rule["authorizesMetricPass"] is False and rule["reasonCodes"]==["REPORTED_AI_HOST_REFERRAL_SESSION_ROW"] and rule["matchedEvidenceCount"]==2 and rule["omittedEvidenceCount"]==0 and "witnessGroups" not in rule and "jointWitnessGroups" not in rule
        rows=[byid[x] for x in rule["evidenceIds"]];assert [x["ordinal"] for x in rows]==[1,2]
        for row,raw,period in zip(rows,receipt["rows"][:2],["CURRENT","PRIOR"]):
            assert set(row)=={"evidenceId","source","importId","normalizedSha256","kind","ordinal","sourceTrust","ga4AiReferralRow"} and row["source"]=="GA4_AI_REFERRAL_CSV" and row["kind"]=="GA4_AI_REFERRAL_ROW" and row["importId"]==iid and row["normalizedSha256"]==source["normalizedSha256"] and row["sourceTrust"]=="OWNER_UPLOADED_UNVERIFIED"
            assert row["ga4AiReferralRow"]=={"ordinal":raw["ordinal"],"date":raw["date"],"period":period,"sourceHost":raw["sourceHost"],"landingPathSha256":raw["landingPathSha256"],"reportedSessions":raw["reportedSessions"]}
        assert all(term not in json.dumps([frozen,rule,ev],ensure_ascii=False) for term in terms)
        def reopen_stored():
            page.reload(wait_until="domcontentloaded")
            expect(page.get_by_text("Версия каталога: 2026-12-23-v1",exact=True)).to_be_visible(timeout=20000)
            page.get_by_role("combobox",name="Рабочая область",exact=True).select_option(value=workspace_id)
            project=page.get_by_role("combobox",name="Проект",exact=True)
            expect(project.locator("option").filter(has_text=re.compile(rf"^{re.escape(project_name)} · версия 1$"))).to_have_count(1)
            project.select_option(value=p)
            expect(stored).to_be_visible(timeout=20000);opener.click()
        reopen_stored()
        recover=stored.get_by_role("button",name="Проверить попытку / повторить тот же локальный запуск",exact=True);expect(recover).to_be_visible(timeout=20000)
        with page.expect_response(lambda r:r.url==base+run_path and r.request.method=="POST",timeout=30000) as response:
            recover.click()
        assert response.value.status==201 and response.value.json()["runId"]==run["runId"]
        results=stored.get_by_role("region",name="Результаты локальной оценки",exact=True)
        expect(results.get_by_text("Завершено частично (COMPLETED_PARTIAL)",exact=True)).to_be_visible(timeout=20000)
        expect(results.get_by_text("0/1 · 0%",exact=True)).to_be_visible()
        for row in rows:
            x=row["ga4AiReferralRow"]
            expect(results.get_by_text(f'{x["period"]} · {x["date"]} · {x["sourceHost"]}; заявленные сеансы с меткой referral: {x["reportedSessions"]}.',exact=True)).to_be_visible()
        expect(results.get_by_text("Доказательства (2)",exact=True)).to_be_visible()
        for term in terms:
            expect(stored.get_by_text(term,exact=False)).to_have_count(0)
        assert page.evaluate("""terms => terms.every(t=>!JSON.stringify({...sessionStorage,...localStorage}).includes(t))""",list(terms))
        reopen_stored()
        prior=stored.get_by_role("button",name=re.compile(re.escape(run["runId"])+"$"));expect(prior).to_be_visible(timeout=20000);prior.click()
        expect(results.get_by_text("Завершено частично (COMPLETED_PARTIAL)",exact=True)).to_be_visible(timeout=20000)
        expect(results.get_by_text("Доказательства (2)",exact=True)).to_be_visible()
        assert read(run_path)==first and len(uploads)==len(commits)==len(plans)==1 and len(runs)==2 and runs[0]==runs[1] and not blocked and not leaks
        print("Browser S6k actual local GA4 AI-referral upload + V9 ordered CURRENT/PRIOR evidence + F5 exact-key replay/history PASS; no provider calls.")
    finally:
        browser.close()
