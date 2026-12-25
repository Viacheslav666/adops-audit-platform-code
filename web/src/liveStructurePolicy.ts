import {canonicalScopeUrl} from './setup';
import {parsePolicy,type AcquisitionRoot} from './livePolicy';
import {parseStaticPolicy,staticRuleIds} from './liveStaticPolicy';
import {compileV4Policies,parseContentPolicy,contentRuleIds,v4RuleIds,type CompiledV4,type V4RulePolicy} from './liveContentPolicy';
export const structureRuleIds=['M-22','M-29','M-32','M-39','M-40','M-42','M-43','M-45','M-49','M-67','M-71'] as const;
export type StructureRuleId=typeof structureRuleIds[number];
export const v5RuleIds=[...v4RuleIds,...structureRuleIds] as const;
export const structureMissing:Record<StructureRuleId,string[]>={
 'M-22':['ANCHOR_VALIDATION','LINK_INVENTORY','RENDERED_DOM','TARGET_HTTP'],
 'M-29':['EDITOR_REVIEW','NAVIGATION_PATH','SECTION_INVENTORY','TARGET_HTTP'],
 'M-32':['EDITOR_REVIEW','LANGUAGE_CONTEXT','TEMPLATE_INVENTORY'],
 'M-39':['ACCESSIBLE_NAME','EDITOR_REVIEW','RENDERED_DOM','TARGET_CONTENT'],
 'M-40':['RENDERED_NAVIGATION','SCHEMA_VALIDATOR','TARGET_HTTP','TEMPLATE_INVENTORY'],
 'M-42':['EDITOR_REVIEW','IMAGE_APPLICABILITY','LANGUAGE_CONTEXT','RENDERED_DOM'],
 'M-43':['COMPUTED_STYLE','EDITOR_REVIEW','INTERACTION_STATES','RENDERED_DOM'],
 'M-45':['EDITOR_REVIEW','PLACEMENT_REGISTRY','RENDERED_DOM','TARGET_HTTP'],
 'M-49':['INDEXABILITY','LANGUAGE_CONTENT','RECIPROCAL_ALTERNATES','SITEMAP_XML','TARGET_HTTP'],
 'M-67':['AGENT_READINESS','BLOCK_APPLICABILITY','CRAWLER_ACCESS','RENDERED_DOM'],
 'M-71':['AGENT_READINESS','CDN_POLICY','ENFORCEMENT_EVIDENCE','PATH_POLICY']
};
export type StructureTarget={url:string}|{url:string;expectedRelativeHrefTargets:Record<string,string>}|{url:string;expectedSectionUrlHashes:string[]}|{url:string;maxPathTokenOccurrences:number;maxPathChars:number;excludedTokenHashes:string[]}|{url:string;genericAnchorTextHashes:string[]}|{url:string;expectedItems:{position:number;itemSha256:string;nameSha256:string}[]}|{url:string;maxTokenOccurrences:number;maxCommaPhrases:number;excludedImageSrcHashes:string[]}|{url:string;registeredExternalTargets:Record<string,string[]>}|{url:string;expectedAlternates:Record<string,string>}|{url:string;requireIndexableDeclaration:boolean;requireSnippetAllowed:boolean;minSnippetChars:number;prohibitDataNosnippet:boolean}|{url:string;expectedSignals:Record<string,Record<string,string>>};
export type StructurePolicy={ruleId:StructureRuleId;targets:StructureTarget[]};
export type StructureRulePolicy={ruleId:string;targetUrls:string[];evaluatorRevision:'static-structure-evidence-v1';requiredSources:string[];policy:StructurePolicy|null};
export type V5RulePolicy=V4RulePolicy|StructureRulePolicy;
export type CompiledV5=Omit<CompiledV4,'rulePolicy'>&{rulePolicy:V5RulePolicy[]};
const invalid=()=>new Error('Некорректная статическая политика структуры HTTP v5');
function obj(v:unknown){if(!v||typeof v!=='object'||Array.isArray(v))throw invalid();return v as Record<string,unknown>}
function exact(o:Record<string,unknown>,keys:string[]){if(Object.keys(o).length!==keys.length||keys.some(k=>!Object.prototype.hasOwnProperty.call(o,k)))throw invalid()}
function str(v:unknown){if(typeof v!=='string'||!v||v.length>8192)throw invalid();return v}
function url(v:unknown){const s=str(v);if(canonicalScopeUrl(s).url!==s)throw invalid();return s}
export function structureUrl(v:unknown){const s=url(v),u=new URL(s);if(s.length>4096||!/^https?:\/\/[a-z0-9](?:[a-z0-9-]*[a-z0-9])?(?:\.[a-z0-9](?:[a-z0-9-]*[a-z0-9])?)+\//.test(s)||!/^[\x21-\x7e]+$/.test(s)||/[%?#&\\<>{}|^"`\[\]]/.test(s)||u.port||u.pathname.includes('//')||u.origin+u.pathname!==s)throw invalid();return s}
function sha(v:unknown){const s=str(v);if(!/^[a-f0-9]{64}$/.test(s))throw invalid();return s}
function one<T extends string>(v:unknown,keys:readonly T[]):T{const s=str(v);if(!keys.includes(s as T))throw invalid();return s as T}
function list<T>(v:unknown,f:(x:unknown)=>T,min:number,max:number){if(!Array.isArray(v)||v.length<min||v.length>max)throw invalid();return v.map(f)}
function distinct(v:string[]){if(new Set(v).size!==v.length)throw invalid();return v}
function integer(v:unknown,min:number,max:number){if(typeof v!=='number'||!Number.isSafeInteger(v)||v<min||v>max)throw invalid();return v}
function bool(v:unknown){if(typeof v!=='boolean')throw invalid();return v}
function mapped<T>(v:unknown,max:number,key:(v:string)=>string,value:(x:unknown)=>T):Record<string,T>{const o=obj(v),names=Object.keys(o).sort();if(!names.length||names.length>max)throw invalid();return Object.fromEntries(names.map(k=>[key(k),value(o[k])]))}
const language=(v:string)=>{if(!/^(?:[a-z]{2,3}(?:-[A-Z]{2})?|x-default)$/.test(v))throw invalid();return v};
const agent=(v:string)=>{if(!/^(?:\*|[a-z][a-z0-9_-]{0,127})$/.test(v))throw invalid();return v};
const hashes=(v:unknown,min=0)=>distinct(list(v,sha,min,100)).sort();
const cmp=(a:string,b:string)=>a<b?-1:a>b?1:0;
export function parseStructurePolicy(v:unknown):StructurePolicy{
 const o=obj(v);exact(o,['ruleId','targets']);const ruleId=one(o.ruleId,structureRuleIds);
 const targets=list(o.targets,x=>{const t=obj(x),u=structureUrl(t.url);switch(ruleId){
 case 'M-22':exact(t,['url','expectedRelativeHrefTargets']);return {url:u,expectedRelativeHrefTargets:mapped(t.expectedRelativeHrefTargets,100,sha,sha)};
 case 'M-29':exact(t,['url','expectedSectionUrlHashes']);return {url:u,expectedSectionUrlHashes:hashes(t.expectedSectionUrlHashes,1)};
 case 'M-32':exact(t,['url','maxPathTokenOccurrences','maxPathChars','excludedTokenHashes']);return {url:u,maxPathTokenOccurrences:integer(t.maxPathTokenOccurrences,1,100),maxPathChars:integer(t.maxPathChars,1,8192),excludedTokenHashes:hashes(t.excludedTokenHashes)};
 case 'M-39':exact(t,['url','genericAnchorTextHashes']);return {url:u,genericAnchorTextHashes:hashes(t.genericAnchorTextHashes)};
 case 'M-40':exact(t,['url','expectedItems']);return {url:u,expectedItems:list(t.expectedItems,v=>{const item=obj(v);exact(item,['position','itemSha256','nameSha256']);return {position:integer(item.position,1,20),itemSha256:sha(item.itemSha256),nameSha256:sha(item.nameSha256)}},1,20).map((item,i)=>{if(item.position!==i+1)throw invalid();return item})};
 case 'M-42':exact(t,['url','maxTokenOccurrences','maxCommaPhrases','excludedImageSrcHashes']);return {url:u,maxTokenOccurrences:integer(t.maxTokenOccurrences,1,100),maxCommaPhrases:integer(t.maxCommaPhrases,1,100),excludedImageSrcHashes:hashes(t.excludedImageSrcHashes)};
 case 'M-43':exact(t,['url']);return {url:u};
 case 'M-45':exact(t,['url','registeredExternalTargets']);return {url:u,registeredExternalTargets:mapped(t.registeredExternalTargets,100,sha,x=>distinct(list(x,k=>one(k,['sponsored','nofollow','ugc']),1,3)).sort())};
 case 'M-49':exact(t,['url','expectedAlternates']);return {url:u,expectedAlternates:mapped(t.expectedAlternates,100,language,sha)};
 case 'M-67':exact(t,['url','requireIndexableDeclaration','requireSnippetAllowed','minSnippetChars','prohibitDataNosnippet']);return {url:u,requireIndexableDeclaration:bool(t.requireIndexableDeclaration),requireSnippetAllowed:bool(t.requireSnippetAllowed),minSnippetChars:integer(t.minSnippetChars,0,1000000),prohibitDataNosnippet:bool(t.prohibitDataNosnippet)};
 case 'M-71':exact(t,['url','expectedSignals']);if(new URL(u).pathname!=='/robots.txt')throw invalid();return {url:u,expectedSignals:mapped(t.expectedSignals,20,agent,x=>mapped(x,3,k=>one(k,['search','ai-input','ai-train']),v=>one(v,['YES','NO'])))};
 }},1,8).sort((a,b)=>cmp(a.url,b.url));distinct(targets.map(t=>t.url));return {ruleId,targets}
}
export function compileV5Policies(selectedIds:string[],scopeUrls:string[],policies:unknown[],staticPolicies:unknown[],contentPolicies:unknown[],structurePolicies:unknown[]):CompiledV5{
 if(policies.length+staticPolicies.length+contentPolicies.length+structurePolicies.length<1||structurePolicies.length>11)throw invalid();
 const old=compileV4Policies(selectedIds,scopeUrls,policies,staticPolicies,contentPolicies,true),byRule=new Map<string,StructurePolicy>();
 for(const raw of structurePolicies){const p=parseStructurePolicy(raw);if(!selectedIds.includes(p.ruleId)||byRule.has(p.ruleId)||p.targets.some(t=>!scopeUrls.includes(t.url)))throw invalid();byRule.set(p.ruleId,p)}
 const roots=new Map<string,AcquisitionRoot>(old.acquisitionRoots.map(r=>[r.rootUrl,r]));for(const p of byRule.values())for(const t of p.targets)if(!roots.has(t.url))roots.set(t.url,{ordinal:0,rootUrl:t.url,allowedUrls:[t.url],maxRedirects:0});
 if(roots.size<1||roots.size>8)throw invalid();
 const rulePolicy:V5RulePolicy[]=old.rulePolicy.map(r=>structureRuleIds.includes(r.ruleId as StructureRuleId)?{ruleId:r.ruleId,targetUrls:byRule.get(r.ruleId)?.targets.map(t=>t.url)??[],evaluatorRevision:'static-structure-evidence-v1',requiredSources:[...structureMissing[r.ruleId as StructureRuleId],'HTTP'].sort(),policy:byRule.get(r.ruleId)??null}:r);
 const acquisitionRoots=[...roots.values()].sort((a,b)=>cmp(a.rootUrl,b.rootUrl)).map((r,i)=>({...r,ordinal:i+1})),expectedMaxRequests=acquisitionRoots.reduce((n,r)=>n+1+r.maxRedirects,0);
 return {rulePolicy,acquisitionRoots,supportedRuleIds:rulePolicy.filter(r=>r.policy!==null).map(r=>r.ruleId),unsupportedRuleIds:rulePolicy.filter(r=>r.policy===null).map(r=>r.ruleId),expectedMaxRequests,expectedMaxDnsQueries:expectedMaxRequests*2}
}
export function validateCompiledV5(ruleRows:unknown,rootRows:unknown,expected:CompiledV5){
 const rules=list(ruleRows,v=>{const o=obj(v);exact(o,['ruleId','targetUrls','evaluatorRevision','requiredSources','policy']);const ruleId=str(o.ruleId);return {ruleId,targetUrls:list(o.targetUrls,url,0,100),evaluatorRevision:str(o.evaluatorRevision),requiredSources:list(o.requiredSources,str,0,20),policy:o.policy===null?null:structureRuleIds.includes(ruleId as StructureRuleId)?parseStructurePolicy(o.policy):contentRuleIds.includes(ruleId as typeof contentRuleIds[number])?parseContentPolicy(o.policy):staticRuleIds.includes(ruleId as typeof staticRuleIds[number])?parseStaticPolicy(o.policy):parsePolicy(o.policy)}},1,184);
 const roots=list(rootRows,v=>{const o=obj(v);exact(o,['ordinal','rootUrl','allowedUrls','maxRedirects']);return {ordinal:o.ordinal,rootUrl:url(o.rootUrl),allowedUrls:list(o.allowedUrls,url,1,2),maxRedirects:o.maxRedirects}},1,8);
 if(JSON.stringify(rules)!==JSON.stringify(expected.rulePolicy)||JSON.stringify(roots)!==JSON.stringify(expected.acquisitionRoots))throw new Error('Предпросмотр v5 не совпадает с точными политиками и корнями получения')
}
