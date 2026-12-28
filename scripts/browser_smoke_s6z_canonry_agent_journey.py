"""V064 actual loopback local API/Chromium: V063 synthetic native Canonry Agent
Journey adapter, explicit V23 stored source, V22 residual, sealed stale and
ordinary/mixed/absent cases. Only viewer UI role mocked.
No target navigation, new collection, provider traffic, or actual agent identity.
"""
import base64,hashlib,json,os,re,time,uuid
from datetime import datetime,timedelta,timezone
from urllib.parse import urlparse
from playwright.sync_api import sync_playwright,expect,TimeoutError as PlaywrightTimeoutError

if os.environ.get("ADOPS_SMOKE")!="fixture" or os.environ.get("ADOPS_CANONRY_AGENT_JOURNEY_STORED_EVAL_UI_SMOKE")!="fixture" or os.environ.get("ADOPS_DEV_USERNAME")!="fixture-owner":
    raise SystemExit("Explicit isolated fixture opt-in required")
base=os.environ.get("ADOPS_SMOKE_WEB_URL","http://127.0.0.1:13000").rstrip("/")
origin=urlparse(base)
if not (origin.scheme=="http" and origin.hostname=="127.0.0.1" and origin.port and not(origin.path or origin.username or origin.password or origin.query or origin.fragment)):raise SystemExit("Loopback fixture only")
workspace="d5c0b9d8-4a56-37cd-bc1b-6d0c1306575b";project_name="UI-S6z-"+str(time.time_ns())
filename="synthetic-native-private-name-"+str(time.time_ns())+".json"
forbidden_raw=("/synthetic-home","/synthetic-guide","/synthetic-note","positive-a","synthetic-source","synthetic-project","https://openai.com/chatgpt-user.json","synthetic-v1","/synthetic-one","/synthetic-two","/synthetic-technical","ElmoBot/1.0",filename)
consents=("alreadyHeldNativeReport","authorizedProjectScope","noPersonalSecretsOrRestrictedData","acknowledgeUnverifiedAndNoCoverage")
from synthetic_canonry_agent_journey_fixture import masked_fixture
from synthetic_elmo_audit_manifest_fixture import masked_fixture as prior_masked
# The original sealed fixture is stale. Fresh variants only retime exact typed
# native fields by a common explicit UTC-millisecond delta, then rerun the actual adapter.
# No clock overrides or actual producer claims for these synthetic derivatives.
def build_journey(variant):
    anchor=(datetime.now(timezone.utc)-timedelta(hours=2)).replace(minute=0,second=0,microsecond=0)
    raw=masked_fixture("stale") if variant=="stale" else masked_fixture(variant,anchor)
    masked=json.loads(raw);rows=masked["rows"]
    assert [r["ordinal"] for r in rows]==list(range(1,len(rows)+1))
    assert masked["reportedEventCount"]==len(rows) and masked["reportedErrorCount"]==sum(400<=r["reportedStatus"]<=599 for r in rows)
    if variant in ("positive","stale"):
        assert [r["reportedStatus"] for r in rows]==[200,404,200,500]
        assert all(r["reportedTrust"]==r["reportedVerificationStatus"]=="verified" and r["reportedTrustReasons"]==["ip-in-published-list","documented-user-agent"] and r["verificationManifestSha256"] for r in rows)
    elif variant=="ordinary":assert [r["reportedStatus"] for r in rows]==[200,200,200]
    else:assert any(r["reportedTrust"]!="verified" or r["verificationManifestSha256"] is None for r in rows) and masked["reportedErrorCount"]==2
    if variant=="stale":assert len(raw)==2463 and hashlib.sha256(raw).hexdigest()=="2a1386e35fac80527e0d1c978c766656598b2bbb788b5b1105ab55b0da42841f"
    assert all(t.encode() not in raw for t in forbidden_raw)
    return raw

def build_prior():
    anchor=(datetime.now(timezone.utc)-timedelta(seconds=5)).replace(microsecond=0)
    raw=prior_masked("positive",anchor)
    assert [r["ordinal"] for r in json.loads(raw)["checks"]]==list(range(1,40))
    return raw
with sync_playwright() as pw:
    path=os.environ.get("ADOPS_CHROMIUM");browser=pw.chromium.launch(**({"executable_path":path} if path else {}),timeout=20000)
    try:
        context=browser.new_context(viewport={"width":1440,"height":900},service_workers="block",accept_downloads=True)
        blocked,uploads,commits,plans,runs,leaks=[],[],[],[],[],[]
        preview_path=commit_path=traffic_preview=traffic_commit=plan_path=run_path=config_path=None;raw=None;viewer=False
        def local_only(route):
            req=route.request;u=urlparse(req.url)
            if (u.scheme,u.hostname,u.port)!=(origin.scheme,origin.hostname,origin.port):blocked.append("external origin");route.abort();return
            if viewer and u.path=="/api/v1/workspaces" and req.method=="GET":
                response=route.fetch(max_redirects=0);assert response.status==200;body=response.json()
                for item in body["items"]:
                    if item["id"]==workspace:item["role"]="VIEWER"
                route.fulfill(response=response,json=body);return
            if req.method=="GET" and any(path and u.path.startswith(path+"/") for path in (preview_path,traffic_preview)):
                blocked.append("unexpected historical owner-only preview lookup");route.abort();return
            if req.method=="POST" and u.path in (preview_path,traffic_preview):
                assert not viewer and req.headers.get("x-workspace-id")==workspace and not u.query and not req.headers.get("idempotency-key")
                assert set(req.post_data_json)=={"configVersionId","catalogVersionId","fileBase64",*consents} and all(req.post_data_json[k] is True for k in consents)
                assert base64.b64decode(req.post_data_json["fileBase64"],validate=True)==raw;uploads.append(u.path);route.continue_();return
            if req.method=="POST" and u.path in (commit_path,traffic_commit):
                assert not viewer and req.headers.get("x-workspace-id")==workspace and not u.query and req.headers.get("idempotency-key") and req.post_data_json["confirmImport"] is True
                commits.append(u.path);route.continue_();return
            if req.method=="POST" and u.path==plan_path:
                assert req.headers.get("x-workspace-id")==workspace and not u.query
                plans.append(req.post_data_json);route.continue_();return
            if req.method=="POST" and u.path==run_path:
                key=req.headers.get("idempotency-key");assert key
                runs.append((key,req.post_data_json))
                if len(runs)==1:
                    response=route.fetch(max_redirects=0);assert response.status==201;route.abort();return
                if len(runs)==2:assert runs[1]==runs[0]
                route.continue_();return
            if req.method!="GET" and u.path not in ("/login","/api/v1/projects",config_path):
                blocked.append("unexpected mutation");route.abort();return
            route.continue_()
        context.route("**/*",local_only);page=context.new_page()
        def guard(text):
            if any(term in text for term in forbidden_raw):leaks.append("raw fixture log")
        page.on("console",lambda m:guard(m.text));page.on("pageerror",lambda e:guard(str(e)))
        page.goto(base+"/",wait_until="domcontentloaded");page.get_by_role("link",name="Войти",exact=True).click()
        page.locator("input[name=username]").fill("fixture-owner");page.locator("input[name=password]").fill(os.environ["ADOPS_DEV_PASSWORD"]);page.locator("button[type=submit]").click()
        expect(page.get_by_text("Версия каталога: 2026-12-23-v1",exact=True)).to_be_visible(timeout=20000);page.get_by_role("combobox",name="Рабочая область",exact=True).select_option(value=workspace)
        page.get_by_label("Название",exact=True).fill(project_name);page.get_by_label("Адрес сайта",exact=True).fill("https://example.com/")
        page.get_by_role("button",name="Создать проект",exact=True).click();expect(page.get_by_role("heading",name=project_name,exact=True)).to_be_visible(timeout=20000)
        selector=page.get_by_role("combobox",name="Проект",exact=True);option=selector.locator("option").filter(has_text=re.compile(rf"^{re.escape(project_name)} · версия 1$"));expect(option).to_have_count(1)
        p=option.get_attribute("value");assert p and re.fullmatch(r"[a-f0-9-]{36}",p);project_path="/api/v1/projects/"+p;preview_path=project_path+"/elmo-audit-manifest-import-previews";commit_path=project_path+"/elmo-audit-manifest-imports";traffic_preview=project_path+"/canonry-agent-journey-import-previews";traffic_commit=project_path+"/canonry-agent-journey-imports";plan_path=project_path+"/stored-import-plans";run_path=project_path+"/stored-import-runs";config_path=project_path+"/config-versions"
        def read(endpoint):
            response=page.request.get(base+endpoint,headers={"Accept":"application/json","X-Workspace-Id":workspace},max_redirects=0,timeout=20000);assert response.status==200;return response.json()
        cfg=read(project_path)["configVersionId"];assert read(commit_path)==read(traffic_commit)=={"items":[],"total":0}
        def upload(kind,variant):
            global raw
            raw=build_prior() if kind=="Elmo Audit Manifest" else build_journey(variant)
            uploader=page.get_by_role("region",name="Существующий маскированный отчёт "+kind,exact=True)
            pv_path=preview_path if kind=="Elmo Audit Manifest" else traffic_preview;cm_path=commit_path if kind=="Elmo Audit Manifest" else traffic_commit
            opener=uploader.get_by_role("button",name="Открыть импорт "+kind,exact=True)
            if opener.count():opener.click()
            chooser=uploader.get_by_label("Выбрать локальный маскированный JSON "+kind,exact=True);chooser.set_input_files({"name":filename,"mimeType":"application/json","buffer":raw})
            expect(uploader.get_by_text("Дайджест выбранного файла: "+hashlib.sha256(raw).hexdigest()[:12],exact=False)).to_be_visible(timeout=20000)
            prepare=uploader.get_by_role("button",name="Подготовить предпросмотр "+kind,exact=True);expect(prepare).to_be_disabled()
            for pattern in ("^Подтверждаю, что исходный","^Подтверждаю разрешённый текущий проект","^Подтверждаю отсутствие","^Подтверждаю, что происхождение"):uploader.get_by_role("checkbox",name=re.compile(pattern)).check()
            with page.expect_response(lambda r:r.url==base+pv_path and r.request.method=="POST",timeout=30000) as response:prepare.click()
            assert response.value.status==201;preview=response.value.json()
            expect(uploader.get_by_role("region",name="Неизменяемый предпросмотр "+kind,exact=True)).to_be_visible(timeout=20000)
            submit=uploader.get_by_role("button",name="Сохранить импорт "+kind,exact=True);expect(submit).to_be_disabled()
            uploader.get_by_role("checkbox",name=re.compile("^Подтверждаю сохранение именно этого нормализованного отчёта "+re.escape(kind))).check()
            with page.expect_response(lambda r:r.url==base+cm_path and r.request.method=="POST",timeout=30000) as response:submit.click()
            assert response.value.status==201;result=response.value.json();assert result["receipt"]==preview["receipt"] and result["configVersionId"]==read(project_path)["configVersionId"]
            if kind=="Canonry Agent Journey":
                receipt=result["receipt"];assert len(receipt)==35 and receipt["fileSha256"]==hashlib.sha256(raw).hexdigest() and receipt["rows"]==json.loads(raw)["rows"] and receipt["sourceTrust"]=="OWNER_UPLOADED_UNVERIFIED" and receipt["authorizesMetricPass"] is False and receipt["populationCoverageKnown"] is False
                assert all(t not in json.dumps(result) for t in forbidden_raw)
            expect(uploader.get_by_role("heading",name="Сохранённый импорт "+kind+" "+result["importId"],exact=True)).to_be_visible(timeout=20000);return result
        prior=upload("Elmo Audit Manifest","positive");did=prior["importId"];prior_receipt=prior["receipt"]
        actual=upload("Canonry Agent Journey","positive");hid=actual["importId"];journey_receipt=actual["receipt"]
        assert read(traffic_commit)["total"]==1 and len(read(traffic_commit)["items"][0]["receipt"])==34 and "rows" not in read(traffic_commit)["items"][0]["receipt"]
        stored=page.get_by_role("region",name="Локальная оценка сохранённых импортов",exact=True)
        opener=stored.get_by_role("button",name="Открыть локальную оценку",exact=True)
        def open_stored():
            if opener.is_visible():opener.click()
        def close_stored():
            close=stored.get_by_role("button",name="Закрыть локальную оценку",exact=True)
            if close.is_visible():close.click()
        open_stored()
        chooser=stored.get_by_role("combobox",name="Подтверждённый локальный импорт Canonry Agent Journey",exact=True)
        prior_chooser=stored.get_by_role("combobox",name="Подтверждённый локальный импорт Elmo Audit Manifest",exact=True)
        expect(chooser).to_have_count(0);expect(prior_chooser).to_have_count(0)
        def select_rules(mixed=False):
            stored.get_by_role("button",name="Добавить S-02: сохранённая последовательность Canonry Agent Journey",exact=True).click()
            if mixed:stored.get_by_role("button",name="Добавить S-01: сохранённый инвентарь статусов Elmo Audit Manifest",exact=True).click()
        select_rules(True);expect(chooser).to_have_value("");assert chooser.locator("option[value='__manual']").count()==0
        prepare=stored.get_by_role("button",name="Подготовить неизменяемый локальный план",exact=True)
        expect(prepare).to_be_disabled();chooser.select_option(hid);expect(stored.get_by_text("Закрепляемый локальный импорт Canonry Agent Journey проверен.",exact=True)).to_be_visible(timeout=20000);expect(prepare).to_be_disabled()
        prior_chooser.select_option(did);expect(stored.get_by_text("Закрепляемый локальный импорт Elmo Audit Manifest проверен.",exact=True)).to_be_visible(timeout=20000);expect(prepare).to_be_enabled()
        def prepare_plan():
            with page.expect_response(lambda r:r.url==base+plan_path and r.request.method=="POST",timeout=30000) as response:prepare.click()
            assert response.value.status==201;plan=response.value.json();assert plan["evaluatorRevision"]=="stored-import-evaluator-v23"
            expect(stored.get_by_role("region",name="Неизменяемый локальный план",exact=True)).to_be_visible(timeout=20000);return plan
        frozen=prepare_plan();assert set(frozen["ruleIds"])==set(frozen["supportedRuleIds"])=={"S-02","S-01"} and not frozen["unsupportedRuleIds"]
        assert len(frozen["sources"])==2;hs=next(x for x in frozen["sources"] if x["source"]=="CANONRY_AGENT_JOURNEY_OWNER");ds=next(x for x in frozen["sources"] if x["source"]=="ELMO_AUDIT_MANIFEST_OWNER")
        assert len(hs)==15 and hs["importId"]==hid and hs["freshness"]=="FRESH" and hs["observationAt"]==journey_receipt["windowStart"] and hs["ageBasis"]=="OWNER_DECLARED_JOURNEY_WINDOW_START" and hs["receiptSummary"]=={k:v for k,v in journey_receipt.items() if k!="rows"}
        assert ds["importId"]==did and ds["freshness"]=="FRESH" and len(ds)==15 and ds["observationAt"]==prior_receipt["auditedAt"] and ds["ageBasis"]=="OWNER_DECLARED_REPORT_END" and ds["receiptSummary"]=={k:v for k,v in prior_receipt.items() if k not in ("checks","pages")}
        submit=stored.get_by_role("button",name="Выполнить локальную оценку сохранённых импортов",exact=True);expect(submit).to_be_disabled()
        def acknowledge():stored.get_by_role("checkbox",name=re.compile("^Подтверждаю локальную оценку только закреплённых")).check()
        acknowledge();expect(submit).to_be_enabled();submit.click()
        expect(stored.get_by_text("Исход регистрации требует проверки.",exact=False)).to_be_visible(timeout=30000)
        first=read(run_path);assert first["total"]==1;rid=first["items"][0]["runId"]
        stored_ref=page.evaluate("Object.entries(sessionStorage).filter(([k])=>k.startsWith('adops:s6a:stored:')).map(([,v])=>JSON.parse(v))")
        assert len(stored_ref)==1 and set(stored_ref[0])=={"planId","planHash","key"} and stored_ref[0]["planId"]==frozen["planId"]
        for term in (*forbidden_raw,journey_receipt["rows"][0]["pathSha256"],journey_receipt["rows"][0]["verificationManifestSha256"],journey_receipt["nativeFileSha256"]):
            assert page.evaluate("t=>!JSON.stringify({...sessionStorage,...localStorage}).includes(t)",term)
        def reselect():
            page.reload(wait_until="domcontentloaded");expect(page.get_by_text("Версия каталога: 2026-12-23-v1",exact=True)).to_be_visible(timeout=20000)
            page.get_by_role("combobox",name="Рабочая область",exact=True).select_option(value=workspace);page.get_by_role("combobox",name="Проект",exact=True).select_option(value=p)
            expect(page.get_by_role("heading",name=project_name,exact=True)).to_be_visible(timeout=20000)
        reselect();page.get_by_role("button",name="Создать новую версию настроек",exact=True).click()
        pages=page.get_by_label("Лимит страниц",exact=True);old=pages.input_value();pages.fill("123" if old!="123" else "124")
        page.get_by_role("button",name="Сохранить новую версию",exact=True).click();expect(page.get_by_text(re.compile("^Версия настроек №2 ·"))).to_be_visible(timeout=20000)
        new_cfg=read(project_path)["configVersionId"];assert new_cfg!=cfg;expect(page.get_by_text("Версия настроек №2 · "+new_cfg,exact=True)).to_be_visible(timeout=20000)
        recover=stored.get_by_role("button",name="Проверить попытку / повторить тот же локальный запуск",exact=True);deadline=time.monotonic()+30
        while not recover.is_visible() and time.monotonic()<deadline:
            if opener.is_visible():
                try:opener.click(timeout=1000)
                except PlaywrightTimeoutError:pass
            page.wait_for_timeout(100)
        expect(recover).to_be_visible(timeout=1000)
        with page.expect_response(lambda r:r.url==base+run_path and r.request.method=="POST",timeout=30000) as response:recover.click()
        assert response.value.status==201 and response.value.json()["runId"]==rid
        result=stored.get_by_role("region",name="Результаты локальной оценки",exact=True);expect(result.get_by_role("heading",name="Доказательства (43)",exact=True)).to_be_visible(timeout=20000)
        rr=read(run_path+"/"+rid+"/rules")["items"];ev=read(run_path+"/"+rid+"/evidence")["items"];byrule={r["ruleId"]:r for r in rr};byid={e["evidenceId"]:e for e in ev}
        hr=byrule["S-02"];assert len(hr)==10 and hr["reasonCodes"]==["RETAINED_CANONRY_AGENT_JOURNEY_ERROR_SEQUENCE"] and hr["matchedEvidenceCount"]==4 and hr["omittedEvidenceCount"]==0
        assert set(hr["missingSources"])=={"ACTUAL_AGENT_AUTHENTICATION","ACTUAL_HTTP_RESPONSE_VERIFICATION","ACTUAL_TASK_SESSION_CONTINUITY","INDEPENDENT_NATIVE_REPORT_VERIFICATION","REPRESENTATIVE_SEQUENCE_COVERAGE"}
        he=[byid[x] for x in hr["evidenceIds"]];assert [e["ordinal"] for e in he]==[1,2,3,4] and all(len(e)==8 and e["kind"]=="CANONRY_AGENT_EVENT_ROW" and e["source"]=="CANONRY_AGENT_JOURNEY_OWNER" and e["importId"]==hid and e["normalizedSha256"]==hs["normalizedSha256"] and e["sourceTrust"]=="OWNER_UPLOADED_UNVERIFIED" for e in he)
        assert [e["canonryAgentJourneyRow"] for e in he]==journey_receipt["rows"] and min(e["ordinal"] for e in he if 400<=e["canonryAgentJourneyRow"]["reportedStatus"]<=599)==2
        dr=byrule["S-01"];assert len(dr)==10 and dr["matchedEvidenceCount"]==39 and all(byid[e]["kind"]=="ELMO_AUDIT_MANIFEST_ROW" and byid[e]["normalizedSha256"]==ds["normalizedSha256"] for e in dr["evidenceIds"])
        assert [byid[e]["elmoAuditManifestRow"] for e in dr["evidenceIds"]]==prior_receipt["checks"] and set(dr["evidenceIds"]).isdisjoint(hr["evidenceIds"])
        assert all(r["status"]=="COMPLETED" and r["verdict"]=="PARTIAL" and r["complete"] is False and r["authorizesMetricPass"] is False for r in rr)
        s02=result.get_by_label("Сохранённая последовательность Canonry Agent Journey S-02",exact=True)
        expect(s02.get_by_text("Первая заявленная HTTP-ошибка в сохранённой последовательности: строка №2.",exact=True)).to_be_visible(timeout=20000)
        for row in journey_receipt["rows"]:
            expect(s02.get_by_text(f"Исходная строка №{row['ordinal']} · UTC {row['observedAt']} · заявленный статус HTTP {row['reportedStatus']} · заявленные метки {row['reportedVerificationStatus']}/{row['reportedTrust']} (не доказательство фактической идентичности или ответа).",exact=True)).to_be_visible()
            expect(s02.get_by_role("link",name=f"Строка №{row['ordinal']}",exact=True)).to_have_count(1)
        expect(s02.get_by_text("Заявленное начало окна (UTC; не фактическое начало сессии):",exact=False)).to_be_visible()
        assert all(term not in result.inner_text() for term in forbidden_raw)

        # UI8 actual historical V23: generic masked index, no typed row or native receipt.
        dash=page.get_by_role("region",name="Сводный аудит",exact=True);dash.get_by_role("button",name="Открыть сводный аудит",exact=True).click()
        sel=dash.locator("#summary-stored");expect(sel.locator("option[value='"+rid+"']")).to_have_count(1,timeout=20000);expect(sel).to_have_value("");sel.select_option(rid)
        dash.get_by_role("button",name="Собрать сводку из выбранных данных",exact=True).click();expect(dash.get_by_role("region",name="Собранная сводка аудита",exact=True)).to_be_visible(timeout=30000)
        expect(dash.get_by_text("Заявленное начало окна (UTC; не фактическое начало сессии)",exact=False).first).to_be_visible(timeout=20000)
        with page.expect_download(timeout=20000) as downloaded:dash.get_by_role("button",name="Скачать JSON-снимок сводного аудита",exact=True).click()
        path=downloaded.value.path();assert path is not None;dump=path.read_text();snapshot=json.loads(dump);assert snapshot["schemaVersion"]=="adops-dashboard-v8"
        index=snapshot["stored"];assert index["run"]["coverage"]=={"numerator":0,"denominator":2,"value":0} and index["run"]["quality"] is None
        assert {e["ordinal"] for e in index["evidence"] if e["kind"]=="ELMO_AUDIT_MANIFEST_ROW"}==set(range(1,40))
        je=[e for e in index["evidence"] if e["kind"]=="CANONRY_AGENT_EVENT_ROW"];assert {e["ordinal"] for e in je}=={1,2,3,4} and all(len(e)==7 for e in je)
        for forbidden in ("canonryAgentJourneyRow","elmoAuditManifestRow","pathSha256","verificationManifestSha256","reportedTrustReasons","reportedVerificationStatus","reportedStatus","reportedTrust","firstErrorOrdinal","receiptSummary","nativeFileSha256","pageUrlSha256","checkId","group"):
            assert json.dumps(forbidden)+":" not in json.dumps(snapshot,separators=(",",":"))
        for raw_preimage in (*forbidden_raw,journey_receipt["rows"][0]["pathSha256"],journey_receipt["rows"][0]["verificationManifestSha256"]):assert raw_preimage not in dump
        dash.get_by_role("button",name="Закрыть сводный аудит",exact=True).click()
        select_rules();expect(chooser).to_have_value("");assert chooser.locator("option[value='"+hid+"']").count()==0
        for variant,reason in (("stale","FRESH_COMPATIBLE_CANONRY_AGENT_JOURNEY_REQUIRED"),("ordinary","NO_REPORTED_CANONRY_AGENT_JOURNEY_HTTP_ERROR"),("mixed","RETAINED_CANONRY_AGENT_JOURNEY_SEQUENCE_INSUFFICIENT")):
            close_stored();other=upload("Canonry Agent Journey",variant);open_stored();stored.get_by_role("button",name="Снять выбор правил",exact=True).click();select_rules();chooser.select_option(other["importId"]);expect(stored.get_by_text("Закрепляемый локальный импорт Canonry Agent Journey проверен.",exact=True)).to_be_visible(timeout=20000)
            stored.get_by_label("Максимальный возраст источника (дней)",exact=True).fill("90")
            other_plan=prepare_plan();assert len(other_plan["sources"])==1 and other_plan["sources"][0]["freshness"]==("STALE" if variant=="stale" else "FRESH")
            acknowledge()
            with page.expect_response(lambda r:r.url==base+run_path and r.request.method=="POST",timeout=30000) as response:submit.click()
            assert response.value.status==201;other_run=response.value.json()["runId"];expect(result.get_by_role("heading",name="Доказательства (0)",exact=True)).to_be_visible(timeout=20000)
            expect(result.get_by_label("Сохранённая последовательность Canonry Agent Journey S-02",exact=True).get_by_text("Нет подходящей сохранённой последовательности; это не подтверждает успех или отсутствие ошибки.",exact=True)).to_be_visible()
            rows=read(run_path+"/"+other_run+"/rules")["items"];assert len(rows)==1 and all(r["verdict"]=="NO_DATA" and r["ruleId"]=="S-02" and r["reasonCodes"]==[reason] and r["matchedEvidenceCount"]==0 and r["omittedEvidenceCount"]==0 and r["complete"] is False and r["authorizesMetricPass"] is False and len(r)==10 for r in rows)
            assert not read(run_path+"/"+other_run+"/evidence")["items"]
        close_stored();current_prior=upload("Elmo Audit Manifest","positive")
        open_stored();stored.get_by_role("button",name="Снять выбор правил",exact=True).click();select_rules(True);expect(chooser).to_have_value("")
        prior_chooser.select_option(current_prior["importId"]);expect(stored.get_by_text("Закрепляемый локальный импорт Elmo Audit Manifest проверен.",exact=True)).to_be_visible(timeout=20000)
        missing_plan=prepare_plan();assert len(missing_plan["sources"])==1 and missing_plan["sources"][0]["source"]=="ELMO_AUDIT_MANIFEST_OWNER"
        acknowledge()
        with page.expect_response(lambda r:r.url==base+run_path and r.request.method=="POST",timeout=30000) as response:submit.click()
        assert response.value.status==201;missing_run=response.value.json()["runId"];mr={r["ruleId"]:r for r in read(run_path+"/"+missing_run+"/rules")["items"]}
        assert mr["S-02"]["verdict"]=="NO_DATA" and mr["S-02"]["reasonCodes"]==["FRESH_COMPATIBLE_CANONRY_AGENT_JOURNEY_REQUIRED"] and mr["S-02"]["matchedEvidenceCount"]==0 and mr["S-02"]["omittedEvidenceCount"]==0 and not mr["S-02"]["evidenceIds"] and mr["S-01"]["verdict"]=="PARTIAL"
        # Current valid new source must not authorize old-only V22 request.
        csrf=page.request.get(base+"/api/v1/csrf",headers={"Accept":"application/json"},max_redirects=0,timeout=20000);assert csrf.status==200;token=csrf.json()
        bad={"configVersionId":new_cfg,"catalogVersionId":"2026-12-23-v1","ruleIds":["S-01"],"sourceImports":[{"source":"CANONRY_AGENT_JOURNEY_OWNER","importId":other["importId"]}],"maxAgeDays":30,"importantUrlSha256":[]}
        rejected=page.request.post(base+plan_path,data=bad,headers={"Accept":"application/json","Content-Type":"application/json","X-Workspace-Id":workspace,token["headerName"]:token["token"]},max_redirects=0,timeout=20000);assert rejected.status==400 and rejected.json()["code"]=="INVALID_STORED_PLAN"
        foreign=page.request.get(base+traffic_commit+"/"+hid,headers={"Accept":"application/json","X-Workspace-Id":str(uuid.uuid4())},max_redirects=0,timeout=20000);assert foreign.status in (403,404)
        viewer=True;reselect();open_stored();expect(stored.get_by_text("Режим чтения: локальные планы и запуски создаёт только владелец.",exact=True)).to_be_visible(timeout=20000);expect(chooser).to_have_count(0);expect(prepare).to_have_count(0)
        stored.get_by_role("button",name=re.compile(re.escape(rid)+"$")).click();expect(result.get_by_role("heading",name="Доказательства (43)",exact=True)).to_be_visible(timeout=20000)
        expect(result.get_by_label("Сохранённая последовательность Canonry Agent Journey S-02",exact=True).get_by_text("Первая заявленная HTTP-ошибка в сохранённой последовательности: строка №2.",exact=True)).to_be_visible()
        assert len(uploads)==len(commits)==6 and len(plans)==5 and len(runs)==6 and runs[0]==runs[1] and read(run_path)["total"]==5 and not blocked and not leaks
        assert read("/api/v1/catalog/versions/current/evaluation-paths/v2")["supportedEvaluationPathCount"]==100 and read("/api/v1/catalog/versions/current/evaluation-paths")["supportedEvaluationPathCount"]==62
        print("Browser S6z actual local API V23 synthetic retimed Canonry Agent Journey all four rows and first reported error ordinal two, V22 manifest residual, exact sealed stale and ordinary/mixed/absent cases, frozen F5, masked UI8 export; mocked viewer UI only; no provider or target navigation.")
    finally:browser.close()
