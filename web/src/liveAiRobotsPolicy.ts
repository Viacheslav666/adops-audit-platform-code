import {canonicalScopeUrl} from './setup';
import {compileV5Policies,validateCompiledV5,v5RuleIds,type CompiledV5,type V5RulePolicy} from './liveStructurePolicy';
import type {StructurePolicy} from './liveStructurePolicy';
export const aiRobotsRuleIds=['M-61','M-62','F-01'] as const;
export type AiRobotsRuleId=typeof aiRobotsRuleIds[number];
export const v6RuleIds=[...v5RuleIds,...aiRobotsRuleIds] as const;
export const aiRobotsRevision='ai-robots-declaration-evidence-v1' as const;
export const purposes=['SEARCH','TRAINING'] as const,decisions=['ALLOW','DISALLOW'] as const;
export type Purpose=typeof purposes[number];export type Decision=typeof decisions[number];
export const aiRobotsMissing:Record<AiRobotsRuleId,string[]>={
 'M-61':['AGENT_READINESS','BOT_PURPOSE_VERIFICATION','SERVER_ACCESS','VERIFIED_TRAFFIC'],
 'M-62':['AGENT_READINESS','BOT_PURPOSE_VERIFICATION','OWNER_POLICY_INDEPENDENT_VERIFICATION','TRAINING_COMPLIANCE'],
 'F-01':['AGENT_READINESS','BOT_PURPOSE_VERIFICATION','CDN_WAF_POLICY','SERVER_ACCESS','TRAINING_COMPLIANCE','USER_REQUEST_AGENT_POLICY','VERIFIED_TRAFFIC']
};
export type Cell={robotsUrl:string;targetUrl:string;purpose:Purpose;agent:string;expectedDecision:Decision};
export type SeparationPair={robotsUrl:string;targetUrl:string;searchAgent:string;trainingAgent:string};
export type AiRobotsPolicy={ownerDecisionVersion:string;ownerDeclaredAt:string;confirmOwnerPolicy:true;cells:Cell[];separationPairs:SeparationPair[]};
export type FrozenAiRobotsPolicy=AiRobotsPolicy&{ruleId:AiRobotsRuleId};
export type AiRobotsRulePolicy={ruleId:AiRobotsRuleId;targetUrls:string[];evaluatorRevision:typeof aiRobotsRevision;requiredSources:string[];policy:FrozenAiRobotsPolicy|null};
export type V6RulePolicy=V5RulePolicy|AiRobotsRulePolicy;
export type CompiledV6=Omit<CompiledV5,'rulePolicy'>&{rulePolicy:V6RulePolicy[]};
const invalid=()=>new Error('Укажите точную декларацию владельца и пары сравнений только для уже выбранных корней robots.txt');
export function exact(v:unknown,keys:readonly string[]):Record<string,unknown>{if(v===null||typeof v!=='object'||Array.isArray(v))throw invalid();const o=v as Record<string,unknown>;if(Object.keys(o).length!==keys.length||keys.some(k=>!Object.prototype.hasOwnProperty.call(o,k)))throw invalid();return o}
export function one<const T extends readonly string[]>(v:unknown,values:T):T[number]{if(typeof v!=='string'||!values.includes(v))throw invalid();return v as T[number]}
export function list<T>(v:unknown,min:number,max:number,parse:(v:unknown)=>T):T[]{if(!Array.isArray(v)||v.length<min||v.length>max)throw invalid();return v.map(parse)}
export const cmp=(a:string,b:string)=>a<b?-1:a>b?1:0;
const unique=(values:string[])=>{if(new Set(values).size!==values.length)throw invalid()};
export function isAiRobotsRule(id:string):id is AiRobotsRuleId{return aiRobotsRuleIds.some(r=>r===id)}
export function token(v:unknown):string{if(typeof v!=='string'||!/^[A-Za-z_-][A-Za-z0-9_-]{0,63}$/.test(v))throw invalid();return v.toLowerCase()}
export function ownerUtc(v:unknown):string{
 if(typeof v!=='string'||!/^[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}(?:\.[0-9]{3}(?:[0-9]{3})?)?Z$/.test(v)||v.startsWith('0000'))throw invalid();
 const d=new Date(v);if(!Number.isFinite(d.getTime())||d.toISOString().slice(0,19)!==v.slice(0,19))throw invalid();
 const fraction=v.slice(19,-1).replace(/^\./,'');if(fraction&&fraction.endsWith('000'))throw invalid();return v;
}
export const aiRobotsNow=()=>new Date().toISOString().replace(/\.000Z$/,'Z');
const ticks=(v:string)=>BigInt(Date.parse(v.slice(0,19)+'Z'))*1000000n+BigInt((v.slice(19,-1).replace(/^\./,'')+'000000000').slice(0,9));
export function policyUrl(v:unknown):string{if(typeof v!=='string'||v.length>4096||canonicalScopeUrl(v).url!==v)throw invalid();return v}
function robotsUrl(v:unknown){const u=policyUrl(v);if(new URL(u).pathname!=='/robots.txt'||new URL(u).search)throw invalid();return u}
function target(root:string,v:unknown){const u=policyUrl(v);if(new URL(root).origin!==new URL(u).origin)throw invalid();return u}
export function cellId(c:Pick<Cell,'robotsUrl'|'targetUrl'|'agent'>){return JSON.stringify([c.robotsUrl,c.targetUrl,c.agent])}
export function pairId(p:SeparationPair){return JSON.stringify([p.robotsUrl,p.targetUrl,p.searchAgent,p.trainingAgent])}
const cellOrder=(a:Cell,b:Cell)=>cmp(a.robotsUrl,b.robotsUrl)||cmp(a.targetUrl,b.targetUrl)||cmp(a.purpose,b.purpose)||cmp(a.agent,b.agent);
const pairOrder=(a:SeparationPair,b:SeparationPair)=>cmp(a.robotsUrl,b.robotsUrl)||cmp(a.targetUrl,b.targetUrl)||cmp(a.searchAgent,b.searchAgent)||cmp(a.trainingAgent,b.trainingAgent);
function cell(v:unknown):Cell{const o=exact(v,['robotsUrl','targetUrl','purpose','agent','expectedDecision']),root=robotsUrl(o.robotsUrl);return {robotsUrl:root,targetUrl:target(root,o.targetUrl),purpose:one(o.purpose,purposes),agent:token(o.agent),expectedDecision:one(o.expectedDecision,decisions)}}
function pair(v:unknown):SeparationPair{const o=exact(v,['robotsUrl','targetUrl','searchAgent','trainingAgent']),root=robotsUrl(o.robotsUrl);return {robotsUrl:root,targetUrl:target(root,o.targetUrl),searchAgent:token(o.searchAgent),trainingAgent:token(o.trainingAgent)}}
const policyKeys=['ownerDecisionVersion','ownerDeclaredAt','confirmOwnerPolicy','cells','separationPairs'] as const;
export function parseAiRobotsPolicy(v:unknown,selectedIds:string[],scopeUrls:string[],roots:string[],plannedAt:string):AiRobotsPolicy{
 const o=exact(v,policyKeys),ownerDeclaredAt=ownerUtc(o.ownerDeclaredAt);
 if(typeof o.ownerDecisionVersion!=='string'||!/^[A-Za-z0-9._:-]{1,64}$/.test(o.ownerDecisionVersion)||o.confirmOwnerPolicy!==true||ticks(ownerDeclaredAt)>ticks(ownerUtc(plannedAt)))throw invalid();
 const cells=list(o.cells,1,64,cell).sort(cellOrder),separationPairs=list(o.separationPairs,0,16,pair).sort(pairOrder),byId=new Map(cells.map(c=>[cellId(c),c]));
 unique(cells.map(cellId));unique(separationPairs.map(pairId));
 if(!selectedIds.includes('F-01')&&separationPairs.length!==0)throw invalid();
 const paired=new Set<string>(),scoped=new Set(scopeUrls),approvedRoots=new Set(roots);
 for(const c of cells){if(!scoped.has(c.robotsUrl)||!scoped.has(c.targetUrl)||!approvedRoots.has(c.robotsUrl)||cells.filter(x=>x.robotsUrl===c.robotsUrl).length>32)throw invalid()}
 for(const p of separationPairs){const s=cellId({...p,agent:p.searchAgent}),t=cellId({...p,agent:p.trainingAgent}),search=byId.get(s),train=byId.get(t);if(!search||!train||search.purpose!=='SEARCH'||train.purpose!=='TRAINING'||search.expectedDecision===train.expectedDecision||separationPairs.filter(x=>x.robotsUrl===p.robotsUrl).length>8)throw invalid();paired.add(s);paired.add(t)}
 if(cells.some(c=>!selectedIds.includes(c.purpose==='SEARCH'?'M-61':'M-62')&&!paired.has(cellId(c))))throw invalid();
 if(!cells.some(c=>selectedIds.includes(c.purpose==='SEARCH'?'M-61':'M-62'))&&separationPairs.length===0)throw invalid();
 return {ownerDecisionVersion:o.ownerDecisionVersion,ownerDeclaredAt,confirmOwnerPolicy:true,cells,separationPairs}
}
export function baseRobotsRoots(base:CompiledV5):string[]{
 const roots=new Set<string>();
 for(const row of base.rulePolicy){
  if(row.ruleId==='M-26'&&row.policy?.ruleId==='M-26')for(const c of row.policy.robotsPaths)roots.add(robotsUrl(c.robotsUrl));
  if(row.ruleId==='M-71'&&row.policy?.ruleId==='M-71')for(const t of (row.policy as StructurePolicy).targets){if(new URL(t.url).pathname==='/robots.txt'&&!new URL(t.url).search)roots.add(robotsUrl(t.url))}
 }
 return [...roots].filter(r=>base.acquisitionRoots.some(a=>a.rootUrl===r)).sort(cmp)
}
function project(id:AiRobotsRuleId,p:AiRobotsPolicy):AiRobotsRulePolicy{
 const pairs=id==='F-01'?p.separationPairs:[];
 const included=new Set(pairs.flatMap(a=>[cellId({...a,agent:a.searchAgent}),cellId({...a,agent:a.trainingAgent})]));
 const cells=p.cells.filter(c=>id==='M-61'?c.purpose==='SEARCH':id==='M-62'?c.purpose==='TRAINING':included.has(cellId(c)));
 const policy:FrozenAiRobotsPolicy|null=cells.length?{ruleId:id,ownerDecisionVersion:p.ownerDecisionVersion,ownerDeclaredAt:p.ownerDeclaredAt,confirmOwnerPolicy:true,cells,separationPairs:pairs}:null;
 return {ruleId:id,targetUrls:[...new Set(cells.map(c=>c.robotsUrl))].sort(cmp),evaluatorRevision:aiRobotsRevision,requiredSources:[...aiRobotsMissing[id],'HTTP'].sort(cmp),policy};
}
export function compileV6Policies(selectedIds:string[],scopeUrls:string[],policies:unknown[],staticPolicies:unknown[],contentPolicies:unknown[],structurePolicies:unknown[],aiPolicy:unknown,plannedAt:string):CompiledV6{
 const base=compileV5Policies(selectedIds,scopeUrls,policies,staticPolicies,contentPolicies,structurePolicies),roots=baseRobotsRoots(base),p=parseAiRobotsPolicy(aiPolicy,selectedIds,scopeUrls,roots,plannedAt);
 const rulePolicy:V6RulePolicy[]=base.rulePolicy.map(r=>isAiRobotsRule(r.ruleId)?project(r.ruleId,p):r);
 return {...base,rulePolicy,supportedRuleIds:rulePolicy.filter(r=>r.policy!==null).map(r=>r.ruleId),unsupportedRuleIds:rulePolicy.filter(r=>r.policy===null).map(r=>r.ruleId)}
}
// Recovers only exact canonical frozen AI projections, preserving old rows as-is.
export function parseFrozenAiRule(v:unknown,plannedAt:string):AiRobotsRulePolicy{
 const o=exact(v,['ruleId','targetUrls','evaluatorRevision','requiredSources','policy']),id=one(o.ruleId,aiRobotsRuleIds);
 if(o.evaluatorRevision!==aiRobotsRevision)throw invalid();
 const expectedSources=[...aiRobotsMissing[id],'HTTP'].sort(cmp),targetUrls=list(o.targetUrls,0,8,robotsUrl),requiredSources=list(o.requiredSources,1,20,x=>{if(typeof x!=='string')throw invalid();return x});
 if(JSON.stringify(requiredSources)!==JSON.stringify(expectedSources))throw invalid();
 if(o.policy===null){if(targetUrls.length)throw invalid();return {ruleId:id,targetUrls,evaluatorRevision:aiRobotsRevision,requiredSources,policy:null}}
 const raw=exact(o.policy,['ruleId',...policyKeys]);if(raw.ruleId!==id)throw invalid();
 const parsedCells=list(raw.cells,1,64,cell),parsedPairs=list(raw.separationPairs,0,16,pair),scope=[...new Set(parsedCells.flatMap(c=>[c.robotsUrl,c.targetUrl]))],roots=[...new Set(parsedCells.map(c=>c.robotsUrl))];
 const p=parseAiRobotsPolicy({ownerDecisionVersion:raw.ownerDecisionVersion,ownerDeclaredAt:raw.ownerDeclaredAt,confirmOwnerPolicy:raw.confirmOwnerPolicy,cells:raw.cells,separationPairs:raw.separationPairs},[id],scope,roots,plannedAt);
 const projected=project(id,p);
 if(projected.policy===null||JSON.stringify(parsedCells)!==JSON.stringify(p.cells)||JSON.stringify(parsedPairs)!==JSON.stringify(p.separationPairs)||JSON.stringify(projected.targetUrls)!==JSON.stringify(targetUrls)||JSON.stringify(parsedCells)!==JSON.stringify(projected.policy.cells)||JSON.stringify(parsedPairs)!==JSON.stringify(projected.policy.separationPairs))throw invalid();
 // Frozen wire strings cannot be normalized into validity after receipt.
 if((raw.cells as Record<string,unknown>[]).some(c=>c.agent!==token(c.agent))||(raw.separationPairs as Record<string,unknown>[]).some(a=>a.searchAgent!==token(a.searchAgent)||a.trainingAgent!==token(a.trainingAgent)))throw invalid();
 return projected;
}
export function validateCompiledV6(ruleRows:unknown,rootRows:unknown,expected:CompiledV6,plannedAt:string){
 if(!Array.isArray(ruleRows)||ruleRows.length!==expected.rulePolicy.length)throw invalid();
 const oldRows:unknown[]=[],oldExpected:V5RulePolicy[]=[];
 for(let i=0;i<ruleRows.length;i++){const e=expected.rulePolicy[i]!,raw=ruleRows[i];if(isAiRobotsRule(e.ruleId)){if(JSON.stringify(parseFrozenAiRule(raw,plannedAt))!==JSON.stringify(e))throw invalid()}else{oldRows.push(raw);oldExpected.push(e as V5RulePolicy)}}
 validateCompiledV5(oldRows,rootRows,{...expected,rulePolicy:oldExpected});
}
