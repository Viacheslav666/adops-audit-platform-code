import {listScopes,canonicalScopeUrl,type ScopeVersion} from './setup';
import type {Capability,Target} from './gscRead';
import {bad,sha,distinct} from './gscReadReceipt';

// Labels are already authorized local scope data, NOT provider URLs. Never
// persist these values or send them in a read-plan/job mutation.
export type ApprovedLabel=Target&{label:string};
async function digestText(s:string):Promise<string>{
 if(!globalThis.crypto?.subtle)return bad();
 const bytes=new TextEncoder().encode(s);const value=await crypto.subtle.digest('SHA-256',bytes);
 return Array.from(new Uint8Array(value),x=>x.toString(16).padStart(2,'0')).join('');
}
export async function bindApprovedLabels(c:Capability,scopes:ScopeVersion[]):Promise<ApprovedLabel[]>{
 if(!c.available||c.scopeVersionId===null||c.scopeSha256===null||scopes.length===0||scopes.length>1000)return bad();
 distinct(scopes.map(s=>s.scopeVersionId));distinct(scopes.map(s=>s.version));
 const current=scopes.reduce((a,b)=>a.version>b.version?a:b);
 if(current.scopeVersionId!==c.scopeVersionId||current.scopeSha256!==c.scopeSha256||current.productionEligible!==false||current.targets.length!==c.approvedTargets.length)return bad();
 const urls=current.targets.map(t=>{if(typeof t.url!=='string'||t.url.length>4096||canonicalScopeUrl(t.url).url!==t.url)return bad();return t.url}).sort();
 distinct(urls);
 const labels=await Promise.all(urls.map(async(label,i)=>{
  const t=c.approvedTargets[i];if(!t||t.scopeOrdinal!==i+1||sha(t.urlSha256)!==await digestText(label))return bad();
  return {scopeOrdinal:t.scopeOrdinal,urlSha256:t.urlSha256,label};
 }));
 return labels;
}
export async function getApprovedLabels(w:string,p:string,c:Capability,signal:AbortSignal){
 if(!c.available)return bad();const scopes=await listScopes(w,p,signal);if(signal.aborted)return bad();
 const labels=await bindApprovedLabels(c,scopes.items);if(signal.aborted)return bad();return labels;
}
