import {fetchJson} from './api';
import {expectedVersion,expectedRuleCount,type Catalog} from './model';
import {v5RuleIds} from './liveStructurePolicy';
import {supportedStoredRulesV5} from './storedImport';
export type EvaluationPaths={catalogVersionId:string;totalRules:number;supportedEvaluationPaths:string[];supportedEvaluationPathCount:number;liveHttp:{revision:'live-http-audit-v5';ruleIds:string[];requiresExplicitEnablement:true};storedImport:{revision:'stored-import-evaluator-v5';ruleIds:string[];requiresStoredEvidence:true};fullRuleCompletionAssumed:false};
const invalid=()=>new Error('Несовместимые сведения о путях оценки');
function object(value:unknown,keys:string[]){if(!value||typeof value!=='object'||Array.isArray(value))throw invalid();const o=value as Record<string,unknown>;if(Object.keys(o).length!==keys.length||keys.some(k=>!Object.prototype.hasOwnProperty.call(o,k)))throw invalid();return o}
const equal=(a:string[],b:readonly string[])=>a.length===b.length&&a.every((v,i)=>v===b[i]);
function ids(value:unknown,catalog:Set<string>){if(!Array.isArray(value)||value.some((id,i)=>typeof id!=='string'||!catalog.has(id)||i>0&&value[i-1]>=id))throw invalid();return value as string[]}
export function parseEvaluationPaths(value:unknown,catalog:Catalog):EvaluationPaths{
 const o=object(value,['catalogVersionId','totalRules','supportedEvaluationPaths','supportedEvaluationPathCount','liveHttp','storedImport','fullRuleCompletionAssumed']);
 if(catalog.version!==expectedVersion||catalog.rules.length!==expectedRuleCount||o.catalogVersionId!==catalog.version||o.totalRules!==catalog.rules.length||o.fullRuleCompletionAssumed!==false)throw invalid();
 const known=new Set(catalog.rules.map(r=>r.id));if(known.size!==catalog.rules.length)throw invalid();
 const live=object(o.liveHttp,['revision','ruleIds','requiresExplicitEnablement']),stored=object(o.storedImport,['revision','ruleIds','requiresStoredEvidence']);
 const liveIds=ids(live.ruleIds,known),storedIds=ids(stored.ruleIds,known),all=ids(o.supportedEvaluationPaths,known),union=[...new Set([...liveIds,...storedIds])].sort();
 if(live.revision!=='live-http-audit-v5'||live.requiresExplicitEnablement!==true||stored.revision!=='stored-import-evaluator-v5'||stored.requiresStoredEvidence!==true||!equal(liveIds,[...v5RuleIds].sort())||!equal(storedIds,[...supportedStoredRulesV5].sort())||union.length!==liveIds.length+storedIds.length||!equal(all,union)||o.supportedEvaluationPathCount!==all.length)throw invalid();
 return {catalogVersionId:catalog.version,totalRules:catalog.rules.length,supportedEvaluationPaths:all,supportedEvaluationPathCount:all.length,liveHttp:{revision:'live-http-audit-v5',ruleIds:liveIds,requiresExplicitEnablement:true},storedImport:{revision:'stored-import-evaluator-v5',ruleIds:storedIds,requiresStoredEvidence:true},fullRuleCompletionAssumed:false}
}
export async function getEvaluationPaths(catalog:Catalog,signal:AbortSignal){return parseEvaluationPaths(await fetchJson('/api/v1/catalog/versions/current/evaluation-paths',signal),catalog)}
export function pathBadge(paths:EvaluationPaths|null,id:string){if(!paths)return 'Сведения о пути оценки недоступны';if(paths.liveHttp.ruleIds.includes(id))return 'Путь оценки HTTP';if(paths.storedImport.ruleIds.includes(id))return 'Путь оценки сохранённых импортов';return 'Нет реализованного пути оценки'}
