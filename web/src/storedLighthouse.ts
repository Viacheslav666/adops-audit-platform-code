import {LIGHTHOUSE_VERSION,LIGHTHOUSE_REVISION,LIGHTHOUSE_MAX_BYTES,origins,auditKinds,normalizedObservedAt,textSha,parseImport,type AuditKind,type AuditSummary,type Item,type Viewport,type Origin,type ImportRun,type Receipt} from './lighthouseReport';
import {canonicalScopeUrl} from './setup';
export const lighthouseSource='LIGHTHOUSE_REPORT' as const;
export const lighthouseRuleIds=['M-13','M-14','M-17','S-04'] as const;
export type LighthouseRuleId=typeof lighthouseRuleIds[number];
export const isLighthouseRule=(id:string):id is LighthouseRuleId=>lighthouseRuleIds.some(r=>r===id);
export type LighthouseSourceSnapshot={source:typeof lighthouseSource;importId:string;configVersionId:string;sourceVersion:typeof LIGHTHOUSE_VERSION;normalizerRevision:typeof LIGHTHOUSE_REVISION;bindingRevision:string;normalizedSha256:string;importedAt:string;observationAt:string;ageBasis:'OWNER_DECLARED_LIGHTHOUSE_FETCH_TIME';freshness:'FRESH'|'STALE';sourceTrust:'OWNER_UPLOADED_UNVERIFIED';expectedDomain:string;declaredOrigin:Origin;pageUrlSha256:string;rawFileSha256:string;rawFileBytes:number;formFactor:'mobile'|'desktop';configuredViewport:Viewport;lighthouseAudits:AuditSummary[];populationCoverageKnown:false;authorizesMetricPass:false};
export type LighthouseResource=Item&{auditKind:AuditKind};
type EvidenceBase={evidenceId:string;source:typeof lighthouseSource;importId:string;normalizedSha256:string;ordinal:number;sourceTrust:'OWNER_UPLOADED_UNVERIFIED'};
export type LighthouseEvidence=EvidenceBase&({kind:'LIGHTHOUSE_RESOURCE';lighthouseResource:LighthouseResource}|{kind:'LIGHTHOUSE_AUDIT';lighthouseAudit:AuditSummary});
export type LighthouseRef={kind:'LIGHTHOUSE_RESOURCE'|'LIGHTHOUSE_AUDIT';ordinal:number};
export const lighthouseMissing:Record<LighthouseRuleId,string[]>={
 'M-13':['ACTUAL_TRANSFER_BYTES','INTERACTION_COVERAGE','TEMPLATE_BUDGET'],
 'M-14':['ACTUAL_TRANSFER_BYTES','INTERACTION_COVERAGE','RENDER_BLOCKING_DIAGNOSTICS','TEMPLATE_BUDGET'],
 'M-17':['ACTUAL_DISPLAYED_IMAGE_DIMENSIONS','ACTUAL_IMAGE_FORMAT','ACTUAL_NATURAL_IMAGE_DIMENSIONS','GALLERY_VIEWPORT_REVIEW','IMAGE_QUALITY_REVIEW'],
 'S-04':['EXPECTED_TEMPLATE_DEVICE_INVENTORY','INDEPENDENT_TRANSFER_VALIDATION','UNCOVERED_TEMPLATE_DEVICE_MEASUREMENTS']};
export const lighthousePositive:Record<LighthouseRuleId,string>={'M-13':'RETAINED_UNUSED_JS_DIAGNOSTIC_CANDIDATE','M-14':'RETAINED_UNUSED_CSS_DIAGNOSTIC_CANDIDATE','M-17':'RETAINED_RESPONSIVE_IMAGE_SIZE_CANDIDATE','S-04':'RETAINED_LIGHTHOUSE_DIAGNOSTIC_AVAILABILITY'};
const ruleAudit:Record<Exclude<LighthouseRuleId,'S-04'>,AuditKind>={'M-13':'JS_UNUSED','M-14':'CSS_UNUSED','M-17':'IMAGE_RESPONSIVE'};
const bad=()=>new Error('Некорректный закреплённый источник или доказательство Lighthouse');
function object(v:unknown,keys:readonly string[]){if(!v||typeof v!=='object'||Array.isArray(v))throw bad();const o=v as Record<string,unknown>;if(Object.keys(o).length!==keys.length||keys.some(k=>!Object.prototype.hasOwnProperty.call(o,k)))throw bad();return o}
function sha(v:unknown){if(typeof v!=='string'||!/^[a-f0-9]{64}$/.test(v))throw bad();return v}
function uuid(v:unknown){if(typeof v!=='string'||!/^[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}$/.test(v))throw bad();return v}
function one<T extends string>(v:unknown,allowed:readonly T[]):T{if(typeof v!=='string'||!allowed.includes(v as T))throw bad();return v as T}
function integer(v:unknown,min:number,max:number){if(typeof v!=='number'||!Number.isSafeInteger(v)||v<min||v>max)throw bad();return v}
function instant(v:unknown,maxFraction=9){if(typeof v!=='string')throw bad();const m=/^(\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2})(?:\.(\d{1,9}))?Z$/.exec(v);if(!m||Number(v.slice(0,4))<1970||(m[2]?.length??0)>maxFraction||!Number.isFinite(Date.parse(v))||new Date(v).toISOString().slice(0,19)!==m[1])throw bad();return v}
function nanos(s:string){const exact=instant(s),fraction=exact.match(/\.(\d+)Z$/)?.[1]??'';return BigInt(Date.parse(exact.slice(0,19)+'Z'))*1000000n+BigInt(fraction.padEnd(9,'0'))}
function viewport(v:unknown):Viewport{const o=object(v,['width','height','dprMilli']);return {width:integer(o.width,1,10000),height:integer(o.height,1,10000),dprMilli:integer(o.dprMilli,1,10000)}}
const auditFields=['auditKind','state','reportedItemCount','retainedItemCount','omittedZeroCount','omittedUnsupportedCount','omittedLimitCount'] as const;
export function parseLighthouseAudit(v:unknown,kind?:AuditKind):AuditSummary{const o=object(v,auditFields),auditKind=one(o.auditKind,auditKinds),state=one(o.state,['MEASURED','MISSING','UNAVAILABLE'] as const);if(kind&&auditKind!==kind)throw bad();
 if(state!=='MEASURED'){if(auditFields.slice(2).some(k=>o[k]!==null))throw bad();return {auditKind,state,reportedItemCount:null,retainedItemCount:null,omittedZeroCount:null,omittedUnsupportedCount:null,omittedLimitCount:null}}
 const reportedItemCount=integer(o.reportedItemCount,0,500),retainedItemCount=integer(o.retainedItemCount,0,100),omittedZeroCount=integer(o.omittedZeroCount,0,500),omittedUnsupportedCount=integer(o.omittedUnsupportedCount,0,500),omittedLimitCount=integer(o.omittedLimitCount,0,500);
 if(retainedItemCount+omittedZeroCount+omittedUnsupportedCount+omittedLimitCount!==reportedItemCount||omittedLimitCount>0&&retainedItemCount!==100)throw bad();
 return {auditKind,state,reportedItemCount,retainedItemCount,omittedZeroCount,omittedUnsupportedCount,omittedLimitCount}
}
const sourceFields=['source','importId','configVersionId','sourceVersion','normalizerRevision','bindingRevision','normalizedSha256','importedAt','observationAt','ageBasis','freshness','sourceTrust','expectedDomain','declaredOrigin','pageUrlSha256','rawFileSha256','rawFileBytes','formFactor','configuredViewport','lighthouseAudits','populationCoverageKnown','authorizesMetricPass'] as const;
export function parseLighthouseSource(v:unknown,config:string,created:string,maxAge:number):LighthouseSourceSnapshot{
 const o=object(v,sourceFields),importedAt=instant(o.importedAt,6),observationAt=instant(o.observationAt,6),expectedDomain=typeof o.expectedDomain==='string'?o.expectedDomain:'',freshness=one(o.freshness,['FRESH','STALE'] as const),elapsed=nanos(created)-nanos(observationAt);
 if(o.source!==lighthouseSource||o.configVersionId!==config||o.sourceVersion!==LIGHTHOUSE_VERSION||o.normalizerRevision!==LIGHTHOUSE_REVISION||o.sourceTrust!=='OWNER_UPLOADED_UNVERIFIED'||o.ageBasis!=='OWNER_DECLARED_LIGHTHOUSE_FETCH_TIME'||o.populationCoverageKnown!==false||o.authorizesMetricPass!==false||expectedDomain.length>239||canonicalScopeUrl('https://'+expectedDomain+'/').host!==expectedDomain||!Array.isArray(o.lighthouseAudits)||o.lighthouseAudits.length!==3||!Number.isInteger(maxAge)||maxAge<1||maxAge>90||elapsed<0n||nanos(importedAt)>nanos(created)||nanos(observationAt)>nanos(importedAt)||freshness!==(elapsed<=BigInt(maxAge)*86400000000000n?'FRESH':'STALE'))throw bad();
 return {source:lighthouseSource,importId:uuid(o.importId),configVersionId:uuid(config),sourceVersion:LIGHTHOUSE_VERSION,normalizerRevision:LIGHTHOUSE_REVISION,bindingRevision:sha(o.bindingRevision),normalizedSha256:sha(o.normalizedSha256),importedAt,observationAt,ageBasis:'OWNER_DECLARED_LIGHTHOUSE_FETCH_TIME',freshness,sourceTrust:'OWNER_UPLOADED_UNVERIFIED',expectedDomain,declaredOrigin:one(o.declaredOrigin,origins),pageUrlSha256:sha(o.pageUrlSha256),rawFileSha256:sha(o.rawFileSha256),rawFileBytes:integer(o.rawFileBytes,1,LIGHTHOUSE_MAX_BYTES),formFactor:one(o.formFactor,['mobile','desktop'] as const),configuredViewport:viewport(o.configuredViewport),lighthouseAudits:o.lighthouseAudits.map((x,i)=>parseLighthouseAudit(x,auditKinds[i]!)),populationCoverageKnown:false,authorizesMetricPass:false}
}
export const lighthouseSlot=(kind:AuditKind,ordinal:number)=>auditKinds.indexOf(kind)*500+integer(ordinal,1,500);
export function parseLighthouseEvidence(v:unknown):LighthouseEvidence{
 if(!v||typeof v!=='object'||Array.isArray(v))throw bad();const kind=one((v as Record<string,unknown>).kind,['LIGHTHOUSE_RESOURCE','LIGHTHOUSE_AUDIT'] as const),o=object(v,['evidenceId','source','importId','normalizedSha256','kind','ordinal','sourceTrust',kind==='LIGHTHOUSE_RESOURCE'?'lighthouseResource':'lighthouseAudit']);
 if(o.source!==lighthouseSource||o.sourceTrust!=='OWNER_UPLOADED_UNVERIFIED')throw bad();const ordinal=integer(o.ordinal,1,kind==='LIGHTHOUSE_RESOURCE'?1500:3),base={evidenceId:uuid(o.evidenceId),source:lighthouseSource,importId:uuid(o.importId),normalizedSha256:sha(o.normalizedSha256),ordinal,sourceTrust:'OWNER_UPLOADED_UNVERIFIED' as const};
 if(kind==='LIGHTHOUSE_RESOURCE'){const r=object(o.lighthouseResource,['auditKind','ordinal','resourceUrlSha256','totalBytes','wastedBytes']),auditKind=one(r.auditKind,auditKinds),inner=integer(r.ordinal,1,500),totalBytes=integer(r.totalBytes,1,1000000000),wastedBytes=integer(r.wastedBytes,1,totalBytes);if(lighthouseSlot(auditKind,inner)!==ordinal)throw bad();return {...base,kind,lighthouseResource:{auditKind,ordinal:inner,resourceUrlSha256:sha(r.resourceUrlSha256),totalBytes,wastedBytes}}}
 const lighthouseAudit=parseLighthouseAudit(o.lighthouseAudit,auditKinds[ordinal-1]!);if(lighthouseAudit.state!=='MEASURED')throw bad();return {...base,kind,lighthouseAudit}
}
export async function lighthouseDeclarationDigest(r:Receipt):Promise<string>{
 const fields=['lighthouse-owner-declaration-v1',r.workspaceId,r.projectId,r.configVersionId,r.catalogVersionId,r.expectedDomain,r.normalizerRevision,r.sourceVersion,r.sourceTrust,r.declaredOrigin,r.pageUrlSha256,normalizedObservedAt(r.observedAt),r.rawFileSha256,r.rawFileBytes,r.formFactor,r.configuredViewport.width,r.configuredViewport.height,r.configuredViewport.dprMilli,r.populationCoverageKnown,r.authorizesMetricPass],enc=new TextEncoder();
 return textSha(fields.map(v=>{const s=String(v);return 'V'+enc.encode(s).length+':'+s+';'}).join(''))
}
export type VerifiedLighthouse={imported:ImportRun;declarationSha256:string};
export async function verifyLighthouseImport(imported:ImportRun,w:string,p:string):Promise<VerifiedLighthouse>{const exact=await parseImport(imported,w,p);instant(exact.createdAt,6);return {imported:exact,declarationSha256:await lighthouseDeclarationDigest(exact.receipt)}}
const summarize=(r:Receipt)=>r.audits.map(({items,...summary})=>summary);
export function pinnedLighthouseReceipt(source:LighthouseSourceSnapshot|undefined,verified:VerifiedLighthouse|undefined,projectId:string,configVersionId:string,catalogVersionId:string):Receipt|null{
 if(!source){if(verified)throw bad();return null}if(!verified)throw bad();const i=verified.imported,r=i.receipt;
 instant(i.createdAt,6);instant(source.importedAt,6);
 if(i.status!=='COMMITTED'||i.importId!==source.importId||i.projectId!==projectId||r.projectId!==projectId||r.configVersionId!==configVersionId||i.configVersionId!==configVersionId||source.configVersionId!==configVersionId||r.catalogVersionId!==catalogVersionId||i.previewHash!==r.normalizedSha256||r.normalizedSha256!==source.normalizedSha256||verified.declarationSha256!==source.bindingRevision||nanos(i.createdAt)!==nanos(source.importedAt)||nanos(r.observedAt)!==nanos(source.observationAt)||r.sourceVersion!==source.sourceVersion||r.normalizerRevision!==source.normalizerRevision||r.sourceTrust!==source.sourceTrust||r.expectedDomain!==source.expectedDomain||r.declaredOrigin!==source.declaredOrigin||r.pageUrlSha256!==source.pageUrlSha256||r.rawFileSha256!==source.rawFileSha256||r.rawFileBytes!==source.rawFileBytes||r.formFactor!==source.formFactor||JSON.stringify(r.configuredViewport)!==JSON.stringify(source.configuredViewport)||JSON.stringify(summarize(r))!==JSON.stringify(source.lighthouseAudits)||r.populationCoverageKnown!==source.populationCoverageKnown||r.authorizesMetricPass!==source.authorizesMetricPass)throw bad();
 return source.freshness==='FRESH'?r:null
}
export type LighthouseOutcome={verdict:'PARTIAL'|'NO_DATA';reasonCodes:string[];missingSources:string[];refs:LighthouseRef[]};
const noData=(id:LighthouseRuleId,reason:string):LighthouseOutcome=>({verdict:'NO_DATA',reasonCodes:[reason],missingSources:[...lighthouseMissing[id],...(reason==='FRESH_COMPATIBLE_LIGHTHOUSE_REQUIRED'?['FRESH_COMPATIBLE_IMPORT']:[])].sort(),refs:[]});
export function deriveLighthouseWitnesses(id:LighthouseRuleId,receipt:Receipt|null):LighthouseOutcome{
 if(!receipt)return noData(id,'FRESH_COMPATIBLE_LIGHTHOUSE_REQUIRED');
 const audits=id==='S-04'?receipt.audits:receipt.audits.filter(a=>a.auditKind===ruleAudit[id]);
 if(audits.length!==(id==='S-04'?3:1)||audits.some(a=>a.state!=='MEASURED'))return noData(id,'LIGHTHOUSE_DIAGNOSTIC_UNAVAILABLE');
 const refs:LighthouseRef[]=id==='S-04'?audits.map(a=>({kind:'LIGHTHOUSE_AUDIT',ordinal:auditKinds.indexOf(a.auditKind)+1})):audits[0]!.items.map(r=>({kind:'LIGHTHOUSE_RESOURCE',ordinal:lighthouseSlot(audits[0]!.auditKind,r.ordinal)}));
 if(refs.length===0)return noData(id,'NO_RETAINED_LIGHTHOUSE_RESOURCE');
 return {verdict:'PARTIAL',reasonCodes:[lighthousePositive[id]],missingSources:[...lighthouseMissing[id]],refs}
}
/** Match evidence to exact immutable typed source, including original position; never sum estimates. */
export function matchesLighthouseEvidence(e:LighthouseEvidence,source:LighthouseSourceSnapshot,receipt:Receipt):boolean{
 if(e.importId!==source.importId||e.normalizedSha256!==source.normalizedSha256||e.sourceTrust!==source.sourceTrust)return false;
 if(e.kind==='LIGHTHOUSE_AUDIT'){const a=receipt.audits[e.ordinal-1];if(!a||a.state!=='MEASURED')return false;const {items,...summary}=a;return JSON.stringify(summary)===JSON.stringify(e.lighthouseAudit)}
 const r=e.lighthouseResource,a=receipt.audits.find(a=>a.auditKind===r.auditKind),row=a?.items.find(i=>i.ordinal===r.ordinal);return !!row&&a?.state==='MEASURED'&&lighthouseSlot(r.auditKind,r.ordinal)===e.ordinal&&JSON.stringify({auditKind:r.auditKind,...row})===JSON.stringify(r)
}
