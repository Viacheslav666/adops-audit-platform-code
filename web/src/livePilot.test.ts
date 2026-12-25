import {afterEach,describe,expect,it,vi} from 'vitest';
import {approveConsent,clearVerificationOnDenied,consistentLiveEvidence,consistentLiveRun,createPreview,createPreviewV2,getCapability,getControlledProof,getVerificationKey,launchLive,listConsents,loadLiveRun,matchesPendingRun,parseCapability,parseLiveEvidence,parseLiveRule,parseLiveRun,parsePreview,parsePreviewV2,parseProof,parseUnknownConsent,pilotLimits,readPendingLaunch,readSavedConsent,recoverConsent,saveConsent,savePendingLaunch,verificationResolved,verifyControlled,type Capability,type Consent,type LiveEvidence,type LiveRule,type LiveRun,type Preview,type PreviewV2} from './livePilot';
import {compilePolicies,type PolicyInput,v2RuleIds} from './livePolicy';
import type {DomainClaim,ScopeVersion} from './setup';
import type {Draft,VerificationAttempt} from './preparation';
const w='10000000-0000-0000-0000-000000000001',p='20000000-0000-0000-0000-000000000001',c='30000000-0000-0000-0000-000000000001',s='40000000-0000-0000-0000-000000000001',a='50000000-0000-0000-0000-000000000001',d='60000000-0000-0000-0000-000000000001',cv='70000000-0000-0000-0000-000000000001',pv='80000000-0000-0000-0000-000000000001',co='90000000-0000-0000-0000-000000000001',r='a0000000-0000-0000-0000-000000000001',e='b0000000-0000-0000-0000-000000000001';
const url='https://example.com/known-missing',known=['M-08','M-03','M-01'];
const claim:DomainClaim={claimId:c,host:'example.com',method:'DNS_TXT',challengeName:'_adops-verify.example.com',challengeValue:'A'.repeat(43),createdAt:'2026-12-23T12:00:00Z',expiresAt:'2026-12-24T12:00:00Z',status:'PENDING',proofId:null,productionEligible:false};
const scope:ScopeVersion={scopeVersionId:s,version:1,canonicalPolicyRevision:'scope-url-v1',scopeSha256:'a'.repeat(64),quotaPolicyRevision:'s2a-fixed-v1',limits:{maxRequests:10,maxDnsQueries:10,maxBodyBytes:1048576,maxHeaderBytes:32768,maxRedirects:3,maxConcurrency:1,totalTimeoutMs:30000},targets:[{url,claimId:c,proofId:null}],createdAt:'2026-12-23T12:10:00Z',productionEligible:false};
const draft:Draft={draftId:d,scopeVersionId:s,scopeSha256:scope.scopeSha256,configVersionId:cv,catalogVersionId:'2026-12-23-v1',ruleIds:['M-03','M-08'],mode:'PREPARATION_ONLY',status:'PREPARED',draftSha256:'b'.repeat(64),createdAt:'2026-12-23T12:20:00Z',expiresAt:'2026-12-24T12:20:00Z',limits:scope.limits,estimatedMaxCost:0,currency:'USD',productionEligible:false};
const capability:Capability={dnsVerificationAvailable:false,liveHttpAvailable:false,blockers:['REAL_PROOF_DISABLED','LIVE_HTTP_DISABLED'],supportedRuleIds:['M-08']};
const proof={attemptId:a,observedAt:'2026-12-23T12:30:02Z',validUntil:'2026-12-23T13:00:00Z',source:'CONTROLLED_DNS_TXT',receiptSha256:'c'.repeat(64),status:'VERIFIED',productionEligible:false};
const attempt:VerificationAttempt={attemptId:a,claimId:c,source:'CONTROLLED_DNS_TXT',question:claim.challengeName+'.',requestedAt:'2026-12-23T12:30:00Z',deadlineAt:'2026-12-23T12:30:30Z',status:'COMPLETED',decision:'MATCHED_CONTROLLED',observedAt:proof.observedAt,responseSha256:proof.receiptSha256,productionEligible:false};
const preview:Preview={quotaRevision:'live-http-pilot-v1',previewId:pv,previewSha256:'d'.repeat(64),draftId:d,scopeVersionId:s,scopeSha256:scope.scopeSha256,configVersionId:cv,catalogVersionId:'2026-12-23-v1',ruleIds:draft.ruleIds,supportedRuleIds:['M-08'],unsupportedRuleIds:['M-03'],targets:[url],missingUrl:url,proofs:[{claimId:c,attemptId:a,validUntil:proof.validUntil,receiptSha256:proof.receiptSha256}],limits:pilotLimits,expectedMaxRequests:1,expectedMaxDnsQueries:2,expiresAt:'2026-12-23T12:35:00Z',eligible:true,blockers:[],estimatedMaxCost:0,currency:'USD'};
const consent:Consent={consentId:co,consentSha256:'e'.repeat(64),previewId:pv,expiresAt:'2026-12-23T12:50:00Z',status:'APPROVED'};
const run:LiveRun={quotaRevision:'live-http-pilot-v1',runId:r,projectId:p,status:'COMPLETED_PARTIAL',createdAt:'2026-12-23T12:32:00Z',configVersionId:cv,catalogVersionId:'2026-12-23-v1',selected:2,executionCounts:{QUEUED:0,RUNNING:0,COMPLETED:1,ERROR:0,SKIPPED:1,CANCELLED:0},verdictCounts:{PASS:1,FAIL:0,PARTIAL:0,NO_DATA:1,NOT_APPLICABLE:0,MANUAL_REVIEW:0},executionMode:'LIVE_HTTP_ONLY',informative:1,coverage:{numerator:1,denominator:2,value:0.5},quality:1,consentId:co,previewId:pv,scopeVersionId:s,supportedRuleIds:['M-08'],unsupportedRuleIds:['M-03']};
const rule:LiveRule={ruleId:'M-08',status:'COMPLETED',verdict:'PASS',complete:true,reason:null,reasonCodes:[],evidenceIds:[e],missingSources:[]};
const skipped:LiveRule={ruleId:'M-03',status:'SKIPPED',verdict:'NO_DATA',complete:false,reason:'NOT_SUPPORTED',reasonCodes:['NOT_SUPPORTED'],evidenceIds:[],missingSources:[]};
const evidence:LiveEvidence={evidenceId:e,ruleId:'M-08',source:'HTTP',observedAt:'2026-12-23T12:32:01Z',fetchedAt:'2026-12-23T12:32:02Z',artifactSha256:'f'.repeat(64),artifactType:'JSON',artifactBytes:256,normalizerRevision:'http-live-v1'};
const json=(data:unknown,status=200)=>new Response(JSON.stringify(data),{status,headers:{'content-type':'application/json'}});
const csrf={headerName:'X-CSRF-TOKEN',parameterName:'_csrf',token:'test'};
const signal=new AbortController().signal;
function storage():Storage{const values=new Map<string,string>();return {get length(){return values.size},clear:()=>values.clear(),getItem:k=>values.get(k)??null,key:i=>[...values.keys()][i]??null,removeItem:k=>values.delete(k),setItem:(k,v)=>values.set(k,v)}}
afterEach(()=>vi.unstubAllGlobals());
describe('S2d guarded pilot frontend contract',()=>{
 it('defaults denied, keeps controlled proof distinct from live authorization',()=>{
  expect(parseCapability(capability)).toEqual(capability);expect(parseProof(null)).toBeNull();expect(parseProof(proof)?.productionEligible).toBe(false);
  expect(()=>parseCapability({...capability,liveHttpAvailable:'true'})).toThrow();expect(()=>parseCapability({...capability,supportedRuleIds:['M-01']})).toThrow();
  expect(()=>parseProof({...proof,productionEligible:true})).toThrow();expect(()=>parseProof({...proof,source:'FIXTURE_ONLY'})).toThrow()
 });
 it('pins exact missing URI, scope/config/catalog, split, proof expiration, quotas and zero cost; blocked preview has no consent handle',()=>{
  expect(parsePreview(preview,draft,scope,url,known)).toEqual(preview);
  const blocked={...preview,eligible:false,previewId:null,previewSha256:null,expiresAt:null,proofs:[],blockers:['CONTROLLED_DNS_UNAVAILABLE']};expect(parsePreview(blocked,draft,scope,url,known).eligible).toBe(false);
  for(const bad of [{...preview,missingUrl:'https://example.com/other'},{...preview,targets:['https://example.com/other']},{...preview,scopeSha256:draft.draftSha256},{...preview,configVersionId:p},{...preview,estimatedMaxCost:1},{...preview,expectedMaxRequests:2},{...preview,proofs:[]},{...preview,proofs:[{...preview.proofs[0],validUntil:'2026-12-23T12:33:00Z'}]},{...preview,supportedRuleIds:['M-03'],unsupportedRuleIds:['M-08']},{...blocked,previewId:pv}])expect(()=>parsePreview(bad,draft,scope,url,known)).toThrow()
 });
 it('accepts actual six zero-filled verdict keys; verifies evidence ownership and refuses unsupported PASS or incomplete results',()=>{
  expect(parseLiveRun(run,p,known)).toEqual(run);expect(parseLiveRule(rule)).toEqual(rule);expect(parseLiveEvidence(evidence)).toEqual(evidence);
  expect(consistentLiveRun(run,[rule,skipped])).toBe(true);expect(consistentLiveEvidence([rule,skipped],[evidence])).toBe(true);
  expect(consistentLiveRun(run,[{...rule,complete:false},skipped])).toBe(false);
  expect(consistentLiveRun(run,[{...rule,ruleId:'M-03'}, {...skipped,ruleId:'M-08'}])).toBe(false);
  expect(consistentLiveEvidence([rule,skipped],[{...evidence,ruleId:'M-03'}])).toBe(false);
  expect(()=>parseLiveRule({...rule,complete:false})).toThrow();expect(()=>parseLiveRule({...rule,evidenceIds:[]})).toThrow();
  expect(()=>parseLiveRun({...run,executionMode:'FIXTURE_ONLY'},p,known)).toThrow();expect(()=>parseLiveRun({...run,verdictCounts:{...run.verdictCounts,NOT_APPLICABLE:1}},p,known)).toThrow();
  expect(()=>parseLiveEvidence({...evidence,source:'FIXTURE_HTTP'})).toThrow();expect(()=>parseLiveEvidence({...evidence,artifactBytes:1048577})).toThrow()
 });
 it('persists same-key recovery by actor/project/claim, validates immutable consent and refuses changing pending launch',()=>{
  const st=storage();const first=getVerificationKey(st,w,p,c,'alice','verification-1234567');expect(getVerificationKey(st,w,p,c,'alice','another-verification')).toBe(first);expect(getVerificationKey(st,w,p,c,'bob','another-verification')).not.toBe(first);
  saveConsent(st,w,p,'alice',consent);expect(readSavedConsent(st,w,p,'alice')).toEqual(consent);expect(readSavedConsent(st,w,p,'bob')).toBeNull();
  const saved=savePendingLaunch(st,w,p,'alice',preview,consent,'launch-123456789012',known);expect(readPendingLaunch(st,w,p,'alice',known)).toEqual(saved);expect(matchesPendingRun(run,saved)).toBe(true);expect(matchesPendingRun({...run,scopeVersionId:p},saved)).toBe(false);expect(readPendingLaunch(st,w,p,'bob',known)).toBeNull();
  expect(savePendingLaunch(st,w,p,'alice',preview,consent,'other-launch-123456',known)).toEqual(saved);
  expect(()=>savePendingLaunch(st,w,p,'alice',preview,{...consent,consentId:a},'other-launch-123456',known)).toThrow()
 });
 it('allows only scoped same-origin requests after explicit calls, stable key, exact preview and consent body; no implicit launch',async()=>{
  const f=vi.fn().mockResolvedValueOnce(json(capability)).mockResolvedValueOnce(json(proof)).mockResolvedValueOnce(json(csrf)).mockResolvedValueOnce(json(attempt)).mockResolvedValueOnce(json(csrf)).mockResolvedValueOnce(json(preview)).mockResolvedValueOnce(json(csrf)).mockResolvedValueOnce(json(consent,201)).mockResolvedValueOnce(json(csrf)).mockResolvedValueOnce(json(run,202)).mockResolvedValueOnce(json(run)).mockResolvedValueOnce(json({items:[rule,skipped],total:2})).mockResolvedValueOnce(json({items:[evidence],total:1}));vi.stubGlobal('fetch',f);
  expect(await getCapability(w,p,signal)).toEqual(capability);expect(await getControlledProof(w,p,claim,signal)).toEqual(proof);expect(await verifyControlled(w,p,claim,'verification-1234567',signal)).toEqual(attempt);
  expect(await createPreview(w,p,draft,scope,url,known,signal)).toEqual(preview);expect(await approveConsent(w,p,preview,draft,signal)).toEqual(consent);
  expect(f.mock.calls).toHaveLength(8);
  const saved=savePendingLaunch(storage(),w,p,'alice',preview,consent,'launch-123456789012',known);
  expect(await launchLive(w,p,saved,known,signal)).toEqual(run);expect((await loadLiveRun(w,p,r,known,signal)).evidence).toEqual([evidence]);
  const path='/api/v1/projects/'+p;
  expect(f.mock.calls.map(x=>x[0])).toEqual([path+'/live-capability',path+'/domain-claims/'+c+'/controlled-proof','/api/v1/csrf',path+'/domain-claims/'+c+'/verify','/api/v1/csrf',path+'/audit-drafts/'+d+'/live-preview','/api/v1/csrf',path+'/live-consents','/api/v1/csrf',path+'/live-runs',path+'/live-runs/'+r,path+'/live-runs/'+r+'/rules',path+'/live-runs/'+r+'/evidence']);
  for(const i of [0,1,3,5,7,9,10,11,12])expect(new Headers((f.mock.calls[i]?.[1] as RequestInit).headers).get('X-Workspace-Id')).toBe(w);
  expect(JSON.parse((f.mock.calls[5]?.[1] as RequestInit).body as string)).toEqual({missingUrl:url,confirmKnownMissing:true});expect(JSON.parse((f.mock.calls[7]?.[1] as RequestInit).body as string)).toEqual({previewId:pv,previewSha256:preview.previewSha256});
  expect(new Headers((f.mock.calls[3]?.[1] as RequestInit).headers).get('Idempotency-Key')).toBe('verification-1234567');expect(new Headers((f.mock.calls[9]?.[1] as RequestInit).headers).get('Idempotency-Key')).toBe(saved.key);
  expect(JSON.parse((f.mock.calls[9]?.[1] as RequestInit).body as string)).toEqual({consentId:co,consentSha256:consent.consentSha256})
 });
 it('recovers consent only by exact persisted preview binding; capped absence is not a no-consent finding',async()=>{
 const marker=parseUnknownConsent(JSON.stringify({until:12345,previewId:pv,previewSha256:preview.previewSha256}));expect(recoverConsent([consent],marker,preview)).toEqual(consent);expect(recoverConsent([],marker,preview)).toBeNull();expect(recoverConsent([consent],marker,{...preview,previewSha256:'c'.repeat(64)})).toBeNull();expect(recoverConsent([consent,consent],marker,preview)).toBeNull();expect(recoverConsent([consent],parseUnknownConsent('12345'),null)).toBeNull();
 const f=vi.fn().mockResolvedValueOnce(json({items:[{...consent,status:'EXPIRED'}],total:101}));vi.stubGlobal('fetch',f);expect(await listConsents(w,p,signal)).toEqual({items:[{...consent,status:'EXPIRED'}],total:101});expect(f.mock.calls[0]?.[0]).toBe('/api/v1/projects/'+p+'/live-consents')
 });
 it('does not discard a previously ambiguous DNS key when a later gate denies verification',()=>{
 expect(clearVerificationOnDenied(403,'REAL_PROOF_DISABLED',false)).toBe(true);expect(clearVerificationOnDenied(503,'REAL_PROOF_RESOLVER_UNAVAILABLE',false)).toBe(true);expect(clearVerificationOnDenied(403,'REAL_PROOF_DISABLED',true)).toBe(false);expect(clearVerificationOnDenied(503,'REAL_PROOF_RESOLVER_UNAVAILABLE',true)).toBe(false);expect(clearVerificationOnDenied(503,undefined,false)).toBe(false)
 });
 it('keeps the existing verification key for PENDING response and only resolves COMPLETED',async()=>{
 const st=storage(),key=getVerificationKey(st,w,p,c,'alice','verification-1234567');const pending={...attempt,status:'PENDING',decision:null,observedAt:null,responseSha256:null};const f=vi.fn().mockResolvedValueOnce(json(csrf)).mockResolvedValueOnce(json(pending)).mockResolvedValueOnce(json(csrf)).mockResolvedValueOnce(json(attempt));vi.stubGlobal('fetch',f);
 const first=await verifyControlled(w,p,claim,key,signal);expect(verificationResolved(first)).toBe(false);const reused=getVerificationKey(st,w,p,c,'alice','do-not-use-new-key');expect(reused).toBe(key);expect(verificationResolved(await verifyControlled(w,p,claim,reused,signal))).toBe(true);
 expect(new Headers((f.mock.calls[1]?.[1] as RequestInit).headers).get('Idempotency-Key')).toBe(key);expect(new Headers((f.mock.calls[3]?.[1] as RequestInit).headers).get('Idempotency-Key')).toBe(key)
 });
 it('does not silently accept changed consent, preview or launch identity',async()=>{
  const saved=savePendingLaunch(storage(),w,p,'alice',preview,consent,'launch-123456789012',known);
  const f=vi.fn().mockResolvedValueOnce(json(csrf)).mockResolvedValueOnce(json({...consent,previewId:a},201)).mockResolvedValueOnce(json(csrf)).mockResolvedValueOnce(json({...run,consentId:a},202));vi.stubGlobal('fetch',f);
  await expect(approveConsent(w,p,preview,draft,signal)).rejects.toThrow();await expect(launchLive(w,p,saved,known,signal)).rejects.toThrow()
 })
});

describe('S2e v2 preview, run and shared evidence contract',()=>{
 const policyDraft:Draft={...draft,ruleIds:['M-04','M-08','M-03']};
 const policies:PolicyInput[]=[{ruleId:'M-08',missingUrl:url,confirmKnownMissing:true},{ruleId:'M-04',pairs:[]}];
 const compiled=compilePolicies(policyDraft.ruleIds,[url],policies);
 const v2:PreviewV2={...preview,quotaRevision:'live-http-audit-v2',ruleIds:policyDraft.ruleIds,supportedRuleIds:compiled.supportedRuleIds,unsupportedRuleIds:compiled.unsupportedRuleIds,missingUrl:null,rulePolicy:compiled.rulePolicy,acquisitionRoots:compiled.acquisitionRoots,expectedMaxRequests:compiled.expectedMaxRequests,expectedMaxDnsQueries:compiled.expectedMaxDnsQueries};
 const catalog=[...known,'M-04','M-02'];
 it('keeps v1 capability and preview semantics, validates exact v2 compiled rows and request including omitted NO_DATA',async()=>{
  expect(parseCapability({...capability,v2SupportedRuleIds:[...v2RuleIds]}).v2SupportedRuleIds).toEqual([...v2RuleIds]);
  expect(()=>parseCapability({...capability,v2SupportedRuleIds:['M-08']})).toThrow();
  expect(parsePreviewV2(v2,policyDraft,scope,compiled,catalog)).toEqual(v2);
  expect(()=>parsePreviewV2({...v2,missingUrl:url},policyDraft,scope,compiled,catalog)).toThrow();
  expect(()=>parsePreviewV2({...v2,expectedMaxRequests:4},policyDraft,scope,compiled,catalog)).toThrow();
  expect(()=>parsePreviewV2({...v2,acquisitionRoots:[{...compiled.acquisitionRoots[0],maxRedirects:3}]},policyDraft,scope,compiled,catalog)).toThrow();
  expect(()=>parsePreviewV2({...v2,supportedRuleIds:['M-08','M-03'],unsupportedRuleIds:['M-04']},policyDraft,scope,compiled,catalog)).toThrow();
  const f=vi.fn().mockResolvedValueOnce(json(csrf)).mockResolvedValueOnce(json(v2));vi.stubGlobal('fetch',f);
  expect(await createPreviewV2(w,p,policyDraft,scope,policies,catalog,signal)).toEqual(v2);
  expect(f.mock.calls.map(x=>x[0])).toEqual(['/api/v1/csrf','/api/v1/projects/'+p+'/audit-drafts/'+d+'/live-preview-v2']);
  expect(JSON.parse((f.mock.calls[1]?.[1] as RequestInit).body as string)).toEqual({policies:[{ruleId:'M-04',pairs:[]},{ruleId:'M-08',missingUrl:url,confirmKnownMissing:true}]})
 });
 it('supports M04 explicit N/A and shared evidence, but not fabricated N/A or unsupported PASS',()=>{
  const v2run:LiveRun={...run,quotaRevision:'live-http-audit-v2',selected:4,supportedRuleIds:['M-01','M-02','M-04'],unsupportedRuleIds:['M-03'],executionCounts:{COMPLETED:3,SKIPPED:1},verdictCounts:{PASS:1,FAIL:0,PARTIAL:1,NO_DATA:1,NOT_APPLICABLE:1,MANUAL_REVIEW:0},informative:1,coverage:{numerator:1,denominator:3,value:1/3},quality:1};
  const r1:LiveRule={...rule,ruleId:'M-01'},r2:LiveRule={...rule,ruleId:'M-02',verdict:'PARTIAL',complete:false,missingSources:['CANONRY']},na:LiveRule={...rule,ruleId:'M-04',verdict:'NOT_APPLICABLE',complete:true,reason:'NO_LEGACY_ALIAS_POLICY',reasonCodes:['NO_LEGACY_ALIAS_POLICY'],evidenceIds:[]};
  const shared:LiveEvidence={...evidence,ruleId:'M-01',ruleIds:['M-01','M-02'],normalizerRevision:'acquired-audit-v1'};
  const parsed=parseLiveRun(v2run,p,catalog);
  expect(parsed).toEqual(v2run);
  expect(parseLiveRule(na,'live-http-audit-v2')).toEqual(na);expect(()=>parseLiveRule(na)).toThrow();expect(()=>parseLiveRule({...na,ruleId:'M-03'},'live-http-audit-v2')).toThrow();expect(()=>parseLiveRule({...na,reason:'OTHER'},'live-http-audit-v2')).toThrow();expect(()=>parseLiveRule({...rule,ruleId:'M-02'},'live-http-audit-v2')).toThrow();
  expect(consistentLiveRun(parsed,[r1,r2,na,skipped])).toBe(true);
  expect(parseLiveEvidence(shared,'live-http-audit-v2')).toEqual(shared);
  expect(consistentLiveEvidence([r1,r2,na,skipped],[shared],'live-http-audit-v2')).toBe(true);
  expect(consistentLiveEvidence([r1,r2,na,skipped],[{...shared,ruleIds:['M-01']}],'live-http-audit-v2')).toBe(false);
  expect(consistentLiveEvidence([r1,r2,na,skipped],[{...shared,ruleIds:['M-01','M-03']}],'live-http-audit-v2')).toBe(false);
  const orphan={...shared,evidenceId:'b0000000-0000-0000-0000-000000000002',ruleId:null,ruleIds:[]};
  expect(parseLiveEvidence(orphan,'live-http-audit-v2')).toEqual(orphan);expect(consistentLiveEvidence([r1,r2,na,skipped],[shared,orphan],'live-http-audit-v2')).toBe(true);
  expect(()=>parseLiveRun({...v2run,coverage:{numerator:1,denominator:4,value:.25}},p,catalog)).toThrow();
  expect(()=>parseLiveRun({...run,verdictCounts:{...run.verdictCounts,NOT_APPLICABLE:1}},p,catalog)).toThrow();
  expect(consistentLiveRun(parsed,[r1,{...r2,ruleId:'M-03'},{...na}, {...skipped,ruleId:'M-02'}])).toBe(false)
 });
 it('pins quota revision in persisted consent launch and recovers legacy v1 markers without treating v2 as v1',()=>{
  const st=storage(),saved=savePendingLaunch(st,w,p,'alice',v2,consent,'launch-123456789012',catalog);
  expect(saved.quotaRevision).toBe('live-http-audit-v2');expect(readPendingLaunch(st,w,p,'alice',catalog)).toEqual(saved);expect(matchesPendingRun(run,saved)).toBe(false);
  expect(matchesPendingRun({...run,quotaRevision:'live-http-audit-v2',supportedRuleIds:compiled.supportedRuleIds,unsupportedRuleIds:compiled.unsupportedRuleIds},saved)).toBe(true)
 })
});

