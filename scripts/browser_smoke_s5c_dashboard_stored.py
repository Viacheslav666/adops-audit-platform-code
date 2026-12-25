"""UI8: actual loopback browser, reusing the S6r committed synthetic V16 results.
No provider requests, mock acquisition, target navigation or new source imports.
Optional existing same-project legacy data is exercised only when present."""
import json,os,re,time,uuid
from urllib.parse import urlparse
from playwright.sync_api import sync_playwright,expect,Error as PlaywrightError

if os.environ.get("ADOPS_SMOKE")!="fixture" or os.environ.get("ADOPS_DASHBOARD_STORED_UI_SMOKE")!="fixture" or os.environ.get("ADOPS_DEV_USERNAME")!="fixture-owner":
    raise SystemExit("Explicit isolated fixture opt-in required")
base=os.environ.get("ADOPS_SMOKE_WEB_URL","http://127.0.0.1:13000").rstrip("/")
origin=urlparse(base)
if not (origin.scheme=="http" and origin.hostname=="127.0.0.1" and origin.port and not(origin.path or origin.username or origin.password or origin.query or origin.fragment)):
    raise SystemExit("Loopback fixture only")
workspace="d5c0b9d8-4a56-37cd-bc1b-6d0c1306575b"
version="2026-12-23-v1"
uuid_re=re.compile(r"^[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}$")
plan_keys="planId planHash projectId configVersionId catalogVersionId createdAt expiresAt mode evaluatorRevision ruleIds supportedRuleIds unsupportedRuleIds maxAgeDays sources".split()
source_keys="source importId configVersionId sourceVersion normalizerRevision bindingRevision normalizedSha256 importedAt observationAt ageBasis freshness sourceTrust".split()
rule_keys="ruleId status verdict complete reasonCodes missingSources evidenceIds matchedEvidenceCount omittedEvidenceCount".split()
evidence_keys="evidenceId source importId normalizedSha256 kind ordinal sourceTrust".split()
top_keys="schemaVersion projectId assembledAt live crawlseo catalogVersion comparison canonry openseo elmo stored".split()

def ordered_projection(value,keys,nullable=()):
    return {k:value.get(k) if k in nullable else value[k] for k in keys}

def expected_index(run,plan,rules,evidence):
    frozen=ordered_projection(plan,plan_keys)
    frozen["sources"]=[ordered_projection(s,source_keys,("sourceTrust",)) for s in plan["sources"]]
    return {"run":run,"plan":frozen,"rules":[ordered_projection(r,rule_keys+(["authorizesMetricPass"] if "authorizesMetricPass" in r else [])) for r in rules],
            "evidence":[ordered_projection(e,evidence_keys,("sourceTrust",)) for e in evidence]}

def verify_index(actual,expected):
    assert list(actual)==["run","plan","rules","evidence"] and actual==expected
    assert list(actual["plan"])==plan_keys
    assert all(list(s)==source_keys for s in actual["plan"]["sources"])
    assert all(list(r)==rule_keys+(["authorizesMetricPass"] if "authorizesMetricPass" in r else []) for r in actual["rules"])
    assert all(list(e)==evidence_keys for e in actual["evidence"])
    ids=[e["evidenceId"] for e in actual["evidence"]]
    assert len(set(ids))==len(ids) and set(ids)=={i for r in actual["rules"] for i in r["evidenceIds"]}
    for e in actual["evidence"]:
        assert any((e["source"],e["importId"],e["normalizedSha256"])==(s["source"],s["importId"],s["normalizedSha256"]) for s in actual["plan"]["sources"])
    # The V16 fixture contains retained SERP groups and diagnostic rows; none
    # of their typed payloads or private receipt fields belong in the index.
    raw=json.dumps(actual,ensure_ascii=False)
    for forbidden in ('"receipt"','"receiptSummary"','"serpWitnessGroups"','"serpRow"','"lighthouseDeliveryRow"','"importantUrlSha256"','"querySha256"','"nativeFileSha256"','"pageUrlSha256"','"expectedDomain"','"expectedOrigin"','"actor"','"createdBy"','https://','synthetic-private','synthetic-serp-private-name'):
        assert forbidden not in raw, "masked index leaked a forbidden field"

def validate_live_mask(snapshot):
    if snapshot.get("live"):
        for e in snapshot["live"]["evidence"]:
            for name in ("staticFacts","contentFacts","structureFacts"):
                if e.get(name) is not None:
                    assert "targetUrl" not in e[name], "V8 must retain V7 root URL masking"

with sync_playwright() as pw:
    path=os.environ.get("ADOPS_CHROMIUM")
    browser=pw.chromium.launch(**({"executable_path":path} if path else {}),timeout=20000)
    try:
        context=browser.new_context(viewport={"width":1440,"height":900},accept_downloads=True,service_workers="block")
        blocked,reads,held=[],[],[]
        delayed_path=None
        def local_only(route):
            req=route.request;u=urlparse(req.url)
            if (u.scheme,u.hostname,u.port)!=(origin.scheme,origin.hostname,origin.port):
                blocked.append("non-loopback origin");route.abort();return
            if req.method!="GET" and not(req.method=="POST" and u.path=="/login"):
                blocked.append("unexpected mutation");route.abort();return
            if req.method=="GET" and u.path.startswith("/api/v1/projects/"):
                if re.search(r"/(?:lighthouse-delivery|serp-advanced)-import-previews/",u.path):
                    blocked.append("owner-only preview lookup");route.abort();return
                reads.append(u.path)
                if delayed_path==u.path and not held:
                    # Hold the real server reply across a project/scope change,
                    # not a forged or mocked response.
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
        # S6r creates exactly one unique fixture project per invocation.
        # Choose the explicit fixture by name and proof-bearing actual result,
        # never by newest stored run or a default option.
        def read(p,tail=""):
            assert uuid_re.fullmatch(p)
            response=page.request.get(base+"/api/v1/projects/"+p+tail,headers={"Accept":"application/json","X-Workspace-Id":workspace},max_redirects=0,timeout=20000)
            assert response.status==200,"Fixture API read failed"
            return response.json()
        expect(selector.locator("option").filter(has_text=re.compile(r"^UI-S6r-\d+ · версия 2$")).first).to_have_count(1,timeout=20000)
        fixtures=selector.locator("option").filter(has_text=re.compile(r"^UI-S6r-\d+ · версия 2$")).evaluate_all("(xs)=>xs.map(x=>x.value)")
        assert fixtures,"Run actual S6r fixture before this smoke in the same disposable stack"
        p=rid=run=plan=rules=evidence=None
        for candidate in fixtures:
            current=read(candidate)["configVersionId"]
            for record in read(candidate,"/stored-import-runs")["items"]:
                if record.get("evaluatorRevision")!="stored-import-evaluator-v16" or record["selected"]!=5 or record["configVersionId"]==current:continue
                candidate_plan=read(candidate,"/stored-import-plans/"+record["planId"])
                if set(candidate_plan["ruleIds"])!={"M-X8","S-12","N-44","N-45","N-46"} or len(candidate_plan["sources"])!=2:continue
                assert p is None,"Use a clean fixture stack (exactly one matching historical S6r run)"
                p,rid,run,plan=candidate,record["runId"],record,candidate_plan
        assert p and rid and uuid_re.fullmatch(rid),"Actual historical S6r V16 result absent"
        run=read(p,"/stored-import-runs/"+rid)
        rules=read(p,"/stored-import-runs/"+rid+"/rules")["items"]
        evidence=read(p,"/stored-import-runs/"+rid+"/evidence")["items"]
        assert run["status"]=="COMPLETED_PARTIAL" and run["mode"]=="STORED_IMPORT_ONLY" and run["selected"]==5
        assert run["coverage"]=={"numerator":0,"denominator":5,"value":0} and run["quality"] is None
        assert len(rules)==5 and len(evidence)==12 and all(r["verdict"]=="PARTIAL" and not r["complete"] for r in rules)
        assert any("serpWitnessGroups" in r for r in rules) and any("lighthouseDeliveryRow" in e for e in evidence)
        assert {s["source"] for s in plan["sources"]}=={"LIGHTHOUSE_DELIVERY_OWNER","SERP_ADVANCED_OWNER"}
        expected=expected_index(run,plan,rules,evidence)
        selector.select_option(value=p)
        dashboard=page.get_by_role("region",name="Сводный аудит",exact=True)
        opening=dashboard.get_by_role("button",name="Открыть сводный аудит",exact=True)
        expect(opening).to_be_visible(timeout=20000)
        prefix="/api/v1/projects/"+p
        # While closed, the dashboard cannot request any selected detail.
        assert not any(x.startswith(prefix+"/stored-import-runs/") for x in reads)
        opening.click()
        chosen=dashboard.locator("#summary-stored")
        assemble=dashboard.get_by_role("button",name="Собрать сводку из выбранных данных",exact=True)
        export=dashboard.get_by_role("button",name="Скачать JSON-снимок сводного аудита",exact=True)
        snapshot=dashboard.get_by_role("region",name="Собранная сводка аудита",exact=True)
        card=dashboard.get_by_role("region",name="Локальная оценка сохранённых данных",exact=True)
        findings=dashboard.get_by_role("region",name="Наблюдения и проблемы по источникам",exact=True)
        expect(chosen.locator("option[value='"+rid+"']")).to_have_count(1,timeout=20000)
        expect(chosen).to_have_value("");expect(assemble).to_be_disabled();expect(export).to_have_count(0)
        assert not any(x.startswith(prefix+"/stored-import-runs/") for x in reads)
        chosen.select_option(value=rid)
        expect(assemble).to_be_enabled()
        assemble.click()
        expect(snapshot).to_be_visible(timeout=30000)
        expect(card).to_be_visible();expect(card.get_by_text("Завершено частично",exact=True)).to_be_visible()
        expect(card.get_by_text("Нет данных",exact=True).first).to_be_visible()
        expect(snapshot.get_by_text(re.compile("Историческая конфигурация"),exact=False).first).to_be_visible()
        expect(export).to_be_enabled()
        def download():
            with page.expect_download(timeout=20000) as incoming:export.click()
            path=incoming.value.path();assert path is not None
            raw=path.read_bytes();return raw,json.loads(raw)
        raw,first=download()
        assert list(first)==top_keys and first["schemaVersion"]=="adops-dashboard-v8"
        assert first["projectId"]==p and first["catalogVersion"]==version and first["comparison"]=="SINGLE_SOURCE"
        assert all(first[k] is None for k in ("live","crawlseo","canonry","openseo","elmo"))
        verify_index(first["stored"],expected)
        assert all(x in reads for x in (prefix+"/stored-import-runs/"+rid,prefix+"/stored-import-plans/"+plan["planId"],prefix+"/stored-import-runs/"+rid+"/rules",prefix+"/stored-import-runs/"+rid+"/evidence"))
        for source in plan["sources"]:
            tail="/lighthouse-delivery-imports/" if source["source"]=="LIGHTHOUSE_DELIVERY_OWNER" else "/serp-advanced-imports/"
            assert prefix+tail+source["importId"] in reads
        assert page.evaluate("id=>!JSON.stringify({...sessionStorage,...localStorage}).includes(id)",rid),"Dashboard selection persisted unexpectedly"
        def row(rule_id):return findings.locator("[id='stored:"+rid+":"+rule_id+"']")
        for rule_id in plan["ruleIds"]:expect(row(rule_id)).to_be_visible()
        findings.locator("#summary-source").select_option("STORED_IMPORT_ONLY")
        findings.locator("#summary-status").select_option("STORED_IMPORT_ONLY:PARTIAL")
        search=findings.locator("#summary-rule-search");search.fill("M-X8")
        expect(row("M-X8")).to_be_visible();expect(row("S-12")).to_have_count(0)
        row("M-X8").get_by_text(re.compile(r"Связанные доказательства \(4\)"),exact=True).click()
        expect(row("M-X8").get_by_text(re.compile("LIGHTHOUSE_DELIVERY_ROW"),exact=False).first).to_be_visible()
        filtered,_=download();assert filtered==raw
        search.fill("NO_MATCH_SYNTHETIC_9f8c");expect(row("M-X8")).to_have_count(0)
        empty_filtered,_=download();assert empty_filtered==raw
        search.fill("");expect(row("S-12")).to_be_visible()
        level=findings.locator("#summary-level")
        level_values=level.locator("option").evaluate_all("(xs)=>xs.map(x=>x.value).filter(Boolean)")
        assert level_values and all(x.startswith("STORED_IMPORT_ONLY:") for x in level_values)
        level.select_option(value=level_values[0]);filtered,_=download();assert filtered==raw
        # Explicit historical legacy data if present. Never manufacture a live
        # response or invoke a provider simply to produce a mixed dashboard.
        mixed=False
        for field in ("live","crawlseo","canonry","openseo","elmo"):
            old=dashboard.locator("#summary-"+field)
            options=old.locator("option").evaluate_all("(xs)=>xs.map(x=>x.value).filter(x=>x&&x!=='__manual')")
            if not options:continue
            old.select_option(value=options[0]);expect(export).to_have_count(0)
            assemble.click();expect(snapshot).to_be_visible(timeout=30000)
            _,combined=download()
            assert combined["schemaVersion"]=="adops-dashboard-v8" and combined[field] is not None
            assert combined["comparison"] in ("SAME_CONFIG","DIFFERENT_CONFIG")
            verify_index(combined["stored"],expected);validate_live_mask(combined)
            chosen.select_option(value="");expect(export).to_have_count(0);assemble.click();expect(export).to_be_enabled(timeout=30000)
            _,legacy=download()
            assert legacy["schemaVersion"] in ["adops-dashboard-v"+str(n) for n in range(1,8)] and "stored" not in legacy
            if field=="live":
                # Legacy V1–6 may intentionally preserve the old root URL;
                # compare only after applying V8 masking to a copy.
                for e in legacy["live"]["evidence"]:
                    for name in ("staticFacts","contentFacts","structureFacts"):
                        if e.get(name) is not None:e[name].pop("targetUrl",None)
            assert legacy[field]==combined[field]
            old.select_option(value="");expect(export).to_have_count(0);mixed=True;break
        if not mixed:
            chosen.select_option(value="");expect(assemble).to_be_disabled();expect(export).to_have_count(0)
        # Reuse an actual S6r empty/stale run to distinguish NO_DATA from
        # absence of a selected source; no inferred PASS or quality.
        no_data=next((x for x in read(p,"/stored-import-runs")["items"] if x["selected"]==1 and x.get("verdictCounts",{}).get("NO_DATA")==1),None)
        assert no_data,"Expected actual S6r no-data fixture"
        chosen.select_option(value=no_data["runId"]);assemble.click()
        expect(snapshot).to_be_visible(timeout=30000)
        _,unknown=download()
        assert unknown["stored"]["run"]["coverage"]=={"numerator":0,"denominator":1,"value":0}
        assert unknown["stored"]["run"]["quality"] is None and unknown["stored"]["rules"][0]["verdict"]=="NO_DATA"
        assert unknown["stored"]["evidence"]==[] and unknown["stored"]["rules"][0]["evidenceIds"]==[]
        expect(findings.locator("[id='stored:"+no_data["runId"]+":M-X8']")).to_be_visible()
        chosen.select_option(value="");expect(export).to_have_count(0);expect(assemble).to_be_disabled()
        # Manual valid UUID not in history: fail closed without stale export.
        chosen.select_option("__manual")
        manual=dashboard.get_by_label("Точный ID источника (Завершённая локальная оценка сохранённых данных)",exact=True)
        manual.fill("invalid");expect(assemble).to_be_disabled()
        manual.fill(str(uuid.uuid4()));expect(assemble).to_be_enabled();assemble.click()
        expect(dashboard.get_by_role("alert").first).to_be_visible(timeout=30000);expect(snapshot).to_have_count(0);expect(export).to_have_count(0)
        chosen.select_option(value=rid);assemble.click();expect(snapshot).to_be_visible(timeout=30000)
        # Scope change during actual delayed response cannot resurrect the old
        # run or its downloadable data. Switch to another real fixture project.
        alternatives=selector.locator("option").evaluate_all("(xs)=>xs.map(x=>x.value).filter(Boolean)")
        alternatives=[x for x in alternatives if x!=p and uuid_re.fullmatch(x)]
        assert alternatives,"Need another isolated fixture project for scope-switch test"
        other=alternatives[0]
        delayed_path=prefix+"/stored-import-runs/"+rid
        dashboard.get_by_role("button",name="Пересобрать сводку из выбранных данных",exact=True).click()
        deadline=time.monotonic()+20
        while not held and time.monotonic()<deadline:page.wait_for_timeout(100)
        assert held,"Actual historical run request was not held"
        expect(export).to_have_count(0)
        selector.select_option(value=other)
        expect(dashboard.get_by_role("button",name="Открыть сводный аудит",exact=True)).to_be_visible(timeout=20000)
        delayed_path=None
        try:held[0][0].fulfill(response=held[0][1])
        except PlaywrightError:pass # Abort on project switch may cancel the request first.
        dashboard.get_by_role("button",name="Открыть сводный аудит",exact=True).click()
        expect(dashboard.locator("#summary-stored")).to_have_value("")
        expect(export).to_have_count(0);expect(snapshot).to_have_count(0)
        # Foreign-project run ID must not be readable via current project.
        dashboard.locator("#summary-stored").select_option("__manual");manual.fill(rid);assemble.click()
        expect(dashboard.get_by_role("alert").first).to_be_visible(timeout=30000)
        expect(snapshot).to_have_count(0);expect(export).to_have_count(0)
        assert not blocked,"Unexpected mutation/navigation or owner preview read"
        print("Browser S5c actual historical V16 masked dashboard: explicit stored selection, immutable local export/filter bytes, invalid/foreign run, aborted scope change; "+("mixed historical legacy selected and deselected" if mixed else "no same-project historical legacy source available (mixed/mask covered by frontend unit contract)")+"; no provider/target navigation or acquisition.")
    finally:browser.close()
