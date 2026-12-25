import {afterEach,describe,expect,it,vi} from 'vitest';
import {clearPending,consistentEvidence,createProject,getRunRules,initialConfig,isConsistentRunSnapshot,loadRunSnapshot,listProjects,listFixtures,planRun,parseEvidence,parseFixtures,parsePlan,parseProject,parseRun,readPending,savePending,startRun,type Plan,type Project,type Run,type RunRule} from './s1';
const w='10000000-0000-0000-0000-000000000001',p='20000000-0000-0000-0000-000000000001',configVersionId='30000000-0000-0000-0000-000000000001';
const config={...initialConfig,siteUrl:'https://example.test'};
const project:Project={id:p,workspaceId:w,name:'Test',configVersionId,configVersion:1,config,createdAt:'2026-12-23T12:00:00Z'};
const {timezone:_,...expectedScope}=config;
const plan:Plan={planId:'40000000-0000-0000-0000-000000000001',planHash:'a'.repeat(64),versions:{configVersionId,catalogVersionId:'2026-12-23-v1'},expiresAt:'2026-12-23T13:00:00Z',selected:2,expectedScope,reuse:0,missingSources:['AUDIT_EXECUTION_NOT_IMPLEMENTED'],newJobs:2,estimatedMaxCost:0,currency:'USD',moneyUnit:'USD_MICROS',actionsNeedingApproval:[],executionMode:'PLAN_ONLY'};
const run:Run={runId:'50000000-0000-0000-0000-000000000001',projectId:p,status:'QUEUED',createdAt:'2026-12-23T12:00:00Z',configVersionId,catalogVersionId:'2026-12-23-v1',selected:2,executionCounts:{QUEUED:2},verdictCounts:{},executionMode:'PLAN_ONLY',informative:0,coverage:{numerator:0,denominator:2,value:0},quality:null};
function storage():Storage{const values=new Map<string,string>();return {get length(){return values.size},clear:()=>values.clear(),getItem:k=>values.get(k)??null,key:i=>[...values.keys()][i]??null,removeItem:k=>values.delete(k),setItem:(k,v)=>values.set(k,v)}}
const json=(data:unknown,status=200)=>new Response(JSON.stringify(data),{status,headers:{'content-type':'application/json'}});
const csrf={headerName:'X-CSRF-TOKEN',parameterName:'_csrf',token:'test'};
afterEach(()=>vi.unstubAllGlobals());
describe('S1 contract safety',()=>{
 it('rejects project data from another workspace',()=>expect(()=>parseProject({...project,workspaceId:p},w)).toThrow());
 it('requires plan-only zero cost and exact config snapshot',()=>{expect(parsePlan(plan,project,['M-01','M-02'])).toEqual(plan);expect(()=>parsePlan({...plan,planHash:'bad'},project,['M-01','M-02'])).toThrow();expect(()=>parsePlan({...plan,newJobs:3},project,['M-01','M-02'])).toThrow();expect(()=>parsePlan({...plan,estimatedMaxCost:1},project,['M-01','M-02'])).toThrow();expect(()=>parsePlan(plan,{...project,config:{...config,maxDepth:9}},['M-01','M-02'])).toThrow()});
 it('requires honest execution counts, cannot accept PASS or fake quality',()=>{expect(parseRun(run,p)).toEqual(run);expect(()=>parseRun({...run,verdictCounts:{PASS:2}},p)).toThrow();expect(()=>parseRun({...run,quality:1},p)).toThrow();expect(()=>parseRun({...run,executionCounts:{QUEUED:99}},p)).toThrow();expect(()=>parseRun({...run,status:'COMPLETED_PARTIAL'},p)).toThrow();expect(parseRun({...run,status:'COMPLETED_PARTIAL',executionCounts:{SKIPPED:2},verdictCounts:{NO_DATA:2}},p).status).toBe('COMPLETED_PARTIAL')});
 it('persists an idempotency key before launch, rejects replacing unresolved plan and scopes per workspace',()=>{const s=storage();const first=savePending(s,w,p,plan,'key-123456789012','alice');expect(readPending(s,w,p,'alice')).toEqual(first);expect(savePending(s,w,p,plan,'different-key-123456','alice')).toEqual(first);expect(()=>savePending(s,w,p,{...plan,planId:p},'different-key-123456','alice')).toThrow();expect(readPending(s,p,p,'alice')).toBeNull();expect(readPending(s,w,p,'bob')).toBeNull();clearPending(s,w,p,'alice');expect(readPending(s,w,p,'alice')).toBeNull()});
 it('sends explicit workspace header for read, project create and run launch',async()=>{
  const f=vi.fn().mockResolvedValueOnce(json({items:[project],total:101})).mockResolvedValueOnce(json(csrf)).mockResolvedValueOnce(json(project,201)).mockResolvedValueOnce(json(csrf)).mockResolvedValueOnce(json(run,202));vi.stubGlobal('fetch',f);
  const signal=new AbortController().signal;
  expect(await listProjects(w,signal)).toEqual({items:[project],total:101});expect(await createProject(w,project.name,config,signal)).toEqual(project);expect(await startRun(w,p,savePending(storage(),w,p,plan,'key-123456789012','alice'),signal)).toEqual(run);
  for(const i of [0,2,4])expect(new Headers((f.mock.calls[i]?.[1] as RequestInit).headers).get('X-Workspace-Id')).toBe(w);
  expect(new Headers((f.mock.calls[4]?.[1] as RequestInit).headers).get('Idempotency-Key')).toBe('key-123456789012');
  expect(JSON.parse((f.mock.calls[4]?.[1] as RequestInit).body as string)).toEqual({planId:plan.planId,planHash:plan.planHash});
 });
});

describe('run snapshot concurrency',()=>{
 const finished:Run={...run,status:'COMPLETED_PARTIAL',executionCounts:{SKIPPED:2},verdictCounts:{NO_DATA:2}};
 const states:RunRule[]=[{ruleId:'M-01',status:'SKIPPED',verdict:'NO_DATA',reason:'AUDIT_EXECUTION_NOT_IMPLEMENTED'},{ruleId:'M-02',status:'SKIPPED',verdict:'NO_DATA',reason:'AUDIT_EXECUTION_NOT_IMPLEMENTED'}];
 it('rejects inconsistent run/rules and accepts equal counts regardless of omitted zeros',()=>{expect(isConsistentRunSnapshot(run,states)).toBe(false);expect(isConsistentRunSnapshot(finished,states)).toBe(true)});
 it('refetches if worker transitioned between two initial reads',async()=>{
  const f=vi.fn().mockResolvedValueOnce(json(run)).mockResolvedValueOnce(json({items:states,total:2})).mockResolvedValueOnce(json(finished)).mockResolvedValueOnce(json({items:states,total:2}));
  vi.stubGlobal('fetch',f);
  expect(await loadRunSnapshot(w,p,run.runId,new AbortController().signal)).toEqual({run:finished,rules:states});expect(f).toHaveBeenCalledTimes(4)
 });
 it('after all three fast reads race, keeps selected run pending and accepts a later coherent snapshot',async()=>{
  vi.useFakeTimers();try{
   const f=vi.fn().mockImplementationOnce(()=>Promise.resolve(json(run))).mockImplementationOnce(()=>Promise.resolve(json({items:states,total:2}))).mockImplementationOnce(()=>Promise.resolve(json(run))).mockImplementationOnce(()=>Promise.resolve(json({items:states,total:2}))).mockImplementationOnce(()=>Promise.resolve(json(run))).mockImplementationOnce(()=>Promise.resolve(json({items:states,total:2}))).mockImplementationOnce(()=>Promise.resolve(json(finished))).mockImplementationOnce(()=>Promise.resolve(json({items:states,total:2})));
   vi.stubGlobal('fetch',f);
   const reading=loadRunSnapshot(w,p,run.runId,new AbortController().signal),expected=expect(reading).resolves.toEqual({run:finished,rules:states});
   await vi.runAllTimersAsync();await expected;expect(f).toHaveBeenCalledTimes(8);
  }finally{vi.useRealTimers()}
 });
 it('terminal aggregate plus still-active rule list is a transitional pair, then retries exact result',async()=>{
  const activeRows:RunRule[]=[{ruleId:'M-01',status:'RUNNING',verdict:null,reason:null},{ruleId:'M-02',status:'QUEUED',verdict:null,reason:null}];
  const f=vi.fn().mockResolvedValueOnce(json(finished)).mockResolvedValueOnce(json({items:activeRows,total:2})).mockResolvedValueOnce(json(finished)).mockResolvedValueOnce(json({items:states,total:2}));vi.stubGlobal('fetch',f);
  expect(await loadRunSnapshot(w,p,run.runId,new AbortController().signal)).toEqual({run:finished,rules:states});expect(f).toHaveBeenCalledTimes(4)
 });
 it('terminal mismatch fails immediately and never invents or retries terminal state',async()=>{
  const f=vi.fn().mockResolvedValueOnce(json(finished)).mockResolvedValueOnce(json({items:states.slice(0,1),total:1}));vi.stubGlobal('fetch',f);
  await expect(loadRunSnapshot(w,p,run.runId,new AbortController().signal)).rejects.toThrow('завершённого запуска');expect(f).toHaveBeenCalledTimes(2)
 });
 it('abort during retry wait prevents further paired reads',async()=>{
  vi.useFakeTimers();try{
   const controller=new AbortController();let calls=0;
   const f=vi.fn().mockImplementation(()=>{calls++;return Promise.resolve(json(calls%2?run:{items:states,total:2}))});vi.stubGlobal('fetch',f);
   const reading=loadRunSnapshot(w,p,run.runId,controller.signal),expected=expect(reading).rejects.toBeDefined();
   // Let immediate HTTP mock response parsing settle and the retry timer be armed.
   await vi.advanceTimersByTimeAsync(0);expect(calls).toBe(6);
   controller.abort();await expected;await vi.runAllTimersAsync();expect(calls).toBe(6)
  }finally{vi.useRealTimers()}
 });
 it('bounded retry budget rejects persistent non-atomic responses instead of showing inconsistent data',async()=>{
  vi.useFakeTimers();try{
   let calls=0;const f=vi.fn().mockImplementation(()=>{calls++;return Promise.resolve(json(calls%2?run:{items:states,total:2}))});vi.stubGlobal('fetch',f);
   const reading=loadRunSnapshot(w,p,run.runId,new AbortController().signal),expected=expect(reading).rejects.toThrow('Состояние очереди изменилось');
   await vi.runAllTimersAsync();await expected;expect(calls).toBe(48)
  }finally{vi.useRealTimers()}
 });
});

describe('S1d synthetic data contract',()=>{
 const fixture={id:'synthetic-01',revision:'1',label:'Синтетический набор',sha256:'c'.repeat(64),supportedRuleIds:['M-01']};
 const ref={id:fixture.id,revision:fixture.revision,label:fixture.label,sha256:fixture.sha256};
 const fields={fixture:ref,supportedRuleIds:['M-01'],unsupportedRuleIds:['M-02']};
 const fxPlan:Plan={...plan,...fields,executionMode:'FIXTURE_ONLY',missingSources:[]};
 const fxRun:Run={...run,...fields,executionMode:'FIXTURE_ONLY',status:'COMPLETED_PARTIAL',executionCounts:{COMPLETED:1,SKIPPED:1},verdictCounts:{PASS:1,NO_DATA:1},informative:1,coverage:{numerator:1,denominator:2,value:0.5},quality:1};
 const eid='60000000-0000-0000-0000-000000000001';
 const fxRules:RunRule[]=[{ruleId:'M-01',status:'COMPLETED',verdict:'PASS',reason:null,complete:true,reasonCodes:[],evidenceIds:['60000000-0000-0000-0000-000000000001'],missingSources:[]},{ruleId:'M-02',status:'SKIPPED',verdict:'NO_DATA',reason:'UNSUPPORTED',complete:false,reasonCodes:['UNSUPPORTED'],evidenceIds:[],missingSources:[]}];
 it('uses only server fixture allowlist and rejects tampered manifest or plan',()=>{
  expect(parseFixtures({items:[fixture],total:1})).toEqual([fixture]);
  expect(()=>parseFixtures({items:[fixture,fixture],total:2})).toThrow();
  expect(parsePlan(fxPlan,project,['M-01','M-02'],'FIXTURE_ONLY',fixture)).toEqual(fxPlan);
  expect(()=>parsePlan(fxPlan,project,['M-01','M-02'])).toThrow();
  expect(()=>parsePlan({...fxPlan,fixture:{...ref,sha256:'d'.repeat(64)}},project,['M-01','M-02'],'FIXTURE_ONLY',fixture)).toThrow();
  expect(()=>parsePlan({...fxPlan,supportedRuleIds:['M-02'],unsupportedRuleIds:['M-01']},project,['M-01','M-02'],'FIXTURE_ONLY',fixture)).toThrow();
 });
 it('requires explicit fixture mode, matching immutable evidence-linked outcomes and excludes unsupported rows',()=>{
  expect(parseRun(fxRun,p)).toEqual(fxRun);expect(isConsistentRunSnapshot(fxRun,fxRules)).toBe(true);
  const backendCounts={PASS:1,FAIL:0,PARTIAL:0,NO_DATA:1,NOT_APPLICABLE:0,MANUAL_REVIEW:0};expect(parseRun({...fxRun,verdictCounts:backendCounts},p).verdictCounts).toEqual(backendCounts);expect(()=>parseRun({...fxRun,verdictCounts:{...backendCounts,NOT_APPLICABLE:1}},p)).toThrow();expect(()=>parseRun({...fxRun,verdictCounts:{...backendCounts,MANUAL_REVIEW:1}},p)).toThrow();expect(()=>parseRun({...fxRun,verdictCounts:{...backendCounts,UNKNOWN:0}},p)).toThrow();
  expect(()=>parseRun({...fxRun,executionMode:'PLAN_ONLY'},p)).toThrow();
  expect(()=>parseRun({...fxRun,coverage:{numerator:1,denominator:2,value:1}},p)).toThrow();
  expect(isConsistentRunSnapshot({...fxRun,quality:0},fxRules)).toBe(false);
  expect(isConsistentRunSnapshot(fxRun,[{...fxRules[0]!,complete:false},fxRules[1]!])).toBe(false);
 });
 it('calls scoped fixture list and explicit fixture planning while default stays PLAN_ONLY',async()=>{
  const f=vi.fn().mockResolvedValueOnce(json({items:[fixture],total:1})).mockResolvedValueOnce(json(csrf)).mockResolvedValueOnce(json(fxPlan)).mockResolvedValueOnce(json(csrf)).mockResolvedValueOnce(json(plan));vi.stubGlobal('fetch',f);
  const signal=new AbortController().signal;
  expect(await listFixtures(w,signal)).toEqual([fixture]);expect(await planRun(w,project,['M-01','M-02'],signal,fixture)).toEqual(fxPlan);
  expect(await planRun(w,project,['M-01','M-02'],signal)).toEqual(plan);
  expect(new Headers((f.mock.calls[0]?.[1] as RequestInit).headers).get('X-Workspace-Id')).toBe(w);
  expect(JSON.parse((f.mock.calls[2]?.[1] as RequestInit).body as string)).toEqual({configVersionId,ruleIds:['M-01','M-02'],executionMode:'FIXTURE_ONLY',fixtureId:fixture.id});
  expect(JSON.parse((f.mock.calls[4]?.[1] as RequestInit).body as string)).toEqual({configVersionId,ruleIds:['M-01','M-02']});
 });
 it('rejects forged incomplete PASS, wrong terminal verdict, and mismatched evidence ownership',async()=>{
  const bad={...fxRules[0]!,complete:false};const f=vi.fn().mockResolvedValueOnce(json({items:[bad],total:1})).mockResolvedValueOnce(json({items:[{...fxRules[0]!,status:'ERROR'}],total:1})).mockResolvedValueOnce(json({items:[{...fxRules[0]!,verdict:'PARTIAL',complete:false,evidenceIds:[]}],total:1}));vi.stubGlobal('fetch',f);const signal=new AbortController().signal;
  await expect(getRunRules(w,p,run.runId,signal)).rejects.toThrow();await expect(getRunRules(w,p,run.runId,signal)).rejects.toThrow();await expect(getRunRules(w,p,run.runId,signal)).rejects.toThrow();
  const evidence=parseEvidence({evidenceId:eid,ruleId:'M-01',probeId:'70000000-0000-0000-0000-000000000001',source:'FIXTURE_HTTP',observedAt:'2026-12-23T12:00:00Z',fetchedAt:'2026-12-23T12:00:01Z',artifactSha256:'c'.repeat(64),artifactType:'JSON',artifactBytes:42,normalizerRevision:'v1'});
  expect(consistentEvidence(fxRules,[evidence])).toBe(true);expect(consistentEvidence(fxRules,[{...evidence,ruleId:'M-02'}])).toBe(false);expect(consistentEvidence([{...fxRules[0]!},{...fxRules[1]!,evidenceIds:[eid]}],[evidence])).toBe(false);
  expect(()=>parseEvidence({...evidence,probeId:'bad'})).toThrow();expect(()=>parseEvidence({...evidence,source:'LIVE_HTTP'})).toThrow();expect(()=>parseEvidence({...evidence,artifactBytes:4194305})).toThrow();expect(()=>parseEvidence({...evidence,observedAt:'2026-12-23T12:00:02Z'})).toThrow();
 });
 it('rejects recovered launch responses with changed config or selected-rule partition',async()=>{
  const saved=savePending(storage(),w,p,fxPlan,'key-123456789012','alice');const f=vi.fn().mockResolvedValueOnce(json(csrf)).mockResolvedValueOnce(json({...fxRun,configVersionId:p})).mockResolvedValueOnce(json(csrf)).mockResolvedValueOnce(json({...fxRun,supportedRuleIds:['M-02'],unsupportedRuleIds:['M-01']}));vi.stubGlobal('fetch',f);
  const signal=new AbortController().signal;await expect(startRun(w,p,saved,signal)).rejects.toThrow();await expect(startRun(w,p,saved,signal)).rejects.toThrow();
 });
 it('persists fixture identity across launch retries',()=>{
  const s=storage();const saved=savePending(s,w,p,fxPlan,'key-123456789012','alice');expect(saved.fixture).toEqual(ref);expect(readPending(s,w,p,'alice')).toEqual(saved);
 })
});

