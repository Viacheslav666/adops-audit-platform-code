"""UI11/S5f hosted-only smoke of explicit planning rule presets.
Uses existing disposable S1d/S2c fixture projects and authenticated local API.
No provider, target/DNS/verification, launch, import or automatic setup request.
"""
import argparse
import os
import re
from urllib.parse import urlparse
from playwright.sync_api import sync_playwright, expect

parser=argparse.ArgumentParser()
parser.add_argument("phase",choices=("fixture","preparation"))
args=parser.parse_args()
if os.environ.get("ADOPS_SMOKE")!="fixture" or os.environ.get("ADOPS_PLANNING_RULE_PRESET_UI_SMOKE")!="fixture" or os.environ.get("ADOPS_DEV_USERNAME")!="fixture-owner":
    raise SystemExit("Explicit isolated fixture opt-in required")
base=os.environ.get("ADOPS_SMOKE_WEB_URL","http://127.0.0.1:13000").rstrip("/")
origin=urlparse(base)
if not (origin.scheme=="http" and origin.hostname=="127.0.0.1" and origin.port and not(origin.path or origin.username or origin.password or origin.query or origin.fragment)):
    raise SystemExit("Loopback fixture only")
workspace="d5c0b9d8-4a56-37cd-bc1b-6d0c1306575b"
catalog_version="2026-12-23-v1"
uuid_re=re.compile(r"^[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}$")
sha_re=re.compile(r"^[0-9a-f]{64}$")
rule_re=re.compile(r"^[MFSNAX]-[A-Z]?[0-9]+[a-z]?$")
labels_for_mode={
    "PLAN_ONLY":("Есть заявленный путь будущей оценки","Нет заявленного пути будущей оценки"),
    "FIXTURE_ONLY":("В наборе","Вне набора"),
    "PREPARATION_ONLY":("Есть заявленный путь HTTP","Нет заявленного пути HTTP"),
}
def expected_preview(rules,section,classification,strategy,members,selected,mode):
    matched=[r["id"] for r in rules if (section is None or r["section"]==section) and (classification=="ALL" or r["mode"]==classification)]
    supported=None if members is None else [rid for rid in matched if rid in members]
    unsupported=None if members is None else [rid for rid in matched if rid not in members]
    assert strategy=="ALL_MATCHING" or supported is not None
    included=matched if strategy=="ALL_MATCHING" else supported
    duplicates=[rid for rid in included if rid in selected]
    additions=[rid for rid in included if rid not in selected]
    result={"Совпало":matched,"Включено":included,"Исключено":[rid for rid in matched if rid not in included],
      "Уже выбрано":duplicates,"Будет добавлено":additions,"Ранее выбрано":selected,"Итоговый набор":selected+additions}
    for label,ids in zip(labels_for_mode[mode],(supported,unsupported)):
        result[label]=ids
    return result

def validate_runtime(catalog,paths):
    rules=catalog["rules"];ids=[r["id"] for r in rules]
    assert catalog["version"]==catalog_version and len(ids)==len(set(ids))==184 and all(rule_re.fullmatch(i) for i in ids)
    assert all(isinstance(r["section"],str) and r["section"].strip() and r["mode"] in ("AUTO","PARTIAL","MANUAL","UNCLASSIFIED") for r in rules)
    assert paths["catalogVersionId"]==catalog_version and paths["contractRevision"]=="evaluation-paths-v2" and paths["totalRules"]==184
    union=paths["supportedEvaluationPaths"];http=paths["liveHttp"]["ruleIds"];stored=paths["storedImport"]["ruleIds"]
    assert len(union)==len(set(union))==100 and len(http)==len(set(http))==38 and len(stored)==len(set(stored))==60
    assert paths["storedGeoSample"]["ruleIds"]==["M-V1","N-49"] and set(union)==set(http+stored+["M-V1","N-49"])<=set(ids)
    assert paths["fullRuleCompletionAssumed"] is False
    return rules,set(union),set(http)

with sync_playwright() as pw:
    executable=os.environ.get("ADOPS_CHROMIUM")
    browser=pw.chromium.launch(**({"executable_path":executable} if executable else {}),timeout=20000)
    try:
        context=browser.new_context(viewport={"width":1440,"height":900},service_workers="block")
        blocked,reads,mutations=[],[],[]
        allow_login=True
        allow_mutation=None
        deny_capability=False
        capability_faults=[]
        def local_only(route):
            req=route.request;u=urlparse(req.url)
            if (u.scheme,u.hostname,u.port)!=(origin.scheme,origin.hostname,origin.port):
                blocked.append("non-loopback origin");route.abort();return
            if req.method=="GET":
                if u.path.startswith("/api/"):reads.append(u.path)
                if deny_capability and u.path=="/api/v1/catalog/versions/current/evaluation-paths/v2":
                    capability_faults.append(u.path)
                    route.fulfill(status=503,content_type="application/json",body='{"status":503,"code":"SERVICE_UNAVAILABLE"}');return
                route.continue_();return
            if req.method=="POST" and u.path=="/login" and allow_login:
                route.continue_();return
            if req.method=="POST" and allow_mutation==u.path and not any(m["path"]==u.path and m["phase"]==mutation_phase for m in mutations):
                mutations.append({"path":u.path,"phase":mutation_phase,"body":req.post_data_json})
                route.continue_();return
            blocked.append("unexpected mutation");route.abort()
        mutation_phase=""
        context.route("**/*",local_only)
        page=context.new_page()
        page.goto(base+"/",wait_until="domcontentloaded")
        page.get_by_role("link",name="Войти",exact=True).click()
        page.locator("input[name=username]").fill("fixture-owner")
        page.locator("input[name=password]").fill(os.environ["ADOPS_DEV_PASSWORD"])
        page.locator("button[type=submit]").click()
        expect(page.get_by_text("Версия каталога: "+catalog_version,exact=True)).to_be_visible(timeout=20000)
        allow_login=False
        expect(page.get_by_text("Реализован путь оценки: 100 из 184",exact=True)).to_be_visible(timeout=20000)
        project_pattern=r"^UI-S1d-enabled-\d+ · версия 1$" if args.phase=="fixture" else r"^UI-S2c-enabled-\d+ · версия 2$"
        def select_project():
            page.get_by_role("combobox",name="Рабочая область",exact=True).select_option(value=workspace)
            select=page.get_by_role("combobox",name="Проект",exact=True)
            option=select.locator("option").filter(has_text=re.compile(project_pattern))
            expect(option).to_have_count(1,timeout=20000)
            pid=option.get_attribute("value");assert pid and uuid_re.fullmatch(pid)
            select.select_option(value=pid)
            expect(page.get_by_text(re.compile(r"^Версия настроек №[12] · [0-9a-f-]{36}$"))).to_be_visible(timeout=20000)
            return pid
        p=select_project();prefix="/api/v1/projects/"+p
        def read(endpoint):
            assert endpoint in ("/api/v1/me","/api/v1/fixtures","/api/v1/catalog/versions/current/rules","/api/v1/catalog/versions/current/evaluation-paths/v2",prefix,prefix+"/runs",prefix+"/domain-claims",prefix+"/scope-versions",prefix+"/live-readiness",prefix+"/audit-drafts",prefix+"/live-capability",prefix+"/live-runs") or re.fullmatch(re.escape(prefix)+r"/domain-claims/[0-9a-f-]{36}/verification-attempts",endpoint)
            response=page.request.get(base+endpoint,headers={"Accept":"application/json","X-Workspace-Id":workspace},max_redirects=0,timeout=20000)
            assert response.status==200,"Fixture API read failed"
            return response.json()
        assert read("/api/v1/me")["username"]=="fixture-owner"
        project=read(prefix);cfg=project["configVersionId"];assert uuid_re.fullmatch(cfg)
        rules,union,http=validate_runtime(read("/api/v1/catalog/versions/current/rules"),read("/api/v1/catalog/versions/current/evaluation-paths/v2"))
        by_id={r["id"]:r for r in rules};before_runs=read(prefix+"/runs")
        def form(kind):
            if kind=="PREPARATION_ONLY":
                root=page.get_by_role("region",name="Подготовительные черновики будущего аудита",exact=True)
                picker=root.locator(".s2c-rule-picker")
                search=root.get_by_label("Поиск правила для черновика",exact=True)
            else:
                root=page.locator("section.s1-panel").filter(has=page.get_by_role("heading",name="Подготовка аудита",exact=True))
                picker=root.locator(".rule-picker")
                search=root.get_by_label("Поиск правила",exact=True)
            preset=root.get_by_role("region",name="Подбор правил для планирования",exact=True)
            preview=root.get_by_role("region",name="Предпросмотр планового набора правил",exact=True)
            expect(root).to_have_count(1);expect(preset).to_have_count(1)
            expect(preset.get_by_text("Режим: "+kind,exact=True)).to_be_visible()
            if kind=="PLAN_ONLY":expect(preset.get_by_text("Подготовительный план не запускает оценщик: фактически проверяется 0 правил. Объявленные пути HTTP, локальных импортов и GEO — только будущие возможности.",exact=True)).to_be_visible()
            if kind=="PREPARATION_ONLY":expect(preset.get_by_text("Черновик — не согласие на реальный аудит. Фактически проверяется 0 правил; объявленный путь HTTP не подтверждает владение, разрешение или доступность.",exact=True)).to_be_visible()
            return root,picker,search,preset,preview
        def checked(picker,search):
            search.fill("")
            return {re.match(r"^\s*([A-Za-z0-9_-]+)\s",label).group(1) for label in picker.locator("label:has(input[type=checkbox]:checked)").all_text_contents()}
        def choose_rule(picker,search,rid,on=True):
            search.fill(rid)
            checkbox=picker.get_by_role("checkbox",name=re.compile(r"^"+re.escape(rid)+r"(?:\s|$)"))
            expect(checkbox).to_have_count(1)
            if on:checkbox.check();expect(checkbox).to_be_checked()
            else:checkbox.uncheck();expect(checkbox).not_to_be_checked()
        def controls(preset):
            return (preset.get_by_label("Раздел каталога для планирования",exact=True),preset.get_by_label("Классификация режима каталога",exact=True),
             preset.get_by_label("Стратегия планового набора",exact=True),preset.get_by_role("button",name="Показать предпросмотр планового набора",exact=True))
        def configure(preset,preview,section,classification,strategy):
            scope,mode,choice,button=controls(preset)
            if section is None:scope.select_option(value="all")
            else:scope.select_option(label="Раздел: "+section)
            mode.select_option(value=classification);choice.select_option(value=strategy);expect(preview).to_have_count(0)
            return button
        def show(picker,search,preset,preview,section,classification,strategy,members,selected,kind):
            button=controls(preset)[3];expect(button).to_be_enabled()
            count_reads=len(reads);count_mutations=len(mutations);button.click()
            expected=expected_preview(rules,section,classification,strategy,members,selected,kind);expect(preview).to_be_visible()
            for title,ids in expected.items():
                listing=preview.get_by_role("list",name=title,exact=True)
                if ids is None:
                    expect(listing).to_have_count(0);continue
                heading=preview.get_by_text(title+": "+str(len(ids)),exact=True);expect(heading).to_be_visible()
                if heading.locator("xpath=..").get_attribute("open") is None:heading.click()
                if ids:assert listing.locator("li").all_text_contents()==ids,"Preview ID/count/order projection mismatch"
                else:expect(listing).to_have_count(0)
            page.wait_for_timeout(150)
            assert len(reads)==count_reads and len(mutations)==count_mutations and not blocked,"Preview made request"
            assert checked(picker,search)==set(selected)
            return expected
        def apply(picker,search,preview,expected):
            before=len(mutations);button=preview.get_by_role("button",name="Добавить "+str(len(expected["Будет добавлено"]))+" правил",exact=True)
            expect(button).to_be_enabled();button.click();expect(preview).to_have_count(0)
            assert checked(picker,search)==set(expected["Итоговый набор"])
            page.wait_for_timeout(150);assert len(mutations)==before and not blocked
        def post_by_button(button,path,status,phase):
            global allow_mutation,mutation_phase
            mutation_phase=phase;allow_mutation=path
            with page.expect_response(lambda r:r.url==base+path and r.request.method=="POST",timeout=30000) as response:
                button.click()
            allow_mutation=None;assert response.value.status==status
            return response.value.json()
        if args.phase=="fixture":
            assert project["configVersion"]==1 and project["config"]["siteUrl"].rstrip("/")=="https://example.invalid"
            assert before_runs["total"]==2
            fixtures=read("/api/v1/fixtures");assert fixtures["total"]==len(fixtures["items"])==1
            manifest=fixtures["items"][0]
            assert set(manifest)=={"id","revision","sha256","label","supportedRuleIds"}
            assert manifest["id"]=="synthetic-mixed" and manifest["revision"]=="v1" and sha_re.fullmatch(manifest["sha256"])
            fm=set(manifest["supportedRuleIds"]);assert fm and len(fm)==len(manifest["supportedRuleIds"]) and fm<=set(by_id)
            root,picker,search,preset,preview=form("PLAN_ONLY")
            execution=root.get_by_role("combobox",name="Режим запуска",exact=True);expect(execution).to_have_value("")
            expect(controls(preset)[0]).to_have_value("");expect(controls(preset)[3]).to_be_disabled();expect(preview).to_have_count(0)
            unsupported=next(r["id"] for r in rules if r["id"] not in union)
            seed=next(r["id"] for r in rules if r["id"] in union)
            selected=[unsupported,seed]
            for rid in selected:choose_rule(picker,search,rid)
            search.fill("");page.wait_for_load_state("networkidle",timeout=20000)
            # Exact runtime section/classification: no private names or titles in source or logs.
            section=by_id[seed]["section"];classification=by_id[seed]["mode"]
            configure(preset,preview,section,classification,"ALL_MATCHING");exact=show(picker,search,preset,preview,section,classification,"ALL_MATCHING",union,selected,"PLAN_ONLY")
            assert seed in exact["Совпало"] and seed in exact["Уже выбрано"]
            configure(preset,preview,None,"ALL","FUTURE_DECLARED_PATH_ONLY")
            expected=show(picker,search,preset,preview,None,"ALL","FUTURE_DECLARED_PATH_ONLY",union,selected,"PLAN_ONLY")
            assert unsupported in expected["Исключено"] and unsupported in expected["Итоговый набор"]
            apply(picker,search,preview,expected);selected=expected["Итоговый набор"]
            expect(execution).to_have_value("");assert not mutations and read(prefix+"/runs")==before_runs
            plan_path=prefix+"/run-plans"
            prepare=root.get_by_role("button",name="Сформировать план",exact=True);expect(prepare).to_be_enabled()
            plan=post_by_button(prepare,plan_path,200,"PLAN_ONLY")
            assert plan["executionMode"]=="PLAN_ONLY" and plan["fixture"] is None and plan["supportedRuleIds"]==[] and set(plan["unsupportedRuleIds"])==set(selected)
            assert plan["selected"]==plan["newJobs"]==len(selected) and plan["estimatedMaxCost"]==0 and "AUDIT_EXECUTION_NOT_IMPLEMENTED" in plan["missingSources"]
            assert mutations[-1]["body"]=={"configVersionId":cfg,"ruleIds":selected}
            expect(root.locator(".s1-plan")).to_be_visible(timeout=20000)
            ack=root.get_by_label("Понимаю, что это запуск локальной очереди, а не фактический аудит сайта.")
            ack.check();expect(ack).to_be_checked()
            # Same selection no-op preserves actual earlier plan and acknowledgement.
            no_op=show(picker,search,preset,preview,None,"ALL","FUTURE_DECLARED_PATH_ONLY",union,selected,"PLAN_ONLY")
            assert not no_op["Будет добавлено"]
            expect(preview.get_by_role("button",name="Добавить 0 правил",exact=True)).to_be_disabled()
            expect(root.get_by_role("heading",name="План "+plan["planId"],exact=True)).to_be_visible();expect(ack).to_be_checked()
            assert len(mutations)==1 and read(prefix+"/runs")==before_runs
            # Explicit mock only of v2 unavailability; real fixture manifest/API unchanged.
            deny_capability=True
            page.reload(wait_until="domcontentloaded")
            expect(page.get_by_text("Версия каталога: "+catalog_version,exact=True)).to_be_visible(timeout=20000)
            expect(page.get_by_text("Сведения о реализованных путях оценки недоступны",exact=True)).to_be_visible(timeout=20000)
            assert capability_faults and select_project()==p
            root,picker,search,preset,preview=form("PLAN_ONLY")
            expect(controls(preset)[2].locator("option[value='FUTURE_DECLARED_PATH_ONLY']")).to_be_disabled()
            expect(preset.get_by_text("Сведения о заявленных путях оценки недоступны. Количество совпавших с доступным набором или путями неизвестно, не ноль; ограниченная стратегия недоступна.",exact=True)).to_be_visible()
            configure(preset,preview,None,"ALL","ALL_MATCHING")
            show(picker,search,preset,preview,None,"ALL","ALL_MATCHING",None,[],"PLAN_ONLY")
            # Switch explicit fixture mode invalidates old PLAN preview even with v2 unavailable.
            execution=root.get_by_role("combobox",name="Режим запуска",exact=True)
            expect(execution).to_have_value("");execution.select_option(manifest["id"]);expect(preview).to_have_count(0)
            root,picker,search,preset,preview=form("FIXTURE_ONLY")
            fixture_seed=manifest["supportedRuleIds"][0]
            outside=next(r["id"] for r in rules if r["id"] not in fm)
            selected=[outside,fixture_seed]
            for rid in selected:choose_rule(picker,search,rid)
            search.fill("");page.wait_for_load_state("networkidle",timeout=20000)
            configure(preset,preview,None,"ALL","FIXTURE_SUPPORTED_ONLY")
            expected=show(picker,search,preset,preview,None,"ALL","FIXTURE_SUPPORTED_ONLY",fm,selected,"FIXTURE_ONLY")
            assert outside in expected["Исключено"] and outside in expected["Итоговый набор"]
            apply(picker,search,preview,expected);selected=expected["Итоговый набор"]
            expect(execution).to_have_value(manifest["id"])
            assert len(mutations)==1 and read(prefix+"/runs")==before_runs
            plan=post_by_button(root.get_by_role("button",name="Сформировать план",exact=True),plan_path,200,"FIXTURE_ONLY")
            assert plan["executionMode"]=="FIXTURE_ONLY" and plan["fixture"]=={k:manifest[k] for k in ("id","revision","sha256","label")}
            assert set(plan["supportedRuleIds"])==set(selected)&fm and set(plan["unsupportedRuleIds"])==set(selected)-fm
            assert plan["selected"]==len(selected) and plan["estimatedMaxCost"]==0
            assert mutations[-1]["body"]=={"configVersionId":cfg,"ruleIds":selected,"executionMode":"FIXTURE_ONLY","fixtureId":manifest["id"]}
            expect(root.locator(".s1-plan")).to_be_visible(timeout=20000)
            expect(root.get_by_role("button",name="Зарегистрировать запуск",exact=True)).to_be_disabled()
            assert len(mutations)==2 and read(prefix+"/runs")==before_runs and not blocked
            assert not page.evaluate("()=>Object.keys(sessionStorage).some(k=>k.startsWith('adops:s1:pending:'))")
            print("Browser S5f PLAN_ONLY and FIXTURE_ONLY: real immutable plans, advisory future union vs explicit manifest, mocked v2 unavailability only; no launch.")
        else:
            assert project["configVersion"]==2 and project["config"]["siteUrl"]=="https://example.com/"
            setup=page.get_by_role("region",name="Настройка владения и области доступа",exact=True)
            verification=page.get_by_role("region",name="История серверной проверки TXT",exact=True)
            expect(verification.get_by_role("button",name="Проверить TXT (недоступно)",exact=True)).to_be_disabled(timeout=20000)
            claims=read(prefix+"/domain-claims");assert claims["total"]==len(claims["items"])==1
            claim=claims["items"][0]
            assert claim["host"]=="example.com" and claim["status"]=="PENDING" and claim["proofId"] is None and claim["productionEligible"] is False
            claim_id=claim["claimId"];assert uuid_re.fullmatch(claim_id)
            attempts_path=prefix+"/domain-claims/"+claim_id+"/verification-attempts"
            assert read(attempts_path)=={"items":[],"total":0}
            capability=read(prefix+"/live-capability");assert capability["dnsVerificationAvailable"] is False and capability["liveHttpAvailable"] is False
            readiness=read(prefix+"/live-readiness");assert readiness["eligible"] is False and readiness["proofMode"]=="UNVERIFIED"
            assert "SCOPE_SETUP_DISABLED" not in readiness["blockers"]
            scopes=read(prefix+"/scope-versions")
            scope=next((x for x in scopes["items"] if x["scopeVersionId"]==readiness["scopeVersionId"]),None)
            def valid_scope(s):
                return s is not None and s["productionEligible"] is False and len(s["targets"])==1 and s["targets"][0]["url"]=="https://example.com/" and s["targets"][0]["claimId"]==claim_id and s["targets"][0]["proofId"] is None
            if not valid_scope(scope):
                # If configuration rotation removed current scope, explicit tester-only local
                # normal setup uses the existing active synthetic claim; never verifies DNS.
                setup.get_by_label("URL 1",exact=True).fill("https://example.com/")
                setup.get_by_role("combobox",name="Заявка 1",exact=True).select_option(value=claim_id)
                scope=post_by_button(setup.get_by_role("button",name="Сохранить версию области",exact=True),prefix+"/scope-versions",201,"explicit-scope-fixture")
                assert valid_scope(scope)
                expect(setup.get_by_role("heading",name="Версия области №"+str(scope["version"])+" · текущая",exact=True)).to_be_visible(timeout=20000)
                readiness=read(prefix+"/live-readiness");scopes=read(prefix+"/scope-versions");assert readiness["scopeVersionId"]==scope["scopeVersionId"]
            assert valid_scope(scope) and sha_re.fullmatch(scope["scopeSha256"])
            before_live=read(prefix+"/live-runs");before_drafts=read(prefix+"/audit-drafts")
            assert before_drafts["total"]==1 and before_drafts["items"][0]["status"]=="REVOKED"
            root,picker,search,preset,preview=form("PREPARATION_ONLY")
            expect(controls(preset)[0]).to_have_value("");expect(controls(preset)[3]).to_be_disabled()
            outside=next(r["id"] for r in rules if r["id"] not in http)
            seed=next(r["id"] for r in rules if r["id"] in http)
            selected=[outside,seed]
            for rid in selected:choose_rule(picker,search,rid)
            search.fill("");page.wait_for_load_state("networkidle",timeout=20000)
            section=by_id[seed]["section"];classification=by_id[seed]["mode"]
            configure(preset,preview,section,classification,"ALL_MATCHING")
            show(picker,search,preset,preview,section,classification,"ALL_MATCHING",http,selected,"PREPARATION_ONLY")
            configure(preset,preview,None,"ALL","HTTP_DECLARED_PATH_ONLY")
            expected=show(picker,search,preset,preview,None,"ALL","HTTP_DECLARED_PATH_ONLY",http,selected,"PREPARATION_ONLY")
            assert outside in expected["Исключено"] and outside in expected["Итоговый набор"]
            # Manual edit invalidates preview, then explicit rebuild before Apply.
            extra=next(r["id"] for r in rules if r["id"] in http and r["id"] not in selected)
            choose_rule(picker,search,extra);selected.append(extra);expect(preview).to_have_count(0)
            expected=show(picker,search,preset,preview,None,"ALL","HTTP_DECLARED_PATH_ONLY",http,selected,"PREPARATION_ONLY")
            apply(picker,search,preview,expected);selected=expected["Итоговый набор"]
            assert read(prefix+"/domain-claims")==claims and read(prefix+"/scope-versions")==scopes and read(prefix+"/audit-drafts")==before_drafts
            assert read(prefix+"/runs")==before_runs and read(prefix+"/live-runs")==before_live and read(attempts_path)=={"items":[],"total":0}
            no_op=show(picker,search,preset,preview,None,"ALL","HTTP_DECLARED_PATH_ONLY",http,selected,"PREPARATION_ONLY")
            assert not no_op["Будет добавлено"];expect(preview.get_by_role("button",name="Добавить 0 правил",exact=True)).to_be_disabled()
            draft=post_by_button(root.get_by_role("button",name="Сохранить подготовительный черновик",exact=True),prefix+"/audit-drafts",201,"PREPARATION_ONLY")
            assert draft["mode"]=="PREPARATION_ONLY" and draft["status"]=="PREPARED" and draft["productionEligible"] is False
            assert (draft["scopeVersionId"],draft["scopeSha256"],draft["configVersionId"],draft["catalogVersionId"])==(scope["scopeVersionId"],scope["scopeSha256"],cfg,catalog_version)
            assert set(draft["ruleIds"])==set(selected) and len(draft["ruleIds"])==len(selected) and draft["estimatedMaxCost"]==0 and draft["currency"]=="USD" and draft["limits"]==scope["limits"]
            assert mutations[-1]["body"]=={"scopeVersionId":scope["scopeVersionId"],"configVersionId":cfg,"ruleIds":selected}
            expect(root.get_by_role("heading",name="Черновик "+draft["draftId"],exact=True)).to_be_visible(timeout=20000)
            after=read(prefix+"/audit-drafts");assert after["total"]==before_drafts["total"]+1 and before_drafts["items"][0] in after["items"]
            assert read(prefix+"/domain-claims")==claims and read(prefix+"/scope-versions")==scopes and read(attempts_path)=={"items":[],"total":0}
            assert read(prefix+"/runs")==before_runs and read(prefix+"/live-runs")==before_live and not blocked
            assert [m["phase"] for m in mutations] in (["PREPARATION_ONLY"],["explicit-scope-fixture","PREPARATION_ONLY"])
            print("Browser S5f PREPARATION_ONLY: real current-scope zero-cost draft, declared HTTP path advisory, no verification or live run.")
    finally:
        browser.close()
