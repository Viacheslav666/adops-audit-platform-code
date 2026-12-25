import {fetchJson, postJson} from './api';
import {canonicalScopeUrl} from './setup';
import type {Project} from './s1';

export const sourceVersion='v0.8.2';
export type Sentiment='POSITIVE'|'NEUTRAL'|'NEGATIVE'|'MIXED';
export type Assessment={mentioned:boolean;probability:number;sentiment:Sentiment|null;position:number|null;mentionCount:number|null};
export type CompetitorAssessment={nameSha256:string;assessment:Assessment};
export type Citation={urlSha256:string;domainSha256:string;sameDomain:boolean;citationIndex:number;titlePresent:boolean};
export type SourceEvidence={endpoint:'ME'|'BRAND'|'RUN'|'BRAND_RECHECK';requestSha256:string;rawResponseSha256:string;rawResponseBytes:number;fetchedAt:string};
export type Observation={providerRunId:string;observedAt:string;ageSeconds:number;model:string|null;modelSha256:string;provider:string|null;providerSha256:string|null;webSearchEnabled:boolean;country:string|null;brandMentioned:boolean;competitorsMentionedSha256:string[];judgeState:'RETAINED_EXPERIMENTAL'|'UNAVAILABLE_LEGACY';brandAssessment:Assessment|null;competitorAssessments:CompetitorAssessment[];answerState:'TEXT_RETAINED'|'NO_EXTRACTED_TEXT';answerSha256:string|null;answerChars:number|null;webQueriesSha256:string[];citations:Citation[]};
export type Receipt={observation:Observation;sources:SourceEvidence[];normalizerRevision:'elmo-run-v2-relative-sha';historicalBrandDomainVerified:false;sampleCoverageKnown:false;language:null};
export type Connection={available:boolean;connectorId:string|null;sourceVersion:typeof sourceVersion;providerOrganizationId:string|null;providerBrandId:string|null;providerPromptId:string|null;expectedDomain:string|null;configVersionId:string|null;bindingRevision:string|null;blockers:string[]};
export type ImportStatus='QUEUED'|'RUNNING'|'COMPLETED'|'FAILED'|'CANCELLED';
export type ImportRun={importId:string;projectId:string;connectorId:string;configVersionId:string;providerOrganizationId:string;providerBrandId:string;providerPromptId:string;expectedDomain:string;bindingRevision:string;providerRunId:string;sourceVersion:typeof sourceVersion;status:ImportStatus;createdAt:string;startedAt:string|null;finishedAt:string|null;reason:string|null;authorizesMetricPass:false;result:Receipt|null};
export type LocalPreview={connectorId:string;configVersionId:string;providerOrganizationId:string;providerBrandId:string;providerPromptId:string;expectedDomain:string;bindingRevision:string;providerRunId:string;sourceVersion:typeof sourceVersion};
export type PendingImport=LocalPreview&{key:string};
type List<T>={items:T[];total:number};
const UUID=/^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i,SHA=/^[a-f0-9]{64}$/;
const failures=['SCOPE_MISMATCH','SOURCE_UNAVAILABLE','AUTH_DENIED','NOT_FOUND','RATE_LIMITED','REDIRECT_DENIED','HTTP_ERROR','BODY_LIMIT','INVALID_RESPONSE','BRAND_CHANGED','DEADLINE_EXCEEDED','BINDING_STALE','CONFIG_STALE','OWNER_REVOKED','LEASE_EXPIRED','INTERNAL_ERROR'];
const states=['QUEUED','RUNNING','COMPLETED','FAILED','CANCELLED'];
const invalid=()=>new Error('Ответ импорта Elmo не соответствует контракту');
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
export function validRunId(s:string){return UUID.test(s)}
function providerRunId(v:unknown){const s=uuid(v);return s.toLowerCase()}
function domain(v:unknown){const s=str(v);if(canonicalScopeUrl('https://'+s+'/').host!==s)throw invalid();return s}
const bool=(v:unknown)=>{if(typeof v!=='boolean')throw invalid();return v};
const nullable=<T>(v:unknown,f:(x:unknown)=>T):T|null=>v===null?null:f(v);
function one<T extends string>(v:unknown,values:readonly T[]):T{const s=str(v);if(!values.includes(s as T))throw invalid();return s as T}
const modelHashes:Record<string,string>={"chatgpt":"60965168ce762e949600281ba6d01fee136e5b6e8257b1f216f9025ed324474c","claude":"c857d09db23e6822e3600bc06ad8d58f92ed62bc8efd81c753f77048662cb97d","google-ai-mode":"f2bf2187fb003b05e060c9f10557f96c20168f77461abb12274a59efff043681","google-ai-overview":"69270a5c7bc080d66fba36783967bba73622be3e443c6f49b34a9cf83dd2fd2b","gemini":"5d72436256ada53828b51895a94bb8489e9f1ac4fe937a8024ef1594e7045ff6","copilot":"3ea125d0bff386e6754b3782b300016fc79a9cf8f8669c0a5c3db64467ddb681","bing-ai-mode":"6d24ac3f7f969d4d3464189711df9bf0ed810b193496885d7b9b2fb49fe9af52","perplexity":"45d780f82c9247fc1142f8b60c12b6c6cd3d9f23dd836cfa6e84c498d2f83292","grok":"add92b9cde2bdbf3daaf65a0db79e9b1a7fa428b71b4d6ce38c742eb6dca0c1c","mistral":"920510199770f4d65cb8aaa2cd12bdb2b8c37f5b3907c50a734a0e3409da2823","deepseek":"6f7ac1823da81d2e52d1a1549ee69c85bbf8bb56d06682849e7c09da2785ce3b","kimi":"e4f9c522e1c89280e9561b825f4f24fe32b51ff82d61e5c2b1dfd0321c35a90b","qwen":"67f2d22514622d1be30c14ee9f3cb104503a159a33a656ca91a1953aa9616429","glm":"2bf548d8056029c73e6e28132d19a3a277a49daf32b1c1ba7b0b7fc7e78bf5cd","meta":"ea3bd73e2b506e00527232b3ed743c066da83a8e3066f62a71e75eb9b4aa1db6"};
const providerHashes:Record<string,string>={"searchapi":"883443eb965284cd11f3cb9087530006b7caad2ffbf0981e2211cf22c1594a99","olostep":"1ddd8f9a9ec87ee8dad5735ea53a567f2365aae6e519c376058036530b3de156","brightdata":"6013857c6e7c9f0260885e487f775b1447c101076bd0b16957ff390a891ce703","oxylabs":"232bdfc7ffb8845e02596f9b7ca691b995295785287772b13f2543a670c9c87e","cloro":"85e64e4186a242b7c7c64405189b08ba7553e88cb46b51f63d40943d6f1dde57","openai-api":"c26e1426334af8eef14ef6a3f8eef51980aa15123d228ff97d4488397591f271","anthropic-api":"0ef3e43b95d957cb00810165d321ba5834f641427411cad689554ca57b651f94","mistral-api":"91f36b2e3d1299eb898ec326ade0c7d22e55621ea27cb311e388b14b9abf6982","gemini-api":"59cff1cc137f88a974006399069ae07fd736372a97ee68583e715eb239c95df0","zai-api":"616b6e734250dafec7a288e627c6c26fbd0d4ea47be425bd00d20a36d9fd4777","dataforseo":"1af6c9cd4f8bbfa3551855221f095a2ad109b567eae132d6b39128336a94349d","openrouter":"7f871cbf905f6e0cd598b11609f33f609e60a61892ac6b37e80cf1de282ee367","stub":"725c546b990dd1b41f3d5791b37c3c0edcb1f08cf150bdae32a73dfd166e02d7"};
function known(v:unknown,hash:string|null,allowed:Record<string,string>){if(v===null)return null;const k=str(v);if(!Object.prototype.hasOwnProperty.call(allowed,k)||allowed[k]!==hash)throw invalid();return k}
function positive(v:unknown){const n=int(v);if(n===0)throw invalid();return n}
function assessment(v:unknown):Assessment{const o=object(v);keys(o,['mentioned','probability','sentiment','position','mentionCount']);const probability=o.probability;if(typeof probability!=='number'||!Number.isFinite(probability)||probability<0||probability>1)throw invalid();return {mentioned:bool(o.mentioned),probability,sentiment:nullable(o.sentiment,x=>one(x,['POSITIVE','NEUTRAL','NEGATIVE','MIXED'])),position:nullable(o.position,positive),mentionCount:nullable(o.mentionCount,positive)}}
function competitor(v:unknown):CompetitorAssessment{const o=object(v);keys(o,['nameSha256','assessment']);return {nameSha256:sha(o.nameSha256),assessment:assessment(o.assessment)}}
function citation(v:unknown):Citation{const o=object(v);keys(o,['urlSha256','domainSha256','sameDomain','citationIndex','titlePresent']);const citationIndex=int(o.citationIndex);if(citationIndex>1000000)throw invalid();return {urlSha256:sha(o.urlSha256),domainSha256:sha(o.domainSha256),sameDomain:bool(o.sameDomain),citationIndex,titlePresent:bool(o.titlePresent)}}
function observation(v:unknown):Observation{
 const o=object(v);keys(o,['providerRunId','observedAt','ageSeconds','model','modelSha256','provider','providerSha256','webSearchEnabled','country','brandMentioned','competitorsMentionedSha256','judgeState','brandAssessment','competitorAssessments','answerState','answerSha256','answerChars','webQueriesSha256','citations']);
 const observedAt=date(o.observedAt),ageSeconds=int(o.ageSeconds),modelSha256=sha(o.modelSha256),providerSha256=nullable(o.providerSha256,sha),model=known(o.model,modelSha256,modelHashes),provider=known(o.provider,providerSha256,providerHashes),country=nullable(o.country,str),competitorsMentionedSha256=arr(o.competitorsMentionedSha256,sha),judgeState=one(o.judgeState,['UNAVAILABLE_LEGACY','RETAINED_EXPERIMENTAL']),brandAssessment=nullable(o.brandAssessment,assessment),competitorAssessments=arr(o.competitorAssessments,competitor),answerState=one(o.answerState,['TEXT_RETAINED','NO_EXTRACTED_TEXT']),answerSha256=nullable(o.answerSha256,sha),answerChars=nullable(o.answerChars,int),webQueriesSha256=arr(o.webQueriesSha256,sha),citations=arr(o.citations,citation);
 uniq(competitorAssessments.map(x=>x.nameSha256));
 if(country!==null&&!/^[A-Z]{2}$/.test(country)||competitorsMentionedSha256.length>500||competitorAssessments.length>500||judgeState==='UNAVAILABLE_LEGACY'&&(brandAssessment!==null||competitorAssessments.length!==0)||answerState==='TEXT_RETAINED'&&(answerSha256===null||answerChars===null||answerChars>524288)||answerState==='NO_EXTRACTED_TEXT'&&(answerSha256!==null||answerChars!==null)||webQueriesSha256.length>500||citations.length>1000||citations.some((x,i)=>i>0&&x.citationIndex<citations[i-1]!.citationIndex))throw invalid();
 return {providerRunId:providerRunId(o.providerRunId),observedAt,ageSeconds,model,modelSha256,provider,providerSha256,webSearchEnabled:bool(o.webSearchEnabled),country,brandMentioned:bool(o.brandMentioned),competitorsMentionedSha256,judgeState,brandAssessment,competitorAssessments,answerState,answerSha256,answerChars,webQueriesSha256,citations}
}
function evidence(v:unknown):SourceEvidence{const o=object(v);keys(o,['endpoint','requestSha256','rawResponseSha256','rawResponseBytes','fetchedAt']);const rawResponseBytes=int(o.rawResponseBytes);if(rawResponseBytes<1||rawResponseBytes>1048576)throw invalid();return {endpoint:one(o.endpoint,['ME','BRAND','RUN','BRAND_RECHECK']),requestSha256:sha(o.requestSha256),rawResponseSha256:sha(o.rawResponseSha256),rawResponseBytes,fetchedAt:date(o.fetchedAt)}}
export function parseConnection(v:unknown):Connection{
 const o=object(v);keys(o,['available','connectorId','sourceVersion','providerOrganizationId','providerBrandId','providerPromptId','expectedDomain','configVersionId','bindingRevision','blockers']);const connectorId=o.connectorId===null?null:uuid(o.connectorId),providerOrganizationId=o.providerOrganizationId===null?null:identifier(o.providerOrganizationId),providerBrandId=o.providerBrandId===null?null:identifier(o.providerBrandId),providerPromptId=o.providerPromptId===null?null:uuid(o.providerPromptId),expectedDomain=o.expectedDomain===null?null:domain(o.expectedDomain),configVersionId=o.configVersionId===null?null:uuid(o.configVersionId),bindingRevision=o.bindingRevision===null?null:sha(o.bindingRevision),blockers=uniq(arr(o.blockers,code));
 if(o.sourceVersion!==sourceVersion||typeof o.available!=='boolean'||(connectorId===null)!==(providerOrganizationId===null)||(connectorId===null)!==(providerBrandId===null)||(connectorId===null)!==(providerPromptId===null)||(connectorId===null)!==(expectedDomain===null)||(connectorId===null)!==(bindingRevision===null)||o.available&&(connectorId===null||configVersionId===null||blockers.length!==0)||!o.available&&!blockers.length)throw invalid();
 return {available:o.available,connectorId,sourceVersion,providerOrganizationId,providerBrandId,providerPromptId,expectedDomain,configVersionId,bindingRevision,blockers}
}
export function parseReceipt(v:unknown):Receipt{
 const o=object(v);keys(o,['observation','sources','normalizerRevision','historicalBrandDomainVerified','sampleCoverageKnown','language']);
 const obs=observation(o.observation),sources=arr(o.sources,evidence),expected=['ME','BRAND','RUN','BRAND_RECHECK'];
 if(o.normalizerRevision!=='elmo-run-v2-relative-sha'||o.historicalBrandDomainVerified!==false||o.sampleCoverageKnown!==false||o.language!==null||sources.length!==4||sources.some((x,i)=>x.endpoint!==expected[i]||i>0&&Date.parse(x.fetchedAt)<Date.parse(sources[i-1]!.fetchedAt))||sources.reduce((n,x)=>n+x.rawResponseBytes,0)>4194304)throw invalid();
 const fetchedAt=Date.parse(sources[2]!.fetchedAt),at=Date.parse(obs.observedAt);if(at>fetchedAt||Math.abs(Math.floor((fetchedAt-at)/1000)-obs.ageSeconds)>1)throw invalid();
 return {observation:obs,sources,normalizerRevision:'elmo-run-v2-relative-sha',historicalBrandDomainVerified:false,sampleCoverageKnown:false,language:null}
}
export function parseImport(v:unknown,projectId:string):ImportRun{
 const o=object(v);keys(o,['importId','projectId','connectorId','configVersionId','providerOrganizationId','providerBrandId','providerPromptId','expectedDomain','bindingRevision','providerRunId','sourceVersion','status','createdAt','startedAt','finishedAt','reason','authorizesMetricPass','result']);
 const status=str(o.status) as ImportStatus,createdAt=date(o.createdAt),startedAt=o.startedAt===null?null:date(o.startedAt),finishedAt=o.finishedAt===null?null:date(o.finishedAt),reason=o.reason===null?null:code(o.reason),result=o.result===null?null:parseReceipt(o.result);
 if(o.projectId!==projectId||o.sourceVersion!==sourceVersion||o.authorizesMetricPass!==false||!states.includes(status)||startedAt!==null&&Date.parse(startedAt)<Date.parse(createdAt)||finishedAt!==null&&Date.parse(finishedAt)<Date.parse(startedAt??createdAt))throw invalid();
 if(status==='QUEUED'&&(startedAt!==null||finishedAt!==null||reason!==null||result!==null)||status==='RUNNING'&&(startedAt===null||finishedAt!==null||reason!==null||result!==null)||status==='COMPLETED'&&(startedAt===null||finishedAt===null||reason!==null||result===null)||status==='FAILED'&&(finishedAt===null||reason===null||!failures.includes(reason)||result!==null)||status==='CANCELLED'&&(finishedAt===null||reason!=='CANCELLED'||result!==null))throw invalid();
 if(result&&(result.observation.providerRunId!==providerRunId(o.providerRunId)||result.sources.some(s=>Date.parse(s.fetchedAt)<Date.parse(startedAt!)||Date.parse(s.fetchedAt)>Date.parse(finishedAt!))))throw invalid();
 return {importId:uuid(o.importId),projectId,connectorId:uuid(o.connectorId),configVersionId:uuid(o.configVersionId),providerOrganizationId:identifier(o.providerOrganizationId),providerBrandId:identifier(o.providerBrandId),providerPromptId:uuid(o.providerPromptId),expectedDomain:domain(o.expectedDomain),bindingRevision:sha(o.bindingRevision),providerRunId:providerRunId(o.providerRunId),sourceVersion,status,createdAt,startedAt,finishedAt,reason,authorizesMetricPass:false,result}
}
export function localPreview(connection:Connection,project:Project,id:string):LocalPreview{
 if(!connection.available||!connection.connectorId||!connection.providerOrganizationId||!connection.providerBrandId||!connection.providerPromptId||!connection.expectedDomain||!connection.bindingRevision||connection.configVersionId!==project.configVersionId||!validRunId(id))throw invalid();
 let site:URL;try{site=new URL(project.config.siteUrl)}catch{throw invalid()}if(!['http:','https:'].includes(site.protocol)||site.hostname!==connection.expectedDomain)throw invalid();
 return {connectorId:connection.connectorId,configVersionId:project.configVersionId,providerOrganizationId:connection.providerOrganizationId,providerBrandId:connection.providerBrandId,providerPromptId:connection.providerPromptId,expectedDomain:connection.expectedDomain,bindingRevision:connection.bindingRevision,providerRunId:providerRunId(id),sourceVersion}
}
export function matchesPending(run:ImportRun,pending:PendingImport){return run.connectorId===pending.connectorId&&run.configVersionId===pending.configVersionId&&run.providerOrganizationId===pending.providerOrganizationId&&run.providerBrandId===pending.providerBrandId&&run.providerPromptId===pending.providerPromptId&&run.expectedDomain===pending.expectedDomain&&run.bindingRevision===pending.bindingRevision&&run.providerRunId===pending.providerRunId&&run.sourceVersion===pending.sourceVersion}
export function pendingKey(w:string,p:string,actor:string){return 'adops:s3d:elmo:'+encodeURIComponent(actor)+':'+uuid(w)+':'+uuid(p)}
function idem(v:unknown){const s=str(v);if(!/^[A-Za-z0-9._:-]{16,128}$/.test(s))throw invalid();return s}
export function readPending(storage:Storage,w:string,p:string,actor:string):PendingImport|null{
 const raw=storage.getItem(pendingKey(w,p,actor));if(!raw)return null;const o=object(JSON.parse(raw));keys(o,['connectorId','configVersionId','providerOrganizationId','providerBrandId','providerPromptId','expectedDomain','bindingRevision','providerRunId','sourceVersion','key']);if(o.sourceVersion!==sourceVersion)throw invalid();
 return {connectorId:uuid(o.connectorId),configVersionId:uuid(o.configVersionId),providerOrganizationId:identifier(o.providerOrganizationId),providerBrandId:identifier(o.providerBrandId),providerPromptId:uuid(o.providerPromptId),expectedDomain:domain(o.expectedDomain),bindingRevision:sha(o.bindingRevision),providerRunId:providerRunId(o.providerRunId),sourceVersion,key:idem(o.key)}
}
export function savePending(storage:Storage,w:string,p:string,actor:string,preview:LocalPreview,key:string):PendingImport{
 const old=readPending(storage,w,p,actor);if(old){if(old.connectorId!==preview.connectorId||old.providerRunId!==preview.providerRunId||old.configVersionId!==preview.configVersionId||old.providerOrganizationId!==preview.providerOrganizationId||old.providerBrandId!==preview.providerBrandId||old.providerPromptId!==preview.providerPromptId||old.expectedDomain!==preview.expectedDomain||old.bindingRevision!==preview.bindingRevision)throw invalid();return old}
 const value={...preview,key:idem(key)};storage.setItem(pendingKey(w,p,actor),JSON.stringify(value));return value
}
export function definiteNoImport(status:number,code:string|undefined,hadSavedKey:boolean):boolean{
 if(hadSavedKey)return false;
 return status===400&&code==='INVALID_IMPORT_REQUEST'||status===403&&['OWNER_REQUIRED','ELMO_DISABLED'].includes(code??'')||status===409&&['IMPORT_ALREADY_ACTIVE','IMPORT_HISTORY_LIMIT','CONFIG_REQUIRED','CONFIG_DOMAIN_MISMATCH','IMPORT_PREVIEW_STALE'].includes(code??'')||status===429&&code==='IMPORT_RATE_LIMIT'||status===503&&code==='ELMO_UNAVAILABLE'
}
const path=(p:string)=>'/api/v1/projects/'+uuid(p);
export async function getConnection(w:string,p:string,signal:AbortSignal){return parseConnection(await fetchJson(path(p)+'/elmo-connection',signal,w))}
export async function listImports(w:string,p:string,signal:AbortSignal):Promise<List<ImportRun>>{
 const o=object(await fetchJson(path(p)+'/elmo-imports',signal,w));keys(o,['items','total']);const items=arr(o.items,v=>parseImport(v,p)),total=int(o.total);if(total<items.length||items.length>100||total>1000)throw invalid();uniq(items.map(i=>i.importId));return {items,total}
}
export async function createImport(w:string,p:string,pending:PendingImport,signal:AbortSignal){const run=parseImport(await postJson(path(p)+'/elmo-imports',{connectorId:pending.connectorId,providerRunId:pending.providerRunId,confirmReadExisting:true,configVersionId:pending.configVersionId,providerOrganizationId:pending.providerOrganizationId,providerBrandId:pending.providerBrandId,providerPromptId:pending.providerPromptId,expectedDomain:pending.expectedDomain,bindingRevision:pending.bindingRevision},signal,pending.key,w),p);if(!matchesPending(run,pending))throw invalid();return run}
const importPath=(p:string,i:string)=>path(p)+'/elmo-imports/'+uuid(i);
export async function getImport(w:string,p:string,i:string,signal:AbortSignal){const r=parseImport(await fetchJson(importPath(p,i),signal,w),p);if(r.importId!==i)throw invalid();return r}
export async function cancelImport(w:string,p:string,i:string,signal:AbortSignal){const r=parseImport(await postJson(importPath(p,i)+'/cancel',{},signal,undefined,w),p);if(r.importId!==i)throw invalid();return r}


