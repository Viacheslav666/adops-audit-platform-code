#!/usr/bin/env python3
"""Local browser S0 smoke; requires Playwright and local Chromium. Never accesses providers."""
import os
from playwright.sync_api import sync_playwright, expect
base='http://127.0.0.1:15173'
with sync_playwright() as p:
    browser=p.chromium.launch(executable_path=os.environ.get('CHROMIUM_PATH'),headless=True)
    try:
        page=browser.new_page(viewport={'width':1440,'height':900})
        page.goto(base,wait_until='domcontentloaded')
        expect(page.get_by_text('Войдите в систему, чтобы открыть каталог.')).to_be_visible(timeout=20000)
        page.get_by_role('link',name='Войти').click()
        page.locator('input[name=username]').fill(os.environ['ADOPS_DEV_USERNAME'])
        page.locator('input[name=password]').fill(os.environ['ADOPS_DEV_PASSWORD'])
        page.locator('button[type=submit]').click()
        expect(page.get_by_text('Не реализовано: 184 из 184')).to_be_visible(timeout=20000)
        page.get_by_role('textbox',name='Поиск по ID, названию, источнику').fill('M-05')
        expect(page.get_by_text('Найдено 1 из 184')).to_be_visible()
        page.locator('summary').first.click()
        expect(page.get_by_text('Шаблон примера ответа — не результат аудита')).to_be_visible()
        page.set_viewport_size({'width':390,'height':844})
        expect(page.get_by_role('heading',name='Каталог правил')).to_be_visible()
        assert page.evaluate('document.documentElement.scrollWidth <= window.innerWidth')
        print('PASS Chromium live login, actual catalog, search, details, 390px no horizontal overflow')
    finally:
        browser.close()
