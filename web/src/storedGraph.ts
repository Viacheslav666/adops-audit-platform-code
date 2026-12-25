import {parsePage,parseEdge,type Receipt} from './canonryGraph';
export const graphRuleIds=['M-31','M-38','M-46'] as const;
export type GraphRuleId=typeof graphRuleIds[number];
export const graphMissing:Record<GraphRuleId,string[]>={'M-31':['EDITOR_REVIEW','LANGUAGE_CONTEXT','TEMPLATE_INVENTORY'],'M-38':['FULL_LINK_INVENTORY','GSC','SITEMAP_XML','TEMPLATE_CLASSIFICATION'],'M-46':['PAGINATION_INTENT','RENDERED_DOM','TARGET_HTTP_CURRENT']};
export type GraphPolicy={ruleId:'M-31';targets:{urlSha256:string;expectedParentPathSha256:string}[]}|{ruleId:'M-38';importantTargetUrlSha256:string[]}|{ruleId:'M-46';pairs:{fromUrlSha256:string;toUrlSha256:string}[]};
export type GraphPage=ReturnType<typeof parsePage>;
export type GraphEdge=ReturnType<typeof parseEdge>;
export type GraphRow=GraphPage|GraphEdge;
export type GraphRef={kind:'PAGE'|'EDGE';ordinal:number};
export type GraphWitness={reason:string;targetUrlSha256:string;expectedParentPathSha256?:string;fromUrlSha256?:string;refs:GraphRef[]};
export type GraphOutcome={verdict:'PARTIAL'|'NO_DATA';reasonCodes:string[];missingSources:string[];refs:GraphRef[];witnesses:GraphWitness[]};
export const isGraphRule=(id:string):id is GraphRuleId=>graphRuleIds.some(r=>r===id);
const bad=()=>new Error('Некорректная политика или доказательство сохранённого графа');
function object(value:unknown,keys:string[]){if(!value||typeof value!=='object'||Array.isArray(value))throw bad();const o=value as Record<string,unknown>;if(Object.keys(o).length!==keys.length||keys.some(k=>!Object.prototype.hasOwnProperty.call(o,k)))throw bad();return o}
function sha(v:unknown){if(typeof v!=='string'||!/^[a-f0-9]{64}$/.test(v))throw bad();return v}
function arr<T>(v:unknown,parse:(x:unknown)=>T,min:number,max:number){if(!Array.isArray(v)||v.length<min||v.length>max)throw bad();return v.map(parse)}
const cmp=(a:string,b:string)=>a<b?-1:a>b?1:0;
function unique(values:string[]){if(new Set(values).size!==values.length)throw bad();return values}
export function normalizeGraphPolicies(v:unknown,selected:string[]):GraphPolicy[]{
 const list=arr(v,x=>{
  if(!x||typeof x!=='object'||Array.isArray(x))throw bad();const ruleId=(x as Record<string,unknown>).ruleId;
  if(typeof ruleId!=='string'||!isGraphRule(ruleId)||!selected.includes(ruleId))throw bad();
  switch(ruleId){
   case 'M-31':{const o=object(x,['ruleId','targets']);const targets=arr(o.targets,t=>{const a=object(t,['urlSha256','expectedParentPathSha256']);return {urlSha256:sha(a.urlSha256),expectedParentPathSha256:sha(a.expectedParentPathSha256)}},1,20).sort((a,b)=>cmp(a.urlSha256,b.urlSha256));unique(targets.map(t=>t.urlSha256));return {ruleId,targets}}
   case 'M-38':{const o=object(x,['ruleId','importantTargetUrlSha256']);return {ruleId,importantTargetUrlSha256:unique(arr(o.importantTargetUrlSha256,sha,1,5)).sort()}}
   case 'M-46':{const o=object(x,['ruleId','pairs']);const pairs=arr(o.pairs,t=>{const a=object(t,['fromUrlSha256','toUrlSha256']);const fromUrlSha256=sha(a.fromUrlSha256),toUrlSha256=sha(a.toUrlSha256);if(fromUrlSha256===toUrlSha256)throw bad();return {fromUrlSha256,toUrlSha256}},1,20).sort((a,b)=>cmp(a.fromUrlSha256,b.fromUrlSha256)||cmp(a.toUrlSha256,b.toUrlSha256));unique(pairs.map(p=>p.fromUrlSha256+':'+p.toUrlSha256));return {ruleId,pairs}}
  }
 },0,3).sort((a,b)=>cmp(a.ruleId,b.ruleId));unique(list.map(x=>x.ruleId));return list
}
export function parseGraphRow(v:unknown,kind:'PAGE'|'EDGE',ordinal:number):GraphRow{const row=kind==='PAGE'?parsePage(v):parseEdge(v);if(row.ordinal!==ordinal)throw bad();return row}
export function graphRefKey(ref:GraphRef){return ref.kind+':'+ref.ordinal}
const noData=(id:GraphRuleId,reason:string):GraphOutcome=>({verdict:'NO_DATA',reasonCodes:[reason],missingSources:[...graphMissing[id],...(reason==='FRESH_COMPATIBLE_GRAPH_REQUIRED'?['FRESH_COMPATIBLE_IMPORT']:[])].sort(),refs:[],witnesses:[]});
type Link={from:GraphPage;to:GraphPage;edge:GraphEdge};
const pageRef=(p:GraphPage):GraphRef=>({kind:'PAGE',ordinal:p.ordinal});
const edgeRef=(e:GraphEdge):GraphRef=>({kind:'EDGE',ordinal:e.ordinal});
const linkRefs=(l:Link)=>[pageRef(l.from),edgeRef(l.edge),pageRef(l.to)];
export function deriveGraphWitnesses(id:GraphRuleId,policy:GraphPolicy|undefined,receipt:Receipt|null):GraphOutcome{
 if(!policy)return noData(id,'GRAPH_POLICY_REQUIRED');
 if(id!==policy.ruleId)throw bad();
 if(!receipt)return noData(id,'FRESH_COMPATIBLE_GRAPH_REQUIRED');
 if(receipt.pages.length>500||receipt.edges.length>1000)throw bad();
 const nodes=new Map<string,GraphPage>(),urls=new Map<string,GraphPage>(),ambiguous=new Set<string>();
 for(const [i,p] of receipt.pages.entries()){if(p.ordinal!==i+1||nodes.has(p.nodeKeySha256))throw bad();nodes.set(p.nodeKeySha256,p);if(urls.has(p.urlSha256))ambiguous.add(p.urlSha256);else urls.set(p.urlSha256,p)}
 for(const key of ambiguous)urls.delete(key);
 const outgoing=new Map<string,Link[]>(),inbound=new Map<string,Link>();
 for(const [i,e] of receipt.edges.entries()){
  if(e.ordinal!==i+1)throw bad();
  if(e.relation!=='ANCHOR'||!e.internal||!e.followable||e.followableOccurrences<=0||e.occurrences<e.followableOccurrences||e.targetNodeKeySha256===null||e.sourceNodeKeySha256===e.targetNodeKeySha256)continue;
  const from=nodes.get(e.sourceNodeKeySha256),to=nodes.get(e.targetNodeKeySha256);if(!from||!to||from.urlSha256!==e.sourceUrlSha256||to.urlSha256!==e.targetUrlSha256||!urls.has(from.urlSha256)||!urls.has(to.urlSha256))continue;
  const l={from,to,edge:e};const list=outgoing.get(from.nodeKeySha256)??[];list.push(l);outgoing.set(from.nodeKeySha256,list);if(!inbound.has(to.nodeKeySha256))inbound.set(to.nodeKeySha256,l);
 }
 const rootMatch=urls.get(receipt.crawl.rootUrlSha256),root=rootMatch?.nodeKeySha256===receipt.crawl.rootNodeSha256?rootMatch:undefined;
 function path(target:GraphPage):Link[]{
  if(!root||root.nodeKeySha256===target.nodeKeySha256)return [];
  const visited=new Set([root.nodeKeySha256]),predecessor=new Map<string,Link>(),queue=[{node:root.nodeKeySha256,depth:0}];let examined=0;
  for(let qi=0;qi<queue.length;qi++){const v=queue[qi]!;if(v.depth>=8)continue;for(const link of outgoing.get(v.node)??[]){if(++examined>1000)return [];const next=link.to.nodeKeySha256;if(visited.has(next))continue;if(visited.size>=500)return [];visited.add(next);predecessor.set(next,link);if(next===target.nodeKeySha256){const result:Link[]=[];let key=next;while(key!==root.nodeKeySha256){const prev=predecessor.get(key);if(!prev)throw bad();result.push(prev);key=prev.from.nodeKeySha256}return result.reverse()}queue.push({node:next,depth:v.depth+1})}}
  return []
 }
 const witnesses:GraphWitness[]=[],reasons=new Set<string>(),refs=new Map<string,GraphRef>();
 function add(w:GraphWitness){witnesses.push(w);reasons.add(w.reason);for(const r of w.refs)refs.set(graphRefKey(r),r)}
 switch(policy.ruleId){
 case 'M-31':for(const t of policy.targets){const p=urls.get(t.urlSha256);if(!p||p.pathDepth===null||p.pathDepth<0)continue;add({reason:p.parentPathSha256===t.expectedParentPathSha256?'RETAINED_HIERARCHY_MATCH':'RETAINED_HIERARCHY_MISMATCH_CANDIDATE',targetUrlSha256:t.urlSha256,expectedParentPathSha256:t.expectedParentPathSha256,refs:[pageRef(p)]})}break;
 case 'M-38':for(const targetSha of policy.importantTargetUrlSha256){const target=urls.get(targetSha);if(!target)continue;const found=path(target);if(found.length){const ordered=[pageRef(found[0]!.from),...found.flatMap(l=>[edgeRef(l.edge),pageRef(l.to)])];add({reason:'RETAINED_FOLLOWABLE_PATH',targetUrlSha256:targetSha,refs:ordered})}else{const l=inbound.get(target.nodeKeySha256);if(l)add({reason:'RETAINED_INBOUND_ANCHOR',targetUrlSha256:targetSha,refs:linkRefs(l)})}}break;
 case 'M-46':for(const pair of policy.pairs){const from=urls.get(pair.fromUrlSha256),to=urls.get(pair.toUrlSha256);if(!from||!to||from.httpStatus===null||to.httpStatus===null)continue;const link=(outgoing.get(from.nodeKeySha256)??[]).find(l=>l.to.nodeKeySha256===to.nodeKeySha256);if(!link)continue;add({reason:'RETAINED_PAGINATION_ANCHOR',fromUrlSha256:pair.fromUrlSha256,targetUrlSha256:pair.toUrlSha256,refs:linkRefs(link)});if(to.canonicalUrlSha256!==null&&to.canonicalUrlSha256!==to.urlSha256)reasons.add('RETAINED_PAGINATION_CANONICAL_OTHER')}break;
 }
 if(!refs.size)return noData(id,'NO_RETAINED_GRAPH_WITNESS');
 if(refs.size>100)throw bad();
 return {verdict:'PARTIAL',reasonCodes:[...reasons].sort(),missingSources:[...graphMissing[id]],refs:[...refs.values()].sort((a,b)=>cmp(a.kind,b.kind)||a.ordinal-b.ordinal),witnesses}
}
