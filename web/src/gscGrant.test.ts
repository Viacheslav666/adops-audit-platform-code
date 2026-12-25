import {afterEach,describe,it,expect,vi} from 'vitest';
import {authorizationFields,callbackNotice,canAuthorize,canDisconnect,disconnect,getConnection,parseConnection,prepareAuthorization} from './gscGrant';
const id='11111111-1111-4111-8111-111111111111',hash='a'.repeat(64),actor='oidc:'+hash;
const disabled={available:false,configVersionId:null,scopeVersionId:null,propertyType:null,propertySha256:null,bindingRevision:null,grantId:null,grantStatus:'NOT_CONNECTED',permissionLevel:null,verifiedAt:null,expiresAt:null,blockers:['GSC_OAUTH_FIXTURE_DISABLED'],sourceTrust:'FIXTURE_ONLY',productionEligible:false};
const available={...disabled,available:true,configVersionId:id,scopeVersionId:id,propertyType:'DOMAIN',propertySha256:hash,bindingRevision:hash,blockers:[]};
const active={...available,grantId:id,grantStatus:'ACTIVE',permissionLevel:'SITE_OWNER',verifiedAt:'2026-12-01T00:00:00Z',expiresAt:'2026-12-31T00:00:00Z'};
const response=(body:unknown)=>new Response(JSON.stringify(body),{headers:{'content-type':'application/json'}});
afterEach(()=>vi.unstubAllGlobals());
describe('masked fixture grant, no live authorization',()=>{
 it('default off, stale binding, active and history exact',()=>{
  expect(parseConnection(disabled)).toEqual(disabled);expect(parseConnection(available)).toEqual(available);
  expect(parseConnection(active)).toEqual(active);
  for(const grantStatus of ['EXPIRED','REVOKED','REAUTH_REQUIRED','BLOCKED_STALE'])expect(parseConnection({...active,available:false,bindingRevision:null,grantStatus,blockers:['GSC_OAUTH_FIXTURE_BINDING_STALE']}).grantStatus).toBe(grantStatus);
 });
 it('fails closed extra secret, real trust, false status or partial descriptor',()=>{
  for(const bad of [{...disabled,productionEligible:true},{...available,sourceTrust:'GOOGLE'},{...available,refreshToken:'secret'},{...available,bindingRevision:null},{...disabled,configVersionId:id},{...disabled,blockers:[]},{...active,grantId:null},{...active,expiresAt:active.verifiedAt},{...active,available:false,bindingRevision:null,blockers:['GSC_OAUTH_FIXTURE_DISABLED']}])expect(()=>parseConnection(bad)).toThrow()
 });
 it('owner + signed fixture identity + current config + deliberate consent; exact native local form only',()=>{
  const c=parseConnection(available);expect(canAuthorize(c,true,actor,id)).toBe(true);
  for(const [owner,a,cfg,confirm] of [[false,actor,id,true],[true,'dev',id,true],[true,actor,'stale',true],[true,actor,id,false]] as const)expect(()=>authorizationFields(id,id,c,owner,a,cfg,confirm,'csrf')).toThrow();
  expect(authorizationFields(id,id,c,true,actor,id,true,'csrf')).toEqual({action:'/api/v1/projects/'+id+'/gsc-grants/authorize',fields:{workspaceId:id,configVersionId:id,scopeVersionId:id,propertySha256:hash,bindingRevision:hash,confirmReadOnlyGrant:'true',_csrf:'csrf'}});
  expect(canAuthorize(parseConnection(active),true,actor,id)).toBe(false);expect(canAuthorize(parseConnection(disabled),true,actor,id)).toBe(false)
 });
 it('masked GET and CSRF preparation only; no fetch to authorize route',async()=>{
  const f=vi.fn().mockResolvedValueOnce(response(available)).mockResolvedValueOnce(response({parameterName:'_csrf',token:'csrf'}));vi.stubGlobal('fetch',f);
  const c=await getConnection(id,id,new AbortController().signal);const native=await prepareAuthorization(id,id,c,true,actor,id,true,new AbortController().signal);
  expect(native.action).toContain('/gsc-grants/authorize');expect(f.mock.calls.map(x=>x[0])).toEqual(['/api/v1/projects/'+id+'/gsc-connection','/api/v1/csrf']);expect(f.mock.calls.every(x=>x[1].credentials==='same-origin'&&x[1].redirect==='error')).toBe(true)
 });
 it('local disconnect explicit only, stale owner permitted, no remote revoke',async()=>{
  const c=parseConnection({...active,available:false,bindingRevision:null,grantStatus:'BLOCKED_STALE',blockers:['GSC_OAUTH_FIXTURE_BINDING_STALE']});
  expect(canDisconnect(c,true,actor)).toBe(true);expect(canDisconnect(c,false,actor)).toBe(false);
  const f=vi.fn().mockResolvedValueOnce(response({headerName:'X-CSRF-TOKEN',parameterName:'_csrf',token:'csrf'})).mockResolvedValueOnce(response({...c,grantStatus:'REVOKED'}));vi.stubGlobal('fetch',f);
  await expect(disconnect(id,id,c,true,actor,false,new AbortController().signal)).rejects.toThrow();expect(f).not.toHaveBeenCalled();
  expect((await disconnect(id,id,c,true,actor,true,new AbortController().signal)).grantStatus).toBe('REVOKED');expect(f.mock.calls[1]![0]).toBe('/api/v1/projects/'+id+'/gsc-grants/'+id+'/disconnect');expect(JSON.parse(f.mock.calls[1]![1].body)).toEqual({confirmLocalDisconnect:true})
 });
 it('latest revoked grant still permits explicit idempotent local disconnect; no auto mutation',async()=>{
  const c=parseConnection({...active,grantStatus:'REVOKED'});
  expect(canDisconnect(c,true,actor)).toBe(true);expect(canDisconnect(c,false,actor)).toBe(false);expect(canDisconnect(c,true,'dev')).toBe(false);
  const f=vi.fn().mockResolvedValueOnce(response({headerName:'X-CSRF-TOKEN',parameterName:'_csrf',token:'csrf'})).mockResolvedValueOnce(response(c));vi.stubGlobal('fetch',f);
  await expect(disconnect(id,id,c,true,actor,false,new AbortController().signal)).rejects.toThrow();expect(f).not.toHaveBeenCalled();
  expect(await disconnect(id,id,c,true,actor,true,new AbortController().signal)).toEqual(c);expect(f.mock.calls.map(x=>x[0])).toEqual(['/api/v1/csrf','/api/v1/projects/'+id+'/gsc-grants/'+id+'/disconnect']);
 });
 it('callback marker inert, no raw state/code or auto grant',()=>{
  expect(callbackNotice('?gsc=connected')).toContain('Проверьте');expect(callbackNotice('?gsc=failed')).not.toBeNull();expect(callbackNotice('?gsc=denied')).not.toBeNull();expect(callbackNotice('?gsc=connected&code=secret')).toBeNull();expect(callbackNotice('?gsc=connected&gsc=failed')).toBeNull();expect(callbackNotice('?gsc=https://google.example')).toBeNull()
 });
});
