import {fetchJson, postJson} from './api';
import {canonicalScopeUrl} from './setup';
import type {Project} from './s1';

export const sourceVersion='v0.4.0';
export const severityKinds=['CRITICAL','WARNING','INFO'] as const;
export type Severity=typeof severityKinds[number];
export const issueTypes=['BROKEN_LINK','REDIRECT','MISSING_TITLE','MISSING_DESCRIPTION','DUPLICATE_TITLE','DUPLICATE_DESCRIPTION','MISSING_H1','MULTIPLE_H1','MISSING_ALT','MISSING_CANONICAL','MISSING_ROBOTS','MISSING_SITEMAP','MISSING_SCHEMA','SLOW_PAGE','MIXED_CONTENT','LARGE_PAGE','LLMS_TXT_INVALID','LLMS_TXT_INCOMPLETE','LLMS_FULL_DUPLICATE'] as const;
export type IssueType=typeof issueTypes[number];
export type Issue={severity:Severity;type:IssueType;urlSha256:string;sameDomain:boolean};
export type Coverage='COMPLETE_VISIBLE_ISSUE_LIST'|'PARTIAL_LIMIT'|'PARTIAL_INCONSISTENT_COUNTS';
export type Receipt={fetchedAt:string;crawlStartedAt:string;crawlFinishedAt:string;pagesFound:number;providerIssuesFound:number;healthScore:number|null;visibleTotal:number;bySeverity:Record<Severity,number>;noindexPages:number;noindexWarning:{noindexPages:number;fetchedPages:number}|null;requestedLimit:500;coverage:Coverage;issues:Issue[];rawResponseSha256:string;rawResponseBytes:number;normalizerRevision:'crawlseo-issues-v1'};
export type Connection={available:boolean;connectorId:string|null;sourceVersion:typeof sourceVersion;siteId:string|null;expectedDomain:string|null;configVersionId:string|null;bindingRevision:string|null;blockers:string[]};
export type ImportStatus='QUEUED'|'RUNNING'|'COMPLETED'|'FAILED'|'CANCELLED';
export type ImportRun={importId:string;projectId:string;connectorId:string;configVersionId:string;siteId:string;expectedDomain:string;bindingRevision:string;crawlId:string;sourceVersion:typeof sourceVersion;status:ImportStatus;createdAt:string;startedAt:string|null;finishedAt:string|null;reason:string|null;authorizesMetricPass:false;result:Receipt|null};
export type LocalPreview={connectorId:string;configVersionId:string;siteId:string;expectedDomain:string;bindingRevision:string;crawlId:string;sourceVersion:typeof sourceVersion};
export type PendingImport=LocalPreview&{key:string};
type List<T>={items:T[];total:number};
const UUID=/^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i,SHA=/^[a-f0-9]{64}$/;
const failures=['SCOPE_MISMATCH','SOURCE_UNAVAILABLE','AUTH_DENIED','NOT_FOUND','RATE_LIMITED','REDIRECT_DENIED','HTTP_ERROR','BODY_LIMIT','INVALID_RESPONSE','CRAWL_NOT_COMPLETED','DEADLINE_EXCEEDED','BINDING_STALE','CONFIG_STALE','OWNER_REVOKED','LEASE_EXPIRED','INTERNAL_ERROR'];
const states=['QUEUED','RUNNING','COMPLETED','FAILED','CANCELLED'];
const invalid=()=>new Error('Ответ импорта CrawlSEO не соответствует контракту');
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
export function validCrawlId(s:string){return /^[A-Za-z0-9_-]{1,128}$/.test(s)&&s.toLowerCase()!=='latest'}
function crawlId(v:unknown){const s=identifier(v);if(!validCrawlId(s))throw invalid();return s}
function domain(v:unknown){const s=str(v);if(canonicalScopeUrl('https://'+s+'/').host!==s)throw invalid();return s}
function issue(v:unknown):Issue{const o=object(v);keys(o,['severity','type','urlSha256','sameDomain']);const severity=str(o.severity) as Severity,type=str(o.type) as IssueType;if(!severityKinds.includes(severity)||!issueTypes.includes(type)||typeof o.sameDomain!=='boolean')throw invalid();return {severity,type,urlSha256:sha(o.urlSha256),sameDomain:o.sameDomain}}
export function parseConnection(v:unknown):Connection{
 const o=object(v);keys(o,['available','connectorId','sourceVersion','siteId','expectedDomain','configVersionId','bindingRevision','blockers']);const connectorId=o.connectorId===null?null:uuid(o.connectorId),siteId=o.siteId===null?null:identifier(o.siteId),expectedDomain=o.expectedDomain===null?null:domain(o.expectedDomain),configVersionId=o.configVersionId===null?null:uuid(o.configVersionId),bindingRevision=o.bindingRevision===null?null:sha(o.bindingRevision),blockers=uniq(arr(o.blockers,code));
 if(o.sourceVersion!==sourceVersion||typeof o.available!=='boolean'||(connectorId===null)!==(siteId===null)||(connectorId===null)!==(expectedDomain===null)||(connectorId===null)!==(bindingRevision===null)||o.available&&(connectorId===null||configVersionId===null||blockers.length!==0)||!o.available&&!blockers.length)throw invalid();
 return {available:o.available,connectorId,sourceVersion,siteId,expectedDomain,configVersionId,bindingRevision,blockers}
}
export function parseReceipt(v:unknown):Receipt{
 const o=object(v);keys(o,['fetchedAt','crawlStartedAt','crawlFinishedAt','pagesFound','providerIssuesFound','healthScore','visibleTotal','bySeverity','noindexPages','noindexWarning','requestedLimit','coverage','issues','rawResponseSha256','rawResponseBytes','normalizerRevision']);
 const fetchedAt=date(o.fetchedAt),crawlStartedAt=date(o.crawlStartedAt),crawlFinishedAt=date(o.crawlFinishedAt),pagesFound=int(o.pagesFound),providerIssuesFound=int(o.providerIssuesFound),healthScore=o.healthScore===null?null:int(o.healthScore),visibleTotal=int(o.visibleTotal),noindexPages=int(o.noindexPages),rawResponseBytes=int(o.rawResponseBytes),by=object(o.bySeverity);
 keys(by,[...severityKinds]);const bySeverity={CRITICAL:int(by.CRITICAL),WARNING:int(by.WARNING),INFO:int(by.INFO)},issues=arr(o.issues,issue);
 if(Date.parse(crawlStartedAt)>Date.parse(crawlFinishedAt)||Date.parse(crawlFinishedAt)>Date.parse(fetchedAt)||healthScore!==null&&healthScore>100||o.requestedLimit!==500||o.normalizerRevision!=='crawlseo-issues-v1'||rawResponseBytes<1||rawResponseBytes>1048576||Object.values(bySeverity).reduce((a,b)=>a+b,0)!==visibleTotal||issues.length>500||issues.length>visibleTotal)throw invalid();
 let noindexWarning:Receipt['noindexWarning']=null;
 if(o.noindexWarning!==null){const warning=object(o.noindexWarning);keys(warning,['noindexPages','fetchedPages']);const n=int(warning.noindexPages),f=int(warning.fetchedPages);if(f===0||n>f||n>noindexPages||n*5<f*4)throw invalid();noindexWarning={noindexPages:n,fetchedPages:f}}
 const listed={CRITICAL:0,WARNING:0,INFO:0};for(const item of issues)listed[item.severity]++;
 const coverage:Coverage=issues.length!==Math.min(visibleTotal,500)||severityKinds.some(k=>listed[k]>bySeverity[k])?'PARTIAL_INCONSISTENT_COUNTS':visibleTotal>issues.length?'PARTIAL_LIMIT':'COMPLETE_VISIBLE_ISSUE_LIST';
 if(o.coverage!==coverage)throw invalid();
 return {fetchedAt,crawlStartedAt,crawlFinishedAt,pagesFound,providerIssuesFound,healthScore,visibleTotal,bySeverity,noindexPages,noindexWarning,requestedLimit:500,coverage,issues,rawResponseSha256:sha(o.rawResponseSha256),rawResponseBytes,normalizerRevision:'crawlseo-issues-v1'}
}
export function parseImport(v:unknown,projectId:string):ImportRun{
 const o=object(v);keys(o,['importId','projectId','connectorId','configVersionId','siteId','expectedDomain','bindingRevision','crawlId','sourceVersion','status','createdAt','startedAt','finishedAt','reason','authorizesMetricPass','result']);
 const status=str(o.status) as ImportStatus,createdAt=date(o.createdAt),startedAt=o.startedAt===null?null:date(o.startedAt),finishedAt=o.finishedAt===null?null:date(o.finishedAt),reason=o.reason===null?null:code(o.reason),result=o.result===null?null:parseReceipt(o.result);
 if(o.projectId!==projectId||o.sourceVersion!==sourceVersion||o.authorizesMetricPass!==false||!states.includes(status)||startedAt!==null&&Date.parse(startedAt)<Date.parse(createdAt)||finishedAt!==null&&Date.parse(finishedAt)<Date.parse(startedAt??createdAt))throw invalid();
 if(status==='QUEUED'&&(startedAt!==null||finishedAt!==null||reason!==null||result!==null)||status==='RUNNING'&&(startedAt===null||finishedAt!==null||reason!==null||result!==null)||status==='COMPLETED'&&(startedAt===null||finishedAt===null||reason!==null||result===null)||status==='FAILED'&&(finishedAt===null||reason===null||!failures.includes(reason)||result!==null)||status==='CANCELLED'&&(finishedAt===null||reason!=='CANCELLED'||result!==null))throw invalid();
 if(result&&(Date.parse(result.fetchedAt)<Date.parse(startedAt!)||Date.parse(result.fetchedAt)>Date.parse(finishedAt!)))throw invalid();
 return {importId:uuid(o.importId),projectId,connectorId:uuid(o.connectorId),configVersionId:uuid(o.configVersionId),siteId:identifier(o.siteId),expectedDomain:domain(o.expectedDomain),bindingRevision:sha(o.bindingRevision),crawlId:crawlId(o.crawlId),sourceVersion,status,createdAt,startedAt,finishedAt,reason,authorizesMetricPass:false,result}
}
export function localPreview(connection:Connection,project:Project,id:string):LocalPreview{
 if(!connection.available||!connection.connectorId||!connection.siteId||!connection.expectedDomain||!connection.bindingRevision||connection.configVersionId!==project.configVersionId||!validCrawlId(id))throw invalid();
 let site:URL;try{site=new URL(project.config.siteUrl)}catch{throw invalid()}if(!['http:','https:'].includes(site.protocol)||site.hostname!==connection.expectedDomain)throw invalid();
 return {connectorId:connection.connectorId,configVersionId:project.configVersionId,siteId:connection.siteId,expectedDomain:connection.expectedDomain,bindingRevision:connection.bindingRevision,crawlId:id,sourceVersion}
}
export function matchesPending(run:ImportRun,pending:PendingImport){return run.connectorId===pending.connectorId&&run.configVersionId===pending.configVersionId&&run.siteId===pending.siteId&&run.expectedDomain===pending.expectedDomain&&run.bindingRevision===pending.bindingRevision&&run.crawlId===pending.crawlId&&run.sourceVersion===pending.sourceVersion}
export function pendingKey(w:string,p:string,actor:string){return 'adops:s3a:crawlseo:'+encodeURIComponent(actor)+':'+uuid(w)+':'+uuid(p)}
function idem(v:unknown){const s=str(v);if(!/^[A-Za-z0-9._:-]{16,128}$/.test(s))throw invalid();return s}
export function readPending(storage:Storage,w:string,p:string,actor:string):PendingImport|null{
 const raw=storage.getItem(pendingKey(w,p,actor));if(!raw)return null;const o=object(JSON.parse(raw));keys(o,['connectorId','configVersionId','siteId','expectedDomain','bindingRevision','crawlId','sourceVersion','key']);if(o.sourceVersion!==sourceVersion)throw invalid();
 return {connectorId:uuid(o.connectorId),configVersionId:uuid(o.configVersionId),siteId:identifier(o.siteId),expectedDomain:domain(o.expectedDomain),bindingRevision:sha(o.bindingRevision),crawlId:crawlId(o.crawlId),sourceVersion,key:idem(o.key)}
}
export function savePending(storage:Storage,w:string,p:string,actor:string,preview:LocalPreview,key:string):PendingImport{
 const old=readPending(storage,w,p,actor);if(old){if(old.connectorId!==preview.connectorId||old.crawlId!==preview.crawlId||old.configVersionId!==preview.configVersionId||old.siteId!==preview.siteId||old.expectedDomain!==preview.expectedDomain||old.bindingRevision!==preview.bindingRevision)throw invalid();return old}
 const value={...preview,key:idem(key)};storage.setItem(pendingKey(w,p,actor),JSON.stringify(value));return value
}
export function definiteNoImport(status:number,code:string|undefined,hadSavedKey:boolean):boolean{
 if(hadSavedKey)return false;
 return status===400&&code==='INVALID_IMPORT_REQUEST'||status===403&&['OWNER_REQUIRED','CRAWLSEO_DISABLED'].includes(code??'')||status===409&&['IMPORT_ALREADY_ACTIVE','IMPORT_HISTORY_LIMIT','CONFIG_REQUIRED','CONFIG_DOMAIN_MISMATCH','IMPORT_PREVIEW_STALE'].includes(code??'')||status===429&&code==='IMPORT_RATE_LIMIT'||status===503&&code==='CRAWLSEO_UNAVAILABLE'
}
const path=(p:string)=>'/api/v1/projects/'+uuid(p);
export async function getConnection(w:string,p:string,signal:AbortSignal){return parseConnection(await fetchJson(path(p)+'/crawlseo-connection',signal,w))}
export async function listImports(w:string,p:string,signal:AbortSignal):Promise<List<ImportRun>>{
 const o=object(await fetchJson(path(p)+'/crawlseo-imports',signal,w));keys(o,['items','total']);const items=arr(o.items,v=>parseImport(v,p)),total=int(o.total);if(total<items.length||items.length>100||total>1000)throw invalid();uniq(items.map(i=>i.importId));return {items,total}
}
export async function createImport(w:string,p:string,pending:PendingImport,signal:AbortSignal){const run=parseImport(await postJson(path(p)+'/crawlseo-imports',{connectorId:pending.connectorId,crawlId:pending.crawlId,confirmReadExisting:true,configVersionId:pending.configVersionId,siteId:pending.siteId,expectedDomain:pending.expectedDomain,bindingRevision:pending.bindingRevision},signal,pending.key,w),p);if(!matchesPending(run,pending))throw invalid();return run}
const importPath=(p:string,i:string)=>path(p)+'/crawlseo-imports/'+uuid(i);
export async function getImport(w:string,p:string,i:string,signal:AbortSignal){const r=parseImport(await fetchJson(importPath(p,i),signal,w),p);if(r.importId!==i)throw invalid();return r}
export async function cancelImport(w:string,p:string,i:string,signal:AbortSignal){const r=parseImport(await postJson(importPath(p,i)+'/cancel',{},signal,undefined,w),p);if(r.importId!==i)throw invalid();return r}

