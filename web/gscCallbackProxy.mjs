import {request} from 'node:http';

const CALLBACK = '/oauth/gsc/callback';
const SAFE_MARKERS = new Set(['/?gsc=connected', '/?gsc=denied', '/?gsc=failed']);
const REQUEST_HEADERS = ['host', 'cookie'];

// Vite's normal proxy logs the raw request URL on upstream error and in debug mode.
// Handle only this callback before that proxy or the SPA fallback. Never log query,
// session, upstream errors or body. The API remains responsible for authorization.
export function createGscCallbackMiddleware(requestUpstream = request) {
  return (req, res, next) => {
    const path = req.url ?? '';
    if (path !== CALLBACK && !path.startsWith(CALLBACK + '?')) return next();
    const finish = (status, location, cookies) => {
      if (res.destroyed || res.writableEnded || res.headersSent) return;
      res.setHeader('Cache-Control', 'no-store');
      res.setHeader('Referrer-Policy', 'no-referrer');
      if (location) res.setHeader('Location', location);
      if (cookies) res.setHeader('Set-Cookie', cookies);
      res.statusCode = status;
      res.end();
    };
    // This plugin runs before Vite's normal host check. Permit only the literal
    // loopback public origin shape already required by the fixture gate.
    const host = /^127\.0\.0\.1:([1-9][0-9]{0,4})$/.exec(req.headers.host ?? '');
    const peer = req.socket.remoteAddress;
    if (!host || Number(host[1]) < 1024 || Number(host[1]) > 65535 ||
        (peer !== '127.0.0.1' && peer !== '::ffff:127.0.0.1')) return finish(403);
    if (req.method !== 'GET') return finish(405);
    if (path.length > CALLBACK.length + 1 + 8192 || req.headers['transfer-encoding'] !== undefined ||
        (req.headers['content-length'] !== undefined && req.headers['content-length'] !== '0')) return finish(400);
    const headers = {};
    for (const name of REQUEST_HEADERS) {
      if (req.headers[name] !== undefined) headers[name] = req.headers[name];
    }
    try {
      // Fixed literal loopback target, no request body, redirect following or retry.
      const outbound = requestUpstream({
        hostname: '127.0.0.1', port: 8080, method: 'GET', path,
        headers, agent: false, timeout: 30000,
      }, incoming => {
        incoming.on('error', () => finish(502));
        incoming.resume(); // No upstream error body is exposed.
        const status = incoming.statusCode;
        const location = incoming.headers.location;
        if (status === 303 && SAFE_MARKERS.has(location)) {
          finish(status, location, incoming.headers['set-cookie']);
        } else if (status === 302 && location === '/login') {
          // A dev API may require login; never follow its redirect on the proxy.
          finish(status, location, incoming.headers['set-cookie']);
        } else if (status >= 400 && status <= 599) {
          finish(status, undefined, incoming.headers['set-cookie']);
        } else {
          finish(502);
        }
      });
      outbound.once('error', () => finish(502));
      outbound.once('timeout', () => outbound.destroy(new Error('Callback upstream timeout')));
      res.once('close', () => { if (!res.writableFinished) outbound.destroy(); });
      outbound.end();
    } catch {
      finish(502);
    }
  };
}

export function gscCallbackProxy() {
  const install = server => { server.middlewares.use(createGscCallbackMiddleware()); };
  return {
    name: 'adops-gsc-callback-proxy',
    configureServer: install,
    configurePreviewServer: install,
  };
}
