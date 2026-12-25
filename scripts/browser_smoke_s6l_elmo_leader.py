"""Loopback Chromium V10 UI contract with synthetic completed Elmo receipts.
Stored-only endpoint responses are intercepted; authoritative PostgreSQL is tested separately.
No provider/import activation or external navigation. Explicit fixture opt-in.
"""
import os,re,time,uuid,hashlib
from datetime import datetime,timedelta,timezone
from urllib.parse import urlparse
from playwright.sync_api import sync_playwright,expect
if os.environ.get("ADOPS_SMOKE")!="fixture" or os.environ.get("ADOPS_ELMO_LEADER_STORED_EVAL_UI_SMOKE")!="fixture" or os.environ.get("ADOPS_DEV_USERNAME")!="fixture-owner":
    raise SystemExit("Explicit isolated fixture opt-in required")
base=os.environ.get("ADOPS_SMOKE_WEB_URL","http://127.0.0.1:13000").rstrip("/")
origin=urlparse(base)
if not (origin.scheme=="http" and origin.hostname=="127.0.0.1" and origin.port and not(origin.path or origin.username or origin.password or origin.query or origin.fragment)):
    raise SystemExit("Loopback fixture only")
workspace="d5c0b9d8-4a56-37cd-bc1b-6d0c1306575b"
project_name="UI-S6l-"+str(time.time_ns())
def uid():return str(uuid.uuid4())
def h(s):return hashlib.sha256(s.encode()).hexdigest()
def iso(t):return t.isoformat(timespec="microseconds").replace("+00:00","Z")
now=datetime.now(timezone.utc);observed=now-timedelta(hours=2);started=observed+timedelta(minutes=1);finished=started+timedelta(minutes=1)
leader=h("synthetic-exact-leader");other=h("synthetic-other-leader");hashes=sorted([leader,other]);binding=h("binding")
missing=["COMPETITOR_LEADERSHIP_VERIFICATION","HISTORICAL_PROMPT_INTENT","HISTORICAL_PROMPT_LANGUAGE_VERSION","MANUAL_CY_ARCHIVE","REPEATED_COMPARABLE_RESPONSES","RESPONSE_TEXT_CONTEXT","VERIFIED_ENTITY_DISAMBIGUATION"]
with sync_playwright() as pw:
    path=os.environ.get("ADOPS_CHROMIUM");browser=pw.chromium.launch(**({"executable_path":path} if path else {}),timeout=20000)
    try:
        context=browser.new_context(viewport={"width":1440,"height":900},service_workers="block")
        page=context.new_page();fixture={};blocked=[];plans=[];runs=[];reads=[]
        def local_only(route):
            req=route.request;u=urlparse(req.url)
            if (u.scheme,u.hostname,u.port)!=(origin.scheme,origin.hostname,origin.port):
                blocked.append("external origin");route.abort();return
            prefix=fixture.get("prefix")
            if prefix and u.path.startswith(prefix):
                endpoint=u.path.removeprefix(prefix)
                if endpoint.startswith("/elmo-imports"):
                    assert req.method=="GET" and not u.query
                    reads.append(endpoint)
                    if endpoint=="/elmo-imports":route.fulfill(json={"items":[fixture["imported"]],"total":1});return
                    assert endpoint=="/elmo-imports/"+fixture["imported"]["importId"];route.fulfill(json=fixture["imported"]);return
                if endpoint.startswith("/elmo") and req.method!="GET":blocked.append("Elmo mutation");route.abort();return
                if endpoint=="/stored-import-plans" and req.method=="POST":
                    b=req.post_data_json;assert b["elmoLeaderPolicy"]=={"ruleId":"F-17","leaderNameSha256":hashes} and set(b["ruleIds"])=={"F-17","M-V3"}
                    assert b["sourceImports"]==[{"source":"ELMO","importId":fixture["imported"]["importId"]}]
                    plans.append(b);at=datetime.now(timezone.utc)
                    plan={"planId":uid(),"planHash":h("frozen-plan"),"projectId":fixture["projectId"],"configVersionId":fixture["configId"],"catalogVersionId":"2026-12-23-v1","createdAt":iso(at),"expiresAt":iso(at+timedelta(minutes=15)),"mode":"STORED_IMPORT_ONLY","evaluatorRevision":"stored-import-evaluator-v10","ruleIds":b["ruleIds"],"sources":[fixture["source"]],"maxAgeDays":b["maxAgeDays"],"importantUrlSha256":[],"supportedRuleIds":b["ruleIds"],"unsupportedRuleIds":[],"elmoLeaderPolicy":b["elmoLeaderPolicy"]}
                    fixture["plan"]=plan;route.fulfill(status=201,json=plan);return
                if endpoint=="/stored-import-plans/"+fixture.get("plan",{}).get("planId","") and req.method=="GET":route.fulfill(json=fixture["plan"]);return
                if endpoint=="/stored-import-runs":
                    if req.method=="GET":route.fulfill(json={"items":[fixture["run"]] if fixture.get("run") else [],"total":1 if fixture.get("run") else 0});return
                    assert req.method=="POST"
                    plan=fixture["plan"];assert req.post_data_json=={"planId":plan["planId"],"planHash":plan["planHash"]}
                    k=req.headers.get("idempotency-key");assert k
                    runs.append(k)
                    if len(runs)==1:
                        at=iso(datetime.now(timezone.utc));fixture["run"]={"runId":uid(),"projectId":fixture["projectId"],"planId":plan["planId"],"mode":"STORED_IMPORT_ONLY","status":"COMPLETED_PARTIAL","configVersionId":fixture["configId"],"catalogVersionId":"2026-12-23-v1","createdAt":at,"finishedAt":at,"selected":2,"executionCounts":{"COMPLETED":2},"verdictCounts":{"PARTIAL":2},"coverage":{"numerator":0,"denominator":2,"value":0},"informative":0,"quality":None,"evaluatorRevision":"stored-import-evaluator-v10"};route.abort();return
                    assert len(runs)==2 and runs[0]==runs[1]
                    route.fulfill(status=201,json=fixture["run"]);return
                run_endpoint="/stored-import-runs/"+fixture.get("run",{}).get("runId","")
                if endpoint==run_endpoint:route.fulfill(json=fixture["run"]);return
                if endpoint==run_endpoint+"/rules":route.fulfill(json={"items":fixture["rules"],"total":2});return
                if endpoint==run_endpoint+"/evidence":route.fulfill(json={"items":[fixture["evidence"]],"total":1});return
                if endpoint=="/elmo-connection" and req.method=="GET":
                    # The unrelated existing Elmo import panel loads its local connection metadata on mount.
                    reads.append(endpoint);route.continue_();return
                if req.method!="GET":
                    blocked.append("unexpected project mutation or activation");route.abort();return
            route.continue_()
        context.route("**/*",local_only)
        page.goto(base+"/",wait_until="domcontentloaded")
        page.get_by_role("link",name="Войти",exact=True).click()
        page.locator("input[name=username]").fill("fixture-owner");page.locator("input[name=password]").fill(os.environ["ADOPS_DEV_PASSWORD"]);page.locator("button[type=submit]").click()
        expect(page.get_by_text("Версия каталога: 2026-12-23-v1",exact=True)).to_be_visible(timeout=20000)
        page.get_by_role("combobox",name="Рабочая область",exact=True).select_option(value=workspace)
        page.get_by_label("Название",exact=True).fill(project_name);page.get_by_label("Адрес сайта",exact=True).fill("https://example.com/")
        page.get_by_role("button",name="Создать проект",exact=True).click()
        expect(page.get_by_role("heading",name=project_name,exact=True)).to_be_visible(timeout=20000)
        project=page.get_by_role("combobox",name="Проект",exact=True);option=project.locator("option").filter(has_text=re.compile(rf"^{re.escape(project_name)} · версия 1$"));expect(option).to_have_count(1)
        p=option.get_attribute("value");assert p and re.fullmatch(r"[a-f0-9-]{36}",p);prefix="/api/v1/projects/"+p
        response=page.request.get(base+prefix,headers={"Accept":"application/json","X-Workspace-Id":workspace},max_redirects=0,timeout=20000);assert response.status==200;cv=response.json()["configVersionId"]
        iid=uid();prid=uid();eid=uid()
        obs={"providerRunId":prid,"observedAt":iso(observed),"ageSeconds":60,"model":None,"modelSha256":h("unknown-model"),"provider":None,"providerSha256":None,"webSearchEnabled":False,"country":None,"brandMentioned":True,"competitorsMentionedSha256":[leader,leader,other],"judgeState":"UNAVAILABLE_LEGACY","brandAssessment":None,"competitorAssessments":[],"answerState":"TEXT_RETAINED","answerSha256":h("synthetic-answer"),"answerChars":16,"webQueriesSha256":[],"citations":[{"urlSha256":h("url"),"domainSha256":h("domain"),"sameDomain":True,"citationIndex":0,"titlePresent":True}]}
        imported={"importId":iid,"projectId":p,"connectorId":uid(),"configVersionId":cv,"providerOrganizationId":"fixture-org","providerBrandId":"fixture-brand","providerPromptId":uid(),"expectedDomain":"example.com","bindingRevision":binding,"providerRunId":prid,"sourceVersion":"v0.8.2","status":"COMPLETED","createdAt":iso(started),"startedAt":iso(started),"finishedAt":iso(finished),"reason":None,"authorizesMetricPass":False,"result":{"observation":obs,"sources":[{"endpoint":e,"requestSha256":h(e+"request"),"rawResponseSha256":h(e+"response"),"rawResponseBytes":1,"fetchedAt":iso(started)} for e in ["ME","BRAND","RUN","BRAND_RECHECK"]],"normalizerRevision":"elmo-run-v2-relative-sha","historicalBrandDomainVerified":False,"sampleCoverageKnown":False,"language":None}}
        source={"source":"ELMO","importId":iid,"configVersionId":cv,"sourceVersion":"v0.8.2","normalizerRevision":"elmo-run-v2-relative-sha","bindingRevision":binding,"normalizedSha256":h("fixture-opaque-db-digest"),"importedAt":iso(finished),"observationAt":iso(observed),"ageBasis":"ELMO_RUN","freshness":"FRESH"}
        evidence={"evidenceId":eid,"source":"ELMO","importId":iid,"normalizedSha256":source["normalizedSha256"],"kind":"OBSERVATION","ordinal":None}
        common={"status":"COMPLETED","verdict":"PARTIAL","complete":False,"evidenceIds":[eid],"matchedEvidenceCount":1,"omittedEvidenceCount":0}
        rules=[dict(common,ruleId="F-17",reasonCodes=["OWNER_DECLARED_LEADER_SAME_RESPONSE_PROVIDER_LABEL_CANDIDATE"],missingSources=missing),dict(common,ruleId="M-V3",reasonCodes=["RETAINED_CITATION_OBSERVATION"],missingSources=["CITATION_TEXT","REPEATED_RUNS","MARKET_FILTERS","CITATION_CLASSIFICATION"])]
        fixture.update(prefix=prefix,projectId=p,configId=cv,imported=imported,source=source,evidence=evidence,rules=rules)
        def reselect():
            expect(page.get_by_text("Версия каталога: 2026-12-23-v1",exact=True)).to_be_visible(timeout=20000)
            page.get_by_role("combobox",name="Рабочая область",exact=True).select_option(value=workspace)
            page.get_by_role("combobox",name="Проект",exact=True).select_option(value=p)
            expect(page.get_by_role("heading",name=project_name,exact=True)).to_be_visible(timeout=20000)
        page.reload(wait_until="domcontentloaded");reselect()
        stored=page.get_by_role("region",name="Локальная оценка сохранённых импортов",exact=True)
        opener=stored.get_by_role("button",name="Открыть локальную оценку",exact=True);opener.click()
        chooser=stored.get_by_label("Сохранённый импорт Elmo",exact=True)
        expect(chooser.locator("option[value='__manual']")).to_have_count(1)
        stored.get_by_role("button",name="Добавить F-17 наблюдение Elmo",exact=True).click()
        expect(chooser.locator("option[value='__manual']")).to_have_count(0)
        prepare=stored.get_by_role("button",name="Подготовить неизменяемый локальный план",exact=True)
        expect(prepare).to_be_disabled()
        field=stored.get_by_label("SHA-256 имён лидеров F-17",exact=True)
        field.fill("synthetic-exact-leader");expect(field).to_have_value("");expect(prepare).to_be_disabled()
        field.fill(" ".join(reversed(hashes)));expect(prepare).to_be_disabled()
        stored.get_by_text("Выбор правил каталога",exact=True).click()
        stored.get_by_role("checkbox",name=re.compile(r"^M-V3 ·")).check()
        chooser.select_option(iid)
        expect(prepare).to_be_enabled(timeout=20000);prepare.click()
        plan_panel=stored.get_by_role("region",name="Неизменяемый локальный план",exact=True)
        expect(plan_panel.get_by_text(hashes[0],exact=True)).to_be_visible(timeout=20000)
        submit=stored.get_by_role("button",name="Выполнить локальную оценку сохранённых импортов",exact=True);expect(submit).to_be_disabled()
        stored.get_by_role("checkbox",name=re.compile(r"^Подтверждаю локальную оценку только закреплённых")).check();submit.click()
        expect(stored.get_by_text("Сохранена непроверенная попытка локальной оценки",exact=True)).to_be_visible(timeout=20000)
        for digest in hashes:assert not page.evaluate("(digest)=>Object.values(sessionStorage).some(v=>v.includes(digest))",digest)
        page.reload(wait_until="domcontentloaded");reselect();opener.click()
        expect(stored.get_by_text("Сохранена непроверенная попытка локальной оценки",exact=True)).to_be_visible(timeout=20000)
        stored.get_by_role("button",name="Проверить попытку / повторить тот же локальный запуск",exact=True).click()
        result=stored.get_by_role("region",name="Результаты локальной оценки",exact=True)
        expect(result.get_by_text("Совпадение меток бренда и заявленного лидера в одном сохранённом ответе; не доказанная ассоциация.",exact=True)).to_be_visible(timeout=20000)
        expect(result.get_by_role("heading",name="Доказательства (1)",exact=True)).to_be_visible()
        expect(result.locator("a[href='#stored-evidence-"+eid+"']")).to_have_count(2)
        assert len(plans)==1 and len(runs)==2 and runs[0]==runs[1] and "/elmo-imports/"+iid in reads and not blocked
        assert "synthetic-exact-leader" not in result.inner_text()
        print("V10 loopback Chromium mocked stored-only contract: exact policy, explicit source, shared witness and same-key F5 recovery PASS")
    finally:browser.close()
