import {fetchJson, postJson} from './api';
import {canonicalScopeUrl} from './setup';
import type {Project} from './s1';

export const sourceVersion='v0.1.37';
export type Severity='CRITICAL'|'WARNING'|'INFO';
export const severityKinds=['CRITICAL','WARNING','INFO'] as const;
export type Metadata={auditId:string;startUrlSha256:string;status:'COMPLETED';trigger:string;scheduledFor:string|null;startedAt:string;completedAt:string;pagesCrawled:number;pagesTotal:number;ranLighthouse:boolean;renderedJavaScript:boolean};
export type FetchClass='OK'|'BLOCKED'|'RATE_LIMITED'|'ERROR';
export type Page={idSha256:string;urlSha256:string;sameDomain:boolean;statusCode:number|null;fetchClass:FetchClass;indexable:boolean;crawlDepth:number|null;inSitemap:boolean;wordCount:number;h1Count:number;imagesTotal:number;imagesMissingAlt:number;internalLinks:number;responseTimeMs:number|null;missingTitle:boolean;hasTitle:boolean|null;hasMetaDescription:boolean|null};
export type IssueSummary={issueType:string;severity:Severity;count:number};
export type Issue={issueType:string;severity:Severity;urlSha256:string;sameDomain:boolean};
export type ListCoverage={state:'COMPLETE_RETAINED'|'PARTIAL_LIMIT';total:number;returned:number};
export type AuditCoverage='COMPLETED_CRAWL_STOP'|'COMPLETED_SITE_COVERAGE_UNKNOWN';
export const crawlStopKinds=['crawl-rate-limited','crawl-time-limit','crawl-credits-exhausted','crawl-page-limit'] as const;
export type SourceEvidence={phase:'LIST'|'PAGES'|'ISSUES'|'RECHECK';tool:'LIST_SITE_AUDITS'|'GET_AUDIT_PAGES'|'GET_AUDIT_ISSUES';ordinal:number;requestSha256:string;rawResponseSha256:string;rawResponseBytes:number;fetchedAt:string};
export type Receipt={metadata:Metadata;auditCoverage:AuditCoverage;crawlStopTypes:(typeof crawlStopKinds[number])[];pagesCoverage:ListCoverage;pages:Page[];issuesCoverage:ListCoverage;summary:IssueSummary[];issues:Issue[];sources:SourceEvidence[];normalizerRevision:'openseo-stored-audit-v1'};
export type Connection={available:boolean;connectorId:string|null;sourceVersion:typeof sourceVersion;providerProjectId:string|null;expectedDomain:string|null;configVersionId:string|null;bindingRevision:string|null;blockers:string[]};
export type ImportStatus='QUEUED'|'RUNNING'|'COMPLETED'|'FAILED'|'CANCELLED';
export type ImportRun={importId:string;projectId:string;connectorId:string;configVersionId:string;providerProjectId:string;expectedDomain:string;bindingRevision:string;providerAuditId:string;sourceVersion:typeof sourceVersion;status:ImportStatus;createdAt:string;startedAt:string|null;finishedAt:string|null;reason:string|null;authorizesMetricPass:false;result:Receipt|null};
export type LocalPreview={connectorId:string;configVersionId:string;providerProjectId:string;expectedDomain:string;bindingRevision:string;providerAuditId:string;sourceVersion:typeof sourceVersion};
export type PendingImport=LocalPreview&{key:string};
type List<T>={items:T[];total:number};
const UUID=/^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i,SHA=/^[a-f0-9]{64}$/;
const failures=['SCOPE_MISMATCH','SOURCE_UNAVAILABLE','AUTH_DENIED','NOT_FOUND','RATE_LIMITED','REDIRECT_DENIED','HTTP_ERROR','BODY_LIMIT','INVALID_RESPONSE','AUDIT_NOT_COMPLETED','AUDIT_CHANGED','MCP_ERROR','INCONSISTENT_PAGINATION','DEADLINE_EXCEEDED','BINDING_STALE','CONFIG_STALE','OWNER_REVOKED','LEASE_EXPIRED','INTERNAL_ERROR'];
const states=['QUEUED','RUNNING','COMPLETED','FAILED','CANCELLED'];
const invalid=()=>new Error('Ответ импорта OpenSEO не соответствует контракту');
function object(v:unknown):Record<string,unknown>{if(!v||typeof v!=='object'||Array.isArray(v))throw invalid();return v as Record<string,unknown>}
function keys(o:Record<string,unknown>,expected:string[]){if(Object.keys(o).length!==expected.length||expected.some(k=>!Object.prototype.hasOwnProperty.call(o,k)))throw invalid()}
function str(v:unknown){if(typeof v!=='string'||!v.trim())throw invalid();return v}
function uuid(v:unknown){const s=str(v);if(!UUID.test(s))throw invalid();return s}
function sha(v:unknown){const s=str(v);if(!SHA.test(s))throw invalid();return s}
function date(v:unknown){const s=str(v);if(!Number.isFinite(Date.parse(s)))throw invalid();return s}
function int(v:unknown){if(typeof v!=='number'||!Number.isSafeInteger(v)||v<0||v>2147483647)throw invalid();return v}
function arr<T>(v:unknown,parse:(x:unknown)=>T):T[]{if(!Array.isArray(v))throw invalid();return v.map(parse)}
function uniq(values:string[]){if(new Set(values).size!==values.length)throw invalid();return values}
function code(v:unknown){const s=str(v);if(!/^[A-Z0-9_]{1,64}$/.test(s))throw invalid();return s}
function identifier(v:unknown){const s=str(v);if(!/^[A-Za-z0-9_-]{1,128}$/.test(s))throw invalid();return s}
export function validAuditId(s:string){return /^[A-Za-z0-9_-]{1,128}$/.test(s)&&s.toLowerCase()!=='latest'}
function providerAuditId(v:unknown){const s=identifier(v);if(!validAuditId(s))throw invalid();return s}
function domain(v:unknown){const s=str(v);if(canonicalScopeUrl('https://'+s+'/').host!==s)throw invalid();return s}
const bool=(v:unknown)=>{if(typeof v!=='boolean')throw invalid();return v};
const nullable=<T>(v:unknown,f:(x:unknown)=>T):T|null=>v===null?null:f(v);
function one<T extends string>(v:unknown,values:readonly T[]):T{const s=str(v);if(!values.includes(s as T))throw invalid();return s as T}
function token(v:unknown,max=128){const s=str(v);if(s.length>max||!/^[A-Za-z0-9._:-]+$/.test(s))throw invalid();return s}
function metadata(v:unknown):Metadata{const o=object(v);keys(o,['auditId','startUrlSha256','status','trigger','scheduledFor','startedAt','completedAt','pagesCrawled','pagesTotal','ranLighthouse','renderedJavaScript']);const startedAt=date(o.startedAt),completedAt=date(o.completedAt);if(o.status!=='COMPLETED'||Date.parse(completedAt)<Date.parse(startedAt))throw invalid();return {auditId:providerAuditId(o.auditId),startUrlSha256:sha(o.startUrlSha256),status:'COMPLETED',trigger:token(o.trigger,64),scheduledFor:nullable(o.scheduledFor,date),startedAt,completedAt,pagesCrawled:int(o.pagesCrawled),pagesTotal:int(o.pagesTotal),ranLighthouse:bool(o.ranLighthouse),renderedJavaScript:bool(o.renderedJavaScript)}}
function page(v:unknown):Page{const o=object(v);keys(o,['idSha256','urlSha256','sameDomain','statusCode','fetchClass','indexable','crawlDepth','inSitemap','wordCount','h1Count','imagesTotal','imagesMissingAlt','internalLinks','responseTimeMs','missingTitle','hasTitle','hasMetaDescription']);const statusCode=nullable(o.statusCode,int),imagesTotal=int(o.imagesTotal),imagesMissingAlt=int(o.imagesMissingAlt);if(statusCode!==null&&(statusCode<100||statusCode>599)||imagesMissingAlt>imagesTotal)throw invalid();return {idSha256:sha(o.idSha256),urlSha256:sha(o.urlSha256),sameDomain:bool(o.sameDomain),statusCode,fetchClass:one(o.fetchClass,['OK','BLOCKED','RATE_LIMITED','ERROR']),indexable:bool(o.indexable),crawlDepth:nullable(o.crawlDepth,int),inSitemap:bool(o.inSitemap),wordCount:int(o.wordCount),h1Count:int(o.h1Count),imagesTotal,imagesMissingAlt,internalLinks:int(o.internalLinks),responseTimeMs:nullable(o.responseTimeMs,int),missingTitle:bool(o.missingTitle),hasTitle:nullable(o.hasTitle,bool),hasMetaDescription:nullable(o.hasMetaDescription,bool)}}
function summary(v:unknown):IssueSummary{const o=object(v);keys(o,['issueType','severity','count']);const count=int(o.count);if(!count)throw invalid();return {issueType:token(o.issueType),severity:one(o.severity,severityKinds),count}}
function issue(v:unknown):Issue{const o=object(v);keys(o,['issueType','severity','urlSha256','sameDomain']);return {issueType:token(o.issueType),severity:one(o.severity,severityKinds),urlSha256:sha(o.urlSha256),sameDomain:bool(o.sameDomain)}}
function listCoverage(v:unknown,count:number,batches:number):ListCoverage{const o=object(v);keys(o,['state','total','returned']);const state=one(o.state,['COMPLETE_RETAINED','PARTIAL_LIMIT']),total=int(o.total),returned=int(o.returned);if(returned!==count||returned>500||returned>total||batches<1||batches>5||state==='COMPLETE_RETAINED'&&(total!==returned||batches!==Math.max(1,Math.ceil(returned/100)))||state==='PARTIAL_LIMIT'&&(returned!==500||batches!==5||total<=returned))throw invalid();return {state,total,returned}}
function evidence(v:unknown):SourceEvidence{const o=object(v);keys(o,['phase','tool','ordinal','requestSha256','rawResponseSha256','rawResponseBytes','fetchedAt']);const phase=one(o.phase,['LIST','PAGES','ISSUES','RECHECK']),tool=one(o.tool,['LIST_SITE_AUDITS','GET_AUDIT_PAGES','GET_AUDIT_ISSUES']),ordinal=int(o.ordinal),rawResponseBytes=int(o.rawResponseBytes),expected=phase==='PAGES'?'GET_AUDIT_PAGES':phase==='ISSUES'?'GET_AUDIT_ISSUES':'LIST_SITE_AUDITS';if(tool!==expected||ordinal<1||ordinal>12||rawResponseBytes<1||rawResponseBytes>1048576)throw invalid();return {phase,tool,ordinal,requestSha256:sha(o.requestSha256),rawResponseSha256:sha(o.rawResponseSha256),rawResponseBytes,fetchedAt:date(o.fetchedAt)}}
export function parseConnection(v:unknown):Connection{
 const o=object(v);keys(o,['available','connectorId','sourceVersion','providerProjectId','expectedDomain','configVersionId','bindingRevision','blockers']);const connectorId=o.connectorId===null?null:uuid(o.connectorId),providerProjectId=o.providerProjectId===null?null:identifier(o.providerProjectId),expectedDomain=o.expectedDomain===null?null:domain(o.expectedDomain),configVersionId=o.configVersionId===null?null:uuid(o.configVersionId),bindingRevision=o.bindingRevision===null?null:sha(o.bindingRevision),blockers=uniq(arr(o.blockers,code));
 if(o.sourceVersion!==sourceVersion||typeof o.available!=='boolean'||(connectorId===null)!==(providerProjectId===null)||(connectorId===null)!==(expectedDomain===null)||(connectorId===null)!==(bindingRevision===null)||o.available&&(connectorId===null||configVersionId===null||blockers.length!==0)||!o.available&&!blockers.length)throw invalid();
 return {available:o.available,connectorId,sourceVersion,providerProjectId,expectedDomain,configVersionId,bindingRevision,blockers}
}
export function parseReceipt(v:unknown):Receipt{
 const o=object(v);keys(o,['metadata','auditCoverage','crawlStopTypes','pagesCoverage','pages','issuesCoverage','summary','issues','sources','normalizerRevision']);
 const m=metadata(o.metadata),auditCoverage=one(o.auditCoverage,['COMPLETED_CRAWL_STOP','COMPLETED_SITE_COVERAGE_UNKNOWN']),crawlStopTypes=arr(o.crawlStopTypes,v=>one(v,crawlStopKinds)),pages=arr(o.pages,page),issues=arr(o.issues,issue),groups=arr(o.summary,summary),sources=arr(o.sources,evidence);
 uniq(crawlStopTypes);uniq(pages.map(p=>p.idSha256));uniq(groups.map(g=>g.issueType));
 const nPage=sources.filter(x=>x.phase==='PAGES').length,nIssue=sources.filter(x=>x.phase==='ISSUES').length,expected=['LIST',...Array(nPage).fill('PAGES'),...Array(nIssue).fill('ISSUES'),'RECHECK'];
 const pagesCoverage=listCoverage(o.pagesCoverage,pages.length,nPage),issuesCoverage=listCoverage(o.issuesCoverage,issues.length,nIssue);
 const expectedStops=groups.map(g=>g.issueType).filter(t=>crawlStopKinds.includes(t as typeof crawlStopKinds[number])).sort();
 if(o.normalizerRevision!=='openseo-stored-audit-v1'||sources.length!==expected.length||sources.length<4||sources.length>12||sources.some((x,i)=>x.phase!==expected[i]||x.ordinal!==i+1||i>0&&Date.parse(x.fetchedAt)<Date.parse(sources[i-1]!.fetchedAt))||sources.reduce((n,x)=>n+x.rawResponseBytes,0)>4194304||groups.length>1000||groups.reduce((n,g)=>n+g.count,0)!==issuesCoverage.total||expectedStops.join('\u0000')!==[...crawlStopTypes].sort().join('\u0000')||auditCoverage!==(expectedStops.length?'COMPLETED_CRAWL_STOP':'COMPLETED_SITE_COVERAGE_UNKNOWN'))throw invalid();
 const observed=new Map<string,number>(),all=new Set(groups.map(g=>g.issueType));for(const row of issues){if(!all.has(row.issueType))throw invalid();observed.set(row.issueType,(observed.get(row.issueType)??0)+1)}
 if(groups.some(g=>{const n=observed.get(g.issueType)??0;return n>g.count||issuesCoverage.state==='COMPLETE_RETAINED'&&n!==g.count}))throw invalid();
 return {metadata:m,auditCoverage,crawlStopTypes,pagesCoverage,pages,issuesCoverage,summary:groups,issues,sources,normalizerRevision:'openseo-stored-audit-v1'}
}
export function parseImport(v:unknown,projectId:string):ImportRun{
 const o=object(v);keys(o,['importId','projectId','connectorId','configVersionId','providerProjectId','expectedDomain','bindingRevision','providerAuditId','sourceVersion','status','createdAt','startedAt','finishedAt','reason','authorizesMetricPass','result']);
 const status=str(o.status) as ImportStatus,createdAt=date(o.createdAt),startedAt=o.startedAt===null?null:date(o.startedAt),finishedAt=o.finishedAt===null?null:date(o.finishedAt),reason=o.reason===null?null:code(o.reason),result=o.result===null?null:parseReceipt(o.result);
 if(o.projectId!==projectId||o.sourceVersion!==sourceVersion||o.authorizesMetricPass!==false||!states.includes(status)||startedAt!==null&&Date.parse(startedAt)<Date.parse(createdAt)||finishedAt!==null&&Date.parse(finishedAt)<Date.parse(startedAt??createdAt))throw invalid();
 if(status==='QUEUED'&&(startedAt!==null||finishedAt!==null||reason!==null||result!==null)||status==='RUNNING'&&(startedAt===null||finishedAt!==null||reason!==null||result!==null)||status==='COMPLETED'&&(startedAt===null||finishedAt===null||reason!==null||result===null)||status==='FAILED'&&(finishedAt===null||reason===null||!failures.includes(reason)||result!==null)||status==='CANCELLED'&&(finishedAt===null||reason!=='CANCELLED'||result!==null))throw invalid();
 if(result&&(result.metadata.auditId!==o.providerAuditId||Date.parse(result.metadata.completedAt)>Date.parse(startedAt!)||result.sources.some(s=>Date.parse(s.fetchedAt)<Date.parse(startedAt!)||Date.parse(s.fetchedAt)>Date.parse(finishedAt!))))throw invalid();
 return {importId:uuid(o.importId),projectId,connectorId:uuid(o.connectorId),configVersionId:uuid(o.configVersionId),providerProjectId:identifier(o.providerProjectId),expectedDomain:domain(o.expectedDomain),bindingRevision:sha(o.bindingRevision),providerAuditId:providerAuditId(o.providerAuditId),sourceVersion,status,createdAt,startedAt,finishedAt,reason,authorizesMetricPass:false,result}
}
export function localPreview(connection:Connection,project:Project,id:string):LocalPreview{
 if(!connection.available||!connection.connectorId||!connection.providerProjectId||!connection.expectedDomain||!connection.bindingRevision||connection.configVersionId!==project.configVersionId||!validAuditId(id))throw invalid();
 let site:URL;try{site=new URL(project.config.siteUrl)}catch{throw invalid()}if(!['http:','https:'].includes(site.protocol)||site.hostname!==connection.expectedDomain)throw invalid();
 return {connectorId:connection.connectorId,configVersionId:project.configVersionId,providerProjectId:connection.providerProjectId,expectedDomain:connection.expectedDomain,bindingRevision:connection.bindingRevision,providerAuditId:id,sourceVersion}
}
export function matchesPending(run:ImportRun,pending:PendingImport){return run.connectorId===pending.connectorId&&run.configVersionId===pending.configVersionId&&run.providerProjectId===pending.providerProjectId&&run.expectedDomain===pending.expectedDomain&&run.bindingRevision===pending.bindingRevision&&run.providerAuditId===pending.providerAuditId&&run.sourceVersion===pending.sourceVersion}
export function pendingKey(w:string,p:string,actor:string){return 'adops:s3c:openseo:'+encodeURIComponent(actor)+':'+uuid(w)+':'+uuid(p)}
function idem(v:unknown){const s=str(v);if(!/^[A-Za-z0-9._:-]{16,128}$/.test(s))throw invalid();return s}
export function readPending(storage:Storage,w:string,p:string,actor:string):PendingImport|null{
 const raw=storage.getItem(pendingKey(w,p,actor));if(!raw)return null;const o=object(JSON.parse(raw));keys(o,['connectorId','configVersionId','providerProjectId','expectedDomain','bindingRevision','providerAuditId','sourceVersion','key']);if(o.sourceVersion!==sourceVersion)throw invalid();
 return {connectorId:uuid(o.connectorId),configVersionId:uuid(o.configVersionId),providerProjectId:identifier(o.providerProjectId),expectedDomain:domain(o.expectedDomain),bindingRevision:sha(o.bindingRevision),providerAuditId:providerAuditId(o.providerAuditId),sourceVersion,key:idem(o.key)}
}
export function savePending(storage:Storage,w:string,p:string,actor:string,preview:LocalPreview,key:string):PendingImport{
 const old=readPending(storage,w,p,actor);if(old){if(old.connectorId!==preview.connectorId||old.providerAuditId!==preview.providerAuditId||old.configVersionId!==preview.configVersionId||old.providerProjectId!==preview.providerProjectId||old.expectedDomain!==preview.expectedDomain||old.bindingRevision!==preview.bindingRevision)throw invalid();return old}
 const value={...preview,key:idem(key)};storage.setItem(pendingKey(w,p,actor),JSON.stringify(value));return value
}
export function definiteNoImport(status:number,code:string|undefined,hadSavedKey:boolean):boolean{
 if(hadSavedKey)return false;
 return status===400&&code==='INVALID_IMPORT_REQUEST'||status===403&&['OWNER_REQUIRED','OPENSEO_DISABLED'].includes(code??'')||status===409&&['IMPORT_ALREADY_ACTIVE','IMPORT_HISTORY_LIMIT','CONFIG_REQUIRED','CONFIG_DOMAIN_MISMATCH','IMPORT_PREVIEW_STALE'].includes(code??'')||status===429&&code==='IMPORT_RATE_LIMIT'||status===503&&code==='OPENSEO_UNAVAILABLE'
}
const path=(p:string)=>'/api/v1/projects/'+uuid(p);
export async function getConnection(w:string,p:string,signal:AbortSignal){return parseConnection(await fetchJson(path(p)+'/openseo-connection',signal,w))}
export async function listImports(w:string,p:string,signal:AbortSignal):Promise<List<ImportRun>>{
 const o=object(await fetchJson(path(p)+'/openseo-imports',signal,w));keys(o,['items','total']);const items=arr(o.items,v=>parseImport(v,p)),total=int(o.total);if(total<items.length||items.length>100||total>1000)throw invalid();uniq(items.map(i=>i.importId));return {items,total}
}
export async function createImport(w:string,p:string,pending:PendingImport,signal:AbortSignal){const run=parseImport(await postJson(path(p)+'/openseo-imports',{connectorId:pending.connectorId,providerAuditId:pending.providerAuditId,confirmReadExisting:true,configVersionId:pending.configVersionId,providerProjectId:pending.providerProjectId,expectedDomain:pending.expectedDomain,bindingRevision:pending.bindingRevision},signal,pending.key,w),p);if(!matchesPending(run,pending))throw invalid();return run}
const importPath=(p:string,i:string)=>path(p)+'/openseo-imports/'+uuid(i);
export async function getImport(w:string,p:string,i:string,signal:AbortSignal){const r=parseImport(await fetchJson(importPath(p,i),signal,w),p);if(r.importId!==i)throw invalid();return r}
export async function cancelImport(w:string,p:string,i:string,signal:AbortSignal){const r=parseImport(await postJson(importPath(p,i)+'/cancel',{},signal,undefined,w),p);if(r.importId!==i)throw invalid();return r}


