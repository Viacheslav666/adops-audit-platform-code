import type {Receipt} from './canonryGraph';
import type {GraphPage,GraphEdge,GraphRef} from './storedGraph';
import {graphRefKey} from './storedGraph';
export const ownGraphRuleIds=['N-17','F-07'] as const;
export type OwnGraphRuleId=typeof ownGraphRuleIds[number];
export const ownGraphMissing:Record<OwnGraphRuleId,string[]>={'N-17':['COMPETITOR_NAVIGATION','NAVIGATION_LABELS_EDITOR_REVIEW','TASK_MAPPING'],'F-07':['CMS_FACT_FRESHNESS','EDITOR_REVIEW','TOPIC_MAP']};
export type OwnGraphPolicy={ruleId:'N-17';ownTargetUrlSha256:string[]}|{ruleId:'F-07';pairs:{hubUrlSha256:string;childUrlSha256:string}[]};
export type OwnNavigationWitness={targetUrlSha256:string;refs:GraphRef[]};
export type ReciprocalWitness={hubUrlSha256:string;childUrlSha256:string;refs:GraphRef[]};
export type OwnGraphWitness=OwnNavigationWitness|ReciprocalWitness;
export type OwnGraphOutcome={verdict:'PARTIAL'|'NO_DATA';reasonCodes:string[];missingSources:string[];refs:GraphRef[];witnessGroups:OwnGraphWitness[];authorizesMetricPass:false};
export const isOwnGraphRule=(id:string):id is OwnGraphRuleId=>ownGraphRuleIds.some(r=>r===id);
const bad=()=>new Error('Некорректная политика или доказательство собственного сохранённого графа');
function object(value:unknown,keys:readonly string[]){if(!value||typeof value!=='object'||Array.isArray(value))throw bad();const o=value as Record<string,unknown>;if(Object.keys(o).length!==keys.length||keys.some(k=>!Object.prototype.hasOwnProperty.call(o,k)))throw bad();return o}
function sha(v:unknown){if(typeof v!=='string'||!/^[a-f0-9]{64}$/.test(v))throw bad();return v}
function arr<T>(v:unknown,parse:(x:unknown)=>T,min:number,max:number){if(!Array.isArray(v)||v.length<min||v.length>max)throw bad();return v.map(parse)}
const cmp=(a:string,b:string)=>a<b?-1:a>b?1:0;
function unique(values:string[]){if(new Set(values).size!==values.length)throw bad();return values}
export function normalizeOwnGraphPolicies(v:unknown,selected:string[]):OwnGraphPolicy[]{
 const list=arr(v,x=>{
  if(!x||typeof x!=='object'||Array.isArray(x))throw bad();const id=(x as Record<string,unknown>).ruleId;
  if(typeof id!=='string'||!isOwnGraphRule(id)||!selected.includes(id))throw bad();
  if(id==='N-17'){const o=object(x,['ruleId','ownTargetUrlSha256']);return {ruleId:id,ownTargetUrlSha256:unique(arr(o.ownTargetUrlSha256,sha,1,5)).sort(cmp)} as const}
  const o=object(x,['ruleId','pairs']);const pairs=arr(o.pairs,t=>{const a=object(t,['hubUrlSha256','childUrlSha256']);const hubUrlSha256=sha(a.hubUrlSha256),childUrlSha256=sha(a.childUrlSha256);if(hubUrlSha256===childUrlSha256)throw bad();return {hubUrlSha256,childUrlSha256}},1,20).sort((a,b)=>cmp(a.hubUrlSha256,b.hubUrlSha256)||cmp(a.childUrlSha256,b.childUrlSha256));unique(pairs.map(p=>p.hubUrlSha256+':'+p.childUrlSha256));return {ruleId:id,pairs} as const
 },0,2).sort((a,b)=>cmp(a.ruleId,b.ruleId));unique(list.map(x=>x.ruleId));return list
}
function ref(v:unknown):GraphRef{const o=object(v,['kind','ordinal']),kind=o.kind;if(kind!=='PAGE'&&kind!=='EDGE'||typeof o.ordinal!=='number'||!Number.isSafeInteger(o.ordinal)||o.ordinal<1||o.ordinal>(kind==='PAGE'?500:1000))throw bad();return {kind,ordinal:o.ordinal}}
export function parseOwnWitnessGroups(v:unknown,id:OwnGraphRuleId):OwnGraphWitness[]{
 const groups=arr<OwnGraphWitness>(v,x=>{
  if(id==='N-17'){const o=object(x,['targetUrlSha256','refs']),refs=arr(o.refs,ref,3,17);if(refs.length%2!==1||refs.some((r,i)=>r.kind!==(i%2===0?'PAGE':'EDGE')))throw bad();unique(refs.map(graphRefKey));return {targetUrlSha256:sha(o.targetUrlSha256),refs}}
  const o=object(x,['hubUrlSha256','childUrlSha256','refs']),hubUrlSha256=sha(o.hubUrlSha256),childUrlSha256=sha(o.childUrlSha256),refs=arr(o.refs,ref,4,4);if(hubUrlSha256===childUrlSha256||refs.some((r,i)=>r.kind!==(i%2===0?'PAGE':'EDGE')))throw bad();unique(refs.map(graphRefKey));return {hubUrlSha256,childUrlSha256,refs}
 },0,id==='N-17'?5:20);
 const keys=groups.map(g=>'targetUrlSha256' in g?g.targetUrlSha256:g.hubUrlSha256+':'+g.childUrlSha256);if(keys.some((k,i)=>i>0&&keys[i-1]!>=k))throw bad();return groups
}
export function ownWitnessRefs(groups:OwnGraphWitness[]):GraphRef[]{const union=new Map<string,GraphRef>();for(const g of groups)for(const r of g.refs)union.set(graphRefKey(r),r);return [...union.values()].sort((a,b)=>cmp(a.kind,b.kind)||a.ordinal-b.ordinal)}
const noData=(id:OwnGraphRuleId,reason:string):OwnGraphOutcome=>({verdict:'NO_DATA',reasonCodes:[reason],missingSources:[...ownGraphMissing[id],...(reason==='FRESH_COMPATIBLE_GRAPH_REQUIRED'?['FRESH_COMPATIBLE_IMPORT']:[])].sort(cmp),refs:[],witnessGroups:[],authorizesMetricPass:false});
type Link={from:GraphPage;to:GraphPage;edge:GraphEdge};
const pageRef=(p:GraphPage):GraphRef=>({kind:'PAGE',ordinal:p.ordinal});
const edgeRef=(e:GraphEdge):GraphRef=>({kind:'EDGE',ordinal:e.ordinal});
// Exact positive witnesses only. No fallback to incoming edges, no absence conclusion.
export function deriveOwnGraphWitnesses(id:OwnGraphRuleId,policy:OwnGraphPolicy|undefined,receipt:Receipt|null):OwnGraphOutcome{
 if(!policy)return noData(id,'GRAPH_POLICY_REQUIRED');
 if(id!==policy.ruleId)throw bad();
 if(!receipt)return noData(id,'FRESH_COMPATIBLE_GRAPH_REQUIRED');
 if(receipt.pages.length>500||receipt.edges.length>1000)throw bad();
 const nodes=new Map<string,GraphPage>(),urls=new Map<string,GraphPage>(),ambiguous=new Set<string>();
 for(const [i,p] of receipt.pages.entries()){if(p.ordinal!==i+1||nodes.has(p.nodeKeySha256))throw bad();nodes.set(p.nodeKeySha256,p);if(urls.has(p.urlSha256))ambiguous.add(p.urlSha256);else urls.set(p.urlSha256,p)}
 for(const key of ambiguous)urls.delete(key);
 const outgoing=new Map<string,Link[]>();
 for(const [i,e] of receipt.edges.entries()){
  if(e.ordinal!==i+1)throw bad();
  if(e.relation!=='ANCHOR'||!e.internal||!e.followable||e.followableOccurrences<=0||e.occurrences<e.followableOccurrences||e.targetNodeKeySha256===null||e.sourceNodeKeySha256===e.targetNodeKeySha256)continue;
  const from=nodes.get(e.sourceNodeKeySha256),to=nodes.get(e.targetNodeKeySha256);
  if(!from||!to||from.urlSha256!==e.sourceUrlSha256||to.urlSha256!==e.targetUrlSha256||from.urlSha256===to.urlSha256||urls.get(from.urlSha256)!==from||urls.get(to.urlSha256)!==to)continue;
  const l={from,to,edge:e},list=outgoing.get(from.nodeKeySha256)??[];list.push(l);outgoing.set(from.nodeKeySha256,list)
 }
 const rootMatch=urls.get(receipt.crawl.rootUrlSha256),root=rootMatch?.nodeKeySha256===receipt.crawl.rootNodeSha256?rootMatch:undefined;
 function path(target:GraphPage):Link[]{
  if(!root||root.nodeKeySha256===target.nodeKeySha256)return [];
  const visited=new Set([root.nodeKeySha256]),predecessor=new Map<string,Link>(),queue=[{node:root.nodeKeySha256,depth:0}];let examined=0;
  for(let qi=0;qi<queue.length;qi++){const v=queue[qi]!;if(v.depth>=8)continue;for(const link of outgoing.get(v.node)??[]){if(++examined>1000)return [];const next=link.to.nodeKeySha256;if(visited.has(next))continue;if(visited.size>=500)return [];visited.add(next);predecessor.set(next,link);if(next===target.nodeKeySha256){const result:Link[]=[];let key=next;while(key!==root.nodeKeySha256){const prev=predecessor.get(key);if(!prev)throw bad();result.push(prev);key=prev.from.nodeKeySha256}return result.reverse()}queue.push({node:next,depth:v.depth+1})}}
  return []
 }
 const witnessGroups:OwnGraphWitness[]=[];
 if(policy.ruleId==='N-17'){
  for(const targetUrlSha256 of policy.ownTargetUrlSha256){const target=urls.get(targetUrlSha256);if(!target)continue;const found=path(target);if(found.length)witnessGroups.push({targetUrlSha256,refs:[pageRef(found[0]!.from),...found.flatMap(l=>[edgeRef(l.edge),pageRef(l.to)])]})}
 }else for(const p of policy.pairs){const hub=urls.get(p.hubUrlSha256),child=urls.get(p.childUrlSha256);if(!hub||!child||hub===child)continue;const forward=(outgoing.get(hub.nodeKeySha256)??[]).find(l=>l.to===child),reverse=(outgoing.get(child.nodeKeySha256)??[]).find(l=>l.to===hub);if(forward&&reverse)witnessGroups.push({...p,refs:[pageRef(hub),edgeRef(forward.edge),pageRef(child),edgeRef(reverse.edge)]})}
 if(!witnessGroups.length)return noData(id,'NO_RETAINED_GRAPH_WITNESS');
 const refs=ownWitnessRefs(witnessGroups);if(refs.length>(id==='N-17'?85:80))throw bad();
 return {verdict:'PARTIAL',reasonCodes:[id==='N-17'?'RETAINED_OWN_NAVIGATION_PATH':'RETAINED_RECIPROCAL_ANCHOR_PAIR'],missingSources:[...ownGraphMissing[id]],refs,witnessGroups,authorizesMetricPass:false}
}
