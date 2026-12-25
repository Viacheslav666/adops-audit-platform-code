"""Actual local nginx GA4 AI-referral owner upload with synthetic bytes; no Google calls or evaluator."""
import os,re,time,hashlib,json,struct
from datetime import datetime,timedelta,timezone
from urllib.parse import urlparse
from playwright.sync_api import sync_playwright,expect
if os.environ.get("ADOPS_SMOKE")!="fixture" or os.environ.get("ADOPS_GA4_AI_REFERRAL_UI_SMOKE")!="fixture" or os.environ.get("ADOPS_DEV_USERNAME")!="fixture-owner":
    raise SystemExit("Explicit isolated-fixture opt-in required")
base=os.environ.get("ADOPS_SMOKE_WEB_URL","http://127.0.0.1:13000").rstrip("/")
origin=urlparse(base)
if not (origin.scheme=="http" and origin.hostname=="127.0.0.1" and origin.port and not (origin.path or origin.username or origin.password or origin.query or origin.fragment)):
    raise SystemExit("Loopback development URL only")
workspace_id="d5c0b9d8-4a56-37cd-bc1b-6d0c1306575b"
project_name=f"UI-S3m-synthetic-file-{time.time_ns()}"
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
        blocked,uploads,commits,leaks=[],[],[],[]
        sensitive=[]
        preview_path=commit_path=None
        def local_only(route):
            req=route.request;url=urlparse(req.url)
            if (url.scheme,url.hostname,url.port)!=(origin.scheme,origin.hostname,origin.port):
                blocked.append("external origin");route.abort();return
            if req.method=="POST" and url.path==preview_path:
                assert req.headers.get("x-workspace-id")==workspace_id and not url.query
                uploads.append(url.path);route.continue_();return
            if req.method=="POST" and url.path==commit_path:
                assert req.headers.get("x-workspace-id")==workspace_id and req.headers.get("idempotency-key") and not url.query
                key=req.headers["idempotency-key"];commits.append(key)
                if len(commits)==1:
                    response=route.fetch(max_redirects=0);assert response.status==201
                    assert "no-store" in response.headers.get("cache-control","") and "etag" not in response.headers
                    route.abort();return
                assert key==commits[0] if len(commits)==2 else key!=commits[0]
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
        preview_path=path+"/ga4-ai-referral-import-previews";commit_path=path+"/ga4-ai-referral-imports"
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
        invalid_path="/synthetic-invalid-query?secret=fixture"
        sensitive.append(invalid_path)
        invalid=header+(current_start.strftime("%Y%m%d")+",chatgpt.com,referral,"+invalid_path+",2\n").encode()
        choose(invalid)
        with page.expect_response(lambda r:r.url==base+preview_path and r.request.method=="POST",timeout=30000) as response:
            prepare.click()
        assert response.value.status==400 and response.value.json().get("code")=="GA4_AI_REFERRAL_INVALID_PATH"
        assert "no-store" in response.value.headers.get("cache-control","") and invalid_path not in response.value.text() and property_id not in response.value.text()
        expect(panel.get_by_text("Недопустимый или чувствительный путь;",exact=False)).to_be_visible(timeout=20000)
        expect(property_input).to_have_value("");expect(file).to_have_value("")
        assert len(uploads)==1 and not commits and read(commit_path)=={"items":[],"total":0}
        path_positive="/synthetic-path-positive";path_zero="/synthetic-path-zero";path_unavailable="/synthetic-path-unavailable"
        unknown="synthetic-unknown-source";campaign="synthetic-campaign-label"
        date=current_start.strftime("%Y%m%d");prior=prior_end.strftime("%Y%m%d")
        data=header+("\n".join([date+",ChatGPT.COM,referral,"+path_positive+",9",prior+",claude.ai,referral,"+path_zero+",0",date+",claude.ai,referral,"+path_unavailable+",~",date+",perplexity.ai,referral,(not set),8",date+",gemini.google.com,"+campaign+",/synthetic-unused,3",date+","+unknown+",referral,/synthetic-unknown,2",date+",(direct),(none),/synthetic-direct,1"])+"\n").encode()
        terms=(property_id,path_positive,path_zero,path_unavailable,unknown,campaign,"/synthetic-unused","/synthetic-unknown","/synthetic-direct",invalid_path)
        sensitive.extend(terms)
        def verify_masked(value):
            serial=json.dumps(value,ensure_ascii=False)
            assert all(term not in serial for term in terms)
        def no_raw_dom():
            expect(property_input).to_have_value("");expect(file).to_have_value("")
            assert all(term not in panel.inner_text() for term in terms)
            assert page.evaluate("""terms => terms.every(t => !JSON.stringify({...sessionStorage,...localStorage}).includes(t))""",list(terms))
        choose(data)
        with page.expect_response(lambda r:r.url==base+preview_path and r.request.method=="POST",timeout=30000) as response:
            prepare.click()
        assert response.value.status==201 and "no-store" in response.value.headers.get("cache-control","")
        preview_panel=panel.get_by_role("region",name="Неизменяемый предпросмотр GA4 AI-referral",exact=True)
        expect(preview_panel).to_be_visible(timeout=20000)
        expect(preview_panel.get_by_text("OWNER_UPLOADED_UNVERIFIED · источник заявлен владельцем, не проверен Google",exact=True)).to_be_visible()
        expect(preview_panel.get_by_text("Сообщено referral-меченых сеансов: 9.",exact=True)).to_be_visible()
        expect(preview_panel.get_by_text("В строке явно сообщено 0 referral-меченых сеансов.",exact=True)).to_be_visible()
        expect(preview_panel.get_by_text("Число сеансов в строке неизвестно.",exact=True)).to_be_visible()
        no_raw_dom()
        durable=response.value.json();pid=durable["previewId"]
        assert read(preview_path+"/"+pid)==durable
        assert durable["configVersionId"]==cfg and durable["catalogVersionId"]=="2026-12-23-v1"
        r=durable["receipt"];assert r["receiptId"]==pid and r["workspaceId"]==workspace_id and r["projectId"]==p
        assert r["returnedRows"]==7 and (r["knownReferralPathRows"],r["knownReferralNoPathRows"],r["knownNonReferralRows"],r["unrecognizedSourceRows"])==(3,1,1,2)
        assert r["rawFileSha256"]==hashlib.sha256(data).hexdigest() and r["rawFileBytes"]==len(data)
        assert r["expectedOriginSha256"]==h("https://example.com/") and r["propertyIdSha256"]==h(property_id)
        assert r["populationCoverageKnown"] is False and r["authorizesMetricPass"] is False
        assert r["rows"][0]=={"ordinal":1,"date":current_start.isoformat(),"classification":"KNOWN_REFERRAL_PATH","sourceHost":"chatgpt.com","landingKind":"PATH","landingPathSha256":h(path_positive),"sessionsState":"POSITIVE","reportedSessions":9}
        assert r["rows"][1]["reportedSessions"]==0 and r["rows"][1]["sessionsState"]=="EXPLICIT_ZERO" and r["rows"][2]["reportedSessions"] is None and r["rows"][2]["sessionsState"]=="UNAVAILABLE"
        assert all(row["reportedSessions"] is None and row["landingPathSha256"] is None and row["sessionsState"]=="NOT_RETAINED" for row in r["rows"][3:])
        verify_digests(r);verify_masked(durable)
        commit=panel.get_by_role("button",name="Сохранить ручной импорт GA4 AI-referral",exact=True);expect(commit).to_be_disabled()
        panel.get_by_role("checkbox",name=re.compile(r"^Подтверждаю сохранение именно этого нормализованного GA4 AI-referral")).check()
        commit.click()  # actual DB commit response is deliberately lost by the isolated route
        expect(panel.get_by_text("Исход сохранения не проверен.",exact=False)).to_be_visible(timeout=30000);assert len(commits)==1
        hist=read(commit_path);assert hist["total"]==len(hist["items"])==1
        imported=hist["items"][0]
        assert imported["previewId"]==pid and imported["previewHash"]==durable["previewHash"] and imported["status"]=="COMMITTED"
        masked={k:v for k,v in r.items() if k!="rows"}
        assert imported["receipt"]==masked
        assert read(commit_path+"/"+imported["importId"])=={**imported,"receipt":r}
        verify_masked(hist)
        page.reload(wait_until="domcontentloaded")
        expect(page.get_by_text("Версия каталога: 2026-12-23-v1",exact=True)).to_be_visible(timeout=20000)
        page.get_by_role("combobox",name="Рабочая область",exact=True).select_option(value=workspace_id)
        project=page.get_by_role("combobox",name="Проект",exact=True);expect(project.locator("option").filter(has_text=re.compile(rf"^{re.escape(project_name)} · версия 1$"))).to_have_count(1)
        project.select_option(value=p)
        expect(panel).to_be_visible(timeout=20000);opener.click()
        recover=panel.get_by_role("button",name="Проверить попытку / повторить то же сохранение GA4 AI-referral",exact=True)
        expect(recover).to_be_visible(timeout=20000);expect(prepare).to_be_disabled();assert len(uploads)==2 and len(commits)==1
        assert page.evaluate("""() => Object.keys(sessionStorage).filter(k=>k.startsWith('adops:ga4-ai-referral-v1:')).every(k=>Object.keys(JSON.parse(sessionStorage.getItem(k))).sort().join(',')==='key,previewHash,previewId')""")
        no_raw_dom()
        with page.expect_response(lambda r:r.url==base+commit_path and r.request.method=="POST",timeout=30000) as response:
            recover.click()
        assert response.value.status==201 and response.value.json()=={**imported,"receipt":r}
        expect(panel.get_by_text("Отчёт GA4 AI-referral сохранён как неподтверждённый источник.",exact=True)).to_be_visible(timeout=20000)
        expect(panel.get_by_role("heading",name="Сохранённый ручной импорт GA4 AI-referral "+imported["importId"],exact=True)).to_be_visible(timeout=20000)
        no_raw_dom();assert read(commit_path)==hist and len(uploads)==2 and len(commits)==2 and commits[0]==commits[1] and not blocked
        # History reopening is explicit and fetches the exact masked detail; no automatic latest import on refresh.
        panel.get_by_role("button",name="Обновить историю GA4 AI-referral",exact=True).click()
        expect(panel.get_by_role("heading",name="Сохранённый ручной импорт GA4 AI-referral "+imported["importId"],exact=True)).to_have_count(0)
        panel.get_by_role("button",name=re.compile(r"^Открыть импорт GA4 AI-referral "+imported["importId"])).click()
        expect(panel.get_by_role("heading",name="Сохранённый ручной импорт GA4 AI-referral "+imported["importId"],exact=True)).to_be_visible(timeout=20000)
        # Exact same bytes and declaration cannot register a second import.
        choose(data)
        with page.expect_response(lambda r:r.url==base+preview_path and r.request.method=="POST",timeout=30000) as response:
            prepare.click()
        assert response.value.status==201;expect(preview_panel).to_be_visible(timeout=20000)
        expect(commit).to_be_disabled();panel.get_by_role("checkbox",name=re.compile(r"^Подтверждаю сохранение именно этого нормализованного GA4 AI-referral")).check()
        with page.expect_response(lambda r:r.url==base+commit_path and r.request.method=="POST",timeout=30000) as response:
            commit.click()
        assert response.value.status==409 and response.value.json().get("code")=="GA4_AI_REFERRAL_FILE_ALREADY_IMPORTED"
        expect(panel.get_by_text("Эти байты с этой декларацией уже сохранены",exact=False)).to_be_visible(timeout=20000);expect(recover).to_have_count(0)
        no_raw_dom();assert read(commit_path)==hist and read(path+"/stored-import-runs")=={"items":[],"total":0}
        assert len(uploads)==3 and len(commits)==3 and commits[2]!=commits[0] and not blocked and not leaks
        print("Browser S3m actual local nginx upload PASS: synthetic masked referral receipt, independent SHA-256, exact F5 same-key replay; no new run or provider request.")
    finally:
        browser.close()
