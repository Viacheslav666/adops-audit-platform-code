import {afterEach,describe,it,expect,vi} from 'vitest';
import {parseCapability,planBody,parsePlan,planCurrent,parseJob,parseHistory,parseDetail,readPending,savePending,clearPending,getReadCapability,getReadHistory,previewRead,registerRead,cancelRead,definitelyRejectedRegistration,settleRegistrationFailure} from './gscRead';
import {parseReceipt,decimal} from './gscReadReceipt';
import {bindApprovedLabels,getApprovedLabels} from './gscReadLabels';
import type {ScopeVersion} from './setup';
import {wid,pid,cid,sid,gid,planId,jobId,hash,actor,timestamp,finishedAt,disabled,active,selection,plan,queued,completed,detail,receipt,list} from './gscRead.testFixtures';
const clock=Date.parse(timestamp);
const cap=()=>parseCapability(active);
const planParsed=()=>parsePlan(plan,cap(),planBody(cap(),true,actor,cid,selection,clock));
const response=(body:unknown)=>new Response(JSON.stringify(body),{headers:{'content-type':'application/json'}});
afterEach(()=>{vi.unstubAllGlobals();vi.useRealTimers()});
describe('fixture-only exact capability and immutable masked plan',()=>{
 it('parses default off and full current capability, refuses unsafe fields and grant',()=>{
  expect(parseCapability(disabled)).toEqual(disabled);expect(parseCapability(active)).toEqual(active);
  for(const x of [{...active,sourceTrust:'GOOGLE'},{...active,productionEligible:true},{...active,authorizesMetricPass:true},{...active,refreshToken:'bad'},{...active,grantGeneration:0},{...active,grantStatus:'REVOKED'},{...active,grantId:null},{...active,approvedTargets:[active.approvedTargets[1]]},{...disabled,blockers:[]},{...active,blockers:['GSC_READ_FIXTURE_DISABLED']},{...active,caps:{...active.caps,maxLogicalReads:29}}])expect(()=>parseCapability(x)).toThrow();
 });
 it('only explicit OWNER OIDC and exact config current cap can freeze ordinals',()=>{
  const b=planBody(cap(),true,actor,cid,selection,clock);
  expect(b).toEqual({configVersionId:cid,scopeVersionId:sid,scopeSha256:hash('a'),grantId:gid,grantGeneration:1,propertySha256:hash('b'),grantBindingRevision:hash('c'),readBindingRevision:hash('d'),...selection});
  for(const invalid of [{...selection,inspectionTargetOrdinals:[1,1]},{...selection,inspectionTargetOrdinals:[4]},{...selection,sitemapDetailTargetOrdinals:[0]},{inspectionTargetOrdinals:[],includeSitemapList:false,sitemapDetailTargetOrdinals:[]}])expect(()=>planBody(cap(),true,actor,cid,invalid,clock)).toThrow();
  expect(()=>planBody(cap(),false,actor,cid,selection,clock)).toThrow();expect(()=>planBody(cap(),true,'dev',cid,selection,clock)).toThrow();expect(()=>planBody(cap(),true,actor,pid,selection,clock)).toThrow();expect(()=>planBody(parseCapability(disabled),true,actor,cid,selection,clock)).toThrow();
 });
 it('plan hashes and exact ordinal selection, one fresh explicit refresh, no raw property',()=>{
  expect(planParsed()).toEqual(plan);expect(planCurrent(planParsed(),cap(),true,actor,cid,clock)).toBe(true);
  expect(planCurrent(planParsed(),cap(),true,actor,cid,Date.parse(plan.expiresAt))).toBe(false);expect(planCurrent(planParsed(),parseCapability({...active,grantGeneration:2}),true,actor,cid,clock)).toBe(false);
  const b=planBody(cap(),true,actor,cid,selection,clock);
  for(const x of [{...plan,expectedReadCount:6},{...plan,expectedMaxPhysicalCalls:7},{...plan,expectedRefreshCount:2},{...plan,inspectionTargets:[{scopeOrdinal:1,urlSha256:hash('9')}]},{...plan,scopeVersionId:pid},{...plan,generation:2},{...plan,expiresAt:'2030-01-01T00:16:00Z'},{...plan,propertyId:'sc-domain:example.invalid'}])expect(()=>parsePlan(x,cap(),b)).toThrow();
 });
});
describe('masked job/history/receipt strict boundaries',()=>{
 it('separates active/unknown/terminal, matches total and unique history',()=>{
  expect(parseJob(queued)).toEqual(queued);expect(parseJob(completed)).toEqual(completed);expect(parseHistory({items:[queued],total:1}).items[0]).toEqual(queued);
  const unknown={...queued,status:'UNKNOWN_OUTCOME',reason:'REFRESH_UNKNOWN_OUTCOME',startedAt:timestamp,finishedAt,refreshReservedCount:1,refreshDispatchCount:1,refreshUnknownCount:1};
  expect(parseJob(unknown).status).toBe('UNKNOWN_OUTCOME');
  for(const x of [{...queued,reason:'INTERNAL_ERROR'},{...queued,finishedAt},{...queued,readDispatchCount:1},{...completed,readCompletionCount:4},{...completed,readUnknownCount:1},{...unknown,reason:null},{...unknown,reason:'secret raw error'}])expect(()=>parseJob(x)).toThrow();
  expect(()=>parseHistory({items:[queued,queued],total:2})).toThrow();expect(()=>parseHistory({items:[],total:1})).toThrow();
 });
 it('keeps normalized provider enums distinct from a rule verdict, exact source ordinals and decimal strings',()=>{
  const a=parseDetail(detail,wid,pid,jobId);
  expect(a.result?.authorizesMetricPass).toBe(false);expect(a.result?.receipt.inspectionRows[0]?.providerVerdict?.known).toBe('PASS');expect(a.result?.receipt.sitemapDetails[0]?.errors).toBe('9223372036854775807');
  expect(a.result?.receipt.sitemapList?.rows[0]?.ordinal).toBe(2);expect(a.result?.receipt.inspectionRows[0]?.sitemaps?.reportedCount).toBe(0);expect(a.result?.receipt.inspectionRows[0]?.referrers?.reportedCount).toBeNull();
  const missing={...receipt,sitemapList:{...list,present:false,reportedCount:null,retainedCount:null,omittedUnapprovedCount:null,omittedLocalCapCount:null,rows:[]}};
  expect(parseReceipt(missing).sitemapList?.reportedCount).toBeNull();
  for(const x of [1,'001','-1','1e2','9223372036854775808'])expect(()=>decimal(x)).toThrow();
 });
 it('rejects forged identities, links, source reorder, contradictory nullness, unapproved sitemap and raw fields',()=>{
  const row=receipt.inspectionRows[0]!,dt=receipt.sitemapDetails[0]!,s=receipt.sources[0]!;
  for(const bad of [{...receipt,authorizesMetricPass:true},{...receipt,propertyId:'raw'},{...receipt,sources:[{...s,position:2},...receipt.sources.slice(1)]},{...receipt,inspectionRows:[{...row,indexStatusPresent:false}]},{...receipt,inspectionRows:[{...row,sourceOrdinal:3}]},{...receipt,inspectionRows:[{...row,googleCanonical:{...row.googleCanonical,equalInspectedUrl:false}}]},{...receipt,inspectionRows:[{...row,providerVerdict:{known:'PASS',unknownSha256:hash('1')}}]},{...receipt,sitemapDetails:[{...dt,errors:3}]},{...receipt,sitemapDetails:[{...dt,exactApprovedUrl:false}]},{...receipt,sitemapDetails:[{...dt,indexed:'4'}]},{...receipt,sitemapList:{...list,reportedCount:1}}])expect(()=>parseReceipt(bad)).toThrow();
  expect(()=>parseDetail({...detail,result:{...detail.result,workspaceId:pid}},wid,pid,jobId)).toThrow();expect(()=>parseDetail({...detail,result:{...detail.result,receipt:{...receipt,scopeVersionId:pid}}},wid,pid,jobId)).toThrow();
  expect(()=>parseDetail({...detail,result:null},wid,pid,jobId)).toThrow();expect(()=>parseDetail({...detail,job:queued},wid,pid,jobId)).toThrow();
  expect(()=>parseDetail({...detail,attempts:[{...detail.attempts[0],rawResponseSha256:hash('1')},...detail.attempts.slice(1)]},wid,pid,jobId)).toThrow();expect(()=>parseDetail({...detail,attempts:detail.attempts.map((a,i)=>i===1?{...a,requestSha256:hash('9')}:a)},wid,pid,jobId)).toThrow();
 });
 it('pending exact idempotency key is isolated by actor/project and cannot be overwritten',()=>{
  const m=new Map<string,string>();const storage={getItem:(k:string)=>m.get(k)??null,setItem:(k:string,v:string)=>{m.set(k,v)},removeItem:(k:string)=>{m.delete(k)}} as Storage;
  expect(readPending(storage,wid,pid,actor)).toBeNull();const p=savePending(storage,wid,pid,actor,planParsed(),'fixture-key-0001');expect(readPending(storage,wid,pid,actor)).toEqual(p);
  expect(readPending(storage,wid,cid,actor)).toBeNull();expect(readPending(storage,wid,pid,'oidc:'+hash('b'))).toBeNull();
  expect(()=>savePending(storage,wid,pid,actor,planParsed(),'fixture-key-0002')).toThrow();expect(()=>clearPending(storage,wid,pid,actor,{...p,key:'fixture-key-0002'})).toThrow();
  clearPending(storage,wid,pid,actor,p);expect(readPending(storage,wid,pid,actor)).toBeNull();
 });
});
describe('same-origin reads and explicit CSRF mutations only',()=>{
 it('capability/history GETs never mutate or follow redirects',async()=>{
  const mock=vi.fn(async (path:unknown)=>response(String(path).endsWith('capability')?disabled:{items:[],total:0}));vi.stubGlobal('fetch',mock);
  const signal=new AbortController().signal;await getReadCapability(wid,pid,signal);await getReadHistory(wid,pid,signal);
  expect(mock.mock.calls.map(x=>x[0])).toEqual(['/api/v1/projects/'+pid+'/gsc-read-capability','/api/v1/projects/'+pid+'/gsc-read-jobs']);
 });
 it('preview, registration and cancel send exact bounded body only; VIEWER cannot dispatch',async()=>{
  vi.useFakeTimers();vi.setSystemTime(new Date(timestamp));
  const calls:{path:string;init:RequestInit|undefined}[]=[];const mock=vi.fn(async (path:string,init?:RequestInit)=>{calls.push({path,init});if(path.endsWith('/csrf'))return response({token:'fixture',headerName:'X-CSRF-Token',parameterName:'_csrf'});if(path.endsWith('/gsc-read-plans'))return response(plan);if(path.endsWith('/cancel'))return response({...queued,status:'CANCELLED',reason:'USER_CANCELLED',finishedAt});return response(queued)});vi.stubGlobal('fetch',mock);
  const s=new AbortController().signal,p={planId,planSha256:plan.planSha256,key:'fixture-key-0001'};
  await expect(registerRead(wid,pid,false,actor,p,true,s)).rejects.toThrow();await expect(registerRead(wid,pid,true,actor,p,false,s)).rejects.toThrow();expect(calls).toHaveLength(0);
  await previewRead(wid,pid,cap(),true,actor,cid,selection,s);await registerRead(wid,pid,true,actor,p,true,s);await cancelRead(wid,pid,true,actor,parseJob(queued),true,s);
  const mutations=calls.filter(c=>c.init?.method==='POST');expect(mutations).toHaveLength(3);expect(JSON.parse(String(mutations[0]!.init!.body))).toEqual(planBody(cap(),true,actor,cid,selection,clock));expect(JSON.parse(String(mutations[1]!.init!.body))).toEqual({planId,planSha256:plan.planSha256,confirmReadExistingFixture:true});expect(JSON.parse(String(mutations[2]!.init!.body))).toEqual({confirmCancel:true});
  for(const m of mutations){expect(m.init?.credentials).toBe('same-origin');expect(m.init?.redirect).toBe('error');expect(new Headers(m.init?.headers).get('X-Workspace-Id')).toBe(wid);expect(new Headers(m.init?.headers).get('X-CSRF-Token')).toBe('fixture')}
  expect(new Headers(mutations[1]!.init?.headers).get('Idempotency-Key')).toBe(p.key);
 });
});

describe('existing authorized local scope labels, never provider/raw mutation fields',()=>{
 const urls=['https://example.com/','https://example.com/a','https://example.com/z.xml'];
 const digest=async(s:string)=>Array.from(new Uint8Array(await crypto.subtle.digest('SHA-256',new TextEncoder().encode(s))),x=>x.toString(16).padStart(2,'0')).join('');
 const scope:ScopeVersion={scopeVersionId:sid,version:3,scopeSha256:hash('a'),canonicalPolicyRevision:'scope-url-v1',quotaPolicyRevision:'s2a-fixed-v1',limits:{maxRequests:10,maxDnsQueries:10,maxBodyBytes:1048576,maxHeaderBytes:32768,maxRedirects:3,maxConcurrency:1,totalTimeoutMs:30000},targets:[...urls].reverse().map(url=>({url,claimId:gid,proofId:null})),createdAt:timestamp,productionEligible:false};
 async function labelCap(){return parseCapability({...active,approvedTargets:await Promise.all(urls.map(async(url,i)=>({scopeOrdinal:i+1,urlSha256:await digest(url)})))})}
 it('only exact current scope/hash and sorted canonical ASCII targets resolve to local labels',async()=>{
  const c=await labelCap();expect(await bindApprovedLabels(c,[scope])).toEqual(c.approvedTargets.map((t,i)=>({...t,label:urls[i]})));
  const body=planBody(c,true,actor,cid,selection,clock);expect(JSON.stringify(body)).not.toContain('https://');expect(body.inspectionTargetOrdinals).toEqual([1]);expect(body.sitemapDetailTargetOrdinals).toEqual([2]);
  for(const scopes of [[],[{...scope,scopeSha256:hash('2')}],[{...scope,scopeVersionId:pid}],[scope,{...scope,version:4,scopeVersionId:pid}],[{...scope,targets:scope.targets.slice(1)}],[{...scope,targets:[...scope.targets.slice(1),{...scope.targets[0]!,url:'https://example.com/unmatched'}]}],[{...scope,targets:[...scope.targets.slice(1),{...scope.targets[0]!,url:'https://example.com/a?query=not-approved'}]}]])await expect(bindApprovedLabels(c,scopes)).rejects.toThrow();
  await expect(bindApprovedLabels(parseCapability(disabled),[scope])).rejects.toThrow();
 });
 it('capability labels are read-only and scope mismatch cannot be silently ignored',async()=>{
  const c=await labelCap();const mock=vi.fn(async()=>response({items:[scope],total:1}));vi.stubGlobal('fetch',mock);
  const labels=await getApprovedLabels(wid,pid,c,new AbortController().signal);expect(labels.map(x=>x.label)).toEqual(urls);expect(mock).toHaveBeenCalledTimes(1);expect(mock).toHaveBeenCalledWith('/api/v1/projects/'+pid+'/scope-versions',expect.objectContaining({credentials:'same-origin',redirect:'error'}));
 });
});

describe('definitive pre-registration rejection vs uncertain outcome',()=>{
 const path='/api/v1/projects/'+pid+'/gsc-read-jobs';
 const problem=(status:number,code:string,bodyStatus:unknown=status)=>new Response(JSON.stringify({type:'about:blank',title:'Conflict',status:bodyStatus,detail:'GSC read fixture request unavailable or rejected',code}),{status,headers:{'content-type':'application/problem+json'}});
 const storage=()=>{const m=new Map<string,string>();return {getItem:(k:string)=>m.get(k)??null,setItem:(k:string,v:string)=>{m.set(k,v)},removeItem:(k:string)=>{m.delete(k)}} as Storage};
 const setup=()=>{const store=storage(),p=savePending(store,wid,pid,actor,planParsed(),'fixture-key-0001');return {store,p}};
 async function failure(p:{planId:string;planSha256:string;key:string},reply:()=>Promise<Response>|Response,csrfReply?:()=>Response){
  const calls:string[]=[];vi.stubGlobal('fetch',vi.fn(async (url:string)=>{calls.push(url);return url.endsWith('/csrf')?(csrfReply?csrfReply():response({token:'fixture',headerName:'X-CSRF-Token',parameterName:'_csrf'})):reply()}));
  try{await registerRead(wid,pid,true,actor,p,true,new AbortController().signal)}catch(e){return {error:e,calls}}
  throw new Error('test expected rejection');
 }
 it('exact stale POST 409 clears only the pending key; F5 can form a fresh plan, no extra request',async()=>{
  const {store,p}=setup(),{error,calls}=await failure(p,()=>problem(409,'GSC_READ_PLAN_STALE'));
  expect(calls).toEqual(['/api/v1/csrf',path]);expect(definitelyRejectedRegistration(error,pid)).toBe(true);
  expect(settleRegistrationFailure(()=>store,wid,pid,actor,p,error)).toBe('REJECTED_CLEARED');
  expect(readPending(store,wid,pid,actor)).toBeNull(); // same sessionStorage after F5
  const fresh=savePending(store,wid,pid,actor,{...planParsed(),planId:cid,planSha256:hash('6')},'fixture-key-0002');
  expect(fresh.planId).not.toBe(p.planId);expect(readPending(store,wid,pid,actor)).toEqual(fresh);expect(calls).toHaveLength(2);
 });
 it('only exact guarded repository rejections with matching HTTP and ProblemDetail status clear',async()=>{
  for(const [status,code] of [[409,'GSC_READ_FIXTURE_UNAVAILABLE'],[409,'GSC_READ_JOB_ACTIVE'],[409,'GSC_READ_JOB_LIMIT'],[429,'GSC_READ_JOB_RATE_LIMIT']] as const){
   const {store,p}=setup(),{error}=await failure(p,()=>problem(status,code));
   expect(settleRegistrationFailure(()=>store,wid,pid,actor,p,error)).toBe('REJECTED_CLEARED');expect(readPending(store,wid,pid,actor)).toBeNull();
  }
 });
 it('ambiguous errors, wrong status, missing body status, conflicting key or CSRF GET preserve exact attempt',async()=>{
  const ambiguous=[()=>problem(503,'GSC_READ_FIXTURE_UNAVAILABLE'),()=>problem(400,'GSC_READ_PLAN_STALE'),()=>problem(409,'GSC_READ_PLAN_STALE',503),()=>new Response(JSON.stringify({code:'GSC_READ_PLAN_STALE'}),{status:409,headers:{'content-type':'application/json'}}),()=>problem(409,'GSC_READ_IDEMPOTENCY_CONFLICT'),()=>problem(401,'GSC_READ_AUTH_REQUIRED'),()=>problem(403,'GSC_READ_OWNER_REQUIRED'),()=>problem(409,'INTERNAL_ERROR'),()=>new Response('not json',{status:409}),()=>Promise.reject(new TypeError('network')),()=>response({...queued,planId:cid})];
  for(const reply of ambiguous){const {store,p}=setup(),{error}=await failure(p,reply);expect(definitelyRejectedRegistration(error,pid)).toBe(false);expect(settleRegistrationFailure(()=>store,wid,pid,actor,p,error)).toBe('AMBIGUOUS');expect(readPending(store,wid,pid,actor)).toEqual(p);}
  const {store,p}=setup(),{error,calls}=await failure(p,()=>problem(409,'GSC_READ_PLAN_STALE'),()=>problem(409,'GSC_READ_PLAN_STALE'));
  expect(calls).toEqual(['/api/v1/csrf']);expect(settleRegistrationFailure(()=>store,wid,pid,actor,p,error)).toBe('AMBIGUOUS');expect(readPending(store,wid,pid,actor)).toEqual(p);
  vi.useFakeTimers();vi.setSystemTime(new Date(timestamp));vi.stubGlobal('fetch',vi.fn(async (url:string)=>url.endsWith('/csrf')?response({token:'fixture',headerName:'X-CSRF-Token',parameterName:'_csrf'}):problem(409,'GSC_READ_PLAN_STALE')));
  let previewError:unknown;try{await previewRead(wid,pid,cap(),true,actor,cid,selection,new AbortController().signal)}catch(e){previewError=e}
  expect(previewError).toBeDefined();expect(settleRegistrationFailure(()=>store,wid,pid,actor,p,previewError)).toBe('AMBIGUOUS');expect(readPending(store,wid,pid,actor)).toEqual(p);

 });
 it('stale rejection cannot erase different or unavailable storage record',async()=>{
  const {store,p}=setup(),{error}=await failure(p,()=>problem(409,'GSC_READ_PLAN_STALE'));
  expect(settleRegistrationFailure(()=>store,wid,pid,actor,{...p,key:'fixture-key-0002'},error)).toBe('REJECTED_STORAGE_FAULT');expect(readPending(store,wid,pid,actor)).toEqual(p);
  expect(settleRegistrationFailure(()=>{throw Error('storage unavailable')},wid,pid,actor,p,error)).toBe('REJECTED_STORAGE_FAULT');
 });
});
