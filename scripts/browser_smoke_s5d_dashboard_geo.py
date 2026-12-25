"""UI9 actual loopback fixture dashboard. Reuses explicit disposable S6r project
for genuine older stored history. GEO seed helper runs ordinary V016/V031
lifecycle and guards under isolated dev role (never real provider/capture).
All successful GEO history/detail reads use the real local API; no acquisition
or mutation from the dashboard. Restricted member authorization is also covered
by ElmoGeoSampleWorkflowPostgresTest."""
import json,os,re,time,uuid,subprocess
from pathlib import Path
from urllib.parse import urlparse
from playwright.sync_api import sync_playwright,expect,Error as PlaywrightError

if os.environ.get("ADOPS_SMOKE")!="fixture" or os.environ.get("ADOPS_DASHBOARD_GEO_UI_SMOKE")!="fixture" or os.environ.get("ADOPS_DEV_USERNAME")!="fixture-owner":
    raise SystemExit("Explicit isolated fixture opt-in required")
base=os.environ.get("ADOPS_SMOKE_WEB_URL","http://127.0.0.1:13000").rstrip("/")
origin=urlparse(base)
if not (origin.scheme=="http" and origin.hostname=="127.0.0.1" and origin.port and not(origin.path or origin.username or origin.password or origin.query or origin.fragment)):
    raise SystemExit("Loopback fixture only")
workspace="d5c0b9d8-4a56-37cd-bc1b-6d0c1306575b"
version="2026-12-23-v1"
uuid_re=re.compile(r"^[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}$")
top_keys="schemaVersion projectId assembledAt live crawlseo catalogVersion comparison canonry openseo elmo stored geo".split()
geo_keys="sampleId planId planSha256 resultSha256 createdAt normalizerRevision sourceTrust authorizesMetricPass binding windowStart windowEnd plannedAt declarationTrust sampleCoverageKnown historicalBrandDomainVerified historicalPromptVersionVerified historicalLanguageVerified modelVersionVerified cells metric".split()
binding_keys="configVersionId catalogVersionId bindingRevision".split()
cell_keys="key expectedCount selectedCount eligibleCount noExtractedTextCount unselectedExpectedCount reportedBrandMentions withOwnDomainCitation selectionCoverage observedMentionRate observedOwnDomainCitationRate selected".split()
key_keys="model provider country webSearchEnabled".split()
ref_keys="importId normalizedSha256 observedAt fetchedAt answerState eligible reportedBrandMentioned withOwnDomainCitation".split()
metric_keys="ruleId verdict reason qualifyingCells eligibleSourceImportIds complete".split()

def project_fields(obj,keys):return {k:obj[k] for k in keys}
def expected_geo(detail):
    result=detail["result"]
    full={**detail,**result}
    projected=project_fields(full,geo_keys)
    projected["binding"]=project_fields(result["binding"],binding_keys)
    projected["cells"]=[]
    for c in result["cells"]:
        cell=project_fields(c,cell_keys)
        cell["key"]=project_fields(c["key"],key_keys)
        cell["selected"]=[project_fields(r,ref_keys) for r in c["selected"]]
        projected["cells"].append(cell)
    projected["metric"]=project_fields(result["metric"],metric_keys)
    projected["metric"]["qualifyingCells"]=[project_fields(k,key_keys) for k in result["metric"]["qualifyingCells"]]
    return projected

def verify_geo(actual,detail):
    assert list(actual)==geo_keys and actual==expected_geo(detail)
    assert list(actual["binding"])==binding_keys
    assert list(actual["metric"])==metric_keys
    assert all(list(k)==key_keys for k in actual["metric"]["qualifyingCells"])
    selected=[]
    for c in actual["cells"]:
        assert list(c)==cell_keys and list(c["key"])==key_keys
        assert all(list(r)==ref_keys for r in c["selected"])
        selected.extend(c["selected"])
        eligible=[r for r in c["selected"] if r["eligible"]]
        assert c["selectedCount"]==len(c["selected"]) and c["eligibleCount"]==len(eligible)
        assert c["unselectedExpectedCount"]==c["expectedCount"]-c["selectedCount"]
        assert c["noExtractedTextCount"]==c["selectedCount"]-c["eligibleCount"]
        assert c["reportedBrandMentions"]==sum(r["reportedBrandMentioned"] is True for r in eligible)
        assert c["withOwnDomainCitation"]==sum(r["withOwnDomainCitation"] is True for r in eligible)
        assert c["selectionCoverage"]=={"numerator":c["selectedCount"],"denominator":c["expectedCount"]}
        for metric,count in (("observedMentionRate","reportedBrandMentions"),("observedOwnDomainCitationRate","withOwnDomainCitation")):
            assert c[metric]==({"numerator":c[count],"denominator":len(eligible)} if c["key"]["country"] is not None and eligible else None)
        assert all((r["reportedBrandMentioned"] is None)==(not r["eligible"]) and (r["withOwnDomainCitation"] is None)==(not r["eligible"]) for r in c["selected"])
    assert len({r["importId"] for r in selected})==len(selected)
    assert actual["metric"]["complete"] is False and actual["authorizesMetricPass"] is False
    qualifying=[c for c in actual["cells"] if c["key"]["country"] is not None and c["eligibleCount"]>=2]
    assert set(actual["metric"]["eligibleSourceImportIds"])=={r["importId"] for c in qualifying for r in c["selected"] if r["eligible"]}
    assert actual["metric"]["verdict"]==("PARTIAL" if qualifying else "NO_DATA")
    assert actual["metric"]["reason"]==("REPEATED_OBSERVED_LABEL_SAMPLE" if qualifying else "NO_REPEATED_KNOWN_CELL")
    for flag in ("sampleCoverageKnown","historicalBrandDomainVerified","historicalPromptVersionVerified","historicalLanguageVerified","modelVersionVerified"):
        assert actual[flag] is False
    raw=json.dumps(actual,ensure_ascii=False)
    for forbidden in ('"providerRunId"','"providerOrganizationId"','"providerBrandId"','"providerPromptId"','"expectedDomainSha256"','"connectorId"','"declarations"','"expectedPromptId"','"declaredPromptTextSha256"','"declaredBrandDictionarySha256"','"declaredLanguage"','"workspaceId"','"actor"','"createdBy"','"evidenceIds"','"missingSources"','"quality"','"score"','https://','SECRET_ANSWER'):
        assert forbidden not in raw,"masked GEO index leaked a forbidden field"

def validate_live_mask(snapshot):
    if snapshot.get("live"):
        for e in snapshot["live"]["evidence"]:
            for name in ("staticFacts","contentFacts","structureFacts"):
                if e.get(name) is not None:assert "targetUrl" not in e[name]

def cell_label(c):
    k=c["key"]
    return k["model"]+" / "+k["provider"]+" / "+(k["country"] or "UNKNOWN")+" / веб-поиск "+("включён" if k["webSearchEnabled"] else "выключен")

# Exact synthetic fixture helper contract supplied separately. No production DB.
def seed_geo(p,cfg,actor):
    helper=Path(__file__).resolve().parent/"fixtures"/"ui9_geo_sample.sql"
    cmd=["docker","compose","exec","-T","db","psql","-qAt","-U",os.environ.get("POSTGRES_USER","adops_dev"),"-d",os.environ.get("POSTGRES_DB","adops"),"-v","workspace="+workspace,"-v","project="+p,"-v","config="+cfg,"-v","owner="+actor,"-v","fixture_token=UI9_LOCAL_SYNTHETIC_ONLY","-f","/dev/stdin"]
    positive,negative=str(uuid.uuid4()),str(uuid.uuid4())
    cmd[-2:-2]=["-v","sample_id="+positive,"-v","second_sample_id="+negative]
    completed=subprocess.run(cmd,input=helper.read_bytes(),capture_output=True,timeout=60)
    assert completed.returncode==0,"Synthetic normal-lifecycle GEO fixture failed"
    assert completed.stdout.decode().strip().splitlines()[-2:]==[positive,negative],"Fixture did not register the exact supplied sample IDs"
    return {"positive":positive,"noData":negative}

with sync_playwright() as pw:
    path=os.environ.get("ADOPS_CHROMIUM")
    browser=pw.chromium.launch(**({"executable_path":path} if path else {}),timeout=20000)
    try:
        context=browser.new_context(viewport={"width":1440,"height":900},accept_downloads=True,service_workers="block")
        blocked,reads,held=[],[],[]
        delayed_path=config_path=None
        setup=True
        def local_only(route):
            req=route.request;u=urlparse(req.url)
            if (u.scheme,u.hostname,u.port)!=(origin.scheme,origin.hostname,origin.port):
                blocked.append("non-loopback origin");route.abort();return
            if req.method!="GET" and not(req.method=="POST" and (u.path=="/login" or setup and u.path==config_path)):
                blocked.append("unexpected mutation");route.abort();return
            if req.method=="GET" and u.path.startswith("/api/v1/projects/"):
                if "/geo-sample-plans/" in u.path or "/geo-sample-candidates" in u.path or "/elmo-imports/" in u.path:
                    blocked.append("unexpected source/owner-only proof read");route.abort();return
                reads.append(u.path)
                if delayed_path==u.path and not held:
                    response=route.fetch(max_redirects=0,timeout=20000)
                    assert response.status==200
                    held.append((route,response));return
            route.continue_()
        context.route("**/*",local_only)
        page=context.new_page()
        page.goto(base+"/",wait_until="domcontentloaded")
        page.get_by_role("link",name="Войти",exact=True).click()
        page.locator("input[name=username]").fill("fixture-owner")
        page.locator("input[name=password]").fill(os.environ["ADOPS_DEV_PASSWORD"])
        page.locator("button[type=submit]").click()
        expect(page.get_by_text("Версия каталога: "+version,exact=True)).to_be_visible(timeout=20000)
        page.get_by_role("combobox",name="Рабочая область",exact=True).select_option(value=workspace)
        selector=page.get_by_role("combobox",name="Проект",exact=True)
        def read(endpoint):
            response=page.request.get(base+endpoint,headers={"Accept":"application/json","X-Workspace-Id":workspace},max_redirects=0,timeout=20000)
            assert response.status==200,"Fixture API read failed"
            return response.json()
        actor=read("/api/v1/me")["username"];assert actor=="fixture-owner"
        # Explicit previous synthetic project, not most recent project/run.
        candidate_options=selector.locator("option").filter(has_text=re.compile(r"^UI-S6r-\d+ · версия 2$"))
        expect(candidate_options).to_have_count(1,timeout=20000)
        p=candidate_options.get_attribute("value");assert p and uuid_re.fullmatch(p)
        prefix="/api/v1/projects/"+p;cfg=read(prefix)["configVersionId"];config_path=prefix+"/config-versions"
        selector.select_option(value=p)
        dashboard=page.get_by_role("region",name="Сводный аудит",exact=True)
        opening=dashboard.get_by_role("button",name="Открыть сводный аудит",exact=True)
        expect(opening).to_be_visible(timeout=20000)
        assert read(prefix+"/geo-samples")=={"items":[],"total":0}
        seed_result=seed_geo(p,cfg,actor)
        history=read(prefix+"/geo-samples")
        # Expected seed result must identify explicit positive and NO_DATA sample
        # rather than infer the selected one from a sorted history list.
        sid,no_data=seed_result["positive"],seed_result["noData"]
        assert sid!=no_data and uuid_re.fullmatch(sid) and uuid_re.fullmatch(no_data)
        assert history["total"]==2 and {x["sampleId"] for x in history["items"]}=={sid,no_data}
        assert history["items"][0]["sampleId"]==no_data,"Fixture should register positive before NO_DATA; explicit older selection"
        detail=read(prefix+"/geo-samples/"+sid);unknown=read(prefix+"/geo-samples/"+no_data)
        assert detail["result"]["metric"]["verdict"]=="PARTIAL" and unknown["result"]["metric"]["verdict"]=="NO_DATA"
        assert detail["result"]["binding"]["configVersionId"]==cfg
        assert detail["result"]["binding"]["workspaceId"]==workspace and detail["result"]["binding"]["projectId"]==p
        cells=detail["result"]["cells"];assert len(cells)==2
        us=next(c for c in cells if c["key"]["country"]=="US");null_country=next(c for c in cells if c["key"]["country"] is None)
        assert (us["expectedCount"],us["selectedCount"],us["eligibleCount"],us["noExtractedTextCount"],us["unselectedExpectedCount"],us["reportedBrandMentions"],us["withOwnDomainCitation"])==(5,3,2,1,2,1,1)
        assert us["observedMentionRate"]==us["observedOwnDomainCitationRate"]=={"numerator":1,"denominator":2}
        assert (null_country["expectedCount"],null_country["selectedCount"],null_country["eligibleCount"])==(1,1,1)
        assert null_country["observedMentionRate"] is None and null_country["observedOwnDomainCitationRate"] is None
        # Rotate only fixture project page limit; immutable original config must
        # remain readable as historical data. No target/provider requests.
        page.get_by_role("button",name="Создать новую версию настроек",exact=True).click()
        pages=page.get_by_label("Лимит страниц",exact=True);old=pages.input_value();pages.fill("125" if old!="125" else "126")
        page.get_by_role("button",name="Сохранить новую версию",exact=True).click()
        expect(page.get_by_text(re.compile("^Версия настроек №3 ·"))).to_be_visible(timeout=20000)
        new_cfg=read(prefix)["configVersionId"];assert uuid_re.fullmatch(new_cfg) and new_cfg!=cfg
        expect(selector.locator("option[value='"+p+"']")).to_have_text(re.compile(r"^UI-S6r-\d+ · версия 3$"),timeout=20000)
        setup=False
        # Projects.saved() can briefly remount this panel while refreshing the
        # project list. Reopen through that transient state, using the exact
        # committed config and current selected project as scope guards.
        chosen=dashboard.locator("#summary-geo")
        def reopen(project_id,config_id):
            deadline=time.monotonic()+30
            while not chosen.is_visible() and time.monotonic()<deadline:
                if opening.is_visible():
                    try:opening.click(timeout=1000)
                    except PlaywrightError:pass
                page.wait_for_timeout(100)
            assert chosen.is_visible(),"Dashboard selector did not reopen"
            expect(selector).to_have_value(project_id)
            assert read("/api/v1/projects/"+project_id)["configVersionId"]==config_id,"Dashboard fixture scope changed"
        assert not any(x.startswith(prefix+"/geo-samples/") for x in reads)
        reopen(p,new_cfg)
        assemble=dashboard.get_by_role("button",name="Собрать сводку из выбранных данных",exact=True)
        export=dashboard.get_by_role("button",name="Скачать JSON-снимок сводного аудита",exact=True)
        snapshot=dashboard.get_by_role("region",name="Собранная сводка аудита",exact=True)
        card=snapshot.get_by_role("region",name="Сохранённая локальная GEO-выборка",exact=True)
        findings=dashboard.get_by_role("region",name="Наблюдения и проблемы по источникам",exact=True)
        expect(chosen.locator("option[value='"+sid+"']")).to_have_count(1,timeout=20000)
        expect(chosen.locator("option[value='"+no_data+"']")).to_have_count(1)
        expect(chosen).to_have_value("");expect(assemble).to_be_disabled();expect(export).to_have_count(0)
        assert not any(x.startswith(prefix+"/geo-samples/") for x in reads)
        chosen.select_option(value=sid);expect(assemble).to_be_enabled()
        assert not any(x.startswith(prefix+"/geo-samples/") for x in reads)
        assemble.click();expect(snapshot).to_be_visible(timeout=30000)
        expect(card).to_be_visible();expect(card.get_by_text("STORED_GEO_SAMPLE_ONLY · M-V1 PARTIAL",exact=True)).to_be_visible()
        expect(card.get_by_text("REPEATED_OBSERVED_LABEL_SAMPLE",exact=False).first).to_be_visible()
        expect(snapshot.get_by_text(re.compile("Историческая конфигурация"),exact=False).first).to_be_visible()
        for c in detail["result"]["cells"]:
            cell=card.get_by_role("region",name=cell_label(c),exact=True);expect(cell).to_be_visible()
            expect(cell.get_by_text(f"{c['expectedCount']} / {c['selectedCount']} / {c['eligibleCount']}",exact=True)).to_be_visible()
            expect(cell.get_by_text(f"{c['noExtractedTextCount']} / {c['unselectedExpectedCount']}",exact=True)).to_be_visible()
            if c["observedMentionRate"] is None:expect(cell.get_by_text("Нет данных",exact=False).first).to_be_visible()
            else:
                r=c["observedMentionRate"];expect(cell.get_by_text(re.compile(rf"{r['numerator']}/{r['denominator']}"),exact=False).first).to_be_visible()
        def download():
            with page.expect_download(timeout=20000) as incoming:export.click()
            path=incoming.value.path();assert path is not None
            raw=path.read_bytes();return raw,json.loads(raw)
        raw,first=download()
        assert list(first)==top_keys and first["schemaVersion"]=="adops-dashboard-v9"
        assert first["projectId"]==p and first["catalogVersion"]==version and first["comparison"]=="SINGLE_SOURCE"
        assert first["geo"]["binding"]["configVersionId"]==cfg and cfg!=new_cfg
        assert all(first[k] is None for k in ("live","crawlseo","canonry","openseo","elmo","stored"))
        verify_geo(first["geo"],detail)
        private_values=[detail["result"]["binding"][k] for k in ("connectorId","providerOrganizationId","providerBrandId","providerPromptId","expectedDomainSha256")]+[r["providerRunId"] for c in detail["result"]["cells"] for r in c["selected"]]
        for value in private_values:
            if isinstance(value,str) and len(value)>=8:assert value not in json.dumps(first["geo"]) and value not in card.inner_text()
        assert prefix+"/geo-samples/"+sid in reads and prefix+"/geo-samples/"+no_data not in reads
        assert page.evaluate("id=>!JSON.stringify({...sessionStorage,...localStorage}).includes(id)",sid),"Dashboard selection persisted"
        def row(sample):return findings.locator("[id='geo:"+sample+":M-V1']")
        expect(row(sid)).to_be_visible()
        findings.locator("#summary-source").select_option("STORED_GEO_SAMPLE_ONLY")
        findings.locator("#summary-status").select_option("STORED_GEO_SAMPLE_ONLY:PARTIAL")
        search=findings.locator("#summary-rule-search");search.fill("M-V1")
        expect(row(sid)).to_be_visible()
        level=findings.locator("#summary-level")
        levels=level.locator("option").evaluate_all("(xs)=>xs.map(x=>x.value).filter(Boolean)")
        assert len(levels)==1 and levels[0].startswith("STORED_GEO_SAMPLE_ONLY:")
        level.select_option(value=levels[0]);filtered,_=download();assert filtered==raw
        search.fill("NO_MATCH_SYNTHETIC_9f8c");expect(row(sid)).to_have_count(0)
        empty_filtered,_=download();assert empty_filtered==raw
        search.fill("");expect(row(sid)).to_be_visible()
        # Actual old stored result from S6r in this same project. Do not fetch
        # fake live/provider receipts or generate any new source.
        v16=next((x for x in read(prefix+"/stored-import-runs")["items"] if x.get("evaluatorRevision")=="stored-import-evaluator-v16" and x["selected"]==5 and x["configVersionId"]!=cfg),None)
        assert v16,"Expected prior actual S6r historical V16 result"
        stored=dashboard.locator("#summary-stored")
        stored.select_option(value=v16["runId"]);expect(export).to_have_count(0)
        assemble.click();expect(snapshot).to_be_visible(timeout=30000)
        _,combined=download()
        assert combined["schemaVersion"]=="adops-dashboard-v9" and combined["stored"]["run"]["runId"]==v16["runId"]
        assert combined["comparison"]=="DIFFERENT_CONFIG"
        verify_geo(combined["geo"],detail);validate_live_mask(combined)
        expect(row(sid)).to_be_visible()
        expect(findings.locator("[id='stored:"+v16["runId"]+":M-X8']")).to_be_visible()
        live=dashboard.locator("#summary-live")
        live_options=live.locator("option").evaluate_all("(xs)=>xs.map(x=>x.value).filter(x=>x&&x!==\"__manual\")")
        if live_options:
            live.select_option(value=live_options[0]);assemble.click();expect(snapshot).to_be_visible(timeout=30000)
            _,with_live=download();assert with_live["schemaVersion"]=="adops-dashboard-v9" and with_live["live"] is not None
            validate_live_mask(with_live);verify_geo(with_live["geo"],detail)
            live.select_option(value="");assemble.click();expect(snapshot).to_be_visible(timeout=30000)
        chosen.select_option(value="");expect(export).to_have_count(0)
        assemble.click();expect(export).to_be_enabled(timeout=30000)
        _,legacy=download()
        assert legacy["schemaVersion"]=="adops-dashboard-v8" and "geo" not in legacy and legacy["stored"]==combined["stored"]
        stored.select_option(value="");expect(assemble).to_be_disabled();expect(export).to_have_count(0)
        # Another real historical sample is NO_DATA; cell and metric ratios
        # never merged with first sample or the stored dataset.
        chosen.select_option(value=no_data);assemble.click();expect(snapshot).to_be_visible(timeout=30000)
        _,nodata=download();verify_geo(nodata["geo"],unknown)
        assert nodata["geo"]["metric"]["verdict"]=="NO_DATA" and nodata["geo"]["metric"]["eligibleSourceImportIds"]==[]
        c=nodata["geo"]["cells"][0];assert c["key"]["country"]=="US" and c["eligibleCount"]==1
        assert c["observedMentionRate"]==c["observedOwnDomainCitationRate"]=={"numerator":0,"denominator":1}
        expect(card.get_by_role("region",name=cell_label(c),exact=True).get_by_text(re.compile("0/1"),exact=False).first).to_be_visible()
        expect(row(no_data)).to_be_visible();expect(row(sid)).to_have_count(0)
        expect(card.get_by_text("STORED_GEO_SAMPLE_ONLY · M-V1 NO_DATA",exact=True)).to_be_visible()
        # Manual explicit canonical exact ID. Invalid UUID cannot cause read;
        # unknown canonical UUID must fail closed with no prior export.
        chosen.select_option("__manual")
        manual=dashboard.get_by_label("Точный ID источника (Сохранённая локальная GEO-выборка)",exact=True)
        manual.fill("invalid");expect(assemble).to_be_disabled()
        manual.fill(sid.upper());expect(assemble).to_be_disabled()
        manual.fill(str(uuid.uuid4()));expect(assemble).to_be_enabled();assemble.click()
        expect(dashboard.get_by_role("alert").first).to_be_visible(timeout=30000);expect(snapshot).to_have_count(0);expect(export).to_have_count(0)
        manual.fill(sid);assemble.click();expect(snapshot).to_be_visible(timeout=30000)
        _,manual_snapshot=download();assert manual_snapshot["geo"]==first["geo"]
        # Hold a real response across scope change. No stale snapshot or old
        # export may be resurrected after the prior project is unmounted.
        alternatives=selector.locator("option").evaluate_all("(xs)=>xs.map(x=>x.value).filter(Boolean)")
        others=[x for x in alternatives if x!=p and uuid_re.fullmatch(x)]
        assert others,"Need another isolated fixture project for scope-switch test"
        other=others[0]
        delayed_path=prefix+"/geo-samples/"+sid
        dashboard.get_by_role("button",name="Пересобрать сводку из выбранных данных",exact=True).click()
        deadline=time.monotonic()+20
        while not held and time.monotonic()<deadline:page.wait_for_timeout(100)
        assert held,"Actual historical GEO request not held"
        expect(export).to_have_count(0)
        other_cfg=read("/api/v1/projects/"+other)["configVersionId"];assert uuid_re.fullmatch(other_cfg)
        selector.select_option(value=other)
        expect(opening).to_be_visible(timeout=20000);delayed_path=None
        try:held[0][0].fulfill(response=held[0][1])
        except PlaywrightError:pass
        reopen(other,other_cfg)
        expect(dashboard.locator("#summary-geo")).to_have_value("")
        expect(export).to_have_count(0);expect(snapshot).to_have_count(0)
        dashboard.locator("#summary-geo").select_option("__manual");manual.fill(sid);assemble.click()
        expect(dashboard.get_by_role("alert").first).to_be_visible(timeout=30000)
        expect(snapshot).to_have_count(0);expect(export).to_have_count(0)
        assert not blocked,"Unexpected mutation/navigation or source proof read"
        print("Browser S5d actual local V031 persisted synthetic GEO + prior S6r V16: explicitly selected historical sample, masked V9 index ratios/nulls, filters invariant, mixed V9 then exact V8, actual NO_DATA, manual/foreign run rejection and aborted scope switch; no provider/target navigation or dashboard mutation.")
    finally:browser.close()
