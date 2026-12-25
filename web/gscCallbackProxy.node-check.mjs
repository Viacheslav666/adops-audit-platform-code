import test from 'node:test';
import assert from 'node:assert/strict';
import {createServer, request} from 'node:http';
import {once} from 'node:events';
import {createGscCallbackMiddleware, gscCallbackProxy} from './gscCallbackProxy.mjs';

const CALLBACK = '/oauth/gsc/callback';
async function listen(t, handler) {
  const server = createServer(handler);
  server.listen(0, '127.0.0.1');
  await once(server, 'listening');
  t.after(() => new Promise(resolve => server.close(resolve)));
  return server;
}
function probe(server, path, method = 'GET', headers = {}) {
  return new Promise((resolve, reject) => {
    const req = request({
      hostname: '127.0.0.1', port: server.address().port, path, method, headers, agent: false,
      timeout: 5000,
    }, res => {
      let body = '';
      res.setEncoding('utf8');
      res.on('data', chunk => body += chunk);
      res.once('end', () => resolve({status: res.statusCode, headers: res.headers, body}));
      res.once('error', reject);
    });
    req.once('error', reject);
    req.once('timeout', () => req.destroy(new Error('Fixture test timeout')));
    req.end();
  });
}
async function fixture(t, respond) {
  const seen = [];
  const api = await listen(t, (req, res) => {
    seen.push({path: req.url, method: req.method, headers: req.headers});
    respond(req, res);
  });
  const targets = [];
  const middleware = createGscCallbackMiddleware((options, receive) => {
    // Production is fixed to 127.0.0.1:8080. Only this test seam maps that
    // literal destination to an ephemeral local fake API listener.
    targets.push({host: options.hostname, port: options.port, path: options.path});
    return request({...options, port: api.address().port}, receive);
  });
  const web = await listen(t, (req, res) => middleware(req, res, () => {
    res.statusCode = 404; res.end('not callback');
  }));
  return {seen, targets, web};
}
function protectedResult(result, status) {
  assert.equal(result.status, status);
  assert.equal(result.headers['cache-control'], 'no-store');
  assert.equal(result.headers['referrer-policy'], 'no-referrer');
  assert.equal(result.body, '');
}
test('exact callback forwards encoded query and only session/host to fixed target; inert marker survives', async t => {
  const {seen, targets, web} = await fixture(t, (_, res) => {
    res.writeHead(303, {Location: '/?gsc=connected'}); res.end();
  });
  const path = CALLBACK + '?state=synthetic%2Bfixture&code=sample%2Fvalue%3D%3D';
  const result = await probe(web, path, 'GET', {
    Host: '127.0.0.1:11111', Cookie: 'JSESSIONID=synthetic-session-only',
    Forwarded: 'for=fixture', 'X-Forwarded-Host': 'ignored.example.invalid',
    Referer: 'https://fixture.invalid/?state=not-for-upstream', Authorization: 'Bearer synthetic-not-forwarded',
  });
  protectedResult(result, 303);
  assert.equal(result.headers.location, '/?gsc=connected');
  assert.deepEqual(targets, [{host: '127.0.0.1', port: 8080, path}]);
  assert.equal(seen.length, 1);
  assert.equal(seen[0].method, 'GET');
  assert.equal(seen[0].path, path);
  assert.equal(seen[0].headers.host, '127.0.0.1:11111');
  assert.equal(seen[0].headers.cookie, 'JSESSIONID=synthetic-session-only');
  for (const header of ['forwarded', 'x-forwarded-host', 'referer', 'authorization']) {
    assert.equal(seen[0].headers[header], undefined);
  }
});
test('default-off API refusal is not SPA success, and no upstream error body is surfaced', async t => {
  const {seen, web} = await fixture(t, (_, res) => {
    res.statusCode = 403;
    res.end('synthetic upstream failure detail');
  });
  protectedResult(await probe(web, CALLBACK), 403);
  protectedResult(await probe(web, CALLBACK + '?state=fixture-only&code=synthetic'), 403);
  assert.equal(seen.length, 2);
});
test('sibling, wrong host, non-GET and oversized callback are not dialed', async t => {
  const {seen, web} = await fixture(t, (_, res) => { res.end(); });
  const sibling = await probe(web, CALLBACK + '-extra');
  assert.equal(sibling.status, 404);
  assert.equal(sibling.body, 'not callback');
  protectedResult(await probe(web, CALLBACK, 'GET', {Host: 'not-loopback.example.invalid:5173'}), 403);
  protectedResult(await probe(web, CALLBACK, 'POST'), 405);
  protectedResult(await probe(web, CALLBACK + '?state=' + 'x'.repeat(8193)), 400);
  assert.equal(seen.length, 0);
});
test('unexpected redirect and upstream reset fail closed without query or response detail', async t => {
  const {seen, web} = await fixture(t, (req, res) => {
    if (req.url.endsWith('fixture-reset')) { req.socket.destroy(); return; }
    res.writeHead(303, {Location: '/?gsc=unexpected&code=synthetic-secret'}); res.end();
  });
  const bad = await probe(web, CALLBACK + '?code=fixture-redirect');
  protectedResult(bad, 502);
  assert.equal(bad.headers.location, undefined);
  protectedResult(await probe(web, CALLBACK + '?code=fixture-reset'), 502);
  assert.equal(seen.length, 2);
});
test('Vite dev and preview hooks register the dedicated middleware', () => {
  const plugin = gscCallbackProxy();
  const installed = [];
  const server = {middlewares: {use: middleware => installed.push(middleware)}};
  plugin.configureServer(server);
  plugin.configurePreviewServer(server);
  assert.equal(installed.length, 2);
  assert.ok(installed.every(middleware => typeof middleware === 'function'));
});
