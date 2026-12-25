import {ApiError,fetchJson,postJson} from './api';
import {bad,record,one,bool,integer,bounded,nullable,uuid,sha,utc,distinct,permission,propertyType,endpoint,parseReceipt,type Endpoint,type Permission,type PropertyType,type Receipt} from './gscReadReceipt';
import type {GrantStatus} from './gscGrant';

const grants=['NOT_CONNECTED','ACTIVE','EXPIRED','BLOCKED_STALE','REAUTH_REQUIRED','REVOKED'] as const;
const blockers=['GSC_READ_FIXTURE_DISABLED','GSC_READ_BINDING_STALE','GSC_GRANT_NOT_ACTIVE','GSC_GRANT_OWNER_MISMATCH','GSC_SCOPE_INELIGIBLE'] as const;
const statuses=['QUEUED','RUNNING','COMPLETED','FAILED','UNKNOWN_OUTCOME','CANCELLED'] as const;
const reasons=['USER_CANCELLED','GRANT_REVOKED','GRANT_EXPIRED','GRANT_STALE','GRANT_REAUTH_REQUIRED','OWNER_STALE','READ_DESCRIPTOR_STALE','QUEUE_EXPIRED','LEASE_EXPIRED_BEFORE_DISPATCH','DISPATCH_NOT_STARTED','REFRESH_UNKNOWN_OUTCOME','REFRESH_INVALID_GRANT','REFRESH_INVALID_RESPONSE','REFRESH_SCOPE_DENIED','REFRESH_CRYPTO_REJECTED','TOKEN_LIFETIME_INSUFFICIENT','PROPERTY_MISMATCH','PROPERTY_DENIED','PERMISSION_CHANGED','AUTH_OR_QUOTA_DENIED','HTTP_401','QUOTA_LIMIT','HTTP_429','REDIRECT_DENIED','PROVIDER_ERROR','INVALID_RESPONSE','BODY_LIMIT','DEADLINE','READ_UNKNOWN_OUTCOME','INTERNAL_ERROR'] as const;
export type JobStatus=typeof statuses[number];
export type JobReason=typeof reasons[number];
const Caps={maxApprovedTargets:100,maxInspectionTargets:20,maxSitemapDetails:5,maxLogicalReads:28,maxRefreshCalls:1,maxPhysicalCalls:29,maxTotalBytes:4194304,maxReadBytes:1048576,maxRefreshBytes:16384,maxRunSeconds:120,maxCallSeconds:10,inspectionReservationsPerPropertyClientUtcDay:100,maxJobsPerHour:10,maxJobHistory:1000,planTtlSeconds:900} as const;
type Caps=typeof Caps;
export const readCaps=Caps;
function caps(v:unknown):Caps{const keys=Object.keys(Caps) as (keyof Caps)[];const o=record(v,keys);if(keys.some(k=>o[k]!==Caps[k]))return bad();return Caps;}
const trustKeys=['sourceTrust','productionEligible','authorizesMetricPass'] as const;
type Trust={sourceTrust:'FIXTURE_ONLY';productionEligible:false;authorizesMetricPass:false};
function parseTrust(o:Record<string,unknown>):Trust{if(o.sourceTrust!=='FIXTURE_ONLY'||o.productionEligible!==false||o.authorizesMetricPass!==false)return bad();return {sourceTrust:'FIXTURE_ONLY',productionEligible:false,authorizesMetricPass:false}}
export type Target={scopeOrdinal:number;urlSha256:string};
function target(v:unknown):Target{const o=record(v,['scopeOrdinal','urlSha256']);return {scopeOrdinal:integer(o.scopeOrdinal,1,100),urlSha256:sha(o.urlSha256)}}
function targets(v:unknown,max:number,contiguous=false):Target[]{
 const a=bounded(v,max,target);distinct(a.map(t=>t.urlSha256));let prev=0;for(const t of a){if(t.scopeOrdinal<=prev||contiguous&&t.scopeOrdinal!==prev+1)return bad();prev=t.scopeOrdinal;}return a;
}
export type Capability=Trust&{available:boolean;configVersionId:string|null;scopeVersionId:string|null;scopeSha256:string|null;propertyType:PropertyType|null;propertySha256:string|null;grantId:string|null;grantGeneration:number|null;grantStatus:GrantStatus;grantPermissionLevel:Permission|null;grantVerifiedAt:string|null;grantEffectiveExpiresAt:string|null;grantBindingRevision:string|null;readBindingRevision:string|null;approvedTargets:Target[];blockers:(typeof blockers[number])[];caps:Caps};
export function parseCapability(v:unknown):Capability{
 const o=record(v,['available',...trustKeys,'configVersionId','scopeVersionId','scopeSha256','propertyType','propertySha256','grantId','grantGeneration','grantStatus','grantPermissionLevel','grantVerifiedAt','grantEffectiveExpiresAt','grantBindingRevision','readBindingRevision','approvedTargets','blockers','caps']);
 const a:Capability={...parseTrust(o),available:bool(o.available),configVersionId:nullable(o.configVersionId,uuid),scopeVersionId:nullable(o.scopeVersionId,uuid),scopeSha256:nullable(o.scopeSha256,sha),propertyType:nullable(o.propertyType,propertyType),propertySha256:nullable(o.propertySha256,sha),grantId:nullable(o.grantId,uuid),grantGeneration:nullable(o.grantGeneration,x=>integer(x,1,1000)),grantStatus:one(o.grantStatus,grants),grantPermissionLevel:nullable(o.grantPermissionLevel,permission),grantVerifiedAt:nullable(o.grantVerifiedAt,utc),grantEffectiveExpiresAt:nullable(o.grantEffectiveExpiresAt,utc),grantBindingRevision:nullable(o.grantBindingRevision,sha),readBindingRevision:nullable(o.readBindingRevision,sha),approvedTargets:targets(o.approvedTargets,100,true),blockers:bounded(o.blockers,16,x=>one(x,blockers)),caps:caps(o.caps)};
 distinct(a.blockers);
 const required=[a.configVersionId,a.scopeVersionId,a.scopeSha256,a.propertyType,a.propertySha256,a.grantId,a.grantGeneration,a.grantPermissionLevel,a.grantVerifiedAt,a.grantEffectiveExpiresAt,a.grantBindingRevision,a.readBindingRevision];
 if(a.available&&(required.some(x=>x===null)||a.blockers.length!==0||a.grantStatus!=='ACTIVE'||a.approvedTargets.length===0)||!a.available&&a.blockers.length===0)return bad();
 if(a.grantStatus==='NOT_CONNECTED'&&[a.grantId,a.grantGeneration,a.grantPermissionLevel,a.grantVerifiedAt,a.grantEffectiveExpiresAt].some(x=>x!==null))return bad();
 if(a.grantVerifiedAt!==null&&a.grantEffectiveExpiresAt!==null&&Date.parse(a.grantEffectiveExpiresAt)<=Date.parse(a.grantVerifiedAt))return bad();
 return a;
}
export function authorized(owner:boolean,actor:string){return owner&&/^oidc:[0-9a-f]{64}$/.test(actor)}
export function canPlan(c:Capability,owner:boolean,actor:string,config:string,clock=Date.now()){
 return authorized(owner,actor)&&c.available&&c.grantStatus==='ACTIVE'&&c.configVersionId===config&&c.grantEffectiveExpiresAt!==null&&Date.parse(c.grantEffectiveExpiresAt)>clock;
}
export type Selection={inspectionTargetOrdinals:number[];includeSitemapList:boolean;sitemapDetailTargetOrdinals:number[]};
export type PlanBody=Selection&{configVersionId:string;scopeVersionId:string;scopeSha256:string;grantId:string;grantGeneration:number;propertySha256:string;grantBindingRevision:string;readBindingRevision:string};
export function planBody(c:Capability,owner:boolean,actor:string,config:string,s:Selection,clock=Date.now()):PlanBody{
 if(!canPlan(c,owner,actor,config,clock))return bad();
 const ord=(a:unknown,max:number)=>{const a2=bounded(a,max,x=>integer(x,1,100));distinct(a2);if(a2.some(x=>!c.approvedTargets.some(t=>t.scopeOrdinal===x)))return bad();return a2.sort((x,y)=>x-y)};
 const inspectionTargetOrdinals=ord(s.inspectionTargetOrdinals,20),sitemapDetailTargetOrdinals=ord(s.sitemapDetailTargetOrdinals,5),includeSitemapList=bool(s.includeSitemapList);
 if(inspectionTargetOrdinals.length+sitemapDetailTargetOrdinals.length+(includeSitemapList?1:0)===0)return bad();
 return {configVersionId:c.configVersionId!,scopeVersionId:c.scopeVersionId!,scopeSha256:c.scopeSha256!,grantId:c.grantId!,grantGeneration:c.grantGeneration!,propertySha256:c.propertySha256!,grantBindingRevision:c.grantBindingRevision!,readBindingRevision:c.readBindingRevision!,inspectionTargetOrdinals,includeSitemapList,sitemapDetailTargetOrdinals};
}
export type Plan=Trust&{planId:string;planSha256:string;createdAt:string;expiresAt:string;grantId:string;generation:number;propertySha256:string;configVersionId:string;scopeVersionId:string;scopeSha256:string;grantBindingRevision:string;readBindingRevision:string;approvedInventorySha256:string;selectionSha256:string;inspectionTargets:Target[];sitemapDetailTargets:Target[];includeSitemapList:boolean;expectedReadCount:number;expectedRefreshCount:1;expectedMaxPhysicalCalls:number;caps:Caps};
export function parsePlan(v:unknown,c:Capability,b:PlanBody):Plan{
 const o=record(v,['planId','planSha256','createdAt','expiresAt','grantId','generation','propertySha256','configVersionId','scopeVersionId','scopeSha256','grantBindingRevision','readBindingRevision','approvedInventorySha256','selectionSha256','inspectionTargets','sitemapDetailTargets','includeSitemapList','expectedReadCount','expectedRefreshCount','expectedMaxPhysicalCalls','caps',...trustKeys]);
 if(o.expectedRefreshCount!==1)return bad();
 const a:Plan={...parseTrust(o),planId:uuid(o.planId),planSha256:sha(o.planSha256),createdAt:utc(o.createdAt),expiresAt:utc(o.expiresAt),grantId:uuid(o.grantId),generation:integer(o.generation,1,1000),propertySha256:sha(o.propertySha256),configVersionId:uuid(o.configVersionId),scopeVersionId:uuid(o.scopeVersionId),scopeSha256:sha(o.scopeSha256),grantBindingRevision:sha(o.grantBindingRevision),readBindingRevision:sha(o.readBindingRevision),approvedInventorySha256:sha(o.approvedInventorySha256),selectionSha256:sha(o.selectionSha256),inspectionTargets:targets(o.inspectionTargets,20),sitemapDetailTargets:targets(o.sitemapDetailTargets,5),includeSitemapList:bool(o.includeSitemapList),expectedReadCount:integer(o.expectedReadCount,3,28),expectedRefreshCount:1,expectedMaxPhysicalCalls:integer(o.expectedMaxPhysicalCalls,4,29),caps:caps(o.caps)};
 if(Date.parse(a.expiresAt)-Date.parse(a.createdAt)!==900000||a.grantId!==b.grantId||a.generation!==b.grantGeneration||a.propertySha256!==b.propertySha256||a.configVersionId!==b.configVersionId||a.scopeVersionId!==b.scopeVersionId||a.scopeSha256!==b.scopeSha256||a.grantBindingRevision!==b.grantBindingRevision||a.readBindingRevision!==b.readBindingRevision||a.includeSitemapList!==b.includeSitemapList)return bad();
 const exact=(actual:Target[],ord:number[])=>actual.length===ord.length&&actual.every((t,i)=>t.scopeOrdinal===ord[i]&&c.approvedTargets.some(x=>x.scopeOrdinal===t.scopeOrdinal&&x.urlSha256===t.urlSha256));
 if(!exact(a.inspectionTargets,b.inspectionTargetOrdinals)||!exact(a.sitemapDetailTargets,b.sitemapDetailTargetOrdinals)||a.expectedReadCount!==a.inspectionTargets.length+a.sitemapDetailTargets.length+(a.includeSitemapList?1:0)+2||a.expectedMaxPhysicalCalls!==a.expectedReadCount+1)return bad();return a;
}
export function planCurrent(p:Plan,c:Capability,owner:boolean,actor:string,config:string,clock=Date.now()){
 return canPlan(c,owner,actor,config,clock)&&p.grantId===c.grantId&&p.generation===c.grantGeneration&&p.propertySha256===c.propertySha256&&p.configVersionId===c.configVersionId&&p.scopeVersionId===c.scopeVersionId&&p.scopeSha256===c.scopeSha256&&p.grantBindingRevision===c.grantBindingRevision&&p.readBindingRevision===c.readBindingRevision&&Date.parse(p.expiresAt)>clock;
}
export type Job=Trust&{jobId:string;planId:string;planSha256:string;status:JobStatus;reason:JobReason|null;createdAt:string;startedAt:string|null;finishedAt:string|null;expectedReadCount:number;refreshReservedCount:number;refreshDispatchCount:number;refreshCompletionCount:number;readReservedCount:number;readDispatchCount:number;readCompletionCount:number;readUnknownCount:number;refreshUnknownCount:number};
export function isActive(j:Job){return j.status==='QUEUED'||j.status==='RUNNING'}
export function parseJob(v:unknown):Job{
 const o=record(v,['jobId','planId','planSha256','status','reason','createdAt','startedAt','finishedAt','expectedReadCount','refreshReservedCount','refreshDispatchCount','refreshCompletionCount','readReservedCount','readDispatchCount','readCompletionCount','readUnknownCount','refreshUnknownCount',...trustKeys]);
 const n=(v:unknown)=>integer(v,0,28),r=(v:unknown)=>integer(v,0,1);
 const a:Job={...parseTrust(o),jobId:uuid(o.jobId),planId:uuid(o.planId),planSha256:sha(o.planSha256),status:one(o.status,statuses),reason:nullable(o.reason,x=>one(x,reasons)),createdAt:utc(o.createdAt),startedAt:nullable(o.startedAt,utc),finishedAt:nullable(o.finishedAt,utc),expectedReadCount:integer(o.expectedReadCount,3,28),refreshReservedCount:r(o.refreshReservedCount),refreshDispatchCount:r(o.refreshDispatchCount),refreshCompletionCount:r(o.refreshCompletionCount),readReservedCount:n(o.readReservedCount),readDispatchCount:n(o.readDispatchCount),readCompletionCount:n(o.readCompletionCount),readUnknownCount:n(o.readUnknownCount),refreshUnknownCount:r(o.refreshUnknownCount)};
 if(a.refreshDispatchCount>a.refreshReservedCount||a.refreshCompletionCount>a.refreshDispatchCount||a.readReservedCount>a.expectedReadCount||a.readDispatchCount>a.readReservedCount||a.readCompletionCount>a.readDispatchCount||a.readUnknownCount>a.readDispatchCount||a.refreshUnknownCount>a.refreshDispatchCount||a.readReservedCount>0&&a.refreshCompletionCount!==1)return bad();
 if(isActive(a)?a.finishedAt!==null||a.reason!==null||a.readUnknownCount!==0||a.refreshUnknownCount!==0:a.finishedAt===null||((a.status==='COMPLETED')!==(a.reason===null)))return bad();
 if(a.status==='QUEUED'&&(a.startedAt!==null||a.refreshReservedCount!==0)||a.status==='RUNNING'&&a.startedAt===null||a.refreshReservedCount>0&&a.startedAt===null)return bad();
 if(a.startedAt!==null&&Date.parse(a.startedAt)<Date.parse(a.createdAt)||a.finishedAt!==null&&Date.parse(a.finishedAt)<Date.parse(a.startedAt??a.createdAt))return bad();
 if(a.status==='COMPLETED'&&(a.startedAt===null||a.refreshCompletionCount!==1||a.readCompletionCount!==a.expectedReadCount||a.readUnknownCount!==0||a.refreshUnknownCount!==0))return bad();
 return a;
}
export type History={items:Job[];total:number};
export function parseHistory(v:unknown):History{
 const o=record(v,['items','total']);const items=bounded(o.items,100,parseJob),total=integer(o.total,0,1000);if(items.length!==Math.min(total,100))return bad();distinct(items.map(x=>x.jobId));distinct(items.map(x=>x.planId));
 if(items.filter(isActive).length>1)return bad();for(let i=1;i<items.length;i++)if(Date.parse(items[i-1]!.createdAt)<Date.parse(items[i]!.createdAt))return bad();return {items,total};
}
type AttemptEndpoint=Endpoint|'REFRESH';
export type Attempt={position:number;endpoint:AttemptEndpoint;requestSha256:string;reservedAt:string;dispatchedAt:string|null;completedAt:string|null;status:number|null;rawResponseSha256:string|null;rawResponseBytes:number|null;fetchedAt:string|null;reason:JobReason|null};
function attempt(v:unknown):Attempt{
 const o=record(v,['position','endpoint','requestSha256','reservedAt','dispatchedAt','completedAt','status','rawResponseSha256','rawResponseBytes','fetchedAt','reason']);
 const position=integer(o.position,0,28),ep=one(o.endpoint,['REFRESH','PROPERTY','INSPECT','SITEMAPS_LIST','SITEMAP_GET','PROPERTY_RECHECK'] as const);
 if((position===0)!==(ep==='REFRESH'))return bad();
 const a:Attempt={position,endpoint:ep,requestSha256:sha(o.requestSha256),reservedAt:utc(o.reservedAt),dispatchedAt:nullable(o.dispatchedAt,utc),completedAt:nullable(o.completedAt,utc),status:nullable(o.status,x=>integer(x,100,599)),rawResponseSha256:nullable(o.rawResponseSha256,sha),rawResponseBytes:nullable(o.rawResponseBytes,x=>integer(x,0,position===0?16384:1048576)),fetchedAt:nullable(o.fetchedAt,utc),reason:nullable(o.reason,x=>one(x,reasons))};
 if(a.position===0&&a.rawResponseSha256!==null||a.dispatchedAt===null&&a.completedAt!==null||a.completedAt===null&&[a.status,a.rawResponseSha256,a.rawResponseBytes,a.fetchedAt,a.reason].some(x=>x!==null)||a.dispatchedAt!==null&&Date.parse(a.dispatchedAt)<Date.parse(a.reservedAt)||a.completedAt!==null&&Date.parse(a.completedAt)<Date.parse(a.dispatchedAt!))return bad();
 if(a.status===null&&(a.rawResponseSha256!==null||a.rawResponseBytes!==null||a.fetchedAt!==null)||a.status!==null&&a.fetchedAt===null||a.rawResponseSha256!==null&&a.rawResponseBytes===null||a.fetchedAt!==null&&(Date.parse(a.fetchedAt)<Date.parse(a.dispatchedAt!)||Date.parse(a.fetchedAt)>Date.parse(a.completedAt!)))return bad();
 return a;
}
export type Result=Trust&{revision:'gsc-index-read-fixture-result-v1';jobId:string;planId:string;planSha256:string;workspaceId:string;projectId:string;configVersionId:string;scopeVersionId:string;scopeSha256:string;catalogVersionId:string;grantId:string;generation:number;grantBindingRevision:string;permissionLevel:Permission;readBindingRevision:string;clientIdSha256:string;propertyType:PropertyType;propertySha256:string;approvedInventorySha256:string;selectionSha256:string;logicalReadCount:number;receiptSha256:string;resultSha256:string;receipt:Receipt};
function parseResult(v:unknown):Result{
 const o=record(v,['revision',...trustKeys,'jobId','planId','planSha256','workspaceId','projectId','configVersionId','scopeVersionId','scopeSha256','catalogVersionId','grantId','generation','grantBindingRevision','permissionLevel','readBindingRevision','clientIdSha256','propertyType','propertySha256','approvedInventorySha256','selectionSha256','logicalReadCount','receiptSha256','resultSha256','receipt']);
 if(o.revision!=='gsc-index-read-fixture-result-v1'||typeof o.catalogVersionId!=='string'||!/^[A-Za-z0-9._:-]{1,128}$/.test(o.catalogVersionId))return bad();
 const a:Result={...parseTrust(o),revision:'gsc-index-read-fixture-result-v1',jobId:uuid(o.jobId),planId:uuid(o.planId),planSha256:sha(o.planSha256),workspaceId:uuid(o.workspaceId),projectId:uuid(o.projectId),configVersionId:uuid(o.configVersionId),scopeVersionId:uuid(o.scopeVersionId),scopeSha256:sha(o.scopeSha256),catalogVersionId:o.catalogVersionId,grantId:uuid(o.grantId),generation:integer(o.generation,1,1000),grantBindingRevision:sha(o.grantBindingRevision),permissionLevel:permission(o.permissionLevel),readBindingRevision:sha(o.readBindingRevision),clientIdSha256:sha(o.clientIdSha256),propertyType:propertyType(o.propertyType),propertySha256:sha(o.propertySha256),approvedInventorySha256:sha(o.approvedInventorySha256),selectionSha256:sha(o.selectionSha256),logicalReadCount:integer(o.logicalReadCount,3,28),receiptSha256:sha(o.receiptSha256),resultSha256:sha(o.resultSha256),receipt:parseReceipt(o.receipt)};
 const keys=['workspaceId','projectId','configVersionId','scopeVersionId','propertyType','propertySha256','approvedInventorySha256','selectionSha256','permissionLevel'] as const;
 if(keys.some(k=>a[k]!==a.receipt[k])||a.logicalReadCount!==a.receipt.sources.length)return bad();return a;
}
export type JobDetail={job:Job;result:Result|null;attempts:Attempt[]};
export function parseDetail(v:unknown,w:string,p:string,id:string):JobDetail{
 const o=record(v,['job','result','attempts']);const job=parseJob(o.job),r=nullable(o.result,parseResult),attempts=bounded(o.attempts,29,attempt);
 if(id!==job.jobId||(job.status==='COMPLETED')!==(r!==null))return bad();
 const refresh=attempts.filter(x=>x.position===0),reads=attempts.filter(x=>x.position!==0);
 if(refresh.length!==job.refreshReservedCount||reads.length!==job.readReservedCount||refresh.filter(x=>x.dispatchedAt!==null).length!==job.refreshDispatchCount||refresh.filter(x=>x.completedAt!==null).length!==job.refreshCompletionCount||reads.filter(x=>x.dispatchedAt!==null).length!==job.readDispatchCount||reads.filter(x=>x.completedAt!==null).length!==job.readCompletionCount)return bad();
 for(const [i,x] of attempts.entries()){if(x.position!==i||i===1&&x.endpoint!=='PROPERTY'||x.reservedAt!==null&&job.startedAt!==null&&Date.parse(x.reservedAt)<Date.parse(job.startedAt))return bad();if(i>0){const prev=attempts[i-1]!;if(prev.completedAt===null||Date.parse(x.reservedAt)<Date.parse(prev.completedAt))return bad()}}
 if(reads.length>0&&(refresh[0]?.completedAt===null||refresh[0]?.status!==200||refresh[0]?.reason!==null))return bad();
 let phase=0;for(const x of reads.slice(1)){if(x.endpoint==='INSPECT'&&phase===0)continue;if(x.endpoint==='SITEMAPS_LIST'&&phase===0){phase=1;continue}if(x.endpoint==='SITEMAP_GET'&&phase<=2){phase=2;continue}if(x.endpoint==='PROPERTY_RECHECK'&&phase<=2&&x.position===job.expectedReadCount){phase=3;continue}return bad();}
 if(job.status==='COMPLETED'&&(refresh[0]?.status!==200||refresh[0]?.reason!==null||refresh[0]?.rawResponseBytes===null||refresh[0]?.fetchedAt===null))return bad();
 const bytes=attempts.reduce((n,x)=>n+(x.rawResponseBytes??0),0);if(bytes>4194304)return bad();
 if(r!==null){
  if(r.workspaceId!==w||r.projectId!==p||r.jobId!==id||r.planId!==job.planId||r.planSha256!==job.planSha256||r.logicalReadCount!==job.expectedReadCount||attempts.length!==r.logicalReadCount+1)return bad();
  for(const s of r.receipt.sources){const x=attempts[s.position];if(!x||x.position!==s.position||x.endpoint!==s.endpoint||x.requestSha256!==s.requestSha256||x.status!==200||x.rawResponseSha256!==s.rawResponseSha256||x.rawResponseBytes!==s.rawResponseBytes||x.fetchedAt!==s.fetchedAt||x.reason!==null)return bad();}
 }
 return {job,result:r,attempts};
}
const base=(p:string)=>'/api/v1/projects/'+uuid(p);
export async function getReadCapability(w:string,p:string,signal:AbortSignal){return parseCapability(await fetchJson(base(p)+'/gsc-read-capability',signal,uuid(w)))}
export async function getReadHistory(w:string,p:string,signal:AbortSignal){return parseHistory(await fetchJson(base(p)+'/gsc-read-jobs',signal,uuid(w)))}
export async function getReadDetail(w:string,p:string,id:string,signal:AbortSignal){return parseDetail(await fetchJson(base(p)+'/gsc-read-jobs/'+uuid(id),signal,uuid(w)),w,p,id)}
export async function previewRead(w:string,p:string,c:Capability,owner:boolean,actor:string,config:string,s:Selection,signal:AbortSignal){
 const body=planBody(c,owner,actor,config,s);return parsePlan(await postJson(base(p)+'/gsc-read-plans',body,signal,undefined,uuid(w)),c,body);
}
export type Pending={planId:string;planSha256:string;key:string};
const key=(v:unknown):string=>{if(typeof v!=='string'||!/^[A-Za-z0-9._:-]{16,128}$/.test(v))return bad();return v};
function pendingId(w:string,p:string,actor:string){if(!authorized(true,actor))return bad();return 'adops-gsc-read-pending:'+uuid(w)+':'+uuid(p)+':'+actor}
export function readPending(storage:Storage,w:string,p:string,actor:string):Pending|null{
 const raw=storage.getItem(pendingId(w,p,actor));if(raw===null)return null;if(raw.length>1024)return bad();
 const o=record(JSON.parse(raw),['planId','planSha256','key']);return {planId:uuid(o.planId),planSha256:sha(o.planSha256),key:key(o.key)};
}
export function savePending(storage:Storage,w:string,p:string,actor:string,plan:Plan,k:string):Pending{
 if(readPending(storage,w,p,actor)!==null)return bad();const pending={planId:uuid(plan.planId),planSha256:sha(plan.planSha256),key:key(k)};
 storage.setItem(pendingId(w,p,actor),JSON.stringify(pending));return pending;
}
export function clearPending(storage:Storage,w:string,p:string,actor:string,pending:Pending){const stored=readPending(storage,w,p,actor);if(stored===null||stored.planId!==pending.planId||stored.planSha256!==pending.planSha256||stored.key!==pending.key)return bad();storage.removeItem(pendingId(w,p,actor))}
// Exact GscReadRepository.register rejects after the locked idempotency lookup
// found no prior key, and before INSERT. Do not treat other errors (including
// 503 with the same code, auth, idempotency conflict, malformed success, lost
// response or a CSRF GET) as proof that no registration committed.
export function definitelyRejectedRegistration(error:unknown,p:string):boolean{
 if(!(error instanceof ApiError)||!error.problemStatusMatches||error.request?.method!=='POST'||error.request.path!==base(p)+'/gsc-read-jobs')return false;
 return error.status===409&&['GSC_READ_PLAN_STALE','GSC_READ_FIXTURE_UNAVAILABLE','GSC_READ_JOB_ACTIVE','GSC_READ_JOB_LIMIT'].includes(error.problemCode??'')
   ||error.status===429&&error.problemCode==='GSC_READ_JOB_RATE_LIMIT';
}
export function settleRegistrationFailure(storage:()=>Storage,w:string,p:string,actor:string,saved:Pending,error:unknown):'AMBIGUOUS'|'REJECTED_CLEARED'|'REJECTED_STORAGE_FAULT'{
 if(!definitelyRejectedRegistration(error,p))return 'AMBIGUOUS';
 try{clearPending(storage(),w,p,actor,saved);return 'REJECTED_CLEARED'}
 catch{return 'REJECTED_STORAGE_FAULT'}
}
export async function registerRead(w:string,p:string,owner:boolean,actor:string,pending:Pending,confirmed:boolean,signal:AbortSignal){
 if(!authorized(owner,actor)||!confirmed)return bad();const body={planId:uuid(pending.planId),planSha256:sha(pending.planSha256),confirmReadExistingFixture:true};const job=parseJob(await postJson(base(p)+'/gsc-read-jobs',body,signal,key(pending.key),uuid(w)));if(job.planId!==pending.planId||job.planSha256!==pending.planSha256)return bad();return job;
}
export async function cancelRead(w:string,p:string,owner:boolean,actor:string,j:Job,confirmed:boolean,signal:AbortSignal){
 if(!authorized(owner,actor)||!confirmed||!isActive(j))return bad();const job=parseJob(await postJson(base(p)+'/gsc-read-jobs/'+uuid(j.jobId)+'/cancel',{confirmCancel:true},signal,undefined,uuid(w)));if(job.jobId!==j.jobId||job.planId!==j.planId||job.planSha256!==j.planSha256||isActive(job))return bad();return job;
}
