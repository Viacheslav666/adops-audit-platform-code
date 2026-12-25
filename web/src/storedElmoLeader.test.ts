import {describe,it,expect} from 'vitest';
import {parsePlan,parseRule,parseRun,planRequest,parseLeaderHashes,validateSnapshot,savePending,evaluatorV4,evaluatorV10,leaderPositive,leaderUnavailable,leaderMissing,type StoredPlan,type StoredRun,type StoredRule,type StoredEvidence,type ProviderSourceSnapshot} from './storedImport';
import {parseImport} from './elmo';
const p='10000000-0000-0000-0000-000000000001',cv='10000000-0000-0000-0000-000000000002',pid='10000000-0000-0000-0000-000000000003',iid='10000000-0000-0000-0000-000000000004',rid='10000000-0000-0000-0000-000000000005',eid='10000000-0000-0000-0000-000000000006',providerId='10000000-0000-0000-0000-000000000007',w='10000000-0000-0000-0000-000000000008',sha='a'.repeat(64),leader='b'.repeat(64),other='c'.repeat(64),observed='2026-12-22T13:00:00Z',started='2026-12-22T13:01:00Z',finished='2026-12-22T13:02:00Z',created='2026-12-23T13:00:00Z',known=['F-17','M-V3'];
const source:ProviderSourceSnapshot={source:'ELMO',importId:iid,configVersionId:cv,sourceVersion:'v0.8.2',normalizerRevision:'elmo-run-v2-relative-sha',bindingRevision:sha,normalizedSha256:sha,importedAt:finished,observationAt:observed,ageBasis:'ELMO_RUN',freshness:'FRESH'};
const policy={ruleId:'F-17' as const,leaderNameSha256:[leader,other]},selection=[{source:source.source,importId:iid}];
const plan:StoredPlan={planId:pid,planHash:sha,projectId:p,configVersionId:cv,catalogVersionId:'2026-12-23-v1',createdAt:created,expiresAt:'2026-12-23T13:15:00Z',mode:'STORED_IMPORT_ONLY',maxAgeDays:7,ruleIds:known,sources:[source],importantUrlSha256:[],supportedRuleIds:known,unsupportedRuleIds:[],evaluatorRevision:evaluatorV10,elmoLeaderPolicy:policy};
const run:StoredRun={runId:rid,projectId:p,planId:pid,evaluatorRevision:evaluatorV10,mode:'STORED_IMPORT_ONLY',status:'COMPLETED_PARTIAL',configVersionId:cv,catalogVersionId:'2026-12-23-v1',createdAt:created,finishedAt:created,selected:2,executionCounts:{COMPLETED:2},verdictCounts:{PARTIAL:2},coverage:{numerator:0,denominator:2,value:0},informative:0,quality:null};
const leaderResult:StoredRule={ruleId:'F-17',status:'COMPLETED',verdict:'PARTIAL',complete:false,reasonCodes:[leaderPositive],missingSources:leaderMissing,evidenceIds:[eid],matchedEvidenceCount:1,omittedEvidenceCount:0};
const citationResult:StoredRule={...leaderResult,ruleId:'M-V3',reasonCodes:['RETAINED_CITATION_OBSERVATION'],missingSources:['CITATION_TEXT','REPEATED_RUNS','MARKET_FILTERS','CITATION_CLASSIFICATION']};
const evidence:StoredEvidence={evidenceId:eid,source:'ELMO',importId:iid,normalizedSha256:sha,kind:'OBSERVATION',ordinal:null};
const obs={providerRunId:providerId,observedAt:observed,ageSeconds:60,model:null,modelSha256:sha,provider:null,providerSha256:null,webSearchEnabled:false,country:null,brandMentioned:true,competitorsMentionedSha256:[leader,leader,other],judgeState:'UNAVAILABLE_LEGACY',brandAssessment:null,competitorAssessments:[],answerState:'TEXT_RETAINED',answerSha256:sha,answerChars:10,webQueriesSha256:[],citations:[]};
const imported=(patch:Partial<typeof obs>={})=>parseImport({importId:iid,projectId:p,connectorId:w,configVersionId:cv,providerOrganizationId:'fixture-org',providerBrandId:'fixture-brand',providerPromptId:pid,expectedDomain:'example.com',bindingRevision:sha,providerRunId:providerId,sourceVersion:'v0.8.2',status:'COMPLETED',createdAt:started,startedAt:started,finishedAt:finished,reason:null,authorizesMetricPass:false,result:{observation:{...obs,...patch},sources:['ME','BRAND','RUN','BRAND_RECHECK'].map(endpoint=>({endpoint,requestSha256:sha,rawResponseSha256:sha,rawResponseBytes:1,fetchedAt:started})),normalizerRevision:'elmo-run-v2-relative-sha',historicalBrandDomainVerified:false,sampleCoverageKnown:false,language:null}},p);
describe('V10 exact stored leader policy and witness',()=>{
 it('canonicalizes input, rejects raw/doubled/missing/extra hashes, sources and historical policy',()=>{
  const req=planRequest(cv,known,selection,7,[],known,[],undefined,{...policy,leaderNameSha256:[other,leader]});
  expect(req.elmoLeaderPolicy).toEqual(policy);expect(parseLeaderHashes(other+' '+leader)).toEqual([leader,other]);expect(parsePlan(plan,p,known,req)).toEqual(plan);
  for(const candidate of [null,undefined,{...policy,leaderNameSha256:[leader,leader]},{...policy,leaderNameSha256:['Example']},{...policy,extra:true}])expect(()=>planRequest(cv,known,selection,7,[],known,[],undefined,candidate)).toThrow();
  expect(()=>planRequest(cv,known,[],7,[],known,[],undefined,policy)).toThrow();expect(()=>planRequest(cv,['M-V3'],selection,7,[],known,[],undefined,policy)).toThrow();expect(()=>parsePlan({...plan,elmoLeaderPolicy:{...policy,leaderNameSha256:[other,leader]}},p,known)).toThrow();expect(()=>parsePlan({...plan,evaluatorRevision:evaluatorV4},p,known)).toThrow();
 });
 it('shared evidence, no duplicate; same-response label only, stale or absent labels never positive',()=>{
  const check=(r:StoredRun,rows:StoredRule[],receipt=imported())=>validateSnapshot(r,plan,rows,[evidence],undefined,undefined,undefined,undefined,receipt);
  expect(check(run,[leaderResult,citationResult]).elmoLeaderMeta).toEqual({model:null,provider:null,country:null});
  expect(()=>check(run,[leaderResult,citationResult],imported({brandMentioned:false}))).toThrow();
  expect(()=>check(run,[leaderResult,citationResult],imported({competitorsMentionedSha256:[sha]}))).toThrow();
  expect(()=>check(run,[leaderResult,citationResult],imported({answerChars:0}))).toThrow();
  expect(()=>check(run,[leaderResult,citationResult],imported({answerChars:10,answerSha256:'e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855'}))).toThrow();
  const noData:StoredRule={...leaderResult,verdict:'NO_DATA',reasonCodes:[leaderUnavailable],missingSources:[...leaderMissing,'FRESH_COMPATIBLE_POSITIVE_OBSERVATION'].sort(),evidenceIds:[],matchedEvidenceCount:0};
  expect(check({...run,verdictCounts:{PARTIAL:1,NO_DATA:1}},[noData,citationResult],imported({brandMentioned:false})).rules[0]!.verdict).toBe('NO_DATA');
  expect(()=>check(run,[leaderResult,citationResult],imported({answerChars:0,answerSha256:'e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855'}))).toThrow();
 });
 it('valid SQL projected 500 ns tie, rejects 501 ns/1 μs mismatch and forged projected freshness',()=>{
  const cutoff={...plan,maxAgeDays:1};
  const check=(frozen:StoredPlan,at:string)=>validateSnapshot(run,frozen,[leaderResult,citationResult],[evidence],undefined,undefined,undefined,undefined,imported({observedAt:at}));
  expect(check(cutoff,'2026-12-22T12:59:59.999999500Z').rules[0]!.verdict).toBe('PARTIAL');
  expect(check(cutoff,'2026-12-22T13:00:00.000000500Z').rules[0]!.verdict).toBe('PARTIAL');
  for(const at of ['2026-12-22T12:59:59.999999499Z','2026-12-22T13:00:00.000000501Z','2026-12-22T13:00:00.000001Z'])expect(()=>check(cutoff,at)).toThrow();
  expect(()=>check({...cutoff,sources:[{...source,observationAt:'2026-12-22T12:59:59.999999Z'}]},'2026-12-22T12:59:59.999999400Z')).toThrow();
  const stale:StoredPlan={...cutoff,ruleIds:['F-17'],supportedRuleIds:['F-17'],sources:[{...source,observationAt:'2026-12-22T12:59:59.999999Z',freshness:'STALE'}]};const noData:StoredRule={...leaderResult,verdict:'NO_DATA',reasonCodes:[leaderUnavailable],missingSources:[...leaderMissing,'FRESH_COMPATIBLE_POSITIVE_OBSERVATION'].sort(),evidenceIds:[],matchedEvidenceCount:0};
  expect(validateSnapshot({...run,selected:1,executionCounts:{COMPLETED:1},verdictCounts:{NO_DATA:1},coverage:{numerator:0,denominator:1,value:0}},stale,[noData],[],undefined,undefined,undefined,undefined,imported({observedAt:'2026-12-22T12:59:59.999999400Z'})).rules[0]!.verdict).toBe('NO_DATA');
 });
 it('historic V4 unsupported F17 remains untouched; V10 pending retains no policy hashes',()=>{
  const {elmoLeaderPolicy:_,...prior}=plan;const old={...prior,evaluatorRevision:evaluatorV4,supportedRuleIds:['M-V3'],unsupportedRuleIds:['F-17']};
  expect(parsePlan(old,p,known)).toEqual(old);
  const skipped={...leaderResult,status:'SKIPPED',verdict:'NO_DATA',reasonCodes:['RULE_UNSUPPORTED'],missingSources:[],evidenceIds:[],matchedEvidenceCount:0};
  expect(parseRule(skipped,known,evaluatorV4).status).toBe('SKIPPED');
  let saved='';const storage={getItem:()=>saved||null,setItem:(_k:string,v:string)=>{saved=v}} as unknown as Storage;
  expect(savePending(storage,w,p,'owner',known,plan,'fixture-v10-replay-key').plan).toEqual(plan);
  expect(JSON.parse(saved)).toEqual({planId:pid,planHash:sha,key:'fixture-v10-replay-key'});expect(saved).not.toContain(leader);expect(saved).not.toContain(other);
  expect(parseRun(run,p,plan)).toEqual(run);
 });
});
