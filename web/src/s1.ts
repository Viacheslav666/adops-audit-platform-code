import {fetchJson, postJson} from './api';
import {expectedVersion} from './model';
export type Workspace={id:string;name:string;role:string};
export type Config={siteUrl:string;market:string;language:string;device:'DESKTOP'|'MOBILE';timezone:string;maxPages:number;maxDepth:number};
export type Project={id:string;workspaceId:string;name:string;createdAt:string;configVersionId:string;configVersion:number;config:Config};
export type ExecutionMode='PLAN_ONLY'|'FIXTURE_ONLY';
export type FixtureRef={id:string;revision:string;sha256:string;label:string};
export type FixtureManifest=FixtureRef&{supportedRuleIds:string[]};
type FixtureFields={fixture?:FixtureRef|null;supportedRuleIds?:string[];unsupportedRuleIds?:string[]};
export type Plan={planId:string;planHash:string;versions:{configVersionId:string;catalogVersionId:string};expiresAt:string;selected:number;expectedScope:Omit<Config,'timezone'>;reuse:0;missingSources:string[];newJobs:number;estimatedMaxCost:0;currency:'USD';moneyUnit:'USD_MICROS';actionsNeedingApproval:[];executionMode:ExecutionMode}&FixtureFields;
export const runStatuses=['QUEUED','RUNNING','COMPLETED_PARTIAL','CANCELLED','COMPLETED'] as const;
export type RunStatus=typeof runStatuses[number];
export type Run={runId:string;projectId:string;status:RunStatus;createdAt:string;configVersionId:string;catalogVersionId:string;selected:number;executionCounts:Record<string,number>;verdictCounts:Record<string,number>;executionMode:ExecutionMode;informative:number;coverage:{numerator:number;denominator:number;value:number|null};quality:number|null}&FixtureFields;
export type RunRule={ruleId:string;status:string;verdict:string|null;reason:string|null;complete?:boolean|null;reasonCodes?:string[];evidenceIds?:string[];missingSources?:string[]};
type List<T>={items:T[];total:number};
export const initialConfig:Config={siteUrl:'',market:'RU',language:'ru',device:'DESKTOP',timezone:'Europe/Moscow',maxPages:100,maxDepth:3};
const uuidPattern=/^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
const hashPattern=/^[0-9a-f]{64}$/;
const ruleIdPattern=/^[MFSNAX]-[A-Z]?[0-9]+[a-z]?$/;
const error=()=>new Error('Ответ S1 не соответствует контракту');
function object(v:unknown):Record<string,unknown>{if(!v||typeof v!=='object'||Array.isArray(v))throw error();return v as Record<string,unknown>}
function str(v:unknown):string{if(typeof v!=='string')throw error();return v}
function uuid(v:unknown):string{const s=str(v);if(!uuidPattern.test(s))throw error();return s}
function number(v:unknown):number{if(typeof v!=='number'||!Number.isSafeInteger(v)||v<0)throw error();return v}
function date(v:unknown):string{const s=str(v);if(!Number.isFinite(Date.parse(s)))throw error();return s}
function list<T>(v:unknown,parse:(item:unknown)=>T,bounded=false):List<T>{const o=object(v);if(!Array.isArray(o.items))throw error();const items=o.items.map(parse);const total=number(o.total);if(total<items.length||!bounded&&total!==items.length)throw error();return {items,total}}
function stringArray(v:unknown):string[]{if(!Array.isArray(v))throw error();return v.map(str)}
function scope(v:unknown):Omit<Config,'timezone'>{const o=object(v);if(o.device!=='DESKTOP'&&o.device!=='MOBILE')throw error();return {siteUrl:str(o.siteUrl),market:str(o.market),language:str(o.language),device:o.device,maxPages:number(o.maxPages),maxDepth:number(o.maxDepth)}}
export function parseConfig(v:unknown):Config {return {...scope(v),timezone:str(object(v).timezone)}}
function workspace(v:unknown):Workspace{const o=object(v);return{id:uuid(o.id),name:str(o.name),role:str(o.role)}}
function project(v:unknown):Project{const o=object(v);return{id:uuid(o.id),workspaceId:uuid(o.workspaceId),name:str(o.name),createdAt:date(o.createdAt),configVersionId:uuid(o.configVersionId),configVersion:number(o.configVersion),config:parseConfig(o.config)}}
export function parseProject(v:unknown,workspaceId:string):Project{const p=project(v);if(p.workspaceId!==workspaceId)throw error();return p}
const verdicts=['PASS','FAIL','PARTIAL','NO_DATA'];
const validExecution=['QUEUED','RUNNING','COMPLETED','ERROR','SKIPPED','CANCELLED'];
function ruleIds(v:unknown){const ids=stringArray(v);if(ids.some(id=>!ruleIdPattern.test(id))||new Set(ids).size!==ids.length)throw error();return ids}
function fixtureRef(v:unknown):FixtureRef{const o=object(v),id=str(o.id),revision=str(o.revision),sha256=str(o.sha256),label=str(o.label);if(!id||!revision||!label||!hashPattern.test(sha256))throw error();return {id,revision,sha256,label}}
function manifest(v:unknown):FixtureManifest{return {...fixtureRef(v),supportedRuleIds:ruleIds(object(v).supportedRuleIds)}}
export function parseFixtures(v:unknown):FixtureManifest[]{const items=list(v,manifest).items;if(new Set(items.map(f=>f.id)).size!==items.length)throw error();return items}
function fixtureFields(o:Record<string,unknown>,mode:ExecutionMode,selected:number,selectedIds?:string[],expected?:FixtureManifest):FixtureFields{
 if(mode==='PLAN_ONLY'&&o.fixture===undefined&&o.supportedRuleIds===undefined&&o.unsupportedRuleIds===undefined)return {}; // Legacy S1a responses only; never permits fixture results.
 const supportedRuleIds=ruleIds(o.supportedRuleIds),unsupportedRuleIds=ruleIds(o.unsupportedRuleIds),all=[...supportedRuleIds,...unsupportedRuleIds];
 if(all.length!==selected||new Set(all).size!==selected||selectedIds&&selectedIds.some(id=>!all.includes(id)))throw error();
 if(mode==='PLAN_ONLY'){if(o.fixture!==null||supportedRuleIds.length)throw error();return {fixture:null,supportedRuleIds,unsupportedRuleIds}}
 const fixture=fixtureRef(o.fixture);
 if(expected&&(fixture.id!==expected.id||fixture.revision!==expected.revision||fixture.sha256!==expected.sha256||fixture.label!==expected.label||supportedRuleIds.some(id=>!expected.supportedRuleIds.includes(id))||unsupportedRuleIds.some(id=>expected.supportedRuleIds.includes(id))))throw error();
 return {fixture,supportedRuleIds,unsupportedRuleIds}
}
export function parsePlan(v:unknown,p:Project,ids:string[],mode:ExecutionMode='PLAN_ONLY',expected?:FixtureManifest):Plan{
 const o=object(v),ver=object(o.versions);
 if(o.executionMode!==mode||o.estimatedMaxCost!==0||o.currency!=='USD'||o.moneyUnit!=='USD_MICROS'||o.reuse!==0||!Array.isArray(o.actionsNeedingApproval)||o.actionsNeedingApproval.length||ver.configVersionId!==p.configVersionId||ver.catalogVersionId!==expectedVersion||number(o.selected)!==ids.length||!ids.length||number(o.newJobs)!==ids.length||!hashPattern.test(str(o.planHash)))throw error();
 const expectedScope=scope(o.expectedScope),missingSources=stringArray(o.missingSources);
 if(mode==='PLAN_ONLY'&&!missingSources.includes('AUDIT_EXECUTION_NOT_IMPLEMENTED')||Object.entries(expectedScope).some(([k,val])=>p.config[k as keyof Config]!==val)||mode==='FIXTURE_ONLY'&&!expected)throw error();
 return {planId:uuid(o.planId),planHash:str(o.planHash),versions:{configVersionId:p.configVersionId,catalogVersionId:expectedVersion},expiresAt:date(o.expiresAt),selected:ids.length,expectedScope,reuse:0,missingSources,newJobs:number(o.newJobs),estimatedMaxCost:0,currency:'USD',moneyUnit:'USD_MICROS',actionsNeedingApproval:[],executionMode:mode,...fixtureFields(o,mode,ids.length,ids,expected)};
}
function countMap(v:unknown):Record<string,number>{return Object.fromEntries(Object.entries(object(v)).map(([k,val])=>[k,number(val)]))}
function proportion(v:unknown,numerator:number,denominator:number):number|null{
 if(denominator===0){if(v!==null)throw error();return null}
 if(typeof v!=='number'||!Number.isFinite(v)||v<0||v>1||Math.abs(v-numerator/denominator)>0.0001)throw error();return v
}
export function parseRun(v:unknown,projectId:string):Run{
 const o=object(v),coverage=object(o.coverage);
 const selected=number(o.selected),executionCounts=countMap(o.executionCounts),verdictCounts=countMap(o.verdictCounts);
 const terminal=['COMPLETED_PARTIAL','CANCELLED','COMPLETED'].includes(str(o.status)),mode=o.executionMode;
 if(mode!=='PLAN_ONLY'&&mode!=='FIXTURE_ONLY'||selected===0||Object.keys(executionCounts).some(k=>!validExecution.includes(k))||Object.values(executionCounts).reduce((a,b)=>a+b,0)!==selected||Object.values(verdictCounts).reduce((a,b)=>a+b,0)>selected||terminal&&((executionCounts.QUEUED??0)+(executionCounts.RUNNING??0)!==0||Object.values(verdictCounts).reduce((a,b)=>a+b,0)!==selected))throw error();
 if(o.projectId!==projectId||!runStatuses.includes(o.status as RunStatus)||o.catalogVersionId!==expectedVersion)throw error();
 const informative=number(o.informative),numerator=number(coverage.numerator),denominator=number(coverage.denominator);
 if(numerator!==informative||informative>denominator||denominator!==selected-(verdictCounts.NOT_APPLICABLE??0))throw error();
 let value:number|null,quality:number|null;
 if(mode==='PLAN_ONLY'){
  if(o.status==='COMPLETED'||informative!==0||o.quality!==null||coverage.value!==0||Object.entries(verdictCounts).some(([key,val])=>key!=='NO_DATA'&&val>0))throw error();value=0;quality=null;
 }else{
  if(Object.entries(verdictCounts).some(([k,n])=>!verdicts.includes(k)&&(!['NOT_APPLICABLE','MANUAL_REVIEW'].includes(k)||n!==0))||informative>(verdictCounts.PASS??0)+(verdictCounts.FAIL??0))throw error();
  value=proportion(coverage.value,informative,denominator);
  if(informative===0){if(o.quality!==null)throw error();quality=null}
  else {if(typeof o.quality!=='number'||!Number.isFinite(o.quality)||o.quality<0||o.quality>1)throw error();quality=o.quality}
 }
 return {runId:uuid(o.runId),projectId,status:o.status as RunStatus,createdAt:date(o.createdAt),configVersionId:uuid(o.configVersionId),catalogVersionId:expectedVersion,selected,executionCounts,verdictCounts,executionMode:mode,informative,coverage:{numerator,denominator,value},quality,...fixtureFields(o,mode,selected)};
}
function validFixtureRule(r:RunRule):boolean{
 if(r.status==='QUEUED'||r.status==='RUNNING')return r.verdict===null&&r.complete===null&&(r.evidenceIds?.length??0)===0;
 if(r.verdict===null||r.complete===null||r.complete===undefined)return false;
 if(['ERROR','SKIPPED','CANCELLED'].includes(r.status))return r.verdict==='NO_DATA'&&r.complete===false&&(r.evidenceIds?.length??0)===0;
 if(r.verdict==='PASS')return r.status==='COMPLETED'&&r.complete===true&&(r.missingSources?.length??0)===0&&(r.evidenceIds?.length??0)>0;
 if(r.verdict==='NO_DATA')return r.complete===false;
 if(r.verdict==='PARTIAL')return r.status==='COMPLETED'&&r.complete===false&&(r.evidenceIds?.length??0)>0;
 return r.verdict==='FAIL'&&r.status==='COMPLETED'&&(r.evidenceIds?.length??0)>0&&(!r.complete||(r.missingSources?.length??0)===0);
}
function runRule(v:unknown):RunRule{
 const o=object(v),ruleId=str(o.ruleId),status=str(o.status),verdict=o.verdict,reason=o.reason;
 if(!ruleIdPattern.test(ruleId)||!validExecution.includes(status)||verdict!==null&&!verdicts.includes(str(verdict))||reason!==null&&typeof reason!=='string')throw error();
 const base={ruleId,status,verdict:verdict as string|null,reason:reason as string|null};
 if(o.complete===undefined&&o.reasonCodes===undefined&&o.evidenceIds===undefined&&o.missingSources===undefined)return base;
 if(o.complete!==null&&typeof o.complete!=='boolean'||(status==='QUEUED'||status==='RUNNING')!==(o.complete===null)||o.complete===null&&verdict!==null||o.complete===true&&!['PASS','FAIL'].includes(str(verdict)))throw error();
 const evidenceIds=stringArray(o.evidenceIds).map(uuid);if(new Set(evidenceIds).size!==evidenceIds.length)throw error();
 const parsed={...base,complete:o.complete as boolean|null,reasonCodes:stringArray(o.reasonCodes),evidenceIds,missingSources:stringArray(o.missingSources)};
 if(!validFixtureRule(parsed))throw error();return parsed
}
const path='/api/v1';
const projectPath=(id:string)=>path+'/projects/'+uuid(id);
export async function listWorkspaces(signal:AbortSignal){return list(await fetchJson(path+'/workspaces',signal),workspace).items}
export async function listProjects(w:string,signal:AbortSignal){return list(await fetchJson(path+'/projects',signal,w),p=>parseProject(p,w),true)}
export async function getProject(w:string,id:string,signal:AbortSignal){const p=parseProject(await fetchJson(projectPath(id),signal,w),w);if(p.id!==id)throw error();return p}
export async function createProject(w:string,name:string,config:Config,signal:AbortSignal){return parseProject(await postJson(path+'/projects',{name,config},signal,undefined,w),w)}
export async function nextConfig(w:string,id:string,expectedVersionId:string,config:Config,signal:AbortSignal){const p=parseProject(await postJson(projectPath(id)+'/config-versions',{expectedVersionId,config},signal,undefined,w),w);if(p.id!==id)throw error();return p}
export async function listFixtures(w:string,signal:AbortSignal){return parseFixtures(await fetchJson(path+'/fixtures',signal,w))}
export async function planRun(w:string,p:Project,ruleIds:string[],signal:AbortSignal,fixture?:FixtureManifest){return parsePlan(await postJson(projectPath(p.id)+'/run-plans',{configVersionId:p.configVersionId,ruleIds,...(fixture?{executionMode:'FIXTURE_ONLY',fixtureId:fixture.id}:{})},signal,undefined,w),p,ruleIds,fixture?'FIXTURE_ONLY':'PLAN_ONLY',fixture)}
export async function startRun(w:string,id:string,pending:PendingLaunch,signal:AbortSignal){const r=parseRun(await postJson(projectPath(id)+'/runs',{planId:pending.planId,planHash:pending.planHash},signal,pending.key,w),id);if(r.executionMode!==(pending.fixture?'FIXTURE_ONLY':'PLAN_ONLY')||pending.fixture&&(!r.fixture||JSON.stringify(r.fixture)!==JSON.stringify(pending.fixture)))throw error();
 const e=pending.expected;if(e&&(r.configVersionId!==e.configVersionId||r.catalogVersionId!==e.catalogVersionId||r.selected!==e.selected||e.supportedRuleIds&&(!r.supportedRuleIds||e.supportedRuleIds.length!==r.supportedRuleIds.length||e.supportedRuleIds.some(id=>!r.supportedRuleIds?.includes(id)))||e.unsupportedRuleIds&&(!r.unsupportedRuleIds||e.unsupportedRuleIds.length!==r.unsupportedRuleIds.length||e.unsupportedRuleIds.some(id=>!r.unsupportedRuleIds?.includes(id)))))throw error();return r}
export async function listRuns(w:string,id:string,signal:AbortSignal){return list(await fetchJson(projectPath(id)+'/runs',signal,w),v=>parseRun(v,id),true)}
export async function getRun(w:string,id:string,runId:string,signal:AbortSignal){const r=parseRun(await fetchJson(projectPath(id)+'/runs/'+uuid(runId),signal,w),id);if(r.runId!==runId)throw error();return r}
export async function cancelRun(w:string,id:string,runId:string,signal:AbortSignal){const r=parseRun(await postJson(path+'/runs/'+uuid(runId)+'/cancel',{},signal,undefined,w),id);if(r.runId!==runId)throw error();return r}
export async function getRunRules(w:string,id:string,runId:string,signal:AbortSignal){const items=list(await fetchJson(projectPath(id)+'/runs/'+uuid(runId)+'/rules',signal,w),runRule).items;if(new Set(items.map(r=>r.ruleId)).size!==items.length)throw error();return items}
export type PendingLaunch={planId:string;planHash:string;key:string;fixture?:FixtureRef;expected?:{configVersionId:string;catalogVersionId:string;selected:number;supportedRuleIds?:string[];unsupportedRuleIds?:string[]}};
export function pendingStorageKey(w:string,id:string,actor:string){return 'adops:s1:pending:'+encodeURIComponent(actor)+':'+uuid(w)+':'+uuid(id)}
export function readPending(storage:Storage,w:string,id:string,actor:string):PendingLaunch|null{
 const raw=storage.getItem(pendingStorageKey(w,id,actor));if(raw===null)return null;
 const o=object(JSON.parse(raw));const key=str(o.key);
 if(!/^[A-Za-z0-9._:-]{16,128}$/.test(key)||!hashPattern.test(str(o.planHash)))throw error();
 const expected=o.expected===undefined?undefined:object(o.expected);const selection=expected?number(expected.selected):0;
 if(expected&&(expected.catalogVersionId!==expectedVersion||selection===0))throw error();
 const split=expected&&expected.supportedRuleIds!==undefined&&expected.unsupportedRuleIds!==undefined?{supportedRuleIds:ruleIds(expected.supportedRuleIds),unsupportedRuleIds:ruleIds(expected.unsupportedRuleIds)}:undefined;
 if(split&&(new Set([...split.supportedRuleIds,...split.unsupportedRuleIds]).size!==selection||split.supportedRuleIds.length+split.unsupportedRuleIds.length!==selection))throw error();
 return {planId:uuid(o.planId),planHash:str(o.planHash),key,...(o.fixture===undefined?{}:{fixture:fixtureRef(o.fixture)}),...(expected?{expected:{configVersionId:uuid(expected.configVersionId),catalogVersionId:str(expected.catalogVersionId),selected:selection,...split}}:{})};
}
export function savePending(storage:Storage,w:string,id:string,plan:Plan,key:string,actor:string):PendingLaunch{
 const existing=readPending(storage,w,id,actor);
 if(existing){if(existing.planId!==plan.planId||existing.planHash!==plan.planHash)throw Error('Есть непроверенная попытка запуска');return existing}
 const pending:PendingLaunch={planId:plan.planId,planHash:plan.planHash,key,...(plan.fixture?{fixture:plan.fixture}:{}),expected:{...plan.versions,selected:plan.selected,...(plan.supportedRuleIds&&plan.unsupportedRuleIds?{supportedRuleIds:plan.supportedRuleIds,unsupportedRuleIds:plan.unsupportedRuleIds}:{})}};storage.setItem(pendingStorageKey(w,id,actor),JSON.stringify(pending));return pending;
}
export function clearPending(storage:Storage,w:string,id:string,actor:string){storage.removeItem(pendingStorageKey(w,id,actor))}
export function isConsistentRunSnapshot(run:Run,rules:RunRule[]):boolean{
 if(rules.length!==run.selected||new Set(rules.map(r=>r.ruleId)).size!==rules.length)return false;
 const execution:Record<string,number>={},verdicts:Record<string,number>={};
 for(const rule of rules){execution[rule.status]=(execution[rule.status]??0)+1;if(rule.verdict!==null)verdicts[rule.verdict]=(verdicts[rule.verdict]??0)+1;}
 function equalCounts(a:Record<string,number>,b:Record<string,number>){return [...new Set([...Object.keys(a),...Object.keys(b)])].every(k=>(a[k]??0)===(b[k]??0))}
 if(!equalCounts(execution,run.executionCounts)||!equalCounts(verdicts,run.verdictCounts))return false;
 if(run.executionMode==='PLAN_ONLY')return rules.every(r=>r.verdict===null||r.verdict==='NO_DATA');
 const selected=[...(run.supportedRuleIds??[]),...(run.unsupportedRuleIds??[])];
 if(rules.some(r=>!validFixtureRule(r)||!selected.includes(r.ruleId)||run.unsupportedRuleIds?.includes(r.ruleId)&&!['QUEUED','RUNNING','SKIPPED','CANCELLED'].includes(r.status)))return false;
 const ids=rules.flatMap(r=>r.evidenceIds??[]);if(new Set(ids).size!==ids.length)return false;
 const informative=rules.filter(r=>r.complete&&['PASS','FAIL'].includes(r.verdict??'')).length;
 const pass=rules.filter(r=>r.complete&&r.verdict==='PASS').length;
 if(run.status==='COMPLETED'&&informative!==run.coverage.denominator)return false;
 if(rules.some(r=>r.complete===true&&(r.missingSources?.length??0)>0))return false;
 return informative===run.informative&&(informative===0?run.quality===null:run.quality!==null&&Math.abs(run.quality-pass/informative)<0.0001);
}
// A run and its rule list are independently read snapshots. An active worker
// may commit between *every* pair during a busy transition. Keep strict
// validation, but wait for a coherent pair rather than stop selected-run polling.
const RUN_SNAPSHOT_BATCHES=8,RUN_SNAPSHOT_RETRY_MS=1500;
function waitForSnapshotRetry(signal:AbortSignal):Promise<void>{
 return new Promise((resolve,reject)=>{
  if(signal.aborted){reject(signal.reason);return}
  const timer=setTimeout(()=>{signal.removeEventListener('abort',abort);resolve()},RUN_SNAPSHOT_RETRY_MS);
  function abort(){clearTimeout(timer);signal.removeEventListener('abort',abort);reject(signal.reason)}
  signal.addEventListener('abort',abort,{once:true});
 })
}
export async function loadRunSnapshot(w:string,id:string,runId:string,signal:AbortSignal){
 for(let batch=0;batch<RUN_SNAPSHOT_BATCHES;batch++){
  for(let attempt=0;attempt<3;attempt++){
   signal.throwIfAborted();
   const run=await getRun(w,id,runId,signal);
   const rules=await getRunRules(w,id,runId,signal);
   if(isConsistentRunSnapshot(run,rules))return {run,rules};
   if((run.status==='COMPLETED_PARTIAL'||run.status==='CANCELLED'||run.status==='COMPLETED')&&rules.every(r=>r.status!=='QUEUED'&&r.status!=='RUNNING'))throw Error('Состояние завершённого запуска не соответствует результатам; обновите данные');
  }
  if(batch+1<RUN_SNAPSHOT_BATCHES)await waitForSnapshotRetry(signal);
 }
 throw Error('Состояние очереди изменилось; обновите данные');
}

export type Evidence={evidenceId:string;ruleId:string;probeId:string;source:string;observedAt:string;fetchedAt:string;artifactSha256:string;artifactType:string;artifactBytes:number;normalizerRevision:string};
export function parseEvidence(v:unknown):Evidence{
 const o=object(v),artifactSha256=str(o.artifactSha256),ruleId=str(o.ruleId);if(!ruleIdPattern.test(ruleId)||!hashPattern.test(artifactSha256))throw error();
 const observedAt=date(o.observedAt),fetchedAt=date(o.fetchedAt),source=str(o.source),artifactType=str(o.artifactType),artifactBytes=number(o.artifactBytes),normalizerRevision=str(o.normalizerRevision);
 if(Date.parse(observedAt)>Date.parse(fetchedAt)||Date.parse(observedAt)<0||!['FIXTURE_HTTP','FIXTURE_TLS'].includes(source)||!['JSON','TEXT','HTML','XML','BINARY','X509'].includes(artifactType)||artifactBytes>4*1024*1024||!/^[a-z0-9][a-z0-9._-]{0,63}$/.test(normalizerRevision))throw error();
 return {evidenceId:uuid(o.evidenceId),ruleId,probeId:uuid(o.probeId),source,observedAt,fetchedAt,artifactSha256,artifactType,artifactBytes,normalizerRevision}
}
export async function getRunEvidence(w:string,id:string,runId:string,signal:AbortSignal):Promise<Evidence[]>{
 const items=list(await fetchJson(projectPath(id)+'/runs/'+uuid(runId)+'/evidence',signal,w),parseEvidence).items;
 if(new Set(items.map(e=>e.evidenceId)).size!==items.length)throw error();return items
}

export function consistentEvidence(rules:RunRule[],items:Evidence[]):boolean{
 const owners=new Map<string,string>();
 for(const rule of rules)for(const id of rule.evidenceIds??[]){if(owners.has(id))return false;owners.set(id,rule.ruleId)}
 return owners.size===items.length&&new Set(items.map(item=>item.evidenceId)).size===items.length&&items.every(item=>owners.get(item.evidenceId)===item.ruleId)
}

