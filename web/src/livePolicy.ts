import {canonicalScopeUrl} from './setup';

export const v2RuleIds=['M-01','M-02','M-03','M-04','M-08','M-10','M-26','M-27','M-28'] as const;
export type V2RuleId=typeof v2RuleIds[number];
export type Pair={from:string;to:string};
export type RobotsPath={robotsUrl:string;targetUrl:string;agent:string;shouldAllow:boolean;fileRequired:boolean};
export type SitemapInput={rootUrls:string[];documentUrls:string[];pageUrls:string[];requiredPageUrls:string[]};
export type MetaPage={url:string;agents:string[]};
export type PolicyInput=
 {ruleId:'M-01';canonicalUrl:string;mirrorUrls:string[]}|
 {ruleId:'M-02'|'M-03'|'M-04';pairs:Pair[]}|
 {ruleId:'M-08';missingUrl:string;confirmKnownMissing:true}|
 {ruleId:'M-10';tlsUrl:string}|
 {ruleId:'M-26';robotsPaths:RobotsPath[]}|
 {ruleId:'M-27';sitemap:SitemapInput}|
 {ruleId:'M-28';metaPages:MetaPage[]};
export type RulePolicy={ruleId:string;targetUrls:string[];evaluatorRevision:'acquired-audit-v1'|'UNIMPLEMENTED';requiredSources:string[];policy:PolicyInput|null};
export type AcquisitionRoot={ordinal:number;rootUrl:string;allowedUrls:string[];maxRedirects:0|3};
export type CompiledPolicy={rulePolicy:RulePolicy[];acquisitionRoots:AcquisitionRoot[];supportedRuleIds:string[];unsupportedRuleIds:string[];expectedMaxRequests:number;expectedMaxDnsQueries:number};
const bad=(msg='Некорректная политика HTTP-аудита')=>new Error(msg);
const sources:Record<string,string[]>={'M-01':['HTTP'],'M-02':['CANONRY','HTTP'],'M-03':['CANONICAL_HTML','HTTP','SITEMAP'],'M-04':['HTTP'],'M-08':['HTTP'],'M-10':['HTTP','TLS_CERTIFICATE'],'M-26':['CRAWLSEO','GSC_INSPECTIONS','HTTP'],'M-27':['CRAWLSEO','GSC_INSPECTIONS','GSC_SITEMAPS','HTTP'],'M-28':['CANONRY','HTTP','RENDERED_HTML']};
const policyKeys=['ruleId','canonicalUrl','mirrorUrls','pairs','missingUrl','confirmKnownMissing','tlsUrl','robotsPaths','sitemap','metaPages'];
function object(v:unknown){if(!v||typeof v!=='object'||Array.isArray(v))throw bad();return v as Record<string,unknown>}
function str(v:unknown){if(typeof v!=='string'||!v)throw bad();return v}
function arr<T>(v:unknown,parse:(x:unknown)=>T,min:number,max:number){if(!Array.isArray(v)||v.length<min||v.length>max)throw bad();return v.map(parse)}
function uniq(a:string[]){if(new Set(a).size!==a.length)throw bad('Повторяющийся URL или элемент политики');return a}
function strings(v:unknown,min:number,max:number){return uniq(arr(v,str,min,max)).sort()}
function exact(o:Record<string,unknown>,keys:string[]){if(Object.keys(o).length!==keys.length||keys.some(k=>!Object.prototype.hasOwnProperty.call(o,k)))throw bad()}
function variant(o:Record<string,unknown>,keys:string[]){if(Object.keys(o).some(k=>!policyKeys.includes(k))||keys.some(k=>o[k]===undefined||o[k]===null)||policyKeys.some(k=>k!=='ruleId'&&!keys.includes(k)&&o[k]!==undefined&&o[k]!==null))throw bad()}
const cmp=(a:string,b:string)=>a<b?-1:a>b?1:0;
const by=(a:string[],b:string[])=>{for(let i=0;i<a.length;i++){const c=cmp(a[i]!,b[i]!);if(c)return c}return 0}
const ordered=(a:string[],b:string[])=>JSON.stringify(a)===JSON.stringify(b);
function agent(v:unknown){const a=str(v);if(a.length>64||!/^[A-Za-z_-][A-Za-z0-9_-]*$/.test(a))throw bad('Укажите явный ASCII user-agent (без звёздочки)');return a}
function url(v:unknown){const s=str(v);if(canonicalScopeUrl(s).url!==s)throw bad('Требуется точный канонический URL из области');return s}
// Accepts compact request variants and the server's normalized record (unused fields must be null).
export function parsePolicy(v:unknown):PolicyInput{
 const o=object(v),id=str(o.ruleId) as V2RuleId;
 switch(id){
 case 'M-01':variant(o,['canonicalUrl','mirrorUrls']);return {ruleId:id,canonicalUrl:url(o.canonicalUrl),mirrorUrls:strings(o.mirrorUrls,3,3).map(url)};
 case 'M-02':case 'M-03':case 'M-04':{
  variant(o,['pairs']);const pairs=arr(o.pairs,x=>{const a=object(x);exact(a,['from','to']);return {from:url(a.from),to:url(a.to)}},id==='M-04'?0:1,8).sort((a,b)=>by([a.from,a.to],[b.from,b.to]));uniq(pairs.map(x=>JSON.stringify(x)));return {ruleId:id,pairs}
 }
 case 'M-08':variant(o,['missingUrl','confirmKnownMissing']);if(o.confirmKnownMissing!==true)throw bad('Подтвердите заведомо отсутствующий URL');return {ruleId:id,missingUrl:url(o.missingUrl),confirmKnownMissing:true};
 case 'M-10':variant(o,['tlsUrl']);return {ruleId:id,tlsUrl:url(o.tlsUrl)};
 case 'M-26':{
  variant(o,['robotsPaths']);const robotsPaths=arr(o.robotsPaths,x=>{const r=object(x);exact(r,['robotsUrl','targetUrl','agent','shouldAllow','fileRequired']);if(typeof r.shouldAllow!=='boolean'||typeof r.fileRequired!=='boolean')throw bad();return {robotsUrl:url(r.robotsUrl),targetUrl:url(r.targetUrl),agent:agent(r.agent),shouldAllow:r.shouldAllow,fileRequired:r.fileRequired}},1,100).sort((a,b)=>by([a.robotsUrl,a.targetUrl,a.agent],[b.robotsUrl,b.targetUrl,b.agent]));uniq(robotsPaths.map(r=>JSON.stringify([r.robotsUrl,r.targetUrl,r.agent.toLowerCase()])));return {ruleId:id,robotsPaths}
 }
 case 'M-27':{
  variant(o,['sitemap']);const s=object(o.sitemap);exact(s,['rootUrls','documentUrls','pageUrls','requiredPageUrls']);
  return {ruleId:id,sitemap:{rootUrls:strings(s.rootUrls,1,8).map(url),documentUrls:strings(s.documentUrls,1,8).map(url),pageUrls:strings(s.pageUrls,1,8).map(url),requiredPageUrls:strings(s.requiredPageUrls,0,8).map(url)}}
 }
 case 'M-28':{
  variant(o,['metaPages']);const metaPages=arr(o.metaPages,x=>{const m=object(x);exact(m,['url','agents']);const agents=strings(m.agents,1,16).map(agent);uniq(agents.map(a=>a.toLowerCase()));return {url:url(m.url),agents}},1,8).sort((a,b)=>cmp(a.url,b.url));uniq(metaPages.map(m=>m.url));return {ruleId:id,metaPages}
 }
 default:throw bad('Неизвестная политика правила');
 }
}
export function compilePolicies(selectedIds:string[],scopeUrls:string[],input:unknown[],allowEmptyRoots=false):CompiledPolicy{
 if(selectedIds.length<1||selectedIds.length>184||scopeUrls.length<1||scopeUrls.length>100||(!allowEmptyRoots&&input.length<1)||input.length>v2RuleIds.length)throw bad('Выберите хотя бы одну явную политику с URL для получения');
 uniq(selectedIds);uniq(scopeUrls);scopeUrls.forEach(url);
 const scoped=new Set(scopeUrls),selected=new Set(selectedIds),policies=new Map<string,PolicyInput>();
 for(const raw of input){const p=parsePolicy(raw);if(!selected.has(p.ruleId)||policies.has(p.ruleId))throw bad('Политика не выбрана в черновике или повторена');policies.set(p.ruleId,p)}
 const roots=new Map<string,{destination:string|null;knownMissing:boolean}>();
 function root(source:string,destination:string|null=null,knownMissing=false){const value=roots.get(source)??{destination:null,knownMissing:false};if(destination){if(value.destination&&value.destination!==destination)throw bad('Противоречащие ожидаемые перенаправления');value.destination=destination}value.knownMissing||=knownMissing;roots.set(source,value)}
 const rulePolicy:RulePolicy[]=selectedIds.slice().sort().map(id=>{
  const policy=policies.get(id)??null,targets=new Set<string>(),requiredSources=sources[id]??[];
  const row:RulePolicy={ruleId:id,targetUrls:[],evaluatorRevision:v2RuleIds.includes(id as V2RuleId)?'acquired-audit-v1':'UNIMPLEMENTED',requiredSources:[...requiredSources],policy};
  if(!policy)return row;
  const target=(x:string)=>{if(!scoped.has(x))throw bad('URL вне разрешённой области');targets.add(x);return x};
  switch(policy.ruleId){
   case 'M-01':{
    const canonical=target(policy.canonicalUrl),u=new URL(canonical),host=u.hostname,alt=host.startsWith('www.')?host.slice(4):'www.'+host;
    if(u.protocol!=='https:')throw bad('M-01: канонический URL должен быть HTTPS');
    const expected=[...new Set([host,alt].flatMap(h=>['http','https'].map(s=>s+'://'+h+u.pathname)))].filter(x=>x!==canonical).sort();
    if(!ordered(expected,policy.mirrorUrls))throw bad('M-01: четыре схемы/домена с www и без www, одинаковый путь обязательны');
    root(canonical);for(const m of policy.mirrorUrls)root(target(m),canonical);break
   }
   case 'M-02':case 'M-03':case 'M-04':
    for(const pair of policy.pairs){const from=target(pair.from),to=target(pair.to),a=new URL(from),b=new URL(to),same=a.origin===b.origin;
     const valid=policy.ruleId==='M-02'?a.protocol==='http:'&&b.protocol==='https:'&&a.hostname===b.hostname&&a.pathname===b.pathname:policy.ruleId==='M-03'?same&&a.pathname!=='/'&&b.pathname!=='/'&&(a.pathname===b.pathname+'/'||b.pathname===a.pathname+'/'):same&&a.pathname.endsWith('/index.php')&&a.pathname.slice(0,-'index.php'.length)===b.pathname;
     if(!valid)throw bad('Пара URL не соответствует политике '+id);root(from,to)}
    if(policy.ruleId==='M-04'&&policy.pairs.length===0)row.requiredSources=[];break;
   case 'M-08':root(target(policy.missingUrl),null,true);break;
   case 'M-10':{const u=target(policy.tlsUrl),a=new URL(u);if(a.protocol!=='https:'||a.pathname!=='/')throw bad('M-10: требуется точный HTTPS-корень /');root(u);break}
   case 'M-26':for(const r of policy.robotsPaths){const robots=target(r.robotsUrl),t=target(r.targetUrl),a=new URL(robots),b=new URL(t);if(a.pathname!=='/robots.txt'||a.origin!==b.origin)throw bad('M-26: /robots.txt и проверяемый URL должны иметь один origin');root(robots)}break;
   case 'M-27':{const s=policy.sitemap;if(s.rootUrls.some(x=>!s.documentUrls.includes(x))||s.requiredPageUrls.some(x=>!s.pageUrls.includes(x))||s.documentUrls.some(x=>s.pageUrls.includes(x)))throw bad('M-27: корни должны входить в документы, обязательные страницы — в страницы; документы и страницы не пересекаются');for(const u of [...s.documentUrls,...s.pageUrls])root(target(u));break}
   case 'M-28':for(const m of policy.metaPages)root(target(m.url));break;
  }
  row.targetUrls=[...targets].sort();return row
 });
 if((!allowEmptyRoots&&roots.size<1)||roots.size>8)throw bad('Требуется от 1 до 8 различных корневых URL получения');
 const acquisitionRoots:AcquisitionRoot[]=[...roots.entries()].sort((a,b)=>cmp(a[0],b[0])).map(([rootUrl,r],i)=>{if(r.knownMissing&&(r.destination||[...roots.values()].some(other=>other.destination===rootUrl)))throw bad('Заведомо отсутствующий URL не может быть источником или целью перенаправления');return {ordinal:i+1,rootUrl,allowedUrls:r.destination?[rootUrl,r.destination].sort():[rootUrl],maxRedirects:r.destination?3:0}});
 const expectedMaxRequests=acquisitionRoots.reduce((n,r)=>n+1+r.maxRedirects,0);
 return {rulePolicy,acquisitionRoots,supportedRuleIds:rulePolicy.filter(r=>r.policy!==null).map(r=>r.ruleId),unsupportedRuleIds:rulePolicy.filter(r=>r.policy===null).map(r=>r.ruleId),expectedMaxRequests,expectedMaxDnsQueries:expectedMaxRequests*2}
}
export function validateCompiledPolicy(ruleRows:unknown,rootRows:unknown,expected:CompiledPolicy){
 const rules=arr(ruleRows,v=>{const o=object(v);exact(o,['ruleId','targetUrls','evaluatorRevision','requiredSources','policy']);return {ruleId:str(o.ruleId),targetUrls:arr(o.targetUrls,url,0,100),evaluatorRevision:str(o.evaluatorRevision),requiredSources:arr(o.requiredSources,str,0,10),policy:o.policy===null?null:parsePolicy(o.policy)}},1,184);
 const roots=arr(rootRows,v=>{const o=object(v);exact(o,['ordinal','rootUrl','allowedUrls','maxRedirects']);return {ordinal:o.ordinal,rootUrl:url(o.rootUrl),allowedUrls:arr(o.allowedUrls,url,1,2),maxRedirects:o.maxRedirects}},1,8);
 if(JSON.stringify(rules)!==JSON.stringify(expected.rulePolicy)||JSON.stringify(roots)!==JSON.stringify(expected.acquisitionRoots))throw bad('Серверный предпросмотр не совпадает с выбранными точными политиками и корнями получения');
}
