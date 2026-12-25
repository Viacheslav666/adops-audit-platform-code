"""Actual local dev session/logout/expiry browser smoke; no real OIDC or external IdP."""
import os,re,time
from urllib.parse import urlparse
from playwright.sync_api import sync_playwright,expect
if os.environ.get("ADOPS_SMOKE")!="fixture" or os.environ.get("ADOPS_DEV_USERNAME")!="fixture-owner":
    raise SystemExit("Explicit isolated-fixture opt-in required")
base=os.environ.get("ADOPS_SMOKE_WEB_URL","http://127.0.0.1:13000").rstrip("/")
origin=urlparse(base)
if not (origin.scheme=="http" and origin.hostname=="127.0.0.1" and origin.port and not (origin.path or origin.username or origin.password or origin.query or origin.fragment)):
    raise SystemExit("Loopback development URL only")
workspace_id="d5c0b9d8-4a56-37cd-bc1b-6d0c1306575b"
project_name=f"UI-S5a-session-{time.time_ns()}"
browser_path=os.environ.get("ADOPS_CHROMIUM")

def login(page):
    expect(page.get_by_role("link",name="Войти",exact=True)).to_have_attribute("href","/login",timeout=20000)
    page.get_by_role("link",name="Войти",exact=True).click()
    page.locator("input[name=username]").fill("fixture-owner")
    page.locator("input[name=password]").fill(os.environ["ADOPS_DEV_PASSWORD"])
    page.locator("button[type=submit]").click()
    expect(page.get_by_text("Версия каталога: 2026-12-23-v1",exact=True)).to_be_visible(timeout=20000)
    expect(page.get_by_role("button",name="Выйти",exact=True)).to_be_visible()

def choose_workspace(page):
    ws=page.get_by_role("combobox",name="Рабочая область",exact=True)
    expect(ws.locator("option").filter(has_text=re.compile(r"— OWNER$"))).to_have_count(1,timeout=20000)
    ws.select_option(value=workspace_id)
    expect(ws).to_have_value(workspace_id)

def assert_signed_out(page):
    expect(page.get_by_role("link",name="Войти",exact=True)).to_have_attribute("href","/login",timeout=20000)
    expect(page.get_by_text("Версия каталога: 2026-12-23-v1",exact=True)).to_have_count(0)
    expect(page.get_by_role("combobox",name="Рабочая область",exact=True)).to_have_count(0)
    expect(page.get_by_role("button",name="Выйти",exact=True)).to_have_count(0)

with sync_playwright() as pw:
    browser=pw.chromium.launch(**({"executable_path":browser_path} if browser_path else {}),timeout=20000)
    try:
        context=browser.new_context(viewport={"width":1440,"height":900},service_workers="block")
        blocked=[]
        expired_check=False
        def local_only(route):
            url=urlparse(route.request.url)
            if (url.scheme,url.hostname,url.port)!=(origin.scheme,origin.hostname,origin.port):
                blocked.append("external origin");route.abort();return
            if expired_check and (route.request.method!="GET" or url.path=="/login" or url.path.startswith("/oauth2/") or url.path.startswith("/login/oauth2/")):
                blocked.append("automatic mutation or authentication after session expiry");route.abort();return
            if route.request.method!="GET" and any(x in url.path for x in ("/live-runs","/live-consents","/live-preview","/crawlseo-imports","/canonry-imports","/verify")):
                blocked.append("forbidden mutation");route.abort();return
            route.continue_()
        context.route("**/*",local_only)
        page=context.new_page()
        page.goto(base+"/?login=denied&next=https%3A%2F%2Fexample.com%2F",wait_until="domcontentloaded")
        expect(page.get_by_text("Вход не выполнен. Проверьте доступ у администратора и повторите вход.",exact=True)).to_be_visible(timeout=20000)
        login(page)
        choose_workspace(page)
        page.get_by_label("Название",exact=True).fill(project_name)
        page.get_by_label("Адрес сайта",exact=True).fill("https://example.com/")
        page.get_by_role("button",name="Создать проект",exact=True).click()
        expect(page.get_by_role("heading",name=project_name,exact=True)).to_be_visible(timeout=20000)
        with page.expect_response(lambda r:r.url==base+"/logout" and r.request.method=="POST") as result:
            with page.expect_response(lambda r:r.url==base+"/" and r.request.method=="GET" and r.request.is_navigation_request()) as navigation:
                page.get_by_role("button",name="Выйти",exact=True).click()
        response=result.value
        assert response.status in (302,303),f"Native CSRF logout expected redirect, got {response.status}"
        assert response.headers.get("location")=="/", "Logout must navigate to fixed relative root"
        # The root URL was already open, so verify a fresh navigation response tied to the POST redirect.
        landed=navigation.value
        assert landed.status==200 and landed.request.redirected_from is not None and landed.request.redirected_from.url==base+"/logout"
        page.wait_for_url(base+"/",wait_until="domcontentloaded",timeout=20000)
        assert_signed_out(page)
        # Never inspect form contents (CSRF). Verify server ended session through existing protected endpoint.
        assert page.request.get(base+"/api/v1/me",max_redirects=0,timeout=10000).status==401
        login(page)
        choose_workspace(page)
        project=page.get_by_role("combobox",name="Проект",exact=True)
        project.select_option(label=project_name+" · версия 1")
        expect(page.get_by_role("heading",name=project_name,exact=True)).to_be_visible(timeout=20000)
        refresh=page.get_by_role("button",name="Обновить статус подключения CrawlSEO",exact=True)
        expect(refresh).to_be_visible(timeout=20000)
        expect(page.get_by_text("Подключение к CrawlSEO недоступно",exact=True)).to_be_visible(timeout=20000)
        # Simulate the session cookie expiring while a previously authorized page is open.
        expired_check=True
        # Listen before dropping cookies: an in-flight protected read may detect expiry first.
        with page.expect_response(lambda r:r.url.startswith(base+"/api/v1/") and r.request.method=="GET" and r.status==401,timeout=20000) as result:
            context.clear_cookies()
            # Trigger the real existing focus/resume session recheck; do not click a component
            # that may already have unmounted because the protected read detected expiration.
            page.evaluate("window.dispatchEvent(new Event('focus'))")
        assert result.value.status==401 and result.value.request.method=="GET"
        assert page.url==base+"/", "Expired protected request must not navigate automatically"
        expect(page.get_by_text("Сессия завершена или изменилась. Войдите снова. Данные прежней рабочей области скрыты.",exact=True)).to_be_visible(timeout=20000)
        assert_signed_out(page)
        expect(page.get_by_role("heading",name=project_name,exact=True)).to_have_count(0)
        expect(page.get_by_text("Подключение к CrawlSEO недоступно",exact=True)).to_have_count(0)
        assert page.request.get(base+"/api/v1/me",max_redirects=0,timeout=10000).status==401
        assert not blocked
        print("Browser S5a dev session: PASS (native CSRF logout, 401 hides prior project data, fixed login link; no OIDC/IdP browser claim)")
    finally:
        browser.close()


