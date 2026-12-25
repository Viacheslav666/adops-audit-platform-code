"""Actual default-off fixture grant and exact callback denial through localhost. Synthetic probes only."""
import os,time,re
from urllib.parse import urlparse
from playwright.sync_api import sync_playwright,expect
if os.environ.get("ADOPS_SMOKE")!="fixture" or os.environ.get("ADOPS_DEV_USERNAME")!="fixture-owner":
    raise SystemExit("Explicit isolated fixture opt-in required")
base=os.environ.get("ADOPS_SMOKE_WEB_URL","http://127.0.0.1:13000").rstrip("/")
origin=urlparse(base)
if not (origin.scheme=="http" and origin.hostname=="127.0.0.1" and origin.port and not(origin.path or origin.username or origin.password or origin.query or origin.fragment)):
    raise SystemExit("Loopback fixture only")
workspace="d5c0b9d8-4a56-37cd-bc1b-6d0c1306575b"
project_name="UI-S3j-default-off-"+str(time.time_ns())
browser_path=os.environ.get("ADOPS_CHROMIUM")
with sync_playwright() as pw:
    browser=pw.chromium.launch(**({"executable_path":browser_path} if browser_path else {}),timeout=20000)
    try:
        context=browser.new_context(viewport={"width":1440,"height":900},service_workers="block")
        blocked=[]
        def local_only(route):
            req=route.request;u=urlparse(req.url)
            if (u.scheme,u.hostname,u.port)!=(origin.scheme,origin.hostname,origin.port) or "/gsc-grants/" in u.path or u.path=="/oauth/gsc/callback":
                blocked.append("unexpected grant/OAuth traffic");route.abort();return
            route.continue_()
        context.route("**/*",local_only);page=context.new_page()
        page.goto(base+"/?gsc=failed",wait_until="domcontentloaded")
        page.get_by_role("link",name="Войти",exact=True).click()
        page.locator("input[name=username]").fill("fixture-owner")
        page.locator("input[name=password]").fill(os.environ["ADOPS_DEV_PASSWORD"])
        page.locator("button[type=submit]").click()
        expect(page.get_by_text("Версия каталога: 2026-12-23-v1",exact=True)).to_be_visible(timeout=20000)
        page.get_by_role("combobox",name="Рабочая область",exact=True).select_option(value=workspace)
        page.get_by_label("Название",exact=True).fill(project_name)
        page.get_by_label("Адрес сайта",exact=True).fill("https://example.com/")
        page.get_by_role("button",name="Создать проект",exact=True).click()
        expect(page.get_by_role("heading",name=project_name,exact=True)).to_be_visible(timeout=20000)
        project=page.get_by_role("combobox",name="Проект",exact=True)
        option=project.locator("option").filter(has_text=re.compile(rf"^{re.escape(project_name)} · версия 1$"));expect(option).to_have_count(1)
        p=option.get_attribute("value");assert p and re.fullmatch(r"[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}",p)
        expect(project).to_have_value(p)
        panel=page.get_by_role("region",name="Тестовое разрешение GSC",exact=True)
        expect(panel.get_by_role("button",name="Начать локальный тест разрешения",exact=True)).to_have_count(0)
        panel.get_by_role("button",name="Открыть состояние тестового разрешения",exact=True).click()
        expect(panel.get_by_text("NOT_CONNECTED",exact=True)).to_be_visible(timeout=20000)
        expect(panel.get_by_text("Недоступна",exact=True)).to_be_visible()
        expect(panel.get_by_text("Не разрешено",exact=True)).to_be_visible()
        for name in ("Начать локальный тест разрешения","Отключить локальное тестовое разрешение"):
            expect(panel.get_by_role("button",name=name,exact=True)).to_have_count(0)
        response=page.request.get(base+"/api/v1/projects/"+p+"/gsc-connection",headers={"Accept":"application/json","X-Workspace-Id":workspace},max_redirects=0,timeout=10000)
        assert response.status==200
        assert response.json()=={"available":False,"configVersionId":None,"scopeVersionId":None,"propertyType":None,"propertySha256":None,"bindingRevision":None,"grantId":None,"grantStatus":"NOT_CONNECTED","permissionLevel":None,"verifiedAt":None,"expiresAt":None,"blockers":["GSC_OAUTH_FIXTURE_DISABLED"],"sourceTrust":"FIXTURE_ONLY","productionEligible":False}
        # Direct authenticated APIRequestContext probe (not browser OAuth navigation).
        # Dev/test API denies the callback. A missing nginx route serves SPA 200,
        # so this catches the exact forwarding regression while gate remains OFF.
        callback=page.request.get(base+"/oauth/gsc/callback?state="+"s"*43+"&code=adops-gsc-callback-fixture-sentinel",max_redirects=0,timeout=10000)
        assert callback.status==403
        assert callback.headers.get("cache-control")=="no-store"
        assert callback.headers.get("referrer-policy")=="no-referrer"
        sibling=page.request.get(base+"/oauth/gsc/callback-extra",max_redirects=0,timeout=10000)
        assert sibling.status==200 and "text/html" in sibling.headers.get("content-type","")
        assert not blocked
        print("Browser S3j default-off masked grant and exact nginx callback denial PASS; no OAuth navigation or provider request")
    finally:
        browser.close()
