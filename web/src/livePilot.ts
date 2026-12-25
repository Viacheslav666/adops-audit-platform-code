import {fetchJson, postJson} from './api';
import {expectedVersion} from './model';
import {canonicalScopeUrl,type DomainClaim,type ScopeVersion} from './setup';
import {parseAttempt,type Draft,type VerificationAttempt} from './preparation';
import {compilePolicies,validateCompiledPolicy,v2RuleIds,type AcquisitionRoot,type CompiledPolicy,type RulePolicy} from './livePolicy';
import {compileV3Policies,validateCompiledV3,staticRuleIds,v3RuleIds,type CompiledV3,type V3RulePolicy} from './liveStaticPolicy';
import {parseStaticFacts,type StaticFacts} from './liveStaticFacts';
import {compileV4Policies,validateCompiledV4,contentRuleIds,v4RuleIds,type CompiledV4,type V4RulePolicy} from './liveContentPolicy';
import {parseContentFacts,type ContentFacts} from './liveContentFacts';
import {compileV5Policies,validateCompiledV5,structureRuleIds,v5RuleIds,type CompiledV5,type V5RulePolicy} from './liveStructurePolicy';
import {parseStructureFacts,type StructureFacts} from './liveStructureFacts';
import {compileV6Policies,validateCompiledV6,parseAiRobotsPolicy,baseRobotsRoots,aiRobotsNow,v6RuleIds,isAiRobotsRule,aiRobotsMissing,aiRobotsRevision,type CompiledV6,type V6RulePolicy} from './liveAiRobotsPolicy';
import {parseAiRobotsWireFacts,validateAiRobotsRuleIds,localAiRobotsAssessment,type AiRobotsWireFacts} from './liveAiRobotsFacts';

export type Capability={dnsVerificationAvailable:boolean;liveHttpAvailable:boolean;blockers:string[];supportedRuleIds:string[];v2SupportedRuleIds?:string[];v3SupportedRuleIds?:string[];v3LiveHttpAvailable?:boolean;v4SupportedRuleIds?:string[];v4LiveHttpAvailable?:boolean;v5SupportedRuleIds?:string[];v5LiveHttpAvailable?:boolean;v6SupportedRuleIds?:string[];v6LiveHttpAvailable?:boolean};
export type QuotaRevision='live-http-pilot-v1'|'live-http-audit-v2'|'live-http-audit-v3'|'live-http-audit-v4'|'live-http-audit-v5'|'live-http-audit-v6';
export type ControlledProof={attemptId:string;observedAt:string;validUntil:string;source:'CONTROLLED_DNS_TXT';receiptSha256:string;status:'VERIFIED'|'EXPIRED'|'REVOKED';productionEligible:false};
type ProofBinding={claimId:string;attemptId:string;validUntil:string;receiptSha256:string};
type PilotLimits={maxRequests:32;maxDnsQueries:64;maxBodyBytes:4194304;maxHeaderBytes:32768;maxRedirects:3;maxConcurrency:1;totalTimeoutMs:120000};
type PreviewBase={previewId:string|null;previewSha256:string|null;draftId:string;scopeVersionId:string;scopeSha256:string;configVersionId:string;catalogVersionId:string;ruleIds:string[];supportedRuleIds:string[];unsupportedRuleIds:string[];targets:string[];proofs:ProofBinding[];limits:PilotLimits;expiresAt:string|null;eligible:boolean;blockers:string[];estimatedMaxCost:0;currency:'USD'};
export type PreviewV1=PreviewBase&{quotaRevision:'live-http-pilot-v1';missingUrl:string;expectedMaxRequests:1;expectedMaxDnsQueries:2};
export type PreviewV2=PreviewBase&{quotaRevision:'live-http-audit-v2';missingUrl:null;expectedMaxRequests:number;expectedMaxDnsQueries:number;rulePolicy:RulePolicy[];acquisitionRoots:AcquisitionRoot[]};
export type PreviewV3=Omit<PreviewV2,'quotaRevision'|'rulePolicy'>&{quotaRevision:'live-http-audit-v3';rulePolicy:V3RulePolicy[]};
export type PreviewV4=Omit<PreviewV3,'quotaRevision'|'rulePolicy'>&{quotaRevision:'live-http-audit-v4';rulePolicy:V4RulePolicy[]};
export type PreviewV5=Omit<PreviewV4,'quotaRevision'|'rulePolicy'>&{quotaRevision:'live-http-audit-v5';rulePolicy:V5RulePolicy[]};
export type PreviewV6=Omit<PreviewV5,'quotaRevision'|'rulePolicy'>&{quotaRevision:'live-http-audit-v6';rulePolicy:V6RulePolicy[]};
export type Preview=PreviewV1|PreviewV2|PreviewV3|PreviewV4|PreviewV5|PreviewV6;
export type Consent={consentId:string;consentSha256:string;previewId:string;expiresAt:string;status:'APPROVED'|'REVOKED'|'EXPIRED'};
export type RunStatus='QUEUED'|'RUNNING'|'COMPLETED'|'COMPLETED_PARTIAL'|'CANCELLED';
export type LiveRun={runId:string;projectId:string;status:RunStatus;createdAt:string;configVersionId:string;catalogVersionId:string;selected:number;executionCounts:Record<string,number>;verdictCounts:Record<string,number>;executionMode:'LIVE_HTTP_ONLY';informative:number;coverage:{numerator:number;denominator:number;value:number|null};quality:number|null;quotaRevision:QuotaRevision;consentId:string;previewId:string;scopeVersionId:string;supportedRuleIds:string[];unsupportedRuleIds:string[]};
export type LiveRule={ruleId:string;status:string;verdict:string|null;complete:boolean|null;reason:string|null;reasonCodes:string[];evidenceIds:string[];missingSources:string[]};
export type LiveEvidence={evidenceId:string;ruleId:string|null;ruleIds?:string[];source:'HTTP'|'TLS'|'HTTP_STATIC'|'HTTP_STATIC_CONTENT'|'HTTP_STATIC_STRUCTURE'|'HTTP_AI_ROBOTS_DECLARATION';aiRobotsFacts?:AiRobotsWireFacts;staticFacts?:StaticFacts;contentFacts?:ContentFacts;structureFacts?:StructureFacts;observedAt:string;fetchedAt:string;artifactSha256:string;artifactType:string;artifactBytes:number;normalizerRevision:string};
type List<T>={items:T[];total:number};
export const pilotLimits:PilotLimits={maxRequests:32,maxDnsQueries:64,maxBodyBytes:4194304,maxHeaderBytes:32768,maxRedirects:3,maxConcurrency:1,totalTimeoutMs:120000};
const UUID=/^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i,SHA=/^[a-f0-9]{64}$/;
const invalid=()=>new Error('Ответ пилотной HTTP-проверки не соответствует контракту');
function object(v:unknown):Record<string,unknown>{if(!v||typeof v!=='object'||Array.isArray(v))throw invalid();return v as Record<string,unknown>}
function str(v:unknown){if(typeof v!=='string'||!v.trim())throw invalid();return v}
function uuid(v:unknown){const s=str(v);if(!UUID.test(s))throw invalid();return s}
function sha(v:unknown){const s=str(v);if(!SHA.test(s))throw invalid();return s}
function date(v:unknown){const s=str(v);if(!Number.isFinite(Date.parse(s)))throw invalid();return s}
function int(v:unknown){if(typeof v!=='number'||!Number.isSafeInteger(v)||v<0)throw invalid();return v}
function arr<T>(v:unknown,parse:(x:unknown)=>T):T[]{if(!Array.isArray(v))throw invalid();return v.map(parse)}
function uniq(values:string[]){if(new Set(values).size!==values.length)throw invalid();return values}
const same=(a:string[],b:string[])=>JSON.stringify([...a].sort())===JSON.stringify([...b].sort());
function list<T>(v:unknown,parse:(x:unknown)=>T,key:(x:T)=>string,bounded=false):List<T>{const o=object(v),items=arr(o.items,parse),total=int(o.total);if(total<items.length||!bounded&&total!==items.length)throw invalid();uniq(items.map(key));return {items,total}}
function quota(v:unknown):QuotaRevision{if(v!=='live-http-pilot-v1'&&v!=='live-http-audit-v2'&&v!=='live-http-audit-v3'&&v!=='live-http-audit-v4'&&v!=='live-http-audit-v5'&&v!=='live-http-audit-v6')throw invalid();return v}
function split(o:Record<string,unknown>,known:readonly string[],selected?:string[],revision:QuotaRevision='live-http-pilot-v1'){
 const supportedRuleIds=uniq(arr(o.supportedRuleIds,str)),unsupportedRuleIds=uniq(arr(o.unsupportedRuleIds,str)),all=uniq([...supportedRuleIds,...unsupportedRuleIds]);
 if(revision==='live-http-pilot-v1'?(supportedRuleIds.length!==1||supportedRuleIds[0]!=='M-08'||unsupportedRuleIds.includes('M-08')):(!supportedRuleIds.length||supportedRuleIds.some(id=>!((revision==='live-http-audit-v6'?v6RuleIds:revision==='live-http-audit-v5'?v5RuleIds:revision==='live-http-audit-v4'?v4RuleIds:revision==='live-http-audit-v3'?v3RuleIds:v2RuleIds) as readonly string[]).includes(id))))throw invalid();if(all.some(id=>!known.includes(id))||selected&&!same(all,selected))throw invalid();
 return {supportedRuleIds,unsupportedRuleIds}
}
export function parseCapability(v:unknown):Capability{
 const o=object(v),supportedRuleIds=uniq(arr(o.supportedRuleIds,str)),blockers=uniq(arr(o.blockers,str));
 if(typeof o.dnsVerificationAvailable!=='boolean'||typeof o.liveHttpAvailable!=='boolean'||!same(supportedRuleIds,['M-08']))throw invalid();
 const v2=o.v2SupportedRuleIds===undefined?undefined:uniq(arr(o.v2SupportedRuleIds,str));if(v2&&!same(v2,[...v2RuleIds]))throw invalid();
 const v3=o.v3SupportedRuleIds===undefined?undefined:uniq(arr(o.v3SupportedRuleIds,str)),v3Available=o.v3LiveHttpAvailable;if(v3&&(!same(v3,[...v3RuleIds])||typeof v3Available!=='boolean')||v3===undefined&&v3Available!==undefined)throw invalid();
 const v4=o.v4SupportedRuleIds===undefined?undefined:uniq(arr(o.v4SupportedRuleIds,str)),v4Available=o.v4LiveHttpAvailable;if(v4&&(!same(v4,[...v4RuleIds])||typeof v4Available!=='boolean')||v4===undefined&&v4Available!==undefined)throw invalid();
 const v5=o.v5SupportedRuleIds===undefined?undefined:uniq(arr(o.v5SupportedRuleIds,str)),v5Available=o.v5LiveHttpAvailable;if(v5&&(!same(v5,[...v5RuleIds])||typeof v5Available!=='boolean')||v5===undefined&&v5Available!==undefined)throw invalid();
 const v6=o.v6SupportedRuleIds===undefined?undefined:uniq(arr(o.v6SupportedRuleIds,str)),v6Available=o.v6LiveHttpAvailable;if(v6&&(!same(v6,[...v6RuleIds])||typeof v6Available!=='boolean')||v6===undefined&&v6Available!==undefined)throw invalid();
 return {dnsVerificationAvailable:o.dnsVerificationAvailable,liveHttpAvailable:o.liveHttpAvailable,blockers,supportedRuleIds,...(v2?{v2SupportedRuleIds:v2}:{}),...(v3?{v3SupportedRuleIds:v3,v3LiveHttpAvailable:v3Available as boolean}:{}),...(v4?{v4SupportedRuleIds:v4,v4LiveHttpAvailable:v4Available as boolean}:{}),...(v5?{v5SupportedRuleIds:v5,v5LiveHttpAvailable:v5Available as boolean}:{}),...(v6?{v6SupportedRuleIds:v6,v6LiveHttpAvailable:v6Available as boolean}:{})}
}
export function parseProof(v:unknown):ControlledProof|null{
 if(v===null)return null;const o=object(v),observedAt=date(o.observedAt),validUntil=date(o.validUntil),status=o.status;
 if(o.source!=='CONTROLLED_DNS_TXT'||o.productionEligible!==false||status!=='VERIFIED'&&status!=='EXPIRED'&&status!=='REVOKED'||Date.parse(validUntil)<=Date.parse(observedAt))throw invalid();
 return {attemptId:uuid(o.attemptId),observedAt,validUntil,source:'CONTROLLED_DNS_TXT',receiptSha256:sha(o.receiptSha256),status,productionEligible:false}
}
export function parsePreview(v:unknown,draft:Draft,scope:ScopeVersion,missingUrl:string,known:string[]):PreviewV1{
 const o=object(v),ruleIds=uniq(arr(o.ruleIds,str)),partition=split(o,known,draft.ruleIds),targets=uniq(arr(o.targets,str)),blockers=uniq(arr(o.blockers,str));
 const proofs=arr(o.proofs,p=>{const x=object(p);return {claimId:uuid(x.claimId),attemptId:uuid(x.attemptId),validUntil:date(x.validUntil),receiptSha256:sha(x.receiptSha256)}}),claims=uniq([...new Set(scope.targets.map(t=>t.claimId))]);
 const eligible=o.eligible;
 if(o.quotaRevision!==undefined&&o.quotaRevision!=='live-http-pilot-v1'||typeof eligible!=='boolean'||o.draftId!==draft.draftId||o.scopeVersionId!==scope.scopeVersionId||o.scopeSha256!==scope.scopeSha256||o.scopeSha256!==draft.scopeSha256||o.configVersionId!==draft.configVersionId||o.catalogVersionId!==expectedVersion||!same(ruleIds,draft.ruleIds)||!same(targets,scope.targets.map(t=>t.url))||!targets.includes(missingUrl)||o.missingUrl!==missingUrl||canonicalScopeUrl(missingUrl).url!==missingUrl||o.estimatedMaxCost!==0||o.currency!=='USD'||o.expectedMaxRequests!==1||o.expectedMaxDnsQueries!==2||proofs.some(p=>!claims.includes(p.claimId)))throw invalid();
 uniq(proofs.map(p=>p.claimId));uniq(proofs.map(p=>p.attemptId));
 const l=object(o.limits);if(Object.entries(pilotLimits).some(([k,n])=>l[k]!==n))throw invalid();
 const previewId=o.previewId===null?null:uuid(o.previewId),previewSha256=o.previewSha256===null?null:sha(o.previewSha256),expiresAt=o.expiresAt===null?null:date(o.expiresAt);
 if(eligible?(!previewId||!previewSha256||!expiresAt||blockers.length!==0||proofs.length!==claims.length||Date.parse(expiresAt)>Date.parse(draft.expiresAt)||proofs.some(p=>Date.parse(expiresAt)>Date.parse(p.validUntil))):(previewId!==null||previewSha256!==null||expiresAt!==null||!blockers.length))throw invalid();
 return {quotaRevision:'live-http-pilot-v1',previewId,previewSha256,draftId:draft.draftId,scopeVersionId:scope.scopeVersionId,scopeSha256:scope.scopeSha256,configVersionId:draft.configVersionId,catalogVersionId:expectedVersion,ruleIds,...partition,targets,missingUrl,proofs,limits:{...pilotLimits},expectedMaxRequests:1,expectedMaxDnsQueries:2,expiresAt,eligible,blockers,estimatedMaxCost:0,currency:'USD'}
}
export function parsePreviewV2(v:unknown,draft:Draft,scope:ScopeVersion,compiled:CompiledPolicy,known:string[]):PreviewV2{
 const o=object(v),ruleIds=uniq(arr(o.ruleIds,str)),partition=split(o,known,draft.ruleIds,'live-http-audit-v2'),targets=uniq(arr(o.targets,str)),blockers=uniq(arr(o.blockers,str));
 const proofs=arr(o.proofs,p=>{const x=object(p);return {claimId:uuid(x.claimId),attemptId:uuid(x.attemptId),validUntil:date(x.validUntil),receiptSha256:sha(x.receiptSha256)}}),claims=uniq([...new Set(scope.targets.map(t=>t.claimId))]);
 const eligible=o.eligible;
 if(o.quotaRevision!=='live-http-audit-v2'||o.missingUrl!==null||typeof eligible!=='boolean'||o.draftId!==draft.draftId||o.scopeVersionId!==scope.scopeVersionId||o.scopeSha256!==scope.scopeSha256||o.scopeSha256!==draft.scopeSha256||o.configVersionId!==draft.configVersionId||o.catalogVersionId!==expectedVersion||!same(ruleIds,draft.ruleIds)||!same(partition.supportedRuleIds,compiled.supportedRuleIds)||!same(partition.unsupportedRuleIds,compiled.unsupportedRuleIds)||!same(targets,scope.targets.map(t=>t.url))||o.estimatedMaxCost!==0||o.currency!=='USD'||o.expectedMaxRequests!==compiled.expectedMaxRequests||o.expectedMaxDnsQueries!==compiled.expectedMaxDnsQueries||proofs.some(p=>!claims.includes(p.claimId)))throw invalid();
 validateCompiledPolicy(o.rulePolicy,o.acquisitionRoots,compiled);uniq(proofs.map(p=>p.claimId));uniq(proofs.map(p=>p.attemptId));
 const l=object(o.limits);if(Object.entries(pilotLimits).some(([k,n])=>l[k]!==n))throw invalid();
 const previewId=o.previewId===null?null:uuid(o.previewId),previewSha256=o.previewSha256===null?null:sha(o.previewSha256),expiresAt=o.expiresAt===null?null:date(o.expiresAt);
 if(eligible?(!previewId||!previewSha256||!expiresAt||blockers.length!==0||proofs.length!==claims.length||Date.parse(expiresAt)>Date.parse(draft.expiresAt)||proofs.some(p=>Date.parse(expiresAt)>Date.parse(p.validUntil))):(previewId!==null||previewSha256!==null||expiresAt!==null||!blockers.length))throw invalid();
 return {quotaRevision:'live-http-audit-v2',previewId,previewSha256,draftId:draft.draftId,scopeVersionId:scope.scopeVersionId,scopeSha256:scope.scopeSha256,configVersionId:draft.configVersionId,catalogVersionId:expectedVersion,ruleIds,...partition,targets,missingUrl:null,proofs,limits:{...pilotLimits},expectedMaxRequests:compiled.expectedMaxRequests,expectedMaxDnsQueries:compiled.expectedMaxDnsQueries,expiresAt,eligible,blockers,estimatedMaxCost:0,currency:'USD',rulePolicy:compiled.rulePolicy,acquisitionRoots:compiled.acquisitionRoots}
}
export function parsePreviewV3(v:unknown,draft:Draft,scope:ScopeVersion,compiled:CompiledV3,known:string[]):PreviewV3{
 const o=object(v),ruleIds=uniq(arr(o.ruleIds,str)),partition=split(o,known,draft.ruleIds,'live-http-audit-v3'),targets=uniq(arr(o.targets,str)),blockers=uniq(arr(o.blockers,str));
 const proofs=arr(o.proofs,p=>{const x=object(p);return {claimId:uuid(x.claimId),attemptId:uuid(x.attemptId),validUntil:date(x.validUntil),receiptSha256:sha(x.receiptSha256)}}),claims=uniq([...new Set(scope.targets.map(t=>t.claimId))]);
 const eligible=o.eligible;
 if(o.quotaRevision!=='live-http-audit-v3'||o.missingUrl!==null||typeof eligible!=='boolean'||o.draftId!==draft.draftId||o.scopeVersionId!==scope.scopeVersionId||o.scopeSha256!==scope.scopeSha256||o.scopeSha256!==draft.scopeSha256||o.configVersionId!==draft.configVersionId||o.catalogVersionId!==expectedVersion||!same(ruleIds,draft.ruleIds)||!same(partition.supportedRuleIds,compiled.supportedRuleIds)||!same(partition.unsupportedRuleIds,compiled.unsupportedRuleIds)||!same(targets,scope.targets.map(t=>t.url))||o.estimatedMaxCost!==0||o.currency!=='USD'||o.expectedMaxRequests!==compiled.expectedMaxRequests||o.expectedMaxDnsQueries!==compiled.expectedMaxDnsQueries||proofs.some(p=>!claims.includes(p.claimId)))throw invalid();
 validateCompiledV3(o.rulePolicy,o.acquisitionRoots,compiled);uniq(proofs.map(p=>p.claimId));uniq(proofs.map(p=>p.attemptId));
 const l=object(o.limits);if(Object.entries(pilotLimits).some(([k,n])=>l[k]!==n))throw invalid();
 const previewId=o.previewId===null?null:uuid(o.previewId),previewSha256=o.previewSha256===null?null:sha(o.previewSha256),expiresAt=o.expiresAt===null?null:date(o.expiresAt);
 if(eligible?(!previewId||!previewSha256||!expiresAt||blockers.length!==0||proofs.length!==claims.length||Date.parse(expiresAt)>Date.parse(draft.expiresAt)||proofs.some(p=>Date.parse(expiresAt)>Date.parse(p.validUntil))):(previewId!==null||previewSha256!==null||expiresAt!==null||!blockers.length))throw invalid();
 return {quotaRevision:'live-http-audit-v3',previewId,previewSha256,draftId:draft.draftId,scopeVersionId:scope.scopeVersionId,scopeSha256:scope.scopeSha256,configVersionId:draft.configVersionId,catalogVersionId:expectedVersion,ruleIds,...partition,targets,missingUrl:null,proofs,limits:{...pilotLimits},expectedMaxRequests:compiled.expectedMaxRequests,expectedMaxDnsQueries:compiled.expectedMaxDnsQueries,expiresAt,eligible,blockers,estimatedMaxCost:0,currency:'USD',rulePolicy:compiled.rulePolicy,acquisitionRoots:compiled.acquisitionRoots}
}
export function parsePreviewV4(v:unknown,draft:Draft,scope:ScopeVersion,compiled:CompiledV4,known:string[]):PreviewV4{
 const o=object(v),ruleIds=uniq(arr(o.ruleIds,str)),partition=split(o,known,draft.ruleIds,'live-http-audit-v4'),targets=uniq(arr(o.targets,str)),blockers=uniq(arr(o.blockers,str));
 const proofs=arr(o.proofs,p=>{const x=object(p);return {claimId:uuid(x.claimId),attemptId:uuid(x.attemptId),validUntil:date(x.validUntil),receiptSha256:sha(x.receiptSha256)}}),claims=uniq([...new Set(scope.targets.map(t=>t.claimId))]);
 const eligible=o.eligible;
 if(o.quotaRevision!=='live-http-audit-v4'||o.missingUrl!==null||typeof eligible!=='boolean'||o.draftId!==draft.draftId||o.scopeVersionId!==scope.scopeVersionId||o.scopeSha256!==scope.scopeSha256||o.scopeSha256!==draft.scopeSha256||o.configVersionId!==draft.configVersionId||o.catalogVersionId!==expectedVersion||!same(ruleIds,draft.ruleIds)||!same(partition.supportedRuleIds,compiled.supportedRuleIds)||!same(partition.unsupportedRuleIds,compiled.unsupportedRuleIds)||!same(targets,scope.targets.map(t=>t.url))||o.estimatedMaxCost!==0||o.currency!=='USD'||o.expectedMaxRequests!==compiled.expectedMaxRequests||o.expectedMaxDnsQueries!==compiled.expectedMaxDnsQueries||proofs.some(p=>!claims.includes(p.claimId)))throw invalid();
 validateCompiledV4(o.rulePolicy,o.acquisitionRoots,compiled);uniq(proofs.map(p=>p.claimId));uniq(proofs.map(p=>p.attemptId));
 const l=object(o.limits);if(Object.entries(pilotLimits).some(([k,n])=>l[k]!==n))throw invalid();
 const previewId=o.previewId===null?null:uuid(o.previewId),previewSha256=o.previewSha256===null?null:sha(o.previewSha256),expiresAt=o.expiresAt===null?null:date(o.expiresAt);
 if(eligible?(!previewId||!previewSha256||!expiresAt||blockers.length!==0||proofs.length!==claims.length||Date.parse(expiresAt)>Date.parse(draft.expiresAt)||proofs.some(p=>Date.parse(expiresAt)>Date.parse(p.validUntil))):(previewId!==null||previewSha256!==null||expiresAt!==null||!blockers.length))throw invalid();
 return {quotaRevision:'live-http-audit-v4',previewId,previewSha256,draftId:draft.draftId,scopeVersionId:scope.scopeVersionId,scopeSha256:scope.scopeSha256,configVersionId:draft.configVersionId,catalogVersionId:expectedVersion,ruleIds,...partition,targets,missingUrl:null,proofs,limits:{...pilotLimits},expectedMaxRequests:compiled.expectedMaxRequests,expectedMaxDnsQueries:compiled.expectedMaxDnsQueries,expiresAt,eligible,blockers,estimatedMaxCost:0,currency:'USD',rulePolicy:compiled.rulePolicy,acquisitionRoots:compiled.acquisitionRoots}
}
export function parsePreviewV5(v:unknown,draft:Draft,scope:ScopeVersion,compiled:CompiledV5,known:string[]):PreviewV5{
 const o=object(v),ruleIds=uniq(arr(o.ruleIds,str)),partition=split(o,known,draft.ruleIds,'live-http-audit-v5'),targets=uniq(arr(o.targets,str)),blockers=uniq(arr(o.blockers,str));
 const proofs=arr(o.proofs,p=>{const x=object(p);return {claimId:uuid(x.claimId),attemptId:uuid(x.attemptId),validUntil:date(x.validUntil),receiptSha256:sha(x.receiptSha256)}}),claims=uniq([...new Set(scope.targets.map(t=>t.claimId))]);
 const eligible=o.eligible;
 if(o.quotaRevision!=='live-http-audit-v5'||o.missingUrl!==null||typeof eligible!=='boolean'||o.draftId!==draft.draftId||o.scopeVersionId!==scope.scopeVersionId||o.scopeSha256!==scope.scopeSha256||o.scopeSha256!==draft.scopeSha256||o.configVersionId!==draft.configVersionId||o.catalogVersionId!==expectedVersion||!same(ruleIds,draft.ruleIds)||!same(partition.supportedRuleIds,compiled.supportedRuleIds)||!same(partition.unsupportedRuleIds,compiled.unsupportedRuleIds)||!same(targets,scope.targets.map(t=>t.url))||o.estimatedMaxCost!==0||o.currency!=='USD'||o.expectedMaxRequests!==compiled.expectedMaxRequests||o.expectedMaxDnsQueries!==compiled.expectedMaxDnsQueries||proofs.some(p=>!claims.includes(p.claimId)))throw invalid();
 validateCompiledV5(o.rulePolicy,o.acquisitionRoots,compiled);uniq(proofs.map(p=>p.claimId));uniq(proofs.map(p=>p.attemptId));
 const l=object(o.limits);if(Object.entries(pilotLimits).some(([k,n])=>l[k]!==n))throw invalid();
 const previewId=o.previewId===null?null:uuid(o.previewId),previewSha256=o.previewSha256===null?null:sha(o.previewSha256),expiresAt=o.expiresAt===null?null:date(o.expiresAt);
 if(eligible?(!previewId||!previewSha256||!expiresAt||blockers.length!==0||proofs.length!==claims.length||Date.parse(expiresAt)>Date.parse(draft.expiresAt)||proofs.some(p=>Date.parse(expiresAt)>Date.parse(p.validUntil))):(previewId!==null||previewSha256!==null||expiresAt!==null||!blockers.length))throw invalid();
 return {quotaRevision:'live-http-audit-v5',previewId,previewSha256,draftId:draft.draftId,scopeVersionId:scope.scopeVersionId,scopeSha256:scope.scopeSha256,configVersionId:draft.configVersionId,catalogVersionId:expectedVersion,ruleIds,...partition,targets,missingUrl:null,proofs,limits:{...pilotLimits},expectedMaxRequests:compiled.expectedMaxRequests,expectedMaxDnsQueries:compiled.expectedMaxDnsQueries,expiresAt,eligible,blockers,estimatedMaxCost:0,currency:'USD',rulePolicy:compiled.rulePolicy,acquisitionRoots:compiled.acquisitionRoots}
}
export function parsePreviewV6(v:unknown,draft:Draft,scope:ScopeVersion,compiled:CompiledV6,known:string[],plannedAt:string):PreviewV6{
 const o=object(v),ruleIds=uniq(arr(o.ruleIds,str)),partition=split(o,known,draft.ruleIds,'live-http-audit-v6'),targets=uniq(arr(o.targets,str)),blockers=uniq(arr(o.blockers,str));
 const proofs=arr(o.proofs,p=>{const x=object(p);return {claimId:uuid(x.claimId),attemptId:uuid(x.attemptId),validUntil:date(x.validUntil),receiptSha256:sha(x.receiptSha256)}}),claims=uniq([...new Set(scope.targets.map(t=>t.claimId))]);
 const fields=['previewId','previewSha256','draftId','scopeVersionId','scopeSha256','configVersionId','catalogVersionId','ruleIds','supportedRuleIds','unsupportedRuleIds','targets','missingUrl','proofs','limits','expectedMaxRequests','expectedMaxDnsQueries','expiresAt','eligible','blockers','estimatedMaxCost','currency','quotaRevision','rulePolicy','acquisitionRoots'];if(Object.keys(o).length!==fields.length||fields.some(k=>!Object.prototype.hasOwnProperty.call(o,k)))throw invalid();
 const eligible=o.eligible;
 if(o.quotaRevision!=='live-http-audit-v6'||o.missingUrl!==null||typeof eligible!=='boolean'||o.draftId!==draft.draftId||o.scopeVersionId!==scope.scopeVersionId||o.scopeSha256!==scope.scopeSha256||o.scopeSha256!==draft.scopeSha256||o.configVersionId!==draft.configVersionId||o.catalogVersionId!==expectedVersion||!same(ruleIds,draft.ruleIds)||!same(partition.supportedRuleIds,compiled.supportedRuleIds)||!same(partition.unsupportedRuleIds,compiled.unsupportedRuleIds)||!same(targets,scope.targets.map(t=>t.url))||o.estimatedMaxCost!==0||o.currency!=='USD'||o.expectedMaxRequests!==compiled.expectedMaxRequests||o.expectedMaxDnsQueries!==compiled.expectedMaxDnsQueries||proofs.some(p=>!claims.includes(p.claimId)))throw invalid();
 validateCompiledV6(o.rulePolicy,o.acquisitionRoots,compiled,plannedAt);uniq(proofs.map(p=>p.claimId));uniq(proofs.map(p=>p.attemptId));
 const l=object(o.limits);if(Object.entries(pilotLimits).some(([k,n])=>l[k]!==n))throw invalid();
 const previewId=o.previewId===null?null:uuid(o.previewId),previewSha256=o.previewSha256===null?null:sha(o.previewSha256),expiresAt=o.expiresAt===null?null:date(o.expiresAt);
 if(eligible?(!previewId||!previewSha256||!expiresAt||blockers.length!==0||proofs.length!==claims.length||Date.parse(expiresAt)>Date.parse(draft.expiresAt)||proofs.some(p=>Date.parse(expiresAt)>Date.parse(p.validUntil))):(previewId!==null||previewSha256!==null||expiresAt!==null||!blockers.length))throw invalid();
 return {quotaRevision:'live-http-audit-v6',previewId,previewSha256,draftId:draft.draftId,scopeVersionId:scope.scopeVersionId,scopeSha256:scope.scopeSha256,configVersionId:draft.configVersionId,catalogVersionId:expectedVersion,ruleIds,...partition,targets,missingUrl:null,proofs,limits:{...pilotLimits},expectedMaxRequests:compiled.expectedMaxRequests,expectedMaxDnsQueries:compiled.expectedMaxDnsQueries,expiresAt,eligible,blockers,estimatedMaxCost:0,currency:'USD',rulePolicy:compiled.rulePolicy,acquisitionRoots:compiled.acquisitionRoots}
}
function parseConsent(v:unknown,expectedPreviewId:string):Consent{
 const o=object(v),status=o.status;if(o.previewId!==expectedPreviewId||status!=='APPROVED'&&status!=='REVOKED'&&status!=='EXPIRED')throw invalid();
 return {consentId:uuid(o.consentId),consentSha256:sha(o.consentSha256),previewId:expectedPreviewId,expiresAt:date(o.expiresAt),status}
}
const runStates=['QUEUED','RUNNING','COMPLETED','COMPLETED_PARTIAL','CANCELLED'];
const executionStates=['QUEUED','RUNNING','COMPLETED','ERROR','SKIPPED','CANCELLED'];
const verdicts=['PASS','FAIL','PARTIAL','NO_DATA'];
function countMap(v:unknown){return Object.fromEntries(Object.entries(object(v)).map(([k,n])=>[k,int(n)]))}
function sum(x:Record<string,number>){return Object.values(x).reduce((a,b)=>a+b,0)}
function ratio(v:unknown,n:number,d:number){if(typeof v!=='number'||!Number.isFinite(v)||v<0||v>1||Math.abs(v-n/d)>0.000001)throw invalid();return v}
export function parseLiveRun(v:unknown,projectId:string,known:string[]):LiveRun{
 const o=object(v),status=str(o.status) as RunStatus,quotaRevision=quota(o.quotaRevision),partition=split(o,known,undefined,quotaRevision),selected=int(o.selected),executionCounts=countMap(o.executionCounts),verdictCounts=countMap(o.verdictCounts),coverage=object(o.coverage),informative=int(o.informative),terminal=!['QUEUED','RUNNING'].includes(status);
 if(o.projectId!==projectId||o.executionMode!=='LIVE_HTTP_ONLY'||o.catalogVersionId!==expectedVersion||!runStates.includes(status)||selected!==partition.supportedRuleIds.length+partition.unsupportedRuleIds.length||!selected||sum(executionCounts)!==selected||sum(verdictCounts)>selected||Object.keys(executionCounts).some(k=>!executionStates.includes(k))||Object.entries(verdictCounts).some(([k,n])=>verdicts.includes(k)?false:k==='MANUAL_REVIEW'?n!==0:k==='NOT_APPLICABLE'?n!==0&&!(quotaRevision!=='live-http-pilot-v1'&&n===1&&partition.supportedRuleIds.includes('M-04')):true)||terminal&&((executionCounts.QUEUED??0)+(executionCounts.RUNNING??0)!==0||sum(verdictCounts)!==selected)||status==='COMPLETED'&&informative!==selected-(verdictCounts.NOT_APPLICABLE??0)||informative>partition.supportedRuleIds.length||informative>(verdictCounts.PASS??0)+(verdictCounts.FAIL??0)||coverage.numerator!==informative||coverage.denominator!==selected-(verdictCounts.NOT_APPLICABLE??0))throw invalid();
 const denominator=selected-(verdictCounts.NOT_APPLICABLE??0),value=denominator===0?(coverage.value===null?null:(()=>{throw invalid()})()):ratio(coverage.value,informative,denominator),quality=o.quality;
 if(informative>denominator|| (informative===0?quality!==null:typeof quality!=='number'||!Number.isFinite(quality)||quality<0||quality>1))throw invalid();
 return {runId:uuid(o.runId),projectId,status,createdAt:date(o.createdAt),configVersionId:uuid(o.configVersionId),catalogVersionId:expectedVersion,selected,executionCounts,verdictCounts,executionMode:'LIVE_HTTP_ONLY',informative,coverage:{numerator:informative,denominator,value},quality:quality as number|null,quotaRevision,consentId:uuid(o.consentId),previewId:uuid(o.previewId),scopeVersionId:uuid(o.scopeVersionId),...partition}
}
export function parseLiveRule(v:unknown,revision:QuotaRevision='live-http-pilot-v1'):LiveRule{
 if(revision==='live-http-audit-v6'){const r=parseLiveRule(v,'live-http-audit-v5');if(isAiRobotsRule(r.ruleId)&&(r.complete===true||r.verdict!==null&&r.verdict!=='PARTIAL'&&r.verdict!=='NO_DATA'||r.verdict==='NO_DATA'&&r.evidenceIds.length!==0))throw invalid();return r}
 const o=object(v),ruleId=str(o.ruleId),status=str(o.status),verdict=o.verdict===null?null:str(o.verdict),complete=o.complete,reason=o.reason===null?null:str(o.reason),reasonCodes=arr(o.reasonCodes,str),evidenceIds=uniq(arr(o.evidenceIds,uuid)),missingSources=arr(o.missingSources,str);
 if(((revision==='live-http-audit-v3'||revision==='live-http-audit-v4'||revision==='live-http-audit-v5')&&staticRuleIds.includes(ruleId as typeof staticRuleIds[number])||(revision==='live-http-audit-v4'||revision==='live-http-audit-v5')&&contentRuleIds.includes(ruleId as typeof contentRuleIds[number])||revision==='live-http-audit-v5'&&structureRuleIds.includes(ruleId as typeof structureRuleIds[number]))&&(complete===true||verdict==='PASS'||verdict==='NOT_APPLICABLE'))throw invalid();
 if(revision==='live-http-audit-v5'&&structureRuleIds.includes(ruleId as typeof structureRuleIds[number])&&ruleId!=='M-22'&&verdict==='FAIL')throw invalid();
 if(!executionStates.includes(status)||verdict!==null&&!verdicts.includes(verdict)&&!(revision!=='live-http-pilot-v1'&&verdict==='NOT_APPLICABLE'&&ruleId==='M-04')||complete!==null&&typeof complete!=='boolean')throw invalid();
 if(['QUEUED','RUNNING'].includes(status)?(complete!==null||verdict!==null||evidenceIds.length!==0):(complete===null||verdict===null))throw invalid();
 if(verdict==='NOT_APPLICABLE'&&(status!=='COMPLETED'||complete!==true||evidenceIds.length!==0||missingSources.length!==0||reason!=='NO_LEGACY_ALIAS_POLICY')||revision!=='live-http-pilot-v1'&&verdict==='PASS'&&!['M-01','M-04','M-08'].includes(ruleId)||['ERROR','SKIPPED','CANCELLED'].includes(status)&&(verdict!=='NO_DATA'||complete!==false)||verdict==='PASS'&&(complete!==true||!evidenceIds.length||missingSources.length!==0)||verdict==='FAIL'&&(!evidenceIds.length||complete===true&&missingSources.length!==0)||verdict==='PARTIAL'&&(complete!==false||!evidenceIds.length)||verdict==='NO_DATA'&&complete!==false)throw invalid();
 return {ruleId,status,verdict,complete:complete as boolean|null,reason,reasonCodes,evidenceIds,missingSources}
}
export function parseLiveEvidence(v:unknown,revision:QuotaRevision='live-http-pilot-v1'):LiveEvidence{
 if(revision==='live-http-audit-v6'){
  const o=object(v);if(o.source!=='HTTP_AI_ROBOTS_DECLARATION')return parseLiveEvidence(v,'live-http-audit-v5');
  const fields=['evidenceId','ruleId','ruleIds','source','observedAt','fetchedAt','artifactSha256','artifactType','artifactBytes','normalizerRevision','aiRobotsFacts'];
  if(Object.keys(o).length!==fields.length||fields.some(k=>!Object.prototype.hasOwnProperty.call(o,k)))throw invalid();
  const evidenceId=uuid(o.evidenceId),ruleIds=uniq(arr(o.ruleIds,str)),ruleId=o.ruleId===null?null:str(o.ruleId),observedAt=date(o.observedAt),fetchedAt=date(o.fetchedAt),artifactSha256=sha(o.artifactSha256),artifactBytes=int(o.artifactBytes),normalizerRevision=str(o.normalizerRevision);
  if(o.artifactType!=='JSON'||normalizerRevision!==aiRobotsRevision||ruleId!==(ruleIds[0]??null)||ruleIds.some((id,i)=>!isAiRobotsRule(id)||i>0&&id<ruleIds[i-1]!))throw invalid();
  const aiRobotsFacts=parseAiRobotsWireFacts(o.aiRobotsFacts,{id:evidenceId,artifactSha256,artifactBytes,observedAt,recordedAt:fetchedAt,normalizerRevision});validateAiRobotsRuleIds(aiRobotsFacts.facts,ruleIds);
  return {evidenceId,ruleId,ruleIds,source:'HTTP_AI_ROBOTS_DECLARATION',aiRobotsFacts,observedAt,fetchedAt,artifactSha256,artifactType:'JSON',artifactBytes,normalizerRevision};
 }
 const o=object(v),source=o.source,ruleId=o.ruleId===null?null:str(o.ruleId),observedAt=date(o.observedAt),fetchedAt=date(o.fetchedAt),artifactType=str(o.artifactType),artifactBytes=int(o.artifactBytes),normalizerRevision=str(o.normalizerRevision);
 const shared=revision!=='live-http-pilot-v1',ruleIds=shared?uniq(arr(o.ruleIds,str)):undefined,isStatic=source==='HTTP_STATIC',isContent=source==='HTTP_STATIC_CONTENT',isStructure=source==='HTTP_STATIC_STRUCTURE';
 if(isStatic&&revision!=='live-http-audit-v3'&&revision!=='live-http-audit-v4'&&revision!=='live-http-audit-v5'||isContent&&revision!=='live-http-audit-v4'&&revision!=='live-http-audit-v5'||isStructure&&revision!=='live-http-audit-v5'||!isStatic&&!isContent&&!isStructure&&source!=='HTTP'&&source!=='TLS'||revision==='live-http-pilot-v1'&&ruleId!=='M-08'||shared&&((!isStatic&&!isContent&&!isStructure&&source!=='HTTP')||artifactType!=='JSON'||artifactBytes<1||artifactBytes>65536||normalizerRevision!==(isStatic?'static-html-evidence-v1':isContent?'static-content-evidence-v1':isStructure?'static-structure-evidence-v1':'acquired-audit-v1')||!ruleIds||ruleId!==(ruleIds[0]??null)||ruleIds.some(id=>!((isStatic?[...staticRuleIds]:isContent?[...contentRuleIds]:isStructure?[...structureRuleIds]:[...v2RuleIds]) as string[]).includes(id)))||Date.parse(observedAt)>Date.parse(fetchedAt)||!['JSON','TEXT','HTML','XML','BINARY','X509'].includes(artifactType)||artifactBytes>1048576||!/^[a-z0-9][a-z0-9._-]{0,63}$/.test(normalizerRevision)||!isStatic&&o.staticFacts!==undefined&&o.staticFacts!==null||!isContent&&o.contentFacts!==undefined&&o.contentFacts!==null||!isStructure&&o.structureFacts!==undefined&&o.structureFacts!==null)throw invalid();
 if(revision==='live-http-audit-v5'){
 const fields=['evidenceId','ruleId','ruleIds','source','observedAt','fetchedAt','artifactSha256','artifactType','artifactBytes','normalizerRevision',...(isStatic?['staticFacts']:isContent?['contentFacts']:isStructure?['structureFacts']:[])];
 if(Object.keys(o).length!==fields.length||fields.some(k=>!Object.prototype.hasOwnProperty.call(o,k))||ruleIds?.some((id,i)=>i>0&&id<ruleIds[i-1]!))throw invalid();
 }
 const staticFacts=isStatic?parseStaticFacts(o.staticFacts):undefined,contentFacts=isContent?parseContentFacts(o.contentFacts):undefined,structureFacts=isStructure?parseStructureFacts(o.structureFacts):undefined;
 if(staticFacts&&ruleIds?.length&&(staticFacts.hopIndex!==0||ruleIds.some(id=>!staticFacts.facts.findings[id]))||contentFacts&&ruleIds?.length&&(contentFacts.hopIndex!==0||ruleIds.some(id=>!contentFacts.facts.findings[id]))||structureFacts&&ruleIds?.length&&ruleIds.some(id=>!structureFacts.facts.findings[id]))throw invalid();
 return {evidenceId:uuid(o.evidenceId),ruleId,...(ruleIds?{ruleIds}:{}),source:source as LiveEvidence['source'],...(staticFacts?{staticFacts}:{}),...(contentFacts?{contentFacts}:{}),...(structureFacts?{structureFacts}:{}),observedAt,fetchedAt,artifactSha256:sha(o.artifactSha256),artifactType,artifactBytes,normalizerRevision}
}
export function consistentLiveRun(run:LiveRun,rules:LiveRule[]):boolean{
 if(run.quotaRevision==='live-http-audit-v6'){if(rules.some(r=>isAiRobotsRule(r.ruleId)&&(r.complete===true||r.verdict!==null&&r.verdict!=='PARTIAL'&&r.verdict!=='NO_DATA'||r.verdict==='NO_DATA'&&r.evidenceIds.length!==0)))return false;return consistentLiveRun({...run,quotaRevision:'live-http-audit-v5'},rules)}
 if(rules.length!==run.selected||new Set(rules.map(r=>r.ruleId)).size!==rules.length||!same(rules.map(r=>r.ruleId),[...run.supportedRuleIds,...run.unsupportedRuleIds]))return false;
 const execution:Record<string,number>={},verdicts:Record<string,number>={},ids=new Set<string>();
 for(const r of rules){
  execution[r.status]=(execution[r.status]??0)+1;if(r.verdict)verdicts[r.verdict]=(verdicts[r.verdict]??0)+1;
  if(((run.quotaRevision==='live-http-audit-v3'||run.quotaRevision==='live-http-audit-v4'||run.quotaRevision==='live-http-audit-v5')&&staticRuleIds.includes(r.ruleId as typeof staticRuleIds[number])||(run.quotaRevision==='live-http-audit-v4'||run.quotaRevision==='live-http-audit-v5')&&contentRuleIds.includes(r.ruleId as typeof contentRuleIds[number])||run.quotaRevision==='live-http-audit-v5'&&structureRuleIds.includes(r.ruleId as typeof structureRuleIds[number]))&&(r.complete===true||r.verdict==='PASS'||r.verdict==='NOT_APPLICABLE'))return false;
  if(run.quotaRevision==='live-http-audit-v5'&&structureRuleIds.includes(r.ruleId as typeof structureRuleIds[number])&&r.ruleId!=='M-22'&&r.verdict==='FAIL')return false;
  if(run.unsupportedRuleIds.includes(r.ruleId)&&(!['QUEUED','RUNNING','SKIPPED','CANCELLED'].includes(r.status)||r.evidenceIds.length!==0))return false;
  for(const id of r.evidenceIds){if(run.quotaRevision==='live-http-pilot-v1'&&ids.has(id))return false;ids.add(id)}
 }
 const equal=(a:Record<string,number>,b:Record<string,number>)=>[...new Set([...Object.keys(a),...Object.keys(b)])].every(k=>(a[k]??0)===(b[k]??0));
 const informative=rules.filter(r=>r.complete&&['PASS','FAIL'].includes(r.verdict??'')).length,passed=rules.filter(r=>r.complete&&r.verdict==='PASS').length;
 return equal(execution,run.executionCounts)&&equal(verdicts,run.verdictCounts)&&informative===run.informative&&(informative?run.quality!==null&&Math.abs(run.quality-passed/informative)<0.000001:run.quality===null)
}
function consistentAiRobotsEvidence(rules:LiveRule[],evidence:LiveEvidence[]):boolean{
 const newRules=rules.filter(r=>isAiRobotsRule(r.ruleId)),ai=evidence.filter(e=>e.source==='HTTP_AI_ROBOTS_DECLARATION'),oldRules=rules.filter(r=>!isAiRobotsRule(r.ruleId)),old=evidence.filter(e=>e.source!=='HTTP_AI_ROBOTS_DECLARATION');
 if(new Set(evidence.map(e=>e.evidenceId)).size!==evidence.length||!consistentLiveEvidence(oldRules,old,'live-http-audit-v5')||ai.some(e=>!e.aiRobotsFacts||!e.ruleIds)||new Set(ai.map(e=>e.aiRobotsFacts?.dialIntentId)).size!==ai.length||new Set(ai.map(e=>e.aiRobotsFacts?.rootOrdinal)).size!==ai.length||new Set(ai.map(e=>e.aiRobotsFacts?.targetSha256)).size!==ai.length)return false;
 const owner=ai[0]?.aiRobotsFacts;
 for(const e of ai){const f=e.aiRobotsFacts!;
  if(!owner||owner.ownerDecisionVersion!==f.ownerDecisionVersion||owner.ownerDeclaredAt!==f.ownerDeclaredAt||e.ruleId!==(e.ruleIds?.[0]??null)||!same(e.ruleIds??[],newRules.filter(r=>r.evidenceIds.includes(e.evidenceId)).map(r=>r.ruleId)))return false;
  try{validateAiRobotsRuleIds(f.facts,e.ruleIds??[])}catch{return false}
  const projected=(id:string)=>newRules.some(r=>r.ruleId===id&&r.reason!=='POLICY_MISSING'),pairCells=new Set(f.facts.pairs.flatMap(p=>[p.searchCellOrdinal,p.trainingCellOrdinal]));
  if(f.facts.pairs.length&&!projected('F-01')||f.facts.cells.some(c=>!projected(c.purpose==='SEARCH'?'M-61':'M-62')&&!pairCells.has(c.cellOrdinal)))return false;
  // Same committed first-hop DIAL in existing evidence families must agree.
  for(const other of old){const o=other.staticFacts??other.contentFacts??other.structureFacts;if(o?.dialIntentId===f.dialIntentId&&(o.rootOrdinal!==f.rootOrdinal||o.hopIndex!==f.hopIndex||o.walkId!==f.walkId||o.bodySha256!==f.bodySha256||o.bodyBytes!==f.bodyBytes||o.status!==f.status||o.tlsVerified!==f.tlsVerified||o.bodyComplete!==f.bodyComplete||other.observedAt!==e.observedAt))return false}
 }
 for(const r of newRules){
  if(!isAiRobotsRule(r.ruleId))return false;
  const id=r.ruleId,linked=ai.filter(e=>r.evidenceIds.includes(e.evidenceId));
  if(linked.length!==r.evidenceIds.length||r.complete===true||r.verdict!==null&&r.verdict!=='PARTIAL'&&r.verdict!=='NO_DATA')return false;
  if(r.status!=='COMPLETED'){if(r.evidenceIds.length!==0)return false;continue}
  // Frozen rule projections contain every cell of that purpose, or the exact
  // explicit pairs for F01. A missing root cannot be reconstructed client-side;
  // SOURCE_UNAVAILABLE is the only allowed additional unavailable reason.
  const relevant=ai.filter(e=>id==='F-01'?!!e.aiRobotsFacts?.facts.pairs.length:e.aiRobotsFacts?.facts.cells.some(c=>c.purpose===(id==='M-61'?'SEARCH':'TRAINING')));
  const local=relevant.map(e=>({e,a:localAiRobotsAssessment(e.aiRobotsFacts!.facts,id)})),informative=local.filter(x=>x.a.verdict==='PARTIAL'),unavailable=local.filter(x=>x.a.verdict==='NO_DATA').flatMap(x=>x.a.reasons);
  if(!same(r.evidenceIds,informative.map(x=>x.e.evidenceId))||r.verdict!==(informative.length?'PARTIAL':'NO_DATA')||r.complete!==false)return false;
  const known=[...new Set(informative.flatMap(x=>x.a.reasons))].sort((a,b)=>a.endsWith('_CONFLICT_CANDIDATE')&&!b.endsWith('_CONFLICT_CANDIDATE')?-1:b.endsWith('_CONFLICT_CANDIDATE')&&!a.endsWith('_CONFLICT_CANDIDATE')?1:a.localeCompare(b));
  const missingRoot=r.reasonCodes.includes('SOURCE_UNAVAILABLE');if(!relevant.length&&!missingRoot)return false;
  const unavailableReasons=[...new Set([...unavailable,...(missingRoot?['SOURCE_UNAVAILABLE']:[])])].sort(),expected=[...known,...unavailableReasons],missing=[...aiRobotsMissing[id],...(unavailableReasons.length?['HTTP']:[])].sort();
  if(JSON.stringify(r.reasonCodes)!==JSON.stringify(expected)||r.reason!==expected[0]||JSON.stringify(r.missingSources)!==JSON.stringify(missing))return false;
 }
 return true
}
export function consistentLiveEvidence(rules:LiveRule[],evidence:LiveEvidence[],revision:QuotaRevision='live-http-pilot-v1'):boolean{
 if(revision==='live-http-audit-v6')return consistentAiRobotsEvidence(rules,evidence);
 const owners=new Map<string,string[]>();for(const r of rules)for(const id of r.evidenceIds){const linked=owners.get(id)??[];if(revision==='live-http-pilot-v1'&&linked.length)return false;linked.push(r.ruleId);owners.set(id,linked)}
 if(new Set(evidence.map(e=>e.evidenceId)).size!==evidence.length||[...owners.keys()].some(id=>!evidence.some(e=>e.evidenceId===id)))return false;
 if(revision==='live-http-audit-v3'||revision==='live-http-audit-v4'||revision==='live-http-audit-v5'){if(evidence.some(e=>e.source==='HTTP'&&e.ruleIds?.some(id=>!v2RuleIds.includes(id as typeof v2RuleIds[number]))))return false;const staticRows=evidence.filter(e=>e.source==='HTTP_STATIC');if(staticRows.some(e=>!e.staticFacts||!e.ruleIds||e.ruleIds.some(id=>!staticRuleIds.includes(id as typeof staticRuleIds[number])))||new Set(staticRows.map(e=>e.staticFacts?.dialIntentId)).size!==staticRows.length)return false;for(const r of rules){if(!staticRuleIds.includes(r.ruleId as typeof staticRuleIds[number])||!r.verdict)continue;const linked=staticRows.filter(e=>r.evidenceIds.includes(e.evidenceId)&&e.staticFacts?.hopIndex===0),local=linked.map(e=>e.staticFacts?.facts.findings[r.ruleId]?.verdict);if(r.verdict==='FAIL'&&!local.includes('FAIL')||r.verdict==='PARTIAL'&&(!local.includes('PARTIAL')||local.includes('FAIL'))||r.verdict==='NO_DATA'&&(local.includes('FAIL')||local.includes('PARTIAL')))return false}}
 if(revision==='live-http-audit-v4'||revision==='live-http-audit-v5'){const contentRows=evidence.filter(e=>e.source==='HTTP_STATIC_CONTENT');if(contentRows.some(e=>!e.contentFacts||!e.ruleIds||e.ruleIds.some(id=>!contentRuleIds.includes(id as typeof contentRuleIds[number])))||new Set(contentRows.map(e=>e.contentFacts?.dialIntentId)).size!==contentRows.length)return false;
 const staticRows=evidence.filter(e=>e.source==='HTTP_STATIC');for(const c of contentRows){const match=staticRows.find(e=>e.staticFacts?.dialIntentId===c.contentFacts?.dialIntentId);if(match&&(!match.staticFacts||!c.contentFacts||match.staticFacts.rootOrdinal!==c.contentFacts.rootOrdinal||match.staticFacts.walkId!==c.contentFacts.walkId||match.staticFacts.bodySha256!==c.contentFacts.bodySha256||match.staticFacts.bodyBytes!==c.contentFacts.bodyBytes||match.staticFacts.targetUrl!==c.contentFacts.targetUrl||match.staticFacts.status!==c.contentFacts.status||match.staticFacts.tlsVerified!==c.contentFacts.tlsVerified||match.staticFacts.bodyComplete!==c.contentFacts.bodyComplete||match.observedAt!==c.observedAt))return false}
 for(const r of rules){if(!contentRuleIds.includes(r.ruleId as typeof contentRuleIds[number])||!r.verdict)continue;const linked=contentRows.filter(e=>r.evidenceIds.includes(e.evidenceId)&&e.contentFacts?.hopIndex===0),local=linked.map(e=>e.contentFacts?.facts.findings[r.ruleId]?.verdict);if(r.verdict==='FAIL'&&!local.includes('FAIL')||r.verdict==='PARTIAL'&&(!local.includes('PARTIAL')||local.includes('FAIL'))||r.verdict==='NO_DATA'&&(local.includes('FAIL')||local.includes('PARTIAL')))return false}}
 if(revision==='live-http-audit-v5'){
 const structureRows=evidence.filter(e=>e.source==='HTTP_STATIC_STRUCTURE');
 if(structureRows.some(e=>!e.structureFacts||!e.ruleIds||e.ruleIds.some(id=>!structureRuleIds.includes(id as typeof structureRuleIds[number])))||new Set(structureRows.map(e=>e.structureFacts?.dialIntentId)).size!==structureRows.length)return false;
 for(const e of structureRows){const sf=e.structureFacts!;for(const old of evidence){const f=old.staticFacts??old.contentFacts;if(f?.dialIntentId===sf.dialIntentId&&(f.rootOrdinal!==sf.rootOrdinal||f.walkId!==sf.walkId||f.bodySha256!==sf.bodySha256||f.bodyBytes!==sf.bodyBytes||f.targetUrl!==sf.targetUrl||f.status!==sf.status||f.tlsVerified!==sf.tlsVerified||f.bodyComplete!==sf.bodyComplete||old.observedAt!==e.observedAt))return false}}
 for(const r of rules){if(!structureRuleIds.includes(r.ruleId as typeof structureRuleIds[number])||!r.verdict)continue;const informative=structureRows.filter(e=>{const f=e.structureFacts?.facts.findings[r.ruleId];return f?.verdict==='FAIL'||f?.verdict==='PARTIAL'}).map(e=>e.evidenceId);if(r.status==='COMPLETED'&&!same(r.evidenceIds,informative))return false;const linked=structureRows.filter(e=>r.evidenceIds.includes(e.evidenceId)),findings=linked.map(e=>e.structureFacts?.facts.findings[r.ruleId]),local=findings.map(f=>f?.verdict);if(linked.length!==r.evidenceIds.length||findings.some(f=>!f||f.verdict==='NO_DATA'||f.reasons.some(reason=>!r.reasonCodes.includes(reason))))return false;if(r.verdict==='FAIL'&&(r.ruleId!=='M-22'||!local.includes('FAIL'))||r.verdict==='PARTIAL'&&(!local.includes('PARTIAL')||local.includes('FAIL'))||r.verdict==='NO_DATA'&&(local.includes('FAIL')||local.includes('PARTIAL')))return false}
 }
 return revision==='live-http-pilot-v1'?owners.size===evidence.length&&evidence.every(e=>owners.get(e.evidenceId)?.[0]===e.ruleId):evidence.every(e=>!!e.ruleIds&&same(e.ruleIds,owners.get(e.evidenceId)??[])&&e.ruleId===(e.ruleIds[0]??null))
}
const path=(p:string)=>'/api/v1/projects/'+uuid(p);
export async function getCapability(w:string,p:string,signal:AbortSignal){return parseCapability(await fetchJson(path(p)+'/live-capability',signal,w))}
export async function getControlledProof(w:string,p:string,claim:DomainClaim,signal:AbortSignal){return parseProof(await fetchJson(path(p)+'/domain-claims/'+uuid(claim.claimId)+'/controlled-proof',signal,w))}
export async function verifyControlled(w:string,p:string,claim:DomainClaim,key:string,signal:AbortSignal):Promise<VerificationAttempt>{const r=parseAttempt(await postJson(path(p)+'/domain-claims/'+uuid(claim.claimId)+'/verify',{},signal,key,w),claim);if(r.source!=='CONTROLLED_DNS_TXT')throw invalid();return r}
export async function createPreview(w:string,p:string,draft:Draft,scope:ScopeVersion,missingUrl:string,known:string[],signal:AbortSignal){return parsePreview(await postJson(path(p)+'/audit-drafts/'+uuid(draft.draftId)+'/live-preview',{missingUrl,confirmKnownMissing:true},signal,undefined,w),draft,scope,missingUrl,known)}
export async function createPreviewV2(w:string,p:string,draft:Draft,scope:ScopeVersion,policies:unknown[],known:string[],signal:AbortSignal){const compiled=compilePolicies(draft.ruleIds,scope.targets.map(t=>t.url),policies);const normalized=compiled.rulePolicy.flatMap(r=>r.policy?[r.policy]:[]);return parsePreviewV2(await postJson(path(p)+'/audit-drafts/'+uuid(draft.draftId)+'/live-preview-v2',{policies:normalized},signal,undefined,w),draft,scope,compiled,known)}
export async function createPreviewV3(w:string,p:string,draft:Draft,scope:ScopeVersion,policies:unknown[],staticPolicies:unknown[],known:string[],signal:AbortSignal){const compiled=compileV3Policies(draft.ruleIds,scope.targets.map(t=>t.url),policies,staticPolicies);const normalized=compiled.rulePolicy.flatMap(r=>r.policy&&!('targets' in r.policy)?[r.policy]:[]),normalizedStatic=compiled.rulePolicy.flatMap(r=>r.policy&&'targets' in r.policy?[r.policy]:[]);return parsePreviewV3(await postJson(path(p)+'/audit-drafts/'+uuid(draft.draftId)+'/live-preview-v3',{policies:normalized,staticPolicies:normalizedStatic},signal,undefined,w),draft,scope,compiled,known)}
export async function createPreviewV4(w:string,p:string,draft:Draft,scope:ScopeVersion,policies:unknown[],staticPolicies:unknown[],contentPolicies:unknown[],known:string[],signal:AbortSignal){const compiled=compileV4Policies(draft.ruleIds,scope.targets.map(t=>t.url),policies,staticPolicies,contentPolicies);const normalized=compiled.rulePolicy.flatMap(r=>r.policy&&!('targets' in r.policy)?[r.policy]:[]),normalizedStatic=compiled.rulePolicy.flatMap(r=>r.policy&&'targets' in r.policy&&staticRuleIds.includes(r.policy.ruleId as typeof staticRuleIds[number])?[r.policy]:[]),normalizedContent=compiled.rulePolicy.flatMap(r=>r.policy&&'targets' in r.policy&&contentRuleIds.includes(r.policy.ruleId as typeof contentRuleIds[number])?[r.policy]:[]);return parsePreviewV4(await postJson(path(p)+'/audit-drafts/'+uuid(draft.draftId)+'/live-preview-v4',{policies:normalized,staticPolicies:normalizedStatic,contentPolicies:normalizedContent},signal,undefined,w),draft,scope,compiled,known)}
export async function createPreviewV5(w:string,p:string,draft:Draft,scope:ScopeVersion,policies:unknown[],staticPolicies:unknown[],contentPolicies:unknown[],structurePolicies:unknown[],known:string[],signal:AbortSignal){const compiled=compileV5Policies(draft.ruleIds,scope.targets.map(t=>t.url),policies,staticPolicies,contentPolicies,structurePolicies);const normalized=compiled.rulePolicy.flatMap(r=>r.policy&&!('targets' in r.policy)?[r.policy]:[]),normalizedStatic=compiled.rulePolicy.flatMap(r=>r.policy&&'targets' in r.policy&&staticRuleIds.includes(r.policy.ruleId as typeof staticRuleIds[number])?[r.policy]:[]),normalizedContent=compiled.rulePolicy.flatMap(r=>r.policy&&'targets' in r.policy&&contentRuleIds.includes(r.policy.ruleId as typeof contentRuleIds[number])?[r.policy]:[]);const normalizedStructure=compiled.rulePolicy.flatMap(r=>r.policy&&'targets' in r.policy&&structureRuleIds.includes(r.policy.ruleId as typeof structureRuleIds[number])?[r.policy]:[]);return parsePreviewV5(await postJson(path(p)+'/audit-drafts/'+uuid(draft.draftId)+'/live-preview-v5',{policies:normalized,staticPolicies:normalizedStatic,contentPolicies:normalizedContent,structurePolicies:normalizedStructure},signal,undefined,w),draft,scope,compiled,known)}
export async function createPreviewV6(w:string,p:string,draft:Draft,scope:ScopeVersion,policies:unknown[],staticPolicies:unknown[],contentPolicies:unknown[],structurePolicies:unknown[],aiRobotsPolicy:unknown,known:string[],signal:AbortSignal){
 const scopeUrls=scope.targets.map(t=>t.url),plannedAt=aiRobotsNow(),base=compileV5Policies(draft.ruleIds,scopeUrls,policies,staticPolicies,contentPolicies,structurePolicies),ai=parseAiRobotsPolicy(aiRobotsPolicy,draft.ruleIds,scopeUrls,baseRobotsRoots(base),plannedAt),compiled=compileV6Policies(draft.ruleIds,scopeUrls,policies,staticPolicies,contentPolicies,structurePolicies,ai,plannedAt);
 const normalized=base.rulePolicy.flatMap(r=>r.policy&&!('targets' in r.policy)?[r.policy]:[]),normalizedStatic=base.rulePolicy.flatMap(r=>r.policy&&'targets' in r.policy&&staticRuleIds.includes(r.policy.ruleId as typeof staticRuleIds[number])?[r.policy]:[]),normalizedContent=base.rulePolicy.flatMap(r=>r.policy&&'targets' in r.policy&&contentRuleIds.includes(r.policy.ruleId as typeof contentRuleIds[number])?[r.policy]:[]),normalizedStructure=base.rulePolicy.flatMap(r=>r.policy&&'targets' in r.policy&&structureRuleIds.includes(r.policy.ruleId as typeof structureRuleIds[number])?[r.policy]:[]);
 const body={policies:normalized,staticPolicies:normalizedStatic,contentPolicies:normalizedContent,structurePolicies:normalizedStructure,aiRobotsPolicy:ai};if(new TextEncoder().encode(JSON.stringify(body)).length>131072)throw invalid();
 return parsePreviewV6(await postJson(path(p)+'/audit-drafts/'+uuid(draft.draftId)+'/live-preview-v6',body,signal,undefined,w),draft,scope,compiled,known,plannedAt)
}
export async function listConsents(w:string,p:string,signal:AbortSignal){return list(await fetchJson(path(p)+'/live-consents',signal,w),v=>{const o=object(v);return parseConsent(o,uuid(o.previewId))},c=>c.consentId,true)}
export type UnknownConsent={until:number;previewId:string|null;previewSha256:string|null};
export function parseUnknownConsent(raw:string):UnknownConsent{
 const obj:unknown=JSON.parse(raw);
 if(typeof obj==='number')return {until:int(obj),previewId:null,previewSha256:null};
 const o=object(obj);return {until:int(o.until),previewId:uuid(o.previewId),previewSha256:sha(o.previewSha256)}
}
export function recoverConsent(items:Consent[],marker:UnknownConsent,currentPreview:Preview|null):Consent|null{
 if(!marker.previewId||!marker.previewSha256||currentPreview&&(currentPreview.previewId!==marker.previewId||currentPreview.previewSha256!==marker.previewSha256))return null;
 const matches=items.filter(c=>c.previewId===marker.previewId);return matches.length===1?matches[0]!:null
}
export function clearVerificationOnDenied(status:number,code:string|undefined,hadSavedKey:boolean):boolean{
 return !hadSavedKey&&((status===403&&['REAL_PROOF_DISABLED','SCOPE_SETUP_DISABLED'].includes(code??''))||(status===503&&['REAL_PROOF_RESOLVER_UNAVAILABLE','CONTROLLED_DNS_UNAVAILABLE'].includes(code??'')))
}
export async function approveConsent(w:string,p:string,preview:Preview,draft:Draft,signal:AbortSignal){if(!preview.eligible||!preview.previewId||!preview.previewSha256)throw invalid();const c=parseConsent(await postJson(path(p)+'/live-consents',{previewId:preview.previewId,previewSha256:preview.previewSha256},signal,undefined,w),preview.previewId);if(c.status!=='APPROVED'||Date.parse(c.expiresAt)>Date.parse(draft.expiresAt)||preview.proofs.some(x=>Date.parse(c.expiresAt)>Date.parse(x.validUntil)))throw invalid();return c}
export async function revokeConsent(w:string,p:string,c:Consent,signal:AbortSignal){const r=parseConsent(await postJson(path(p)+'/live-consents/'+uuid(c.consentId)+'/revoke',{},signal,undefined,w),c.previewId);if(r.status!=='REVOKED'||r.consentId!==c.consentId||r.consentSha256!==c.consentSha256||r.expiresAt!==c.expiresAt)throw invalid();return r}
export type PendingLiveLaunch={consent:Consent;scopeVersionId:string;configVersionId:string;quotaRevision:QuotaRevision;supportedRuleIds:string[];unsupportedRuleIds:string[];key:string};
export function pendingLaunch(w:string,p:string,actor:string){return 'adops:s2d:launch:'+encodeURIComponent(actor)+':'+uuid(w)+':'+uuid(p)}
export function pendingVerification(w:string,p:string,claim:string,actor:string){return 'adops:s2d:verify:'+encodeURIComponent(actor)+':'+uuid(w)+':'+uuid(p)+':'+uuid(claim)}
function idem(v:unknown){const key=str(v);if(!/^[A-Za-z0-9._:-]{16,128}$/.test(key))throw invalid();return key}
export function readPendingLaunch(storage:Storage,w:string,p:string,actor:string,known:string[]):PendingLiveLaunch|null{
 const raw=storage.getItem(pendingLaunch(w,p,actor));if(!raw)return null;const o=object(JSON.parse(raw)),c=object(o.consent),consent=parseConsent(c,uuid(c.previewId));if(consent.status!=='APPROVED')throw invalid();const quotaRevision=o.quotaRevision===undefined?'live-http-pilot-v1':quota(o.quotaRevision);return {consent,scopeVersionId:uuid(o.scopeVersionId),configVersionId:uuid(o.configVersionId),quotaRevision,...split(o,known,undefined,quotaRevision),key:idem(o.key)}
}
export function savePendingLaunch(storage:Storage,w:string,p:string,actor:string,preview:Preview,consent:Consent,key:string,known:string[]):PendingLiveLaunch{
 const old=readPendingLaunch(storage,w,p,actor,known);if(old){if(old.consent.consentId!==consent.consentId||old.consent.consentSha256!==consent.consentSha256)throw invalid();return old}
 if(preview.previewId!==consent.previewId||!preview.eligible||consent.status!=='APPROVED')throw invalid();
 const value={consent,scopeVersionId:preview.scopeVersionId,configVersionId:preview.configVersionId,quotaRevision:preview.quotaRevision,supportedRuleIds:preview.supportedRuleIds,unsupportedRuleIds:preview.unsupportedRuleIds,key:idem(key)};storage.setItem(pendingLaunch(w,p,actor),JSON.stringify(value));return value
}
export function verificationResolved(result:VerificationAttempt){return result.status==='COMPLETED'}
export function getVerificationKey(storage:Storage,w:string,p:string,claim:string,actor:string,fresh:string){const k=pendingVerification(w,p,claim,actor),old=storage.getItem(k);if(old)return idem(old);const key=idem(fresh);storage.setItem(k,key);return key}
export function matchesPendingRun(r:LiveRun,pending:PendingLiveLaunch){return r.quotaRevision===pending.quotaRevision&&r.consentId===pending.consent.consentId&&r.previewId===pending.consent.previewId&&r.scopeVersionId===pending.scopeVersionId&&r.configVersionId===pending.configVersionId&&same(r.supportedRuleIds,pending.supportedRuleIds)&&same(r.unsupportedRuleIds,pending.unsupportedRuleIds)}
export async function launchLive(w:string,p:string,pending:PendingLiveLaunch,known:string[],signal:AbortSignal){const r=parseLiveRun(await postJson(path(p)+'/live-runs',{consentId:pending.consent.consentId,consentSha256:pending.consent.consentSha256},signal,pending.key,w),p,known);if(!matchesPendingRun(r,pending))throw invalid();return r}
export async function listLiveRuns(w:string,p:string,known:string[],signal:AbortSignal){return list(await fetchJson(path(p)+'/live-runs',signal,w),v=>parseLiveRun(v,p,known),r=>r.runId,true)}
const runPath=(p:string,r:string)=>path(p)+'/live-runs/'+uuid(r);
export async function cancelLive(w:string,p:string,r:string,known:string[],signal:AbortSignal){const result=parseLiveRun(await postJson(runPath(p,r)+'/cancel',{},signal,undefined,w),p,known);if(result.runId!==r)throw invalid();return result}
export async function loadLiveRun(w:string,p:string,r:string,known:string[],signal:AbortSignal){
 for(let attempt=0;attempt<3;attempt++){
  const run=parseLiveRun(await fetchJson(runPath(p,r),signal,w),p,known);if(run.runId!==r)throw invalid();
  const rules=list(await fetchJson(runPath(p,r)+'/rules',signal,w),v=>parseLiveRule(v,run.quotaRevision),x=>x.ruleId).items;
  if(!consistentLiveRun(run,rules))continue;
  if(['QUEUED','RUNNING'].includes(run.status))return {run,rules,evidence:null};
  const evidence=list(await fetchJson(runPath(p,r)+'/evidence',signal,w),v=>parseLiveEvidence(v,run.quotaRevision),x=>x.evidenceId).items;
  if(consistentLiveEvidence(rules,evidence,run.quotaRevision))return {run,rules,evidence}
 }
 throw Error('Состояние HTTP-пилота изменилось во время чтения. Обновите данные.')
}

export function consentStorage(w:string,p:string,actor:string){return 'adops:s2d:consent:'+encodeURIComponent(actor)+':'+uuid(w)+':'+uuid(p)}
export function readSavedConsent(storage:Storage,w:string,p:string,actor:string):Consent|null{
 const raw=storage.getItem(consentStorage(w,p,actor));if(!raw)return null;const o=object(JSON.parse(raw));return parseConsent(o,uuid(o.previewId))
}
export function saveConsent(storage:Storage,w:string,p:string,actor:string,c:Consent){storage.setItem(consentStorage(w,p,actor),JSON.stringify(c))}
