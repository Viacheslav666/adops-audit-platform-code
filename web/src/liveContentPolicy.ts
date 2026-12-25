
import {canonicalScopeUrl} from './setup';
import {parsePolicy,type AcquisitionRoot} from './livePolicy';
import {compileV3Policies,parseStaticPolicy,staticRuleIds,v3RuleIds,type CompiledV3,type V3RulePolicy} from './liveStaticPolicy';
export const contentRuleIds=['M-30','M-36','M-44','M-48b','M-54','M-55','M-72','M-73','X-02'] as const;
export type ContentRuleId=typeof contentRuleIds[number];
export const v4RuleIds=[...v3RuleIds,...contentRuleIds] as const;
export const schemaProperties={Article:'HEADLINE',Event:'START_DATE',Product:'OFFER_PRICE',FAQPage:'MAIN_ENTITY',Review:'ITEM_REVIEWED'} as const;
export type SchemaType=keyof typeof schemaProperties;
export const entityTypes=['Organization','LocalBusiness','Service'] as const;
export type EntityType=typeof entityTypes[number];
export const entityFields=['NAME','URL','TELEPHONE','EMAIL'] as const;
export type EntityField=typeof entityFields[number];
export type ContentTarget={url:string}|{url:string;expectedRawInternalHrefHashes:string[]}|{url:string;expectedType:SchemaType;requiredProperties:string[]}|{url:string;approvedCanonicalHashes:string[]}|{url:string;type:EntityType;idSha256:string;expectedHashes:Partial<Record<EntityField,string>>}|{url:string;llmsRequired:boolean}|{url:string;allowedOrigins:string[]};
export type ContentPolicy={ruleId:ContentRuleId;targets:ContentTarget[]};
export type ContentRulePolicy={ruleId:string;targetUrls:string[];evaluatorRevision:'static-content-evidence-v1';requiredSources:string[];policy:ContentPolicy|null};
export type V4RulePolicy=V3RulePolicy|ContentRulePolicy;
export type CompiledV4=Omit<CompiledV3,'rulePolicy'>&{rulePolicy:V4RulePolicy[]};
const invalid=()=>new Error('Некорректная статическая политика контента HTTP v4');
const contentSources:Record<ContentRuleId,string[]>={
 'M-30':['HTTP','LINK_INVENTORY','SITEMAP_XML'], 'M-36':['EDITOR_REVIEW','HTTP','RENDERED_DOM'], 'M-44':['EDITOR_REVIEW','HTTP','RENDERED_DOM'], 'M-48b':['HTTP','RICH_RESULTS','SCHEMA_VALIDATOR','TEMPLATE_INVENTORY','VISIBLE_CONTENT'], 'M-54':['CONTACT_REGISTRY','HTTP','RENDERED_DOM'], 'M-55':['CONTACT_REGISTRY','HTTP','RENDERED_DOM'], 'M-72':['COMPANY_REGISTRY','HTTP','RENDERED_DOM','VISIBLE_CONTENT'], 'M-73':['HTTP','LLMS_SEMANTIC_REVIEW'], 'X-02':['HTTP','RENDERED_DOM','RESOURCE_HAR']
};
function obj(v:unknown){if(!v||typeof v!=='object'||Array.isArray(v))throw invalid();return v as Record<string,unknown>}
function exact(o:Record<string,unknown>,keys:string[]){if(Object.keys(o).length!==keys.length||keys.some(k=>!Object.prototype.hasOwnProperty.call(o,k)))throw invalid()}
function str(v:unknown){if(typeof v!=='string'||!v)throw invalid();return v}
function url(v:unknown){const s=str(v);if(canonicalScopeUrl(s).url!==s)throw invalid();return s}
function origin(v:unknown){const s=url(v);if(new URL(s).origin+'/'!==s||new URL(s).port)throw invalid();return s}
function sha(v:unknown){const s=str(v);if(!/^[a-f0-9]{64}$/.test(s))throw invalid();return s}
function one<T extends string>(v:unknown,keys:readonly T[]):T{const s=str(v);if(!keys.includes(s as T))throw invalid();return s as T}
function list<T>(v:unknown,f:(x:unknown)=>T,min:number,max:number){if(!Array.isArray(v)||v.length<min||v.length>max)throw invalid();return v.map(f)}
function distinct(v:string[]){if(new Set(v).size!==v.length)throw invalid();return v}
const cmp=(a:string,b:string)=>a<b?-1:a>b?1:0;
const sortedHashes=(v:unknown)=>distinct(list(v,sha,1,100)).sort();
export function parseContentPolicy(v:unknown):ContentPolicy{
 const o=obj(v);exact(o,['ruleId','targets']);const ruleId=one(o.ruleId,contentRuleIds);
 const targets=list(o.targets,x=>{const t=obj(x),u=url(t.url);if(new URL(u).port||new URL(u).pathname.includes('%')||new URL(u).pathname.includes('//'))throw invalid();switch(ruleId){
  case 'M-30':exact(t,['url','expectedRawInternalHrefHashes']);return {url:u,expectedRawInternalHrefHashes:sortedHashes(t.expectedRawInternalHrefHashes)};
  case 'M-36':case 'M-44':exact(t,['url']);return {url:u};
  case 'M-48b':{exact(t,['url','expectedType','requiredProperties']);const expectedType=one(t.expectedType,Object.keys(schemaProperties) as SchemaType[]),requiredProperties=distinct(list(t.requiredProperties,x=>one(x,[schemaProperties[expectedType]]),1,1));return {url:u,expectedType,requiredProperties}}
  case 'M-54':case 'M-55':exact(t,['url','approvedCanonicalHashes']);return {url:u,approvedCanonicalHashes:sortedHashes(t.approvedCanonicalHashes)};
  case 'M-72':{exact(t,['url','type','idSha256','expectedHashes']);const h=obj(t.expectedHashes),fields=Object.keys(h).sort();if(!fields.length||fields.length>4||fields.some(k=>!entityFields.includes(k as EntityField)))throw invalid();const expectedHashes=Object.fromEntries(fields.map(k=>[k,sha(h[k])]));return {url:u,type:one(t.type,entityTypes),idSha256:sha(t.idSha256),expectedHashes}}
  case 'M-73':exact(t,['url','llmsRequired']);if(new URL(u).pathname!=='/llms.txt'||typeof t.llmsRequired!=='boolean')throw invalid();return {url:u,llmsRequired:t.llmsRequired};
  case 'X-02':exact(t,['url','allowedOrigins']);return {url:u,allowedOrigins:distinct(list(t.allowedOrigins,origin,0,100)).sort()};
 }} ,1,8).sort((a,b)=>cmp(a.url,b.url));distinct(targets.map(t=>t.url));return {ruleId,targets}
}
export function compileV4Policies(selectedIds:string[],scopeUrls:string[],policies:unknown[],staticPolicies:unknown[],contentPolicies:unknown[],allowEmptyRoots=false):CompiledV4{
 if((!allowEmptyRoots&&policies.length+staticPolicies.length+contentPolicies.length<1)||contentPolicies.length>9)throw invalid();
 const old=compileV3Policies(selectedIds,scopeUrls,policies,staticPolicies,true),byRule=new Map<string,ContentPolicy>();
 for(const raw of contentPolicies){const p=parseContentPolicy(raw);if(!selectedIds.includes(p.ruleId)||byRule.has(p.ruleId)||p.targets.some(t=>!scopeUrls.includes(t.url)))throw invalid();byRule.set(p.ruleId,p)}
 const roots=new Map<string,AcquisitionRoot>(old.acquisitionRoots.map(r=>[r.rootUrl,r]));for(const p of byRule.values())for(const t of p.targets)if(!roots.has(t.url))roots.set(t.url,{ordinal:0,rootUrl:t.url,allowedUrls:[t.url],maxRedirects:0});
 if((!allowEmptyRoots&&roots.size<1)||roots.size>8)throw invalid();
 const rulePolicy:V4RulePolicy[]=old.rulePolicy.map(r=>contentRuleIds.includes(r.ruleId as ContentRuleId)?{ruleId:r.ruleId,targetUrls:byRule.get(r.ruleId)?.targets.map(t=>t.url)??[],evaluatorRevision:'static-content-evidence-v1',requiredSources:[...contentSources[r.ruleId as ContentRuleId]],policy:byRule.get(r.ruleId)??null}:r);
 const acquisitionRoots=[...roots.values()].sort((a,b)=>cmp(a.rootUrl,b.rootUrl)).map((r,i)=>({...r,ordinal:i+1})),expectedMaxRequests=acquisitionRoots.reduce((n,r)=>n+1+r.maxRedirects,0);
 return {rulePolicy,acquisitionRoots,supportedRuleIds:rulePolicy.filter(r=>r.policy!==null).map(r=>r.ruleId),unsupportedRuleIds:rulePolicy.filter(r=>r.policy===null).map(r=>r.ruleId),expectedMaxRequests,expectedMaxDnsQueries:expectedMaxRequests*2}
}
export function validateCompiledV4(ruleRows:unknown,rootRows:unknown,expected:CompiledV4){
 const rules=list(ruleRows,v=>{const o=obj(v);exact(o,['ruleId','targetUrls','evaluatorRevision','requiredSources','policy']);const ruleId=str(o.ruleId);return {ruleId,targetUrls:list(o.targetUrls,url,0,100),evaluatorRevision:str(o.evaluatorRevision),requiredSources:list(o.requiredSources,str,0,20),policy:o.policy===null?null:contentRuleIds.includes(ruleId as ContentRuleId)?parseContentPolicy(o.policy):staticRuleIds.includes(ruleId as typeof staticRuleIds[number])?parseStaticPolicy(o.policy):parsePolicy(o.policy)}},1,184);
 const roots=list(rootRows,v=>{const o=obj(v);exact(o,['ordinal','rootUrl','allowedUrls','maxRedirects']);return {ordinal:o.ordinal,rootUrl:url(o.rootUrl),allowedUrls:list(o.allowedUrls,url,1,2),maxRedirects:o.maxRedirects}},1,8);
 if(JSON.stringify(rules)!==JSON.stringify(expected.rulePolicy)||JSON.stringify(roots)!==JSON.stringify(expected.acquisitionRoots))throw new Error('Предпросмотр v4 не совпадает с точными политиками и корнями получения')
}
