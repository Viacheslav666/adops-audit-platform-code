"""UI10/S5e actual local browser: explicit prior S6s typed saved source fixture,
runtime catalog section matching; prospective rule selection is advisory only.
No new import, provider, target request, acquisition or launch; one explicit
normal existing stored-plan POST after manual valid-form adjustment."""
import os,re
from urllib.parse import urlparse
from playwright.sync_api import sync_playwright,expect

if os.environ.get("ADOPS_SMOKE")!="fixture" or os.environ.get("ADOPS_STORED_RULE_PRESET_UI_SMOKE")!="fixture" or os.environ.get("ADOPS_DEV_USERNAME")!="fixture-owner":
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
har_source="HAR_IMAGE_RESPONSE_OWNER"
delivery_source="LIGHTHOUSE_DELIVERY_OWNER"

def expected_preview(rules,section,mode,strategy,stored,selected):
    matched=[r["id"] for r in rules if (section is None or r["section"]==section) and (mode=="ALL" or r["mode"]==mode)]
    supported=[rid for rid in matched if rid in stored]
    unsupported=[rid for rid in matched if rid not in stored]
    included=matched if strategy=="ALL_MATCHING" else supported
    duplicates=[rid for rid in included if rid in selected]
    additions=[rid for rid in included if rid not in selected]
    return {"Совпало":matched,"Включено":included,"Исключено":[rid for rid in matched if rid not in included],
      "Уже выбрано":duplicates,"Будет добавлено":additions,"Ранее выбрано":selected,
      "Итоговый набор":selected+additions,"Есть путь оценки сохранённых импортов":supported,
      "Нет объявленного пути оценки сохранённых импортов":unsupported}

def identify_saved_sources(history,cfg,read,prefix):
    """Match exact fixture result identities and scopes, never first/newest."""
    assert history["total"]==4 and len(history["items"])==4
    positive_delivery=[];empty_har=[]
    for run in history["items"]:
        if run["configVersionId"]!=cfg:continue
        plan=read(prefix+"/stored-import-plans/"+run["planId"])
        assert plan["configVersionId"]==cfg and plan["evaluatorRevision"]=="stored-import-evaluator-v17"
        assert plan["planId"]==run["planId"] and plan["catalogVersionId"]==catalog_version
        outcome={r["ruleId"]:r for r in read(prefix+"/stored-import-runs/"+run["runId"]+"/rules")["items"]}
        if set(plan["ruleIds"])=={"M-07"} and outcome["M-07"]["reasonCodes"]==["NO_RETAINED_HAR_IMAGE_RESPONSE"]:
            assert outcome["M-07"]["verdict"]=="NO_DATA"
            assert len(plan["sources"])==1 and plan["sources"][0]["source"]==har_source
            src=plan["sources"][0]
            assert src["freshness"]=="FRESH" and src["receiptSummary"]["counts"]["retainedCount"]==0
            empty_har.append(src)
        if set(plan["ruleIds"])=={"M-07","M-X8"} and outcome["M-07"]["reasonCodes"]==["FRESH_COMPATIBLE_HAR_IMAGE_RESPONSE_REQUIRED"]:
            assert outcome["M-X8"]["verdict"]=="PARTIAL"
            assert len(plan["sources"])==1 and plan["sources"][0]["source"]==delivery_source
            src=plan["sources"][0]
            assert src["freshness"]=="FRESH"
            positive_delivery.append(src)
    assert len(empty_har)==len(positive_delivery)==1,"Exact current S6s fixture sources missing or ambiguous"
    result={har_source:empty_har[0],delivery_source:positive_delivery[0]}
    for source,endpoint in ((har_source,"har-image-response-imports"),(delivery_source,"lighthouse-delivery-imports")):
        s=result[source]
        assert s["sourceTrust"]=="OWNER_UPLOADED_UNVERIFIED" and s["authorizesMetricPass"] is False
        assert s["configVersionId"]==cfg and uuid_re.fullmatch(s["importId"]) and sha_re.fullmatch(s["normalizedSha256"])
        detail=read(prefix+"/"+endpoint+"/"+s["importId"])
        assert detail["importId"]==s["importId"] and detail["configVersionId"]==cfg
        assert detail["receipt"]["normalizedSha256"]==s["normalizedSha256"]
        assert detail["receipt"]["configVersionId"]==cfg and detail["receipt"]["workspaceId"]==workspace
        assert detail["receipt"]["projectId"]==prefix.rsplit("/",1)[1]
    return result

def validate_runtime_catalog(catalog,paths):
    rules=catalog["rules"];ids=[r["id"] for r in rules]
    assert catalog["version"]==catalog_version and len(ids)==len(set(ids))==184
    assert all(rule_re.fullmatch(rid) for rid in ids)
    assert all(isinstance(r["section"],str) and r["section"].strip() and r["mode"] in ("AUTO","PARTIAL","MANUAL","UNCLASSIFIED") for r in rules)
    assert paths["catalogVersionId"]==catalog_version and paths["totalRules"]==184
    stored=paths["storedImport"]["ruleIds"];assert paths["storedImport"]["revision"]=="stored-import-evaluator-v28"
    assert len(stored)==len(set(stored))==61 and set(stored)<=set(ids)
    assert len(paths["liveHttp"]["ruleIds"])==38 and paths["storedGeoSample"]["ruleIds"]==["M-V1","N-49"]
    assert paths["supportedEvaluationPathCount"]==101 and paths["fullRuleCompletionAssumed"] is False
    assert {"M-07","M-X8","M-31","F-17","M-76","M-65","M-66","F-06","M-63","N-26"}<=set(stored)
    return rules,set(stored)

with sync_playwright() as pw:
    executable=os.environ.get("ADOPS_CHROMIUM")
    browser=pw.chromium.launch(**({"executable_path":executable} if executable else {}),timeout=20000)
    try:
        context=browser.new_context(viewport={"width":1440,"height":900},service_workers="block")
        blocked,reads,mutations=[],[],[]
        plan_path=None
        allow_plan=False
        allow_login=True
        def local_only(route):
            req=route.request;u=urlparse(req.url)
            if (u.scheme,u.hostname,u.port)!=(origin.scheme,origin.hostname,origin.port):
                blocked.append("non-loopback origin");route.abort();return
            if req.method=="GET":
                if u.path.startswith("/api/"):reads.append(u.path)
                route.continue_();return
            if req.method=="POST" and u.path=="/login" and allow_login:
                route.continue_();return
            if req.method=="POST" and u.path==plan_path and allow_plan and not mutations:
                mutations.append(req.post_data_json);route.continue_();return
            blocked.append("unexpected mutation");route.abort()
        context.route("**/*",local_only)
        page=context.new_page()
        page.goto(base+"/",wait_until="domcontentloaded")
        page.get_by_role("link",name="Войти",exact=True).click()
        page.locator("input[name=username]").fill("fixture-owner")
        page.locator("input[name=password]").fill(os.environ["ADOPS_DEV_PASSWORD"])
        page.locator("button[type=submit]").click()
        expect(page.get_by_text("Версия каталога: "+catalog_version,exact=True)).to_be_visible(timeout=20000)
        allow_login=False
        expect(page.get_by_text("Реализован путь оценки: 101 из 184",exact=True)).to_be_visible(timeout=20000)
        page.get_by_role("combobox",name="Рабочая область",exact=True).select_option(value=workspace)
        selector=page.get_by_role("combobox",name="Проект",exact=True)
        options=selector.locator("option").filter(has_text=re.compile(r"^UI-S6s-\d+ · версия 2$"))
        expect(options).to_have_count(1,timeout=20000)
        p=options.get_attribute("value");assert p and uuid_re.fullmatch(p)
        prefix="/api/v1/projects/"+p;plan_path=prefix+"/stored-import-plans";run_path=prefix+"/stored-import-runs"
        selector.select_option(value=p)
        def read(endpoint):
            assert endpoint.startswith("/api/v1/")
            response=page.request.get(base+endpoint,headers={"Accept":"application/json","X-Workspace-Id":workspace},max_redirects=0,timeout=20000)
            assert response.status==200,"Fixture API read failed"
            return response.json()
        assert read("/api/v1/me")["username"]=="fixture-owner"
        cfg=read(prefix)["configVersionId"];assert uuid_re.fullmatch(cfg)
        before_runs=read(run_path);saved=identify_saved_sources(before_runs,cfg,read,prefix)
        catalog=read("/api/v1/catalog/versions/current/rules");paths=read("/api/v1/catalog/versions/current/evaluation-paths/v2")
        rules,declared=validate_runtime_catalog(catalog,paths);by_id={r["id"]:r for r in rules}
        # Runtime only: never print or hardcode private catalog sections/prose.
        section=by_id["M-07"]["section"];mode=by_id["M-07"]["mode"]
        stored=page.get_by_role("region",name="Локальная оценка сохранённых импортов",exact=True)
        stored.get_by_role("button",name="Открыть локальную оценку",exact=True).click()
        preset=stored.get_by_role("region",name="Набор правил по каталогу",exact=True)
        preview=stored.get_by_role("region",name="Предпросмотр набора правил",exact=True)
        scope=preset.get_by_label("Раздел каталога для набора",exact=True)
        classification=preset.get_by_label("Классификация режима каталога",exact=True)
        strategy=preset.get_by_label("Стратегия набора правил",exact=True)
        preview_btn=preset.get_by_role("button",name="Показать предпросмотр набора",exact=True)
        expect(scope).to_have_value("");expect(preview_btn).to_be_disabled();expect(preview).to_have_count(0)
        search=stored.get_by_label("Поиск правил локальной оценки",exact=True)
        manual_section=stored.locator("details").filter(has=page.get_by_text("Выбор правил каталога",exact=True))
        expect(manual_section).to_have_count(1)
        if manual_section.get_attribute("open") is None:manual_section.locator("summary").click()
        # Never inspect/serialize catalog titles; the exact public ID is sufficient.
        def rule_box(rid):
            search.fill(rid)
            label=manual_section.locator("label").filter(has_text=re.compile(r"^\s*"+re.escape(rid)+r"\s*·"))
            expect(label).to_have_count(1)
            return label.locator("input[type=checkbox]")
        def select_rule(rid,checked=True):
            box=rule_box(rid)
            if checked:box.check()
            else:box.uncheck()
            if checked:expect(box).to_be_checked()
            else:expect(box).not_to_be_checked()
        def checked_ids():
            search.fill("")
            checked=manual_section.locator("label:has(input[type=checkbox]:checked)")
            return {re.match(r"^\s*([A-Za-z0-9_-]+)\s*·",t).group(1) for t in checked.all_text_contents()}
        # Existing unsupported selection must survive path-only. No private ID
        # inventory: choose exact unsupported outside the runtime target section.
        unsupported=next((r["id"] for r in rules if r["section"]!=section and r["id"] not in declared),None)
        if unsupported is None:unsupported=next(r["id"] for r in rules if r["id"] not in declared)
        selected=["M-07","M-X8","M-31",unsupported]
        for rid in selected:select_rule(rid)
        search.fill("");assert checked_ids()==set(selected)
        har=stored.get_by_label("Подтверждённый локальный импорт HAR Image Response",exact=True)
        delivery=stored.get_by_label("Подтверждённый локальный импорт Lighthouse Delivery",exact=True)
        expect(har).to_have_value("");expect(delivery).to_have_value("")
        har.select_option(saved[har_source]["importId"]);delivery.select_option(saved[delivery_source]["importId"])
        expect(stored.get_by_text("Закрепляемый локальный импорт HAR Image Response проверен.",exact=True)).to_be_visible(timeout=20000)
        expect(stored.get_by_text("Закрепляемый локальный импорт Lighthouse Delivery проверен.",exact=True)).to_be_visible(timeout=20000)
        age=stored.get_by_label("Максимальный возраст источника (дней)",exact=True)
        important=stored.get_by_role("textbox",name="SHA-256 важных точных URL (необязательно, до 100)",exact=True)
        graph_toggle=stored.get_by_role("checkbox",name="Задать явную политику графа M-31",exact=True)
        graph_toggle.check()
        graph=stored.get_by_role("textbox",name="SHA-256 URL и SHA-256 ожидаемого родительского пути (два хеша в строке, до 20)",exact=True)
        hash_value="a"*64;graph_value="b"*64+" "+"c"*64
        age.fill("17");important.fill(hash_value);graph.fill(graph_value)
        page.wait_for_load_state("networkidle",timeout=20000)
        assert not mutations and not blocked

        def choose_preset(runtime_section,chosen_mode,chosen_strategy):
            if runtime_section is None:scope.select_option(value="all")
            else:scope.select_option(label="Раздел: "+runtime_section)
            classification.select_option(value=chosen_mode);strategy.select_option(value=chosen_strategy)
            expect(preview).to_have_count(0)
        def show_and_verify(runtime_section,chosen_mode,chosen_strategy,prior):
            expect(preview_btn).to_be_enabled()
            n=len(reads);preview_btn.click()
            expected=expected_preview(rules,runtime_section,chosen_mode,chosen_strategy,declared,prior)
            expect(preview).to_be_visible()
            for title,ids in expected.items():
                heading=preview.get_by_text(title+": "+str(len(ids)),exact=True)
                expect(heading).to_be_visible()
                if heading.locator("xpath=..").get_attribute("open") is None:heading.click()
                listing=preview.get_by_role("list",name=title,exact=True)
                if ids:
                    assert listing.locator("li").all_text_contents()==ids,"Preview ID/count/order projection mismatch"
                else:
                    expect(listing).to_have_count(0)
            advisory=preview.get_by_role("region",name="Предварительная совместимость набора",exact=True)
            expect(advisory).to_be_visible()
            expect(advisory.get_by_text("Предполагаемая ревизия оценщика: "+("stored-import-evaluator-v28" if "N-26" in expected["Итоговый набор"] else "stored-import-evaluator-v27" if "M-63" in expected["Итоговый набор"] else "stored-import-evaluator-v26" if "M-56" in expected["Итоговый набор"] else "stored-import-evaluator-v25" if "N-10" in expected["Итоговый набор"] else "stored-import-evaluator-v24" if "M-70" in expected["Итоговый набор"] else "stored-import-evaluator-v23" if "S-02" in expected["Итоговый набор"] else "stored-import-evaluator-v22" if "S-01" in expected["Итоговый набор"] else "stored-import-evaluator-v21" if "M-68" in expected["Итоговый набор"] else "stored-import-evaluator-v20" if "F-06" in expected["Итоговый набор"] else "stored-import-evaluator-v19" if "M-66" in expected["Итоговый набор"] else "stored-import-evaluator-v18" if "M-65" in expected["Итоговый набор"] else "stored-import-evaluator-v17"),exact=True)).to_be_visible()
            admitted_by_revision=[]
            for title in ("Поддерживает предполагаемая ревизия","Не поддерживает предполагаемая ревизия"):
                summary=advisory.get_by_text(re.compile(r"^"+re.escape(title)+r": \d+$"))
                expect(summary).to_be_visible()
                if summary.locator("xpath=..").get_attribute("open") is None:summary.click()
                listing=advisory.get_by_role("list",name=title,exact=True)
                admitted_by_revision.append(listing.locator("li").all_text_contents())
            admits,not_admits=admitted_by_revision
            assert len(admits)+len(not_admits)==len(expected["Итоговый набор"])
            assert set(admits).isdisjoint(not_admits) and set(admits+not_admits)==set(expected["Итоговый набор"])
            assert {"M-07","M-X8"}<=set(admits) and unsupported in not_admits
            expect(advisory.get_by_text("Требуется выбор или исправление источников/политик/параметров.",exact=True)).to_be_visible()
            page.wait_for_timeout(150)
            assert reads[n:]==[],"Preview initiated a new API read"
            assert not mutations and not blocked
            assert checked_ids()==set(prior),"Preview mutated selection"
            return expected

        # Exact section + current runtime classification and all-matching.
        choose_preset(section,mode,"ALL_MATCHING")
        e=show_and_verify(section,mode,"ALL_MATCHING",selected)
        assert "M-07" in e["Совпало"] and "M-07" in e["Уже выбрано"]
        # Changing a live field invalidates the preview; no stale apply or request.
        n=len(reads);age.fill("18");expect(preview).to_have_count(0);assert checked_ids()==set(selected)
        age.fill("17");page.wait_for_timeout(150);assert reads[n:]==[] and not mutations
        # Both source-review transitions deliberately set a generic manual UUID
        # using existing controls; no real source selected or verified by these UUIDs.
        elmo=stored.get_by_label("Сохранённый импорт Elmo",exact=True)
        canonry=stored.get_by_label("Сохранённый импорт Canonry",exact=True)
        elmo.select_option(value="__manual");canonry.select_option(value="__manual")
        em=stored.get_by_label("Точный UUID импорта Elmo",exact=True)
        cm=stored.get_by_label("Точный UUID импорта Canonry",exact=True)
        em.fill("11111111-1111-4111-8111-111111111111");cm.fill("22222222-2222-4222-8222-222222222222")
        page.wait_for_load_state("networkidle",timeout=20000)
        choose_preset(None,"ALL","ALL_MATCHING")
        e_all=show_and_verify(None,"ALL","ALL_MATCHING",selected)
        assert e_all["Совпало"]==e_all["Включено"] and not e_all["Исключено"]
        assert unsupported in e_all["Включено"] and unsupported in e_all["Уже выбрано"]
        expect(preview.get_by_role("button",name="Добавить "+str(len(e_all["Будет добавлено"]))+" правил",exact=True)).to_be_disabled()
        choose_preset(None,"ALL","STORED_PATH_ONLY")
        e=show_and_verify(None,"ALL","STORED_PATH_ONLY",selected)
        assert "N-26" in e["Будет добавлено"] and "M-63" in e["Будет добавлено"] and "F-17" in e["Будет добавлено"] and "M-76" in e["Будет добавлено"] and unsupported in e["Исключено"]
        expect(preview.get_by_text("Сначала вручную активируйте F-17; текущий выбор Elmo и хеши лидеров будут очищены существующим переходом",exact=True)).to_be_visible()
        expect(preview.get_by_text("Сначала вручную активируйте правила находок Canonry; текущий выбор Canonry будет очищен существующим переходом",exact=True)).to_be_visible()
        expect(preview.get_by_role("button",name="Добавить "+str(len(e["Будет добавлено"]))+" правил",exact=True)).to_be_disabled()
        expect(em).to_have_value("11111111-1111-4111-8111-111111111111");expect(cm).to_have_value("22222222-2222-4222-8222-222222222222")
        # Explicit tester action clears manual choices. Additive preset never clears them itself.
        elmo.select_option(value="");canonry.select_option(value="");expect(preview).to_have_count(0)
        page.wait_for_load_state("networkidle",timeout=20000)
        # Prefer M-07 or delivery's runtime section if path additions exist.
        # All-sections fallback is explicit, never automatically chosen by app.
        apply_section=next((name for name in (section,by_id["M-X8"]["section"]) if
             expected_preview(rules,name,"ALL","STORED_PATH_ONLY",declared,selected)["Будет добавлено"]),None)
        choose_preset(apply_section,"ALL","STORED_PATH_ONLY")
        e=show_and_verify(apply_section,"ALL","STORED_PATH_ONLY",selected)
        additions=e["Будет добавлено"];assert additions and unsupported in e["Итоговый набор"]
        assert e["Итоговый набор"][:len(selected)]==selected
        n=len(reads)
        add=preview.get_by_role("button",name="Добавить "+str(len(additions))+" правил",exact=True)
        expect(add).to_be_enabled();add.click()
        expect(preview).to_have_count(0)
        assert checked_ids()==set(e["Итоговый набор"])
        expect(har).to_have_value(saved[har_source]["importId"]);expect(delivery).to_have_value(saved[delivery_source]["importId"])
        expect(age).to_have_value("17");expect(important).to_have_value(hash_value)
        expect(graph_toggle).to_be_checked();expect(graph).to_have_value(graph_value)
        page.wait_for_load_state("networkidle",timeout=20000)
        # No plan, launch, import, provider/capability retry on Apply. Existing
        # source activation may read historical local metadata only.
        assert all(path.startswith(prefix+"/") or path=="/api/v1/me" for path in reads[n:])
        assert all("/stored-import-plans" not in path and "/stored-import-runs" not in path and "candidates" not in path for path in reads[n:])
        assert not mutations and not blocked and read(run_path)==before_runs
        assert not page.evaluate("()=>Object.keys(sessionStorage).some(k=>k.startsWith('adops:s6a:stored:'))")
        # Same preset again is a no-op, not an implicit replan or removal.
        again=show_and_verify(apply_section,"ALL","STORED_PATH_ONLY",e["Итоговый набор"])
        assert again["Будет добавлено"]==[] and again["Итоговый набор"]==e["Итоговый набор"]
        expect(preview.get_by_role("button",name="Добавить 0 правил",exact=True)).to_be_disabled()

        # Tester deliberately adjusts existing controls to a valid V17+V16 form.
        # No helper auto-drops a rule or changes sources/policies on behalf of app.
        for rid in e["Итоговый набор"]:
            if rid not in ("M-07","M-X8"):select_rule(rid,False)
        search.fill("");assert checked_ids()=={"M-07","M-X8"}
        expect(har).to_have_value(saved[har_source]["importId"]);expect(delivery).to_have_value(saved[delivery_source]["importId"])
        expect(age).to_have_value("17");expect(important).to_have_value(hash_value)
        prepare=stored.get_by_role("button",name="Подготовить неизменяемый локальный план",exact=True)
        expect(prepare).to_be_enabled(timeout=20000)
        assert not mutations and not blocked
        # Only this separate, explicit tester action may call existing plan API.
        allow_plan=True
        with page.expect_response(lambda r:r.url==base+plan_path and r.request.method=="POST",timeout=30000) as response:
            prepare.click()
        allow_plan=False
        assert response.value.status==201
        plan=response.value.json()
        assert plan["configVersionId"]==cfg and plan["catalogVersionId"]==catalog_version
        assert plan["evaluatorRevision"]=="stored-import-evaluator-v17"
        assert set(plan["ruleIds"])==set(plan["supportedRuleIds"])=={"M-07","M-X8"} and plan["unsupportedRuleIds"]==[]
        assert plan["maxAgeDays"]==17 and plan["importantUrlSha256"]==[hash_value]
        assert {s["source"]:s["importId"] for s in plan["sources"]}=={k:v["importId"] for k,v in saved.items()}
        assert {s["source"]:s["normalizedSha256"] for s in plan["sources"]}=={k:v["normalizedSha256"] for k,v in saved.items()}
        assert len(mutations)==1
        request=mutations[0]
        assert request["configVersionId"]==cfg and request["ruleIds"]==["M-07","M-X8"]
        assert request["maxAgeDays"]==17 and request["importantUrlSha256"]==[hash_value]
        assert {s["source"]:s["importId"] for s in request["sourceImports"]}=={k:v["importId"] for k,v in saved.items()}
        expect(stored.get_by_role("region",name="Неизменяемый локальный план",exact=True)).to_be_visible()
        expect(stored.get_by_role("button",name="Выполнить локальную оценку сохранённых импортов",exact=True)).to_be_disabled()
        # Deliberately never confirm or launch. Run history identical.
        assert read(run_path)==before_runs and not blocked
        print("Browser S5e actual local catalog preset preview/apply, source/policy preserved, stale/F17/Canonry blocked, explicit immutable V17 plan only; no launch or provider traffic.")
    finally:
        browser.close()
