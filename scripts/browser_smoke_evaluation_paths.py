"""Actual local authenticated build-capability GET, then synthetic 503 UI fallback. No audit or provider requests."""
import os,re
from urllib.parse import urlparse
from playwright.sync_api import sync_playwright,expect
if os.environ.get("ADOPS_SMOKE")!="fixture":
    raise SystemExit("Explicit isolated fixture opt-in required")
base=os.environ.get("ADOPS_SMOKE_WEB_URL","http://127.0.0.1:13000").rstrip("/")
origin=urlparse(base)
if not (origin.scheme=="http" and origin.hostname=="127.0.0.1" and origin.port and not(origin.path or origin.username or origin.password or origin.query or origin.fragment)):
    raise SystemExit("Loopback fixture only")
browser_path=os.environ.get("ADOPS_CHROMIUM");legacy_path="/api/v1/catalog/versions/current/evaluation-paths";path=legacy_path+"/v2"
with sync_playwright() as pw:
    browser=pw.chromium.launch(**({"executable_path":browser_path} if browser_path else {}),timeout=20000)
    try:
        context=browser.new_context(viewport={"width":1440,"height":900},service_workers="block")
        blocked=[];simulate_unavailable=False
        def local_only(route):
            req=route.request;u=urlparse(req.url)
            if (u.scheme,u.hostname,u.port)!=(origin.scheme,origin.hostname,origin.port):
                blocked.append("external origin");route.abort();return
            if u.path==path and simulate_unavailable:
                assert req.method=="GET";route.fulfill(status=503,json={"code":"SERVICE_UNAVAILABLE"});return
            if req.method!="GET" and u.path.startswith("/api/v1/"):
                blocked.append("unexpected mutation");route.abort();return
            route.continue_()
        context.route("**/*",local_only);page=context.new_page()
        page.goto(base+"/",wait_until="domcontentloaded")
        page.get_by_role("link",name="Войти",exact=True).click()
        page.locator("input[name=username]").fill(os.environ["ADOPS_DEV_USERNAME"])
        page.locator("input[name=password]").fill(os.environ["ADOPS_DEV_PASSWORD"])
        page.locator("button[type=submit]").click()
        hero=page.locator("#overview")
        expect(hero.get_by_text("Реализован путь оценки: 101 из 184",exact=True)).to_be_visible(timeout=20000)
        expect(hero.get_by_text("HTTP: 38 (требуется явное разрешение); сохранённые импорты: 61 (требуются доказательства); локальная GEO-выборка: 2 (M-V1, N-49, только PARTIAL или NO_DATA). Без реализованного пути оценки: 83.",exact=True)).to_be_visible()
        expect(hero.get_by_text(re.compile(r"Фактический охват, качество, затраты и видимость: нет данных"))).to_be_visible()
        data=page.request.get(base+legacy_path,headers={"Accept":"application/json"},max_redirects=0,timeout=10000)
        assert data.status==200;cap=data.json()
        assert cap["supportedEvaluationPathCount"]==62 and cap["totalRules"]==184 and cap["fullRuleCompletionAssumed"] is False
        assert len(cap["liveHttp"]["ruleIds"])==35 and len(cap["storedImport"]["ruleIds"])==27 and sorted(set(cap["liveHttp"]["ruleIds"]+cap["storedImport"]["ruleIds"]))==cap["supportedEvaluationPaths"]
        assert set(cap)=={"catalogVersionId","totalRules","supportedEvaluationPaths","supportedEvaluationPathCount","liveHttp","storedImport","fullRuleCompletionAssumed"} and "M-V1" not in cap["supportedEvaluationPaths"]
        data_v2=page.request.get(base+path,headers={"Accept":"application/json"},max_redirects=0,timeout=10000)
        assert data_v2.status==200;cap_v2=data_v2.json()
        assert set(cap_v2)==set(cap)|{"contractRevision","storedGeoSample"} and cap_v2["contractRevision"]=="evaluation-paths-v2"
        assert cap_v2["storedGeoSample"]=={"revision":"elmo-local-observed-sample-v2","ruleIds":["M-V1","N-49"],"requiresStoredEvidence":True,"authorizesMetricPass":False}
        assert cap_v2["supportedEvaluationPathCount"]==101 and cap_v2["supportedEvaluationPaths"]==sorted(set(cap["supportedEvaluationPaths"]+["M-61","M-62","F-01","M-V1","N-49","N-17","F-07","N-05","F-08","M-13","M-14","M-17","S-04","M-V7","F-17","M-18","M-19","M-23","M-25","M-76","F-12","N-43","N-44","N-45","N-46","S-12","M-X8","M-07","M-65","M-66","F-06","M-68","S-01","S-02","M-70","N-10","M-56","M-63","N-26"])) and cap_v2["totalRules"]==184 and cap_v2["fullRuleCompletionAssumed"] is False
        assert cap_v2["liveHttp"]=={"revision":"live-http-audit-v6","ruleIds":sorted(set(cap["liveHttp"]["ruleIds"]+["M-61","M-62","F-01"])),"requiresExplicitEnablement":True} and cap_v2["storedImport"]=={"revision":"stored-import-evaluator-v28","ruleIds":sorted(set(cap["storedImport"]["ruleIds"]+["N-17","F-07","N-05","F-08","M-13","M-14","M-17","S-04","M-V7","F-17","M-18","M-19","M-23","M-25","M-76","F-12","N-43","N-44","N-45","N-46","S-12","M-X8","M-07","M-65","M-66","F-06","M-68","S-01","S-02","M-70","N-10","M-56","M-63","N-26"])),"requiresStoredEvidence":True} and cap_v2["catalogVersionId"]==cap["catalogVersionId"]
        catalog=page.locator("#catalog");expect(catalog.get_by_text("Путь оценки HTTP",exact=True)).to_have_count(38);expect(catalog.get_by_text("Путь оценки сохранённых импортов",exact=True)).to_have_count(61);expect(catalog.get_by_text("Путь оценки локальной GEO-выборки",exact=True)).to_have_count(2);expect(catalog.get_by_text("Нет реализованного пути оценки",exact=True)).to_have_count(83)
        simulate_unavailable=True;page.reload(wait_until="domcontentloaded")
        expect(hero.get_by_text("Сведения о реализованных путях оценки недоступны",exact=True)).to_be_visible(timeout=20000)
        expect(hero.get_by_text("Количество реализованных путей неизвестно, не ноль.",exact=True)).to_be_visible()
        expect(catalog.get_by_text("Сведения о пути оценки недоступны",exact=True)).to_have_count(184)
        expect(hero.get_by_text("Реализован путь оценки: 101 из 184",exact=True)).to_have_count(0)
        simulate_unavailable=False;hero.get_by_role("button",name="Повторить чтение возможностей",exact=True).click()
        expect(hero.get_by_text("Реализован путь оценки: 101 из 184",exact=True)).to_be_visible(timeout=20000)
        assert not blocked
        print("Browser build capability exact v1 62/184 and v2 101/184 + synthetic v2 503 unavailable/retry PASS (no audit or provider request)")
    finally:
        browser.close()
