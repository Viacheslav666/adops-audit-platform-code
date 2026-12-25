import {fetchJson, postJson} from './api';
import {expectedVersion} from './model';
import type {DomainClaim,ScopeLimits,ScopeVersion} from './setup';
import type {Project} from './s1';

const UUID=/^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
const SHA=/^[a-f0-9]{64}$/;
const invalid=()=>new Error('Ответ подготовительного аудита не соответствует контракту');
const sources=['FIXTURE_ONLY','CONTROLLED_DNS_TXT'] as const;
const decisions=['MATCHED_FIXTURE','MATCHED_CONTROLLED','NO_MATCH','AMBIGUOUS','INCOMPLETE','NXDOMAIN','TRANSIENT','STALE','REVOKED','INVALID_RECEIPT'] as const;
type AttemptSource=typeof sources[number];
type Decision=typeof decisions[number];
export type VerificationAttempt={attemptId:string;claimId:string;source:AttemptSource;question:string;requestedAt:string;deadlineAt:string;status:'PENDING'|'COMPLETED';decision:Decision|null;observedAt:string|null;responseSha256:string|null;productionEligible:false};
export type Draft={draftId:string;scopeVersionId:string;scopeSha256:string;configVersionId:string;catalogVersionId:string;ruleIds:string[];mode:'PREPARATION_ONLY';status:'PREPARED'|'EXPIRED'|'REVOKED';draftSha256:string;createdAt:string;expiresAt:string;limits:ScopeLimits;estimatedMaxCost:0;currency:'USD';productionEligible:false};
type List<T>={items:T[];total:number};
function object(v:unknown):Record<string,unknown>{if(!v||typeof v!=='object'||Array.isArray(v))throw invalid();return v as Record<string,unknown>}
function str(v:unknown){if(typeof v!=='string'||!v.trim())throw invalid();return v}
function uuid(v:unknown){const s=str(v);if(!UUID.test(s))throw invalid();return s}
function sha(v:unknown){const s=str(v);if(!SHA.test(s))throw invalid();return s}
function date(v:unknown){const s=str(v);if(!Number.isFinite(Date.parse(s)))throw invalid();return s}
function int(v:unknown){if(typeof v!=='number'||!Number.isSafeInteger(v)||v<0)throw invalid();return v}
function arr<T>(v:unknown,parse:(x:unknown)=>T):T[]{if(!Array.isArray(v))throw invalid();return v.map(parse)}
function uniq(values:string[]){if(new Set(values).size!==values.length)throw invalid()}
function list<T>(v:unknown,parse:(x:unknown)=>T,id:(x:T)=>string):List<T>{const o=object(v),items=arr(o.items,parse),total=int(o.total);if(total!==items.length||total>1000)throw invalid();uniq(items.map(id));return {items,total}}
const fixed:ScopeLimits={maxRequests:10,maxDnsQueries:10,maxBodyBytes:1048576,maxHeaderBytes:32768,maxRedirects:3,maxConcurrency:1,totalTimeoutMs:30000};
function limits(v:unknown):ScopeLimits{const o=object(v);if(Object.entries(fixed).some(([k,n])=>o[k]!==n))throw invalid();return {...fixed}}
export function parseAttempt(v:unknown,claim:DomainClaim):VerificationAttempt{
 const o=object(v),source=str(o.source) as AttemptSource,requestedAt=date(o.requestedAt),deadlineAt=date(o.deadlineAt),status=o.status,
 decision=o.decision===null?null:str(o.decision) as Decision,observedAt=o.observedAt===null?null:date(o.observedAt),responseSha256=o.responseSha256===null?null:sha(o.responseSha256);
 if(o.claimId!==claim.claimId||o.question!==claim.challengeName+'.'||o.productionEligible!==false||!sources.includes(source)||status!=='PENDING'&&status!=='COMPLETED'||Date.parse(deadlineAt)<=Date.parse(requestedAt)||Date.parse(deadlineAt)-Date.parse(requestedAt)>30000||Date.parse(deadlineAt)>Date.parse(claim.expiresAt)||status==='PENDING'&&(decision!==null||observedAt!==null||responseSha256!==null)||status==='COMPLETED'&&(decision===null||!decisions.includes(decision)))throw invalid();
 if((observedAt===null)!==(responseSha256===null)||observedAt!==null&&(Date.parse(observedAt)<Date.parse(requestedAt)||Date.parse(observedAt)>Date.parse(deadlineAt))||decision!==null&&['STALE','REVOKED'].includes(decision)&&observedAt!==null)throw invalid();
 if(decision==='MATCHED_FIXTURE'&&source!=='FIXTURE_ONLY'||decision==='MATCHED_CONTROLLED'&&source!=='CONTROLLED_DNS_TXT'||decision!==null&&['MATCHED_FIXTURE','MATCHED_CONTROLLED','NO_MATCH','AMBIGUOUS','INCOMPLETE','NXDOMAIN'].includes(decision)&&(observedAt===null||responseSha256===null))throw invalid();
 return {attemptId:uuid(o.attemptId),claimId:claim.claimId,source,question:claim.challengeName+'.',requestedAt,deadlineAt,status,decision,observedAt,responseSha256,productionEligible:false}
}
export function parseDraft(v:unknown,catalogRuleIds:readonly string[],scopes:ScopeVersion[]):Draft{
 const o=object(v),status=o.status,ruleIds=arr(o.ruleIds,str),scopeVersionId=uuid(o.scopeVersionId),scopeSha256=sha(o.scopeSha256),draftSha256=sha(o.draftSha256),createdAt=date(o.createdAt),expiresAt=date(o.expiresAt);
 const scope=scopes.find(s=>s.scopeVersionId===scopeVersionId);
 uniq(ruleIds);if(o.mode!=='PREPARATION_ONLY'||o.productionEligible!==false||o.catalogVersionId!==expectedVersion||o.estimatedMaxCost!==0||o.currency!=='USD'||status!=='PREPARED'&&status!=='EXPIRED'&&status!=='REVOKED'||ruleIds.length<1||ruleIds.length>catalogRuleIds.length||ruleIds.some(id=>!catalogRuleIds.includes(id))||Date.parse(expiresAt)-Date.parse(createdAt)!==24*60*60*1000||!scope||scope.scopeSha256!==scopeSha256)throw invalid();
 return {draftId:uuid(o.draftId),scopeVersionId,scopeSha256,configVersionId:uuid(o.configVersionId),catalogVersionId:expectedVersion,ruleIds,mode:'PREPARATION_ONLY',status,draftSha256,createdAt,expiresAt,limits:limits(o.limits),estimatedMaxCost:0,currency:'USD',productionEligible:false}
}
const path=(p:string)=>'/api/v1/projects/'+uuid(p);
export async function listAttempts(w:string,p:string,claim:DomainClaim,signal:AbortSignal){return list(await fetchJson(path(p)+'/domain-claims/'+uuid(claim.claimId)+'/verification-attempts',signal,w),v=>parseAttempt(v,claim),a=>a.attemptId)}
export async function listDrafts(w:string,p:string,catalogRuleIds:string[],scopes:ScopeVersion[],signal:AbortSignal){return list(await fetchJson(path(p)+'/audit-drafts',signal,w),v=>parseDraft(v,catalogRuleIds,scopes),d=>d.draftId)}
const sameIds=(a:string[],b:string[])=>JSON.stringify([...a].sort())===JSON.stringify([...b].sort());
export async function createDraft(w:string,p:Project,scope:ScopeVersion,ids:string[],catalogIds:string[],signal:AbortSignal){
 const draft=parseDraft(await postJson(path(p.id)+'/audit-drafts',{scopeVersionId:scope.scopeVersionId,configVersionId:p.configVersionId,ruleIds:ids},signal,undefined,w),catalogIds,[scope]);
 if(draft.status!=='PREPARED'||draft.configVersionId!==p.configVersionId||!sameIds(draft.ruleIds,ids))throw invalid();return draft
}
export async function revokeDraft(w:string,p:string,draft:Draft,catalogIds:string[],scopes:ScopeVersion[],signal:AbortSignal){
 const r=parseDraft(await postJson(path(p)+'/audit-drafts/'+uuid(draft.draftId)+'/revoke',{},signal,undefined,w),catalogIds,scopes);
 if(r.status!=='REVOKED'||r.draftId!==draft.draftId||r.draftSha256!==draft.draftSha256||r.scopeVersionId!==draft.scopeVersionId||r.scopeSha256!==draft.scopeSha256||r.configVersionId!==draft.configVersionId||r.createdAt!==draft.createdAt||r.expiresAt!==draft.expiresAt||!sameIds(r.ruleIds,draft.ruleIds))throw invalid();return r
}

