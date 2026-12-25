import {compilePolicies,parsePolicy,v2RuleIds,type CompiledPolicy,type RulePolicy,type AcquisitionRoot} from './livePolicy';
import {canonicalScopeUrl} from './setup';
export const staticRuleIds=['X-01','M-X1','M-15','M-21','M-37','M-48a'] as const;
export type StaticRuleId=typeof staticRuleIds[number];
export const v3RuleIds=[...v2RuleIds,...staticRuleIds] as const;
export type StaticTarget={url:string}|{url:string;minHstsSeconds:number;requireIncludeSubdomains:boolean}|{url:string;maxCommentBytes:number;maxCommentBasisPoints:number}|{url:string;prohibitKeywordLists:true}|{url:string;expectedTypes:('Organization'|'BreadcrumbList')[]};
export type StaticPolicy={ruleId:StaticRuleId;targets:StaticTarget[]};
export type StaticRulePolicy={ruleId:string;targetUrls:string[];evaluatorRevision:'static-html-evidence-v1';requiredSources:string[];policy:StaticPolicy|null};
export type V3RulePolicy=RulePolicy|StaticRulePolicy;
export type CompiledV3=Omit<CompiledPolicy,'rulePolicy'>&{rulePolicy:V3RulePolicy[]};
const invalid=()=>new Error('Некорректная статическая политика HTTP-аудита v3');
const sourceKeys:Record<StaticRuleId,string[]>={
 'X-01':['EXPLICIT_HSTS_SCOPE','HTTP','PRIOR_RELEASE'],
 'M-X1':['HTTP','ICON_HTTP_TARGETS','TEMPLATE_INVENTORY'],
 'M-15':['HTTP','PRIOR_RELEASE','TEMPLATE_INVENTORY'],
 'M-21':['HTTP','NU_VALIDATOR','TEMPLATE_INVENTORY'],
 'M-37':['HTTP','TEMPLATE_INVENTORY'],
 'M-48a':['HTTP','RENDERED_DOM','SCHEMA_VALIDATOR','TEMPLATE_INVENTORY']
};
function obj(v:unknown){if(!v||typeof v!=='object'||Array.isArray(v))throw invalid();return v as Record<string,unknown>}
function keys(o:Record<string,unknown>,expected:string[]){if(Object.keys(o).length!==expected.length||expected.some(k=>!Object.prototype.hasOwnProperty.call(o,k)))throw invalid()}
function str(v:unknown){if(typeof v!=='string'||!v)throw invalid();return v}
function url(v:unknown){const s=str(v);if(canonicalScopeUrl(s).url!==s)throw invalid();return s}
function num(v:unknown,min:number,max:number){if(typeof v!=='number'||!Number.isSafeInteger(v)||v<min||v>max)throw invalid();return v}
function list<T>(v:unknown,f:(x:unknown)=>T,min:number,max:number){if(!Array.isArray(v)||v.length<min||v.length>max)throw invalid();return v.map(f)}
function distinct(v:string[]){if(new Set(v).size!==v.length)throw invalid();return v}
const cmp=(a:string,b:string)=>a<b?-1:a>b?1:0;
export function parseStaticPolicy(v:unknown):StaticPolicy{
 const o=obj(v);keys(o,['ruleId','targets']);const ruleId=str(o.ruleId) as StaticRuleId;if(!staticRuleIds.includes(ruleId))throw invalid();
 const targets=list(o.targets,x=>{const t=obj(x),u=url(t.url);switch(ruleId){
  case 'X-01':keys(t,['url','minHstsSeconds','requireIncludeSubdomains']);if(!u.startsWith('https://')||typeof t.requireIncludeSubdomains!=='boolean')throw invalid();return {url:u,minHstsSeconds:num(t.minHstsSeconds,1,315360000),requireIncludeSubdomains:t.requireIncludeSubdomains};
  case 'M-X1':case 'M-21':keys(t,['url']);return {url:u};
  case 'M-15':keys(t,['url','maxCommentBytes','maxCommentBasisPoints']);return {url:u,maxCommentBytes:num(t.maxCommentBytes,0,1048576),maxCommentBasisPoints:num(t.maxCommentBasisPoints,0,10000)};
  case 'M-37':keys(t,['url','prohibitKeywordLists']);if(t.prohibitKeywordLists!==true)throw invalid();return {url:u,prohibitKeywordLists:true as const};
  case 'M-48a':{keys(t,['url','expectedTypes']);const expectedTypes=distinct(list(t.expectedTypes,v=>{if(v!=='Organization'&&v!=='BreadcrumbList')throw invalid();return v},1,2)).sort() as ('Organization'|'BreadcrumbList')[];return {url:u,expectedTypes}}
 }} ,1,8).sort((a,b)=>cmp(a.url,b.url));distinct(targets.map(t=>t.url));return {ruleId,targets}
}
export function compileV3Policies(selectedIds:string[],scopeUrls:string[],policies:unknown[],staticPolicies:unknown[],allowEmptyRoots=false):CompiledV3{
 if((!allowEmptyRoots&&policies.length+staticPolicies.length<1)||staticPolicies.length>6)throw invalid();
 const old=compilePolicies(selectedIds,scopeUrls,policies,true),byRule=new Map<string,StaticPolicy>();for(const raw of staticPolicies){const p=parseStaticPolicy(raw);if(!selectedIds.includes(p.ruleId)||byRule.has(p.ruleId)||p.targets.some(t=>!scopeUrls.includes(t.url)))throw invalid();byRule.set(p.ruleId,p)}
 const roots=new Map<string,AcquisitionRoot>(old.acquisitionRoots.map(r=>[r.rootUrl,r]));for(const p of byRule.values())for(const t of p.targets)if(!roots.has(t.url))roots.set(t.url,{ordinal:0,rootUrl:t.url,allowedUrls:[t.url],maxRedirects:0});
 if((!allowEmptyRoots&&roots.size<1)||roots.size>8)throw invalid();
 const rulePolicy:V3RulePolicy[]=old.rulePolicy.map(r=>staticRuleIds.includes(r.ruleId as StaticRuleId)?{ruleId:r.ruleId,targetUrls:byRule.get(r.ruleId)?.targets.map(t=>t.url)??[],evaluatorRevision:'static-html-evidence-v1',requiredSources:[...sourceKeys[r.ruleId as StaticRuleId]],policy:byRule.get(r.ruleId)??null}:r);
 const acquisitionRoots=[...roots.values()].sort((a,b)=>cmp(a.rootUrl,b.rootUrl)).map((r,i)=>({...r,ordinal:i+1})),expectedMaxRequests=acquisitionRoots.reduce((n,r)=>n+1+r.maxRedirects,0);
 return {rulePolicy,acquisitionRoots,supportedRuleIds:rulePolicy.filter(r=>r.policy!==null).map(r=>r.ruleId),unsupportedRuleIds:rulePolicy.filter(r=>r.policy===null).map(r=>r.ruleId),expectedMaxRequests,expectedMaxDnsQueries:expectedMaxRequests*2}
}
export function validateCompiledV3(ruleRows:unknown,rootRows:unknown,expected:CompiledV3){
 const rules=list(ruleRows,v=>{const o=obj(v);keys(o,['ruleId','targetUrls','evaluatorRevision','requiredSources','policy']);const ruleId=str(o.ruleId);return {ruleId,targetUrls:list(o.targetUrls,url,0,100),evaluatorRevision:str(o.evaluatorRevision),requiredSources:list(o.requiredSources,str,0,10),policy:o.policy===null?null:staticRuleIds.includes(ruleId as StaticRuleId)?parseStaticPolicy(o.policy):parsePolicy(o.policy)}},1,184);
 const roots=list(rootRows,v=>{const o=obj(v);keys(o,['ordinal','rootUrl','allowedUrls','maxRedirects']);return {ordinal:o.ordinal,rootUrl:url(o.rootUrl),allowedUrls:list(o.allowedUrls,url,1,2),maxRedirects:o.maxRedirects}},1,8);
 if(JSON.stringify(rules)!==JSON.stringify(expected.rulePolicy)||JSON.stringify(roots)!==JSON.stringify(expected.acquisitionRoots))throw new Error('Предпросмотр v3 не совпадает с точными политиками и корнями получения')
}
