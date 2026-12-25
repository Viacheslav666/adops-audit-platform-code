import {fetchJson, postJson} from './api';

export const claimStatuses=['PENDING','VERIFIED_FIXTURE','EXPIRED','REVOKED'] as const;
export type ClaimStatus=typeof claimStatuses[number];
export type DomainClaim={claimId:string;host:string;method:'DNS_TXT';challengeName:string;challengeValue:string;status:ClaimStatus;createdAt:string;expiresAt:string;proofId:string|null;productionEligible:false};
export type ScopeTarget={url:string;claimId:string;proofId:string|null};
export type ScopeInput={url:string;claimId:string};
export type ScopeLimits={maxRequests:number;maxDnsQueries:number;maxBodyBytes:number;maxHeaderBytes:number;maxRedirects:number;maxConcurrency:number;totalTimeoutMs:number};
export type ScopeVersion={scopeVersionId:string;version:number;canonicalPolicyRevision:string;scopeSha256:string;quotaPolicyRevision:string;limits:ScopeLimits;targets:ScopeTarget[];createdAt:string;productionEligible:false};
export type Readiness={eligible:false;proofMode:'UNVERIFIED'|'FIXTURE_ONLY';scopeVersionId:string|null;quotaPolicyRevision:string|null;blockers:string[]};
type List<T>={items:T[];total:number};
const invalid=()=>new Error('Ответ настройки области доступа не соответствует контракту');
const UUID=/^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
function object(v:unknown):Record<string,unknown>{if(!v||typeof v!=='object'||Array.isArray(v))throw invalid();return v as Record<string,unknown>}
function str(v:unknown){if(typeof v!=='string'||!v.trim())throw invalid();return v}
function uuid(v:unknown){const s=str(v);if(!UUID.test(s))throw invalid();return s}
function nullableUuid(v:unknown){return v===null?null:uuid(v)}
// Mirrors the deliberately conservative scope-url-v1 syntax only; never resolves a host.
const privateSuffixes=['.localhost','.local','.internal','.lan','.test','.invalid','.example','.onion','.arpa','.home','.corp','.localdomain','.intranet','.private'];
function canonicalClaimHost(raw:string):string{
 const host=raw.toLowerCase(),labels=host.split('.');
 if(raw.length<3||raw.length>239||!/^[A-Za-z0-9.-]+$/.test(raw)||labels.length<2||!labels.every(l=>/^[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?$/.test(l)&&!/^0x[0-9a-f]+$/.test(l))||!/^[a-z][a-z0-9-]+$/.test(labels.at(-1)??'')||privateSuffixes.some(s=>host.endsWith(s)))throw invalid();
 return host
}
export function canonicalScopeUrl(raw:string):{url:string;host:string}{
 if(!raw||raw.length>8192||/[^!-~]/.test(raw))throw invalid();
 const m=/^(https?):\/\/([A-Za-z0-9.-]+)(?::(80|443))?(\/[^?#]*)?$/i.exec(raw);
 if(!m)throw invalid();
 const scheme=m[1]!.toLowerCase(),host=canonicalClaimHost(m[2]!),port=m[3],path=m[4]??'/';
 if(port!==undefined&&port!==(scheme==='https'?'443':'80')||path.length>2048||path.includes('//')||!/^[A-Za-z0-9_~.!$&'()*+,=:@\/-]*$/.test(path)||path.split('/').some(seg=>seg==='.'||seg==='..'))throw invalid();
 return {url:scheme+'://'+host+path,host}
}
function integer(v:unknown){if(typeof v!=='number'||!Number.isSafeInteger(v)||v<0)throw invalid();return v}
function date(v:unknown){const s=str(v);if(!Number.isFinite(Date.parse(s)))throw invalid();return s}
function arr<T>(v:unknown,parse:(x:unknown)=>T):T[]{if(!Array.isArray(v))throw invalid();return v.map(parse)}
function uniq(a:string[]){if(new Set(a).size!==a.length)throw invalid()}
function list<T>(v:unknown,parse:(x:unknown)=>T,key:(x:T)=>string,cap:number):List<T>{const o=object(v),items=arr(o.items,parse),total=integer(o.total);if(total!==items.length||total>cap)throw invalid();uniq(items.map(key));return {items,total}}
export function parseClaim(v:unknown):DomainClaim{
 const o=object(v),status=str(o.status) as ClaimStatus,createdAt=date(o.createdAt),expiresAt=date(o.expiresAt),proofId=nullableUuid(o.proofId),host=str(o.host),challengeName=str(o.challengeName),challengeValue=str(o.challengeValue);
 if(o.method!=='DNS_TXT'||o.productionEligible!==false||!claimStatuses.includes(status)||canonicalClaimHost(host)!==host||challengeName!=='_adops-verify.'+host||!/^[A-Za-z0-9_-]{43}$/.test(challengeValue)||Date.parse(expiresAt)<=Date.parse(createdAt)||status!=='VERIFIED_FIXTURE'&&proofId!==null||status==='VERIFIED_FIXTURE'&&proofId===null)throw invalid();
 return {claimId:uuid(o.claimId),host,method:'DNS_TXT',challengeName,challengeValue,status,createdAt,expiresAt,proofId,productionEligible:false}
}
const limitFields=['maxRequests','maxDnsQueries','maxBodyBytes','maxHeaderBytes','maxRedirects','maxConcurrency','totalTimeoutMs'] as const;
const s2aLimits:ScopeLimits={maxRequests:10,maxDnsQueries:10,maxBodyBytes:1048576,maxHeaderBytes:32768,maxRedirects:3,maxConcurrency:1,totalTimeoutMs:30000};
function limits(v:unknown):ScopeLimits{const o=object(v);for(const field of limitFields)if(o[field]!==s2aLimits[field])throw invalid();return {...s2aLimits}}
function target(v:unknown):ScopeTarget{
 const o=object(v),url=str(o.url);if(canonicalScopeUrl(url).url!==url)throw invalid();
 return {url,claimId:uuid(o.claimId),proofId:nullableUuid(o.proofId)}
}
export function parseScope(v:unknown):ScopeVersion{
 const o=object(v),scopeSha256=str(o.scopeSha256),version=integer(o.version),targets=arr(o.targets,target);
 if(o.productionEligible!==false||o.canonicalPolicyRevision!=='scope-url-v1'||o.quotaPolicyRevision!=='s2a-fixed-v1'||version<1||!/^[a-f0-9]{64}$/.test(scopeSha256)||targets.length===0||targets.length>100)throw invalid();uniq(targets.map(t=>t.url));
 return {scopeVersionId:uuid(o.scopeVersionId),version,canonicalPolicyRevision:str(o.canonicalPolicyRevision),scopeSha256,quotaPolicyRevision:str(o.quotaPolicyRevision),limits:limits(o.limits),targets,createdAt:date(o.createdAt),productionEligible:false}
}
export function parseReadiness(v:unknown):Readiness{
 const o=object(v),blockers=arr(o.blockers,str),scopeVersionId=nullableUuid(o.scopeVersionId),quotaPolicyRevision=o.quotaPolicyRevision===null?null:str(o.quotaPolicyRevision);
 uniq(blockers);if(o.eligible!==false||o.proofMode!=='UNVERIFIED'&&o.proofMode!=='FIXTURE_ONLY'||!blockers.includes('LIVE_MODE_UNAVAILABLE')||!blockers.includes('PRODUCTION_OWNERSHIP_UNAVAILABLE')||scopeVersionId===null&&quotaPolicyRevision!==null||scopeVersionId!==null&&quotaPolicyRevision!=='s2a-fixed-v1'||o.proofMode==='FIXTURE_ONLY'&&scopeVersionId===null)throw invalid();
 return {eligible:false,proofMode:o.proofMode,scopeVersionId,quotaPolicyRevision,blockers}
}
const path=(id:string)=>'/api/v1/projects/'+uuid(id);
export async function listClaims(w:string,p:string,signal:AbortSignal){return list(await fetchJson(path(p)+'/domain-claims',signal,w),parseClaim,c=>c.claimId,100)}
export async function createClaim(w:string,p:string,host:string,signal:AbortSignal){const claim=parseClaim(await postJson(path(p)+'/domain-claims',{host},signal,undefined,w));if(claim.status!=='PENDING'||claim.proofId!==null||claim.host!==canonicalClaimHost(host))throw invalid();return claim}
export async function revokeClaim(w:string,p:string,claimId:string,signal:AbortSignal){const claim=parseClaim(await postJson(path(p)+'/domain-claims/'+uuid(claimId)+'/revoke',{},signal,undefined,w));if(claim.claimId!==claimId||claim.status!=='REVOKED')throw invalid();return claim}
export async function listScopes(w:string,p:string,signal:AbortSignal){return list(await fetchJson(path(p)+'/scope-versions',signal,w),parseScope,s=>s.scopeVersionId,1000)}
export async function createScope(w:string,p:string,targets:ScopeInput[],signal:AbortSignal){const scope=parseScope(await postJson(path(p)+'/scope-versions',{targets},signal,undefined,w));const pairs=(items:ScopeInput[])=>items.map(t=>JSON.stringify([canonicalScopeUrl(t.url).url,uuid(t.claimId)])).sort();if(JSON.stringify(pairs(scope.targets))!==JSON.stringify(pairs(targets)))throw invalid();return scope}
export async function getReadiness(w:string,p:string,signal:AbortSignal){return parseReadiness(await fetchJson(path(p)+'/live-readiness',signal,w))}
export async function loadSetup(w:string,p:string,signal:AbortSignal){
 for(let attempt=0;attempt<3;attempt++){
  const [claims,scopes,readiness]=await Promise.all([listClaims(w,p,signal),listScopes(w,p,signal),getReadiness(w,p,signal)]);
  const current=scopes.items.reduce<ScopeVersion|null>((a,b)=>a===null||b.version>a.version?b:a,null);
  const byId=new Map(claims.items.map(c=>[c.claimId,c]));
  if(scopes.items.some(scope=>scope.targets.some(t=>byId.get(t.claimId)?.host!==canonicalScopeUrl(t.url).host)))continue;
  if((current?.scopeVersionId??null)!==readiness.scopeVersionId||readiness.proofMode==='FIXTURE_ONLY'&&(!current||current.targets.some(t=>{const c=byId.get(t.claimId);return !t.proofId||c?.status!=='VERIFIED_FIXTURE'||c.proofId!==t.proofId})))continue;
  return {claims,scopes,readiness};
 }
 throw Error('Настройка изменилась во время чтения. Обновите данные.')
}
export type SetupData=Awaited<ReturnType<typeof loadSetup>>;

