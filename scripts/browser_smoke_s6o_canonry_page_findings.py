"""V044 actual loopback API/browser with disposable synthetic Canonry receipt seed.
The SQL helper executes normal V013 lifecycle triggers through the isolated dev DB role.
Restricted runtime authorization is separately exercised by actual PostgreSQL tests.
No genuine provider request, real target navigation, new import endpoint or disabled guard."""
import os,re,time,json,subprocess,uuid
from pathlib import Path
from datetime import datetime,timedelta
from zoneinfo import ZoneInfo
from urllib.parse import urlparse
from playwright.sync_api import sync_playwright,expect,TimeoutError as PlaywrightTimeoutError
if os.environ.get("ADOPS_SMOKE")!="fixture" or os.environ.get("ADOPS_CANONRY_PAGE_FINDING_STORED_EVAL_UI_SMOKE")!="fixture" or os.environ.get("ADOPS_DEV_USERNAME")!="fixture-owner":
    raise SystemExit("Explicit isolated fixture opt-in required")
base=os.environ.get("ADOPS_SMOKE_WEB_URL","http://127.0.0.1:13000").rstrip("/")
origin=urlparse(base)
if not (origin.scheme=="http" and origin.hostname=="127.0.0.1" and origin.port and not(origin.path or origin.username or origin.password or origin.query or origin.fragment)):raise SystemExit("Loopback fixture only")
workspace="d5c0b9d8-4a56-37cd-bc1b-6d0c1306575b";project_name="V044 Synthetic Fixture "+str(time.time_ns())
helper=Path(__file__).resolve().parent/"fixtures"/"v044_canonry_receipt.sql"
with sync_playwright() as pw:
    path=os.environ.get("ADOPS_CHROMIUM");browser=pw.chromium.launch(**({"executable_path":path} if path else {}),timeout=20000)
    try:
        context=browser.new_context(viewport={"width":1440,"height":900},service_workers="block")
        blocked,plans,runs,leaks=[],[],[],[]
        plan_path=run_path=config_path=gsc_preview=gsc_commit=None;viewer=False
        def local_only(route):
            req=route.request;u=urlparse(req.url)
            if (u.scheme,u.hostname,u.port)!=(origin.scheme,origin.hostname,origin.port):blocked.append("external origin");route.abort();return
            if viewer and u.path=="/api/v1/workspaces" and req.method=="GET":
                response=route.fetch(max_redirects=0);assert response.status==200;body=response.json()
                for item in body["items"]:
                    if item["id"]==workspace:item["role"]="VIEWER"
                route.fulfill(response=response,json=body);return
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
            if req.method!="GET" and u.path not in ("/login","/api/v1/projects",config_path,gsc_preview,gsc_commit):
                blocked.append("unexpected mutation");route.abort();return
            route.continue_()
        context.route("**/*",local_only);page=context.new_page()
        def guard(text):
            if any(term in text for term in ("fixture-project","fixture-run","fixture-node","V044 synthetic request","V044 synthetic response")):leaks.append("raw fixture log")
        page.on("console",lambda m:guard(m.text));page.on("pageerror",lambda e:guard(str(e)))
        page.goto(base+"/",wait_until="domcontentloaded");page.get_by_role("link",name="Войти",exact=True).click()
        page.locator("input[name=username]").fill("fixture-owner");page.locator("input[name=password]").fill(os.environ["ADOPS_DEV_PASSWORD"]);page.locator("button[type=submit]").click()
        expect(page.get_by_text("Версия каталога: 2026-12-23-v1",exact=True)).to_be_visible(timeout=20000);page.get_by_role("combobox",name="Рабочая область",exact=True).select_option(value=workspace)
        page.get_by_label("Название",exact=True).fill(project_name);page.get_by_label("Адрес сайта",exact=True).fill("https://example.com/")
        page.get_by_role("button",name="Создать проект",exact=True).click();expect(page.get_by_role("heading",name=project_name,exact=True)).to_be_visible(timeout=20000)
        selector=page.get_by_role("combobox",name="Проект",exact=True);option=selector.locator("option").filter(has_text=re.compile(rf"^{re.escape(project_name)} · версия 1$"));expect(option).to_have_count(1)
        p=option.get_attribute("value");assert p and re.fullmatch(r"[a-f0-9-]{36}",p);project_path="/api/v1/projects/"+p;canonry_path=project_path+"/canonry-imports";plan_path=project_path+"/stored-import-plans";run_path=project_path+"/stored-import-runs";config_path=project_path+"/config-versions";gsc_preview=project_path+"/gsc-page-import-previews";gsc_commit=project_path+"/gsc-page-imports"
        def read(endpoint):
            response=page.request.get(base+endpoint,headers={"Accept":"application/json","X-Workspace-Id":workspace},max_redirects=0,timeout=20000);assert response.status==200;return response.json()
        actor=read("/api/v1/me")["username"];assert actor=="fixture-owner"
        cfg=read(project_path)["configVersionId"];assert read(canonry_path)=={"items":[],"total":0}
        def seed(config,variant='fresh'):
            iid=str(uuid.uuid4())
            cmd=["docker","compose","exec","-T","db","psql","-qAt","-U",os.environ.get("POSTGRES_USER","adops_dev"),"-d",os.environ.get("POSTGRES_DB","adops"),"-v","workspace="+workspace,"-v","project="+p,"-v","config="+config,"-v","owner="+actor,"-v","import_id="+iid,"-v","fixture_token=V044_LOCAL_SYNTHETIC_ONLY","-v","fixture_variant="+variant,"-f","/dev/stdin"]
            completed=subprocess.run(cmd,input=helper.read_bytes(),capture_output=True,timeout=60)
            assert completed.returncode==0 and completed.stdout.decode().strip().splitlines()[-1]==iid,"Synthetic normal-lifecycle SQL fixture failed"
            return iid
        iid=seed(cfg);receipt=read(canonry_path+"/"+iid);assert receipt["status"]=="COMPLETED" and receipt["result"]["crawl"]["engineVersion"]=="8.2.0"
        stored=page.get_by_role("region",name="Локальная оценка сохранённых импортов",exact=True)
        def open_stored():
            opener=stored.get_by_role("button",name="Открыть локальную оценку",exact=True)
            if opener.count():opener.click()
        def close_stored():
            close=stored.get_by_role("button",name="Закрыть локальную оценку",exact=True)
            if close.count():close.click()
        def select_rules():stored.get_by_role("button",name="Добавить 3 правила сохранённых находок Canonry",exact=True).click()
        def reselect():
            page.reload(wait_until="domcontentloaded");expect(page.get_by_text("Версия каталога: 2026-12-23-v1",exact=True)).to_be_visible(timeout=20000)
            page.get_by_role("combobox",name="Рабочая область",exact=True).select_option(value=workspace);page.get_by_role("combobox",name="Проект",exact=True).select_option(value=p)
            expect(page.get_by_role("heading",name=project_name,exact=True)).to_be_visible(timeout=20000)
        reselect();open_stored()
        old=stored.get_by_label("Сохранённый импорт Canonry",exact=True);old.select_option("__manual");stored.get_by_label("Точный UUID импорта Canonry",exact=True).fill(iid)
        chooser=stored.get_by_label("Подтверждённый локальный импорт Canonry",exact=True)
        select_rules();expect(chooser).to_have_value("");expect(old).to_have_count(0);assert chooser.locator("option[value='__manual']").count()==0
        prepare=stored.get_by_role("button",name="Подготовить неизменяемый локальный план",exact=True);expect(prepare).to_be_disabled()
        stored.get_by_text('Выбор правил каталога',exact=True).click();stored.get_by_label('Поиск правил локальной оценки',exact=True).fill('M-12');stored.get_by_role('checkbox',name=re.compile(r'^M-12 ·')).check()
        chooser.select_option(iid);expect(stored.get_by_text("Закрепляемый локальный импорт Canonry проверен.",exact=False)).to_be_visible(timeout=20000)
        def prepare_plan():
            with page.expect_response(lambda r:r.url==base+plan_path and r.request.method=="POST",timeout=30000) as response:prepare.click()
            assert response.value.status==201;plan=response.value.json();assert plan["evaluatorRevision"]=="stored-import-evaluator-v13"
            expect(stored.get_by_role("region",name="Неизменяемый локальный план",exact=True)).to_be_visible(timeout=20000);return plan
        frozen=prepare_plan();assert set(frozen["ruleIds"])==set(frozen["supportedRuleIds"])=={"M-76","F-12","N-43","M-12"} and not frozen["unsupportedRuleIds"]
        source=frozen["sources"][0];assert len(source)==11 and source["source"]=="CANONRY" and source["importId"]==iid and source["freshness"]=="FRESH"
        submit=stored.get_by_role("button",name="Выполнить локальную оценку сохранённых импортов",exact=True);expect(submit).to_be_disabled()
        page.evaluate("expiry=>{const original=Date.now.bind(Date);const shift=Date.parse(expiry)+86400000-original();Date.now=()=>original()+shift}",frozen["expiresAt"])
        def acknowledge():stored.get_by_role("checkbox",name=re.compile("^Подтверждаю локальную оценку только закреплённых")).check()
        acknowledge();expect(stored.get_by_text("По часам браузера срок плана мог истечь;",exact=False)).to_be_visible();expect(submit).to_be_enabled();submit.click()
        expect(stored.get_by_text("Исход регистрации требует проверки.",exact=False)).to_be_visible(timeout=30000)
        first=read(run_path);assert first["total"]==1;rid=first["items"][0]["runId"]
        stored_ref=page.evaluate("Object.entries(sessionStorage).filter(([k])=>k.startsWith('adops:s6a:stored:')).map(([,v])=>JSON.parse(v))")
        assert len(stored_ref)==1 and set(stored_ref[0])=={"planId","planHash","key"} and stored_ref[0]["planId"]==frozen["planId"]
        for term in ("fixture-project","fixture-run",receipt["result"]["pages"][0]["urlSha256"]):assert page.evaluate("t=>!JSON.stringify({...sessionStorage,...localStorage}).includes(t)",term)
        reselect()
        page.get_by_role("button",name="Создать новую версию настроек",exact=True).click();pages=page.get_by_label("Лимит страниц",exact=True);old_pages=pages.input_value();pages.fill("123" if old_pages!="123" else "124")
        page.get_by_role("button",name="Сохранить новую версию",exact=True).click();expect(page.get_by_text(re.compile("^Версия настроек №2 ·"))).to_be_visible(timeout=20000);new_cfg=read(project_path)["configVersionId"];assert new_cfg!=cfg
        expect(page.get_by_text("Версия настроек №2 · "+new_cfg,exact=True)).to_be_visible(timeout=20000)
        recover=stored.get_by_role("button",name="Проверить попытку / повторить тот же локальный запуск",exact=True)
        opener=stored.get_by_role("button",name="Открыть локальную оценку",exact=True)
        # Config rollover remounts the keyed panel. Never mistake a transient old
        # expanded panel for the newly mounted state's explicit open control.
        deadline=time.monotonic()+30
        while not recover.is_visible() and time.monotonic()<deadline:
            if opener.is_visible():
                try:opener.click(timeout=1000)
                except PlaywrightTimeoutError:pass
            page.wait_for_timeout(100)
        expect(recover).to_be_visible(timeout=1000)
        with page.expect_response(lambda r:r.url==base+run_path and r.request.method=="POST",timeout=30000) as response:recover.click()
        assert response.value.status==201 and response.value.json()["runId"]==rid
        result=stored.get_by_role("region",name="Результаты локальной оценки",exact=True);expect(result.get_by_role("heading",name="Доказательства (4)",exact=True)).to_be_visible(timeout=20000)
        expect(result.get_by_text("Сохранённая находка Canonry, требуется проверка",exact=True)).to_have_count(3)
        rr=read(run_path+"/"+rid+"/rules")["items"];ev=read(run_path+"/"+rid+"/evidence")["items"];byid={e["evidenceId"]:e for e in ev};assert set(r["ruleId"] for r in rr)=={"M-76","F-12","N-43","M-12"};legacy=next(r for r in rr if r["ruleId"]=="M-12");rr=[r for r in rr if r["ruleId"]!="M-12"]
        pairs=[r["canonryIssueWitnessGroups"][0] for r in rr];assert len({g["pageEvidenceId"] for g in pairs})==1 and len({g["issueEvidenceId"] for g in pairs})==3 and pairs[0]["pageEvidenceId"] in legacy["evidenceIds"]
        for r,g in zip(rr,pairs):
            assert r["verdict"]=="PARTIAL" and r["complete"] is False and r["authorizesMetricPass"] is False and r["matchedEvidenceCount"]==2 and r["omittedEvidenceCount"]==0 and len(r["canonryIssueWitnessGroups"])==1
            assert len(g)==11 and g["kind"]=="CANONRY_RETAINED_PAGE_FINDING" and g["exampleOrdinal"]==g["pageOrdinal"]==1 and byid[g["issueEvidenceId"]]["ordinal"]==g["issueOrdinal"] and byid[g["pageEvidenceId"]]["kind"]=="PAGE" and r["evidenceIds"]==[g["issueEvidenceId"],g["pageEvidenceId"]]
        select_rules();expect(chooser).to_have_value("");assert chooser.locator("option[value='"+iid+"']").count()==0
        close_stored();new_cfg=read(project_path)["configVersionId"];stale=seed(new_cfg,'stale');old_engine=seed(new_cfg,'old-engine');reselect();open_stored()
        for fixture_id in (stale,old_engine):
            stored.get_by_role('button',name='Снять выбор правил',exact=True).click();select_rules();chooser.select_option(fixture_id);expect(stored.get_by_text("Закрепляемый локальный импорт Canonry проверен.",exact=False)).to_be_visible(timeout=20000)
            stored.get_by_label("Максимальный возраст источника (дней)",exact=True).fill('90');old_plan=prepare_plan();assert old_plan['sources'][0]['freshness']=='FRESH'
            acknowledge()
            with page.expect_response(lambda r:r.url==base+run_path and r.request.method=='POST',timeout=30000) as response:submit.click()
            assert response.value.status==201;old_id=response.value.json()['runId'];expect(result.get_by_role('heading',name='Доказательства (0)',exact=True)).to_be_visible(timeout=20000)
            assert all(r['verdict']=='NO_DATA' and r['reasonCodes']==['CANONRY_SOURCE_MISSING_STALE_OR_UNSUPPORTED'] and r['canonryIssueWitnessGroups']==[] for r in read(run_path+'/'+old_id+'/rules')['items'])
        close_stored()
        gsc=page.get_by_role("region",name="GSC — ручная загрузка отчёта PAGE",exact=True);gsc.get_by_role("button",name="Открыть ручной импорт GSC",exact=True).click()
        today=datetime.now(ZoneInfo("America/Los_Angeles")).date();gsc.get_by_label("Ресурс GSC (точная URL-prefix или sc-domain)",exact=True).fill("https://example.com/");gsc.get_by_label("Начало периода PT",exact=True).fill((today-timedelta(days=7)).isoformat());gsc.get_by_label("Конец периода PT",exact=True).fill((today-timedelta(days=1)).isoformat())
        gsc.get_by_role("checkbox",name=re.compile("^Подтверждаю, что отчёт содержит только")).check()
        gsc.get_by_label("Выбрать локальный CSV отчёта GSC",exact=True).set_input_files({"name":"s6n-synthetic.csv","mimeType":"text/csv","buffer":b"Page,Clicks,Impressions,CTR,Position\nhttps://example.com/synthetic-gsc,1,10,10%,2.3\n"})
        for label,index in (("Страница (URL)",0),("Клики",1),("Показы",2),("CTR",3),("Позиция",4)):gsc.get_by_role("combobox",name="Столбец: "+label,exact=True).select_option(value=str(index))
        gsc.get_by_role("button",name="Подготовить предпросмотр CSV GSC",exact=True).click();expect(gsc.get_by_role("region",name="Предпросмотр импорта GSC",exact=True)).to_be_visible(timeout=20000)
        gsc.get_by_role("checkbox",name=re.compile("^Подтверждаю ручную загрузку")).check()
        with page.expect_response(lambda r:r.url==base+gsc_commit and r.request.method=="POST",timeout=30000) as response:gsc.get_by_role("button",name="Сохранить ручной импорт GSC",exact=True).click()
        assert response.value.status==201;gid=response.value.json()["importId"];expect(gsc.get_by_text("Ручной отчёт сохранён как неподтверждённый источник.",exact=True)).to_be_visible(timeout=20000)
        open_stored();stored.get_by_role('button',name='Снять выбор правил',exact=True).click();select_rules();expect(chooser).to_have_value("");expect(prepare).to_be_disabled()
        stored.get_by_label("Сохранённый импорт GSC PAGE CSV (ручной, неподтверждённый)",exact=True).select_option(gid)
        missing_plan=prepare_plan();assert len(missing_plan["sources"])==1 and missing_plan["sources"][0]["source"]=="GSC_PAGE_CSV"
        acknowledge()
        with page.expect_response(lambda r:r.url==base+run_path and r.request.method=="POST",timeout=30000) as response:submit.click()
        assert response.value.status==201;missing_run=response.value.json()["runId"]
        assert all(r["verdict"]=="NO_DATA" and r["reasonCodes"]==["CANONRY_SOURCE_MISSING_STALE_OR_UNSUPPORTED"] and r["canonryIssueWitnessGroups"]==[] for r in read(run_path+"/"+missing_run+"/rules")["items"])
        viewer=True;reselect();open_stored();expect(stored.get_by_text("Режим чтения: локальные планы и запуски создаёт только владелец.",exact=True)).to_be_visible(timeout=20000);expect(chooser).to_have_count(0);expect(prepare).to_have_count(0)
        stored.get_by_role("button",name=re.compile(re.escape(rid)+"$")).click();expect(result.get_by_role("heading",name="Доказательства (4)",exact=True)).to_be_visible(timeout=20000)
        assert len(plans)==4 and len(runs)==5 and runs[0]==runs[1] and read(run_path)["total"]==4 and not blocked and not leaks
        print("Browser S6o actual loopback API V13: synthetic normal-lifecycle dev DB receipt seed, explicit selection, shared ISSUE/PAGE, exact F5 after config rotation, stale/old-engine/missing NO_DATA, mocked viewer role UI; zero provider requests.")
    finally:browser.close()
