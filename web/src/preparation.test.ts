import {afterEach,describe,expect,it,vi} from 'vitest';
import {createDraft,listAttempts,listDrafts,parseAttempt,parseDraft,revokeDraft,type Draft,type VerificationAttempt} from './preparation';
import {initialConfig,type Project} from './s1';
import type {DomainClaim,ScopeVersion} from './setup';
const w='10000000-0000-0000-0000-000000000001',p='20000000-0000-0000-0000-000000000001',c='30000000-0000-0000-0000-000000000001',s='40000000-0000-0000-0000-000000000001',a='50000000-0000-0000-0000-000000000001',d='60000000-0000-0000-0000-000000000001',cv='70000000-0000-0000-0000-000000000001';
const claim:DomainClaim={claimId:c,host:'example.com',method:'DNS_TXT',challengeName:'_adops-verify.example.com',challengeValue:'A'.repeat(43),createdAt:'2026-12-23T12:00:00Z',expiresAt:'2026-12-24T12:00:00Z',status:'PENDING',proofId:null,productionEligible:false};
const project:Project={id:p,workspaceId:w,name:'Synthetic',createdAt:'2026-12-23T12:00:00Z',configVersionId:cv,configVersion:1,config:{...initialConfig,siteUrl:'https://example.com/'}};
const scope:ScopeVersion={scopeVersionId:s,version:1,canonicalPolicyRevision:'scope-url-v1',scopeSha256:'a'.repeat(64),quotaPolicyRevision:'s2a-fixed-v1',limits:{maxRequests:10,maxDnsQueries:10,maxBodyBytes:1048576,maxHeaderBytes:32768,maxRedirects:3,maxConcurrency:1,totalTimeoutMs:30000},targets:[{url:'https://example.com/',claimId:c,proofId:null}],createdAt:'2026-12-23T12:10:00Z',productionEligible:false};
const attempt:VerificationAttempt={attemptId:a,claimId:c,source:'FIXTURE_ONLY',question:claim.challengeName+'.',requestedAt:'2026-12-23T12:30:00Z',deadlineAt:'2026-12-23T12:30:30Z',status:'COMPLETED',decision:'MATCHED_FIXTURE',observedAt:'2026-12-23T12:30:02Z',responseSha256:'b'.repeat(64),productionEligible:false};
const ids=['M-01','M-03','M-28'];
const draft:Draft={draftId:d,scopeVersionId:s,scopeSha256:scope.scopeSha256,configVersionId:cv,catalogVersionId:'2026-12-23-v1',ruleIds:['M-01','M-03'],mode:'PREPARATION_ONLY',status:'PREPARED',draftSha256:'c'.repeat(64),createdAt:'2026-12-23T12:45:00Z',expiresAt:'2026-12-24T12:45:00Z',limits:scope.limits,estimatedMaxCost:0,currency:'USD',productionEligible:false};
const json=(data:unknown,status=200)=>new Response(JSON.stringify(data),{status,headers:{'content-type':'application/json'}});
const csrf={headerName:'X-CSRF-TOKEN',parameterName:'_csrf',token:'test'};
const signal=new AbortController().signal;
afterEach(()=>vi.unstubAllGlobals());
describe('S2c offline preparation contract',()=>{
 it('permits only bound, timed metadata recording; fixture never becomes production proof',()=>{
  expect(parseAttempt(attempt,claim)).toEqual(attempt);
  expect(parseAttempt({...attempt,source:'CONTROLLED_DNS_TXT',decision:'MATCHED_CONTROLLED'},claim).productionEligible).toBe(false);
  expect(parseAttempt({...attempt,status:'PENDING',decision:null,observedAt:null,responseSha256:null},claim).status).toBe('PENDING');
  expect(parseAttempt({...attempt,decision:'TRANSIENT',observedAt:null,responseSha256:null},claim).decision).toBe('TRANSIENT');
  for(const bad of [{...attempt,productionEligible:true},{...attempt,question:claim.challengeName},{...attempt,claimId:p},{...attempt,source:'LIVE'},{...attempt,decision:'MATCHED_CONTROLLED'},{...attempt,observedAt:null},{...attempt,responseSha256:null},{...attempt,observedAt:'2026-12-23T12:31:00Z'},{...attempt,deadlineAt:'2026-12-23T12:31:00Z'},{...attempt,status:'PENDING'},{...attempt,decision:'REVOKED'}])expect(()=>parseAttempt(bad,claim)).toThrow()
 });
 it('pins historical scope/hash, catalogue, exact known rule IDs, zero cost, mode and fixed 24h/limits',()=>{
  expect(parseDraft(draft,ids,[scope])).toEqual(draft);
  for(const bad of [{...draft,productionEligible:true},{...draft,mode:'LIVE'},{...draft,estimatedMaxCost:1},{...draft,status:'RUNNING'},{...draft,scopeSha256:'b'.repeat(64)},{...draft,scopeVersionId:p},{...draft,catalogVersionId:'other'},{...draft,ruleIds:['M-99']},{...draft,ruleIds:['M-01','M-01']},{...draft,expiresAt:'2026-12-25T12:45:00Z'},{...draft,limits:{...draft.limits,maxRequests:99}}])expect(()=>parseDraft(bad,ids,[scope])).toThrow()
 });
 it('uses only scoped local GET metadata and explicit CSRF create/revoke, no verify or real launch',async()=>{
  const f=vi.fn().mockResolvedValueOnce(json({items:[attempt],total:1})).mockResolvedValueOnce(json({items:[],total:0})).mockResolvedValueOnce(json(csrf)).mockResolvedValueOnce(json(draft,201)).mockResolvedValueOnce(json(csrf)).mockResolvedValueOnce(json({...draft,status:'REVOKED'}));vi.stubGlobal('fetch',f);
  expect((await listAttempts(w,p,claim,signal)).items).toEqual([attempt]);expect((await listDrafts(w,p,ids,[scope],signal)).items).toEqual([]);
  expect(await createDraft(w,project,scope,['M-03','M-01'],ids,signal)).toEqual(draft);expect((await revokeDraft(w,p,draft,ids,[scope],signal)).status).toBe('REVOKED');
  expect(f.mock.calls.map(x=>x[0])).toEqual(['/api/v1/projects/'+p+'/domain-claims/'+c+'/verification-attempts','/api/v1/projects/'+p+'/audit-drafts','/api/v1/csrf','/api/v1/projects/'+p+'/audit-drafts','/api/v1/csrf','/api/v1/projects/'+p+'/audit-drafts/'+d+'/revoke']);
  for(const i of [0,1,3,5])expect(new Headers((f.mock.calls[i]?.[1] as RequestInit).headers).get('X-Workspace-Id')).toBe(w);
  expect(JSON.parse((f.mock.calls[3]?.[1] as RequestInit).body as string)).toEqual({scopeVersionId:s,configVersionId:cv,ruleIds:['M-03','M-01']});
  expect(new Headers((f.mock.calls[3]?.[1] as RequestInit).headers).get('X-CSRF-TOKEN')).toBe('test')
 });
 it('rejects altered create or revoke immutable binding; never accepts a live grant',async()=>{
  const f=vi.fn().mockResolvedValueOnce(json(csrf)).mockResolvedValueOnce(json({...draft,configVersionId:p},201)).mockResolvedValueOnce(json(csrf)).mockResolvedValueOnce(json({...draft,ruleIds:['M-01','M-28']},201)).mockResolvedValueOnce(json(csrf)).mockResolvedValueOnce(json({...draft,status:'REVOKED',draftSha256:'d'.repeat(64)}));vi.stubGlobal('fetch',f);
  await expect(createDraft(w,project,scope,['M-01','M-03'],ids,signal)).rejects.toThrow();
  await expect(createDraft(w,project,scope,['M-01','M-03'],ids,signal)).rejects.toThrow();
  await expect(revokeDraft(w,p,draft,ids,[scope],signal)).rejects.toThrow()
 });
 it('does not silently hide lists with inconsistent counts or cross-project HTTP failure',async()=>{
  const f=vi.fn().mockResolvedValueOnce(json({items:[attempt],total:2})).mockResolvedValueOnce(json({items:[draft,draft],total:2})).mockResolvedValueOnce(json({code:'NOT_FOUND'},404));vi.stubGlobal('fetch',f);
  await expect(listAttempts(w,p,claim,signal)).rejects.toThrow();
  await expect(listDrafts(w,p,ids,[scope],signal)).rejects.toThrow();
  await expect(listDrafts(w,p,ids,[scope],signal)).rejects.toMatchObject({status:404})
 })
});

