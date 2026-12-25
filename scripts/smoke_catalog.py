#!/usr/bin/env python3
"""Read-only local smoke of S0: security/session + exact catalog. No provider calls."""
import argparse
import collections
import http.cookiejar
import json
import os
from html.parser import HTMLParser
from pathlib import Path
import urllib.parse
import urllib.request
import urllib.error

class FormParser(HTMLParser):
    token = None
    def handle_starttag(self, tag, attrs):
        values = dict(attrs)
        if tag == 'input' and values.get('name') == '_csrf':
            self.token = values.get('value')

def run():
    cli = argparse.ArgumentParser()
    cli.add_argument('--base', default='http://127.0.0.1:8080')
    args = cli.parse_args()
    base = args.base.rstrip('/')
    u = urllib.parse.urlsplit(base)
    assert u.scheme == 'http' and u.hostname in ('localhost','127.0.0.1') and not u.path and not u.username and not u.query and not u.fragment, 'Local test only'
    username = os.environ.get('ADOPS_DEV_USERNAME')
    password = os.environ.get('ADOPS_DEV_PASSWORD')
    assert username and password, 'Set test-only ADOPS_DEV_USERNAME/PASSWORD'
    jar = http.cookiejar.CookieJar()
    opener = urllib.request.build_opener(urllib.request.HTTPCookieProcessor(jar))
    def read(path, data=None, accept='application/json'):
        req = urllib.request.Request(base + path, data=data, headers={'Accept':accept})
        try:
            with opener.open(req, timeout=15) as result:
                return result.status, result.headers.get('Content-Type',''), result.read()
        except urllib.error.HTTPError as ex:
            return ex.code, ex.headers.get('Content-Type',''), ex.read()
    routes = ['/api/v1/me','/api/v1/catalog/versions/current/rules']
    for path in routes:
        status, _, _ = read(path)
        assert status == 401, (path,status)
    print('PASS unauthenticated API returns 401 on both routes')
    status, _, _ = read('/login', urllib.parse.urlencode({'username':username,'password':password}).encode(), 'text/html')
    assert status == 403, ('CSRF missing',status)
    print('PASS login POST without CSRF rejected')
    status, _, body = read('/login', accept='text/html')
    assert status == 200
    parser = FormParser()
    parser.feed(body.decode())
    assert parser.token
    status, _, _ = read('/login',urllib.parse.urlencode({'username':username,'password':password,'_csrf':parser.token}).encode(),'text/html')
    # Login success may redirect to "/" which is handled by the web tier, so status here is not sufficient.
    status, typ, body = read('/api/v1/me')
    assert status == 200 and 'application/json' in typ,(status,typ)
    me = json.loads(body)
    assert me.get('username') == username and isinstance(me.get('roles'),list)
    print('PASS authenticated principal')
    status, typ, body = read(routes[1])
    assert status == 200 and 'application/json' in typ,(status,typ)
    catalog = json.loads(body)
    expected = json.loads((Path(__file__).resolve().parents[1]/'catalog/rules.json').read_text())
    assert catalog == expected, 'API catalog differs from pinned source'
    assert len({r['id'] for r in catalog['rules']}) == 184
    assert all(r['readiness']=='UNIMPLEMENTED' for r in catalog['rules'])
    assert collections.Counter(r['mode'] for r in catalog['rules'])==dict(AUTO=55,PARTIAL=112,MANUAL=1,UNCLASSIFIED=16)
    print('PASS catalog matches all 184 rules, modes and UNIMPLEMENTED readiness')
if __name__ == '__main__': run()
