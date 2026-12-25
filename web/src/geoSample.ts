import {ApiError,fetchJson,postJson} from './api';
import {bad,record,one,bool,integer,list,nullable,uuid,sha,utc,ticks,distinct,key,keyId,declarations,cellPlan,validateCells,validateWindow,authorized,sampleTrust,type CellKey,type Declarations,type CellPlan} from './geoSampleCore';
import {referenceFields,referenceKeys,parseResult,type SourceRef,type Result} from './geoSampleResult';
export {authorized};
export type Binding=Result['binding'];
export type Candidate=SourceRef&{key:CellKey};
function candidate(v:unknown):Candidate{const o=record(v,[...referenceKeys,'key']);return {...referenceFields(o),key:key(o.key)}}
function binding(v:unknown):Binding{
 const o=record(v,['workspaceId','projectId','configVersionId','catalogVersionId','connectorId','bindingRevision','providerOrganizationId','providerBrandId','providerPromptId','expectedDomainSha256']);
 function id(v:unknown){if(typeof v!=='string'||!/^[A-Za-z0-9_-]{1,128}$/.test(v))return bad();return v}
 return {workspaceId:uuid(o.workspaceId),projectId:uuid(o.projectId),configVersionId:uuid(o.configVersionId),catalogVersionId:one(o.catalogVersionId,['2026-12-23-v1']),connectorId:uuid(o.connectorId),bindingRevision:sha(o.bindingRevision),providerOrganizationId:id(o.providerOrganizationId),providerBrandId:id(o.providerBrandId),providerPromptId:uuid(o.providerPromptId),expectedDomainSha256:sha(o.expectedDomainSha256)}
}
export type Page={available:boolean;blockers:string[];binding:Binding|null;items:Candidate[];nextAfterId:string|null};
export function parsePage(v:unknown,workspace:string,project:string,afterId:string|null,limit:number):Page{
 const o=record(v,['available','blockers','binding','items','nextAfterId']);const p={available:bool(o.available),blockers:list(o.blockers,16,x=>one(x,['BINDING_UNAVAILABLE','CONFIG_UNAVAILABLE','CONFIG_DOMAIN_MISMATCH','CATALOG_UNAVAILABLE'])),binding:nullable(o.binding,binding),items:list(o.items,limit,candidate),nextAfterId:nullable(o.nextAfterId,uuid)};
 distinct(p.blockers);
 if(p.available?(!p.binding||p.blockers.length!==0):p.blockers.length===0||p.items.length!==0||p.nextAfterId!==null)return bad();
 if(p.binding&&(p.binding.workspaceId!==workspace||p.binding.projectId!==project))return bad();
 let prev=afterId;for(const c of p.items){if(prev!==null&&c.importId<=prev)return bad();prev=c.importId}
 if(p.nextAfterId!==null&&(p.items.length!==limit||p.nextAfterId!==prev))return bad();return p;
}
export function sameBinding(a:Binding,b:Binding){return JSON.stringify(a)===JSON.stringify(b)}
export type Selection={configVersionId:string;connectorId:string;bindingRevision:string;windowStart:string;windowEnd:string;declarations:Declarations;cells:CellPlan[]};
export function parseSelection(v:unknown,plannedAt:string):Selection{
 const o=record(v,['configVersionId','connectorId','bindingRevision','windowStart','windowEnd','declarations','cells']);
 const s={configVersionId:uuid(o.configVersionId),connectorId:uuid(o.connectorId),bindingRevision:sha(o.bindingRevision),windowStart:utc(o.windowStart),windowEnd:utc(o.windowEnd),declarations:declarations(o.declarations),cells:validateCells(list(o.cells,8,cellPlan))};validateWindow(s.windowStart,s.windowEnd,plannedAt);return s;
}
export function checkSelection(s:Selection,b:Binding,sources:Candidate[],now:string){
 s=parseSelection(s,now);
 if(s.configVersionId!==b.configVersionId||s.connectorId!==b.connectorId||s.bindingRevision!==b.bindingRevision||s.declarations.expectedPromptId!==b.providerPromptId)return bad();
 const refs=new Map(sources.map(c=>[c.importId,c])),runs:string[]=[];
 if(refs.size!==sources.length)return bad();
 for(const cell of s.cells)for(const id of cell.selectedImportIds){const c=refs.get(id);if(!c||keyId(c.key)!==keyId(cell.key)||ticks(c.observedAt)<ticks(s.windowStart)||ticks(c.observedAt)>=ticks(s.windowEnd)||ticks(c.fetchedAt)>ticks(now))return bad();runs.push(c.providerRunId)}
 distinct(runs);return s;
}
const canonical=(s:Selection)=>JSON.stringify({...s,cells:[...s.cells].map(c=>({...c,selectedImportIds:[...c.selectedImportIds].sort()})).sort((a,b)=>keyId(a.key).localeCompare(keyId(b.key)))});
const trustKeys=['sourceTrust','authorizesMetricPass'] as const;
type Trust={sourceTrust:typeof sampleTrust;authorizesMetricPass:false};
function trust(o:Record<string,unknown>):Trust{if(o.sourceTrust!==sampleTrust||o.authorizesMetricPass!==false)return bad();return {sourceTrust:sampleTrust,authorizesMetricPass:false}}
export type Plan=Trust&{planId:string;planSha256:string;createdAt:string;expiresAt:string;selection:Selection;result:Result};
export function parsePlan(v:unknown,b:Binding,s:Selection,sources:Candidate[]):Plan{
 const o=record(v,['planId','planSha256','createdAt','expiresAt','selection','result',...trustKeys]);
 const createdAt=utc(o.createdAt),expiresAt=utc(o.expiresAt),selection=parseSelection(o.selection,createdAt),result=parseResult(o.result);
 const p={...trust(o),planId:uuid(o.planId),planSha256:sha(o.planSha256),createdAt,expiresAt,selection,result};
 if(ticks(expiresAt)-ticks(createdAt)!==900000000000n||canonical(selection)!==canonical(s)||!sameBinding(b,result.binding)||ticks(result.plannedAt)!==ticks(createdAt)||ticks(result.windowStart)!==ticks(s.windowStart)||ticks(result.windowEnd)!==ticks(s.windowEnd)||JSON.stringify(result.declarations)!==JSON.stringify(s.declarations))return bad();
 const resultSelection={...selection,cells:result.cells.map(c=>({key:c.key,expectedCount:c.expectedCount,selectedImportIds:c.selected.map(a=>a.importId)}))};
 if(canonical(resultSelection)!==canonical(selection))return bad();
 const byId=new Map(sources.map(c=>[c.importId,c]));
 for(const cell of result.cells)for(const ref of cell.selected){const c=byId.get(ref.importId);if(!c||keyId(c.key)!==keyId(cell.key)||ref.normalizedSha256!==c.normalizedSha256||ref.providerRunId!==c.providerRunId||ticks(ref.observedAt)!==ticks(c.observedAt)||ticks(ref.fetchedAt)!==ticks(c.fetchedAt)||ref.eligible!==c.eligible||ref.answerState!==c.answerState)return bad()}
 return p;
}
export type Summary=Trust&{sampleId:string;planId:string;planSha256:string;resultSha256:string;createdAt:string};
const summaryKeys=['sampleId','planId','planSha256','resultSha256','createdAt',...trustKeys] as const;
function summaryFields(o:Record<string,unknown>):Summary{return {...trust(o),sampleId:uuid(o.sampleId),planId:uuid(o.planId),planSha256:sha(o.planSha256),resultSha256:sha(o.resultSha256),createdAt:utc(o.createdAt)}}
export function parseSummary(v:unknown){return summaryFields(record(v,summaryKeys))}
export type Detail=Summary&{result:Result};
export function parseDetail(v:unknown,workspace:string,project:string,sampleId:string):Detail{
 const o=record(v,[...summaryKeys,'result']);const d={...summaryFields(o),result:parseResult(o.result)};if(d.sampleId!==sampleId||d.result.binding.workspaceId!==workspace||d.result.binding.projectId!==project||ticks(d.createdAt)<ticks(d.result.plannedAt))return bad();return d;
}
export type History={items:Summary[];total:number};
export function parseHistory(v:unknown):History{const o=record(v,['items','total']);const h={items:list(o.items,100,parseSummary),total:integer(o.total,0,1000)};if(h.items.length!==Math.min(h.total,100))return bad();distinct(h.items.map(x=>x.sampleId));distinct(h.items.map(x=>x.planId));return h}
const base=(p:string)=>'/api/v1/projects/'+uuid(p);
export async function fetchCandidates(w:string,p:string,afterId:string|null,signal:AbortSignal){const limit=50;return parsePage(await fetchJson(base(p)+'/geo-sample-candidates?limit='+limit+(afterId?'&afterId='+uuid(afterId):''),signal,w),w,p,afterId,limit)}
export async function fetchHistory(w:string,p:string,signal:AbortSignal){return parseHistory(await fetchJson(base(p)+'/geo-samples',signal,w))}
export async function fetchDetail(w:string,p:string,id:string,signal:AbortSignal){return parseDetail(await fetchJson(base(p)+'/geo-samples/'+uuid(id),signal,w),w,p,id)}
export async function previewSample(w:string,p:string,owner:boolean,actor:string,b:Binding,s:Selection,sources:Candidate[],signal:AbortSignal){
 if(!authorized(owner,actor)||b.workspaceId!==w||b.projectId!==p)return bad();
 const selection=checkSelection(s,b,sources,new Date().toISOString());
 return parsePlan(await postJson(base(p)+'/geo-sample-plans',selection,signal,undefined,w),b,selection,sources);
}
export type Pending={planId:string;planSha256:string;key:string};
const storageKey=(w:string,p:string,a:string)=>{if(!authorized(true,a))return bad();return 'geo-sample-pending:'+uuid(w)+':'+uuid(p)+':'+a}
export function parsePending(v:unknown):Pending{const o=record(v,['planId','planSha256','key']);return {planId:uuid(o.planId),planSha256:sha(o.planSha256),key:uuid(o.key)}}
export function readPending(storage:Storage,w:string,p:string,a:string):Pending|null{const s=storage.getItem(storageKey(w,p,a));if(s===null)return null;if(s.length>1024)return bad();return parsePending(JSON.parse(s))}
export function savePending(storage:Storage,w:string,p:string,a:string,plan:Plan,k:string){if(readPending(storage,w,p,a)!==null)return bad();const v=parsePending({planId:plan.planId,planSha256:plan.planSha256,key:k});storage.setItem(storageKey(w,p,a),JSON.stringify(v));const saved=readPending(storage,w,p,a);if(!saved||JSON.stringify(saved)!==JSON.stringify(v))return bad();return v}
export function clearPending(storage:Storage,w:string,p:string,a:string,saved:Pending){const current=readPending(storage,w,p,a);if(!current||JSON.stringify(current)!==JSON.stringify(saved))return bad();storage.removeItem(storageKey(w,p,a));if(readPending(storage,w,p,a)!==null)return bad()}
export function matches(s:Summary,p:Pending){return s.planId===p.planId&&s.planSha256===p.planSha256}
export async function registerSample(w:string,p:string,owner:boolean,actor:string,saved:Pending,confirmed:boolean,signal:AbortSignal){
 if(!authorized(owner,actor)||!confirmed)return bad();const safe=parsePending(saved);const s=parseSummary(await postJson(base(p)+'/geo-samples',{planId:safe.planId,planSha256:safe.planSha256,confirmStoredGeoSample:true},signal,safe.key,w));if(!matches(s,safe))return bad();return s;
}

// Only exact registration POST ProblemDetail responses whose repository branch is
// reached after locked replay lookup and before insert can discard the saved key.
export function definitelyRejectedRegistration(error:unknown,p:string){
 return error instanceof ApiError&&error.request?.method==='POST'&&error.request.path===base(p)+'/geo-samples'&&error.problemStatusMatches&&(
 error.status===409&&['PLAN_EXPIRED','PLAN_STALE','HISTORY_LIMIT'].includes(error.problemCode??'')||error.status===429&&error.problemCode==='RATE_LIMIT');
}
export function settleRegistrationFailure(storage:()=>Storage,w:string,p:string,a:string,saved:Pending,error:unknown):'AMBIGUOUS'|'REJECTED_CLEARED'|'REJECTED_STORAGE_FAULT'{
 if(!definitelyRejectedRegistration(error,p))return 'AMBIGUOUS';
 try{clearPending(storage(),w,p,a,saved);return 'REJECTED_CLEARED'}catch{return 'REJECTED_STORAGE_FAULT'}
}

export async function fetchPendingPlan(w:string,p:string,owner:boolean,actor:string,saved:Pending,signal:AbortSignal){
 if(!authorized(owner,actor))return bad();const v=await fetchJson(base(p)+'/geo-sample-plans/'+uuid(saved.planId),signal,w);
 const o=record(v,['planId','planSha256','createdAt','expiresAt','selection','result',...trustKeys]);
 const r=parseResult(o.result),s=parseSelection(o.selection,utc(o.createdAt));
 if(r.binding.workspaceId!==w||r.binding.projectId!==p)return bad();
 const refs=r.cells.flatMap(c=>c.selected.map(({reportedBrandMentioned:_mention,withOwnDomainCitation:_citation,...ref})=>({...ref,key:c.key})));
 const plan=parsePlan(v,r.binding,s,refs);
 if(plan.planId!==saved.planId||plan.planSha256!==saved.planSha256)return bad();return plan;
}
