import {afterEach,describe,expect,it,vi} from 'vitest';
import {canonicalScopeUrl,createClaim,createScope,getReadiness,listClaims,loadSetup,parseClaim,parseReadiness,parseScope,revokeClaim,type DomainClaim,type Readiness,type ScopeVersion} from './setup';
const w='10000000-0000-0000-0000-000000000001',p='20000000-0000-0000-0000-000000000001',c='30000000-0000-0000-0000-000000000001',s='40000000-0000-0000-0000-000000000001',proof='50000000-0000-0000-0000-000000000001';
const claim:DomainClaim={claimId:c,host:'example.com',method:'DNS_TXT',challengeName:'_adops-verify.example.com',challengeValue:'A'.repeat(43),createdAt:'2026-12-23T12:00:00Z',expiresAt:'2026-12-24T12:00:00Z',status:'PENDING',proofId:null,productionEligible:false};
const scope:ScopeVersion={scopeVersionId:s,version:1,canonicalPolicyRevision:'scope-url-v1',scopeSha256:'a'.repeat(64),quotaPolicyRevision:'s2a-fixed-v1',limits:{maxRequests:10,maxDnsQueries:10,maxBodyBytes:1048576,maxHeaderBytes:32768,maxRedirects:3,maxConcurrency:1,totalTimeoutMs:30000},targets:[{url:'https://example.com/',claimId:c,proofId:null}],createdAt:'2026-12-23T12:10:00Z',productionEligible:false};
const baseline=['LIVE_MODE_UNAVAILABLE','PRODUCTION_OWNERSHIP_UNAVAILABLE'];
const readiness:Readiness={eligible:false,proofMode:'UNVERIFIED',scopeVersionId:s,quotaPolicyRevision:'s2a-fixed-v1',blockers:[...baseline,'OWNERSHIP_UNVERIFIED']};
const json=(data:unknown,status=200)=>new Response(JSON.stringify(data),{status,headers:{'content-type':'application/json'}});
const csrf={headerName:'X-CSRF-TOKEN',parameterName:'_csrf',token:'test'};
const signal=new AbortController().signal;
afterEach(()=>vi.unstubAllGlobals());
describe('S2a setup contract',()=>{
 it('owner challenge remains syntactic PENDING, fixture is never production proof',()=>{
  expect(parseClaim(claim)).toEqual(claim);
  expect(parseClaim({...claim,status:'VERIFIED_FIXTURE',proofId:proof}).productionEligible).toBe(false);
  for(const malformed of [{...claim,productionEligible:true},{...claim,status:'VERIFIED'},{...claim,status:'VERIFIED_FIXTURE'},{...claim,status:'REVOKED',proofId:proof},{...claim,challengeValue:'wrong'},{...claim,challengeName:'wrong.example.com'}])expect(()=>parseClaim(malformed)).toThrow()
 });
 it('requires immutable scope policy, exact limits, no query or fragment and production false',()=>{
  expect(parseScope(scope)).toEqual(scope);expect(canonicalScopeUrl('HTTPS://EXAMPLE.COM:443')).toEqual({url:'https://example.com/',host:'example.com'});expect(canonicalScopeUrl('http://EXAMPLE.COM:80/A')).toEqual({url:'http://example.com/A',host:'example.com'});for(const malformed of ['https://example.com:444/','https://example.com/%2e','https://example.com/a/../b','https://example.com//a','https://example.com./','https://example.invalid/'])expect(()=>canonicalScopeUrl(malformed)).toThrow();
  for(const url of ['https://example.com/?x=1','https://example.com/#hash','http://user:pass@example.com/','ftp://example.com/'])expect(()=>parseScope({...scope,targets:[{...scope.targets[0],url}]})).toThrow();
  expect(()=>parseScope({...scope,productionEligible:true})).toThrow();expect(()=>parseScope({...scope,limits:{...scope.limits,maxRequests:99}})).toThrow();
  expect(()=>parseScope({...scope,targets:[scope.targets[0],scope.targets[0]]})).toThrow();
 });
 it('needs both immutable blockers and rejects production eligible or stale metadata',()=>{
  expect(parseReadiness(readiness)).toEqual(readiness);
  expect(parseReadiness({...readiness,scopeVersionId:null,quotaPolicyRevision:null,blockers:[...baseline,'SCOPE_SETUP_DISABLED','SCOPE_VERSION_MISSING']})).toMatchObject({eligible:false});
  expect(()=>parseReadiness({...readiness,eligible:true})).toThrow();expect(()=>parseReadiness({...readiness,blockers:['LIVE_MODE_UNAVAILABLE']})).toThrow();
  expect(()=>parseReadiness({...readiness,proofMode:'FIXTURE_ONLY',scopeVersionId:null,quotaPolicyRevision:null})).toThrow();
  expect(parseReadiness({...readiness,proofMode:'FIXTURE_ONLY',blockers:[...baseline,'FIXTURE_PROOF_ONLY']}).eligible).toBe(false);
 });
 it('uses only same-origin scoped API, CSRF, explicit claim/scope mutations; no DNS client',async()=>{
  const f=vi.fn().mockResolvedValueOnce(json(csrf)).mockResolvedValueOnce(json(claim,201)).mockResolvedValueOnce(json(csrf)).mockResolvedValueOnce(json(scope,201)).mockResolvedValueOnce(json(csrf)).mockResolvedValueOnce(json({...claim,status:'REVOKED'}));
  vi.stubGlobal('fetch',f);
  expect(await createClaim(w,p,'example.com',signal)).toEqual(claim);
  expect(await createScope(w,p,[{url:'https://example.com/',claimId:c}],signal)).toEqual(scope);
  expect((await revokeClaim(w,p,c,signal)).status).toBe('REVOKED');
  expect(f.mock.calls.map(args=>args[0])).toEqual(['/api/v1/csrf','/api/v1/projects/'+p+'/domain-claims','/api/v1/csrf','/api/v1/projects/'+p+'/scope-versions','/api/v1/csrf','/api/v1/projects/'+p+'/domain-claims/'+c+'/revoke']);
  for(const idx of [1,3,5]){const headers=new Headers((f.mock.calls[idx]?.[1] as RequestInit).headers);expect(headers.get('X-Workspace-Id')).toBe(w);expect(headers.get('X-CSRF-TOKEN')).toBe('test')}
  expect(JSON.parse((f.mock.calls[1]?.[1] as RequestInit).body as string)).toEqual({host:'example.com'});
  expect(JSON.parse((f.mock.calls[3]?.[1] as RequestInit).body as string)).toEqual({targets:[{url:'https://example.com/',claimId:c}]});
 });
 it('rejects altered exact scope URL/claim pairing even when claim count is unchanged',async()=>{
 const f=vi.fn().mockResolvedValueOnce(json(csrf)).mockResolvedValueOnce(json({...scope,targets:[{...scope.targets[0],url:'https://example.com/different'}]},201)).mockResolvedValueOnce(json(csrf)).mockResolvedValueOnce(json(scope,201));vi.stubGlobal('fetch',f);
 await expect(createScope(w,p,[{url:'https://example.com/',claimId:c}],signal)).rejects.toThrow();expect(await createScope(w,p,[{url:'HTTPS://EXAMPLE.COM:443',claimId:c}],signal)).toEqual(scope);
 });
 it('scope read misses or denied HTTP do not create fake ready state; empty disabled catalog remains honest',async()=>{
  const disabled={...readiness,scopeVersionId:null,quotaPolicyRevision:null,blockers:[...baseline,'SCOPE_SETUP_DISABLED','SCOPE_VERSION_MISSING']};
  const f=vi.fn().mockResolvedValueOnce(json({items:[],total:0})).mockResolvedValueOnce(json({items:[],total:0})).mockResolvedValueOnce(json(disabled)).mockResolvedValueOnce(json({code:'NOT_FOUND'},404)).mockResolvedValueOnce(json({items:[claim],total:2}));vi.stubGlobal('fetch',f);
  expect(await loadSetup(w,p,signal)).toMatchObject({claims:{items:[],total:0},scopes:{items:[],total:0},readiness:disabled});
  await expect(getReadiness(w,p,signal)).rejects.toMatchObject({status:404});await expect(listClaims(w,p,signal)).rejects.toThrow();
 });
 it('rejects cross-host references and fixture proofs that do not match an active claim',async()=>{
 const foreign={...claim,host:'example.org',challengeName:'_adops-verify.example.org'};const fixtureScope={...scope,targets:[{...scope.targets[0]!,proofId:proof}]};const fixtureReady={...readiness,proofMode:'FIXTURE_ONLY',blockers:[...baseline,'FIXTURE_PROOF_ONLY']};
 const f=vi.fn();for(let i=0;i<3;i++){f.mockResolvedValueOnce(json({items:[foreign],total:1})).mockResolvedValueOnce(json({items:[scope],total:1})).mockResolvedValueOnce(json(readiness))}for(let i=0;i<3;i++){f.mockResolvedValueOnce(json({items:[claim],total:1})).mockResolvedValueOnce(json({items:[fixtureScope],total:1})).mockResolvedValueOnce(json(fixtureReady))}vi.stubGlobal('fetch',f);
 await expect(loadSetup(w,p,signal)).rejects.toThrow();await expect(loadSetup(w,p,signal)).rejects.toThrow();
 });
 it('refetches if scope list and latest readiness race',async()=>{
  const f=vi.fn().mockResolvedValueOnce(json({items:[claim],total:1})).mockResolvedValueOnce(json({items:[],total:0})).mockResolvedValueOnce(json(readiness)).mockResolvedValueOnce(json({items:[claim],total:1})).mockResolvedValueOnce(json({items:[scope],total:1})).mockResolvedValueOnce(json(readiness));vi.stubGlobal('fetch',f);
  expect((await loadSetup(w,p,signal)).scopes.items).toEqual([scope]);expect(f).toHaveBeenCalledTimes(6)
 })
});

