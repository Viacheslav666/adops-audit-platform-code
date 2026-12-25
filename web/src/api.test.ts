import {afterEach,describe,expect,it,vi} from 'vitest';import {ApiError,errorMessage,fetchJson,loadData} from './api';import {catalogFixture} from './test-fixture';
afterEach(()=>vi.unstubAllGlobals());const json=(data:unknown,status=200)=>new Response(JSON.stringify(data),{status,headers:{'content-type':'application/json'}});
describe('read-only API',()=>{it('loads session then catalog on same origin',async()=>{const f=vi.fn().mockResolvedValueOnce(json({username:'a',roles:['VIEWER']})).mockResolvedValueOnce(json(catalogFixture));vi.stubGlobal('fetch',f);const signal=new AbortController().signal;expect((await loadData(signal)).catalog.rules).toEqual(catalogFixture.rules);expect(f.mock.calls.map(c=>c[0])).toEqual(['/api/v1/me','/api/v1/catalog/versions/current/rules']);expect(f.mock.calls[0]?.[1]).toMatchObject({credentials:'same-origin',cache:'no-store',signal})});it.each([401,403,503])('retains HTTP %s and does not request another endpoint',async status=>{const f=vi.fn().mockResolvedValue(json({},status));vi.stubGlobal('fetch',f);await expect(loadData(new AbortController().signal)).rejects.toMatchObject({status});expect(f).toHaveBeenCalledTimes(1);expect(errorMessage(new ApiError(status))).not.toContain('Некорректный')});it('rejects an HTML login redirect',async()=>{vi.stubGlobal('fetch',vi.fn().mockResolvedValue(new Response('<html></html>',{headers:{'content-type':'text/html'}})));await expect(fetchJson('/api/v1/me',new AbortController().signal)).rejects.toThrow('не JSON')})});

describe('protected POST',()=>{
 it('retrieves CSRF and sends session-bound JSON and idempotency key exactly once',async()=>{
  const f=vi.fn().mockResolvedValueOnce(json({headerName:'X-CSRF-TOKEN',parameterName:'_csrf',token:'test-csrf'})).mockResolvedValueOnce(json({id:'answer'}));
  vi.stubGlobal('fetch',f);
  const {postJson}=await import('./api');const signal=new AbortController().signal;
  expect(await postJson('/api/v1/example',{name:'test'},signal,'test-key-00000001')).toEqual({id:'answer'});
  expect(f.mock.calls.map(c=>c[0])).toEqual(['/api/v1/csrf','/api/v1/example']);
  const opts=f.mock.calls[1]?.[1] as RequestInit;
  expect(opts).toMatchObject({method:'POST',credentials:'same-origin',signal,body:'{"name":"test"}'});
  expect(new Headers(opts.headers).get('X-CSRF-TOKEN')).toBe('test-csrf');
  expect(new Headers(opts.headers).get('Idempotency-Key')).toBe('test-key-00000001');
 });
 it('never retries a conflict or skips CSRF',async()=>{
  const f=vi.fn().mockResolvedValueOnce(json({headerName:'X-CSRF-TOKEN',parameterName:'_csrf',token:'test'})).mockResolvedValueOnce(json({code:'STALE_PLAN'},409));
  vi.stubGlobal('fetch',f);const {postJson}=await import('./api');
  await expect(postJson('/api/v1/example',{},new AbortController().signal)).rejects.toMatchObject({status:409,problemCode:'STALE_PLAN'});
  expect(f).toHaveBeenCalledTimes(2);
 });
 it('rejects suspicious header names and external destinations before mutation',async()=>{
  const f=vi.fn().mockResolvedValue(json({headerName:'Authorization',parameterName:'_csrf',token:'test'}));vi.stubGlobal('fetch',f);
  const {postJson}=await import('./api');const signal=new AbortController().signal;
  await expect(postJson('https://example.test/api/v1/example',{},signal)).rejects.toThrow();
  expect(f).not.toHaveBeenCalled();
  await expect(postJson('/api/v1/example',{},signal)).rejects.toThrow('CSRF');
  expect(f).toHaveBeenCalledTimes(1);
 });
});
