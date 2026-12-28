import {fetchJson} from './api';
import {parseEvaluationPaths,type EvaluationPaths} from './evaluationPaths';
import {v6RuleIds,isAiRobotsRule} from './liveAiRobotsPolicy';
import {supportedStoredRulesV28,isElmoLeaderRule} from './storedImport';
import {isCanonryFindingRule} from './storedCanonryFindings';
import {isDeliveryRule} from './storedLighthouseDelivery';
import {isHarRule} from './storedHarImageResponse';
import {isVideoRule} from './storedHarVideoResponse';
import {isJourneyRule} from './storedCanonryAgentJourney';
import {usesManifestRule} from './storedElmoAuditManifest';
import {isPassagesRule} from './storedElmoArticlePassages';
import {isReadinessRule} from './storedElmoAgentReadiness';
import {isTrafficRule} from './storedCanonryTrafficEvents';
import {isSerpRule,isOrganicRule} from './storedSerpAdvanced';
import {isBrowserRuleV12} from './storedBrowserComparison';
import {isJointRule} from './storedJoint';
import {isOwnGraphRule} from './storedOwnGraph';
import {isLighthouseRule} from './storedLighthouse';
import {isGa4AiRule} from './storedGa4AiReferral';
import type {Catalog} from './model';
export type EvaluationPathsV2=Omit<EvaluationPaths,'liveHttp'|'storedImport'>&{
 liveHttp:{revision:'live-http-audit-v6';ruleIds:string[];requiresExplicitEnablement:true};
 storedImport:{revision:'stored-import-evaluator-v28';ruleIds:string[];requiresStoredEvidence:true};
 contractRevision:'evaluation-paths-v2';
 storedGeoSample:{revision:'elmo-local-observed-sample-v2';ruleIds:['M-V1','N-49'];requiresStoredEvidence:true;authorizesMetricPass:false};
};
const invalid=()=>new Error('Несовместимые сведения о путях оценки v2');
function object(value:unknown,keys:readonly string[]){if(!value||typeof value!=='object'||Array.isArray(value))throw invalid();const o=value as Record<string,unknown>;if(Object.keys(o).length!==keys.length||keys.some(k=>!Object.prototype.hasOwnProperty.call(o,k)))throw invalid();return o}
const baseKeys=['catalogVersionId','totalRules','supportedEvaluationPaths','supportedEvaluationPathCount','liveHttp','storedImport','fullRuleCompletionAssumed'] as const;
export function parseEvaluationPathsV2(value:unknown,catalog:Catalog):EvaluationPathsV2{
 const o=object(value,[...baseKeys,'contractRevision','storedGeoSample']);
 if(o.contractRevision!=='evaluation-paths-v2')throw invalid();
 const geo=object(o.storedGeoSample,['revision','ruleIds','requiresStoredEvidence','authorizesMetricPass']);
 if(geo.revision!=='elmo-local-observed-sample-v2'||geo.requiresStoredEvidence!==true||geo.authorizesMetricPass!==false||!Array.isArray(geo.ruleIds)||geo.ruleIds.length!==2||geo.ruleIds[0]!=='M-V1'||geo.ruleIds[1]!=='N-49'||!['M-V1','N-49'].every(id=>catalog.rules.some(r=>r.id===id)))throw invalid();
 // Exact v2 union, then validate the unchanged v1 sub-contract. No fallback
 // to v1 when current capability is missing: unknown is not a smaller count.
 const all=o.supportedEvaluationPaths;
 if(!Array.isArray(all)||all.some((id,i)=>typeof id!=='string'||i>0&&all[i-1]>=id)||!['M-V1','N-49'].every(id=>all.includes(id))||o.supportedEvaluationPathCount!==all.length)throw invalid();
 const live=object(o.liveHttp,['revision','ruleIds','requiresExplicitEnablement']),expectedLive=[...v6RuleIds].sort();
 if(live.revision!=='live-http-audit-v6'||live.requiresExplicitEnablement!==true||!Array.isArray(live.ruleIds)||JSON.stringify(live.ruleIds)!==JSON.stringify(expectedLive)||expectedLive.some(id=>!all.includes(id)))throw invalid();
 if(all.some(id=>!catalog.rules.some(r=>r.id===id)))throw invalid();
 const stored=object(o.storedImport,['revision','ruleIds','requiresStoredEvidence']),expectedStored=[...supportedStoredRulesV28].sort();
 if(stored.revision!=='stored-import-evaluator-v28'||stored.requiresStoredEvidence!==true||!Array.isArray(stored.ruleIds)||JSON.stringify(stored.ruleIds)!==JSON.stringify(expectedStored)||expectedStored.some(id=>!all.includes(id)))throw invalid();
 const legacy=all.filter(id=>id!=='M-V1'&&id!=='N-49'&&!isAiRobotsRule(id)&&!isOwnGraphRule(id)&&!isJointRule(id)&&!isLighthouseRule(id)&&!isGa4AiRule(id)&&!isElmoLeaderRule(id)&&!isBrowserRuleV12(id)&&!isCanonryFindingRule(id)&&!isSerpRule(id)&&!isOrganicRule(id)&&!isDeliveryRule(id)&&!isHarRule(id)&&!isTrafficRule(id)&&!isReadinessRule(id)&&!isPassagesRule(id)&&!isVideoRule(id)&&!usesManifestRule(id)&&!isJourneyRule(id));
 const base=parseEvaluationPaths({catalogVersionId:o.catalogVersionId,totalRules:o.totalRules,supportedEvaluationPaths:legacy,supportedEvaluationPathCount:legacy.length,liveHttp:{revision:'live-http-audit-v5',ruleIds:expectedLive.filter(id=>!isAiRobotsRule(id)),requiresExplicitEnablement:true},storedImport:{revision:'stored-import-evaluator-v5',ruleIds:expectedStored.filter(id=>!isOwnGraphRule(id)&&!isJointRule(id)&&!isLighthouseRule(id)&&!isGa4AiRule(id)&&!isElmoLeaderRule(id)&&!isBrowserRuleV12(id)&&!isCanonryFindingRule(id)&&!isSerpRule(id)&&!isOrganicRule(id)&&!isDeliveryRule(id)&&!isHarRule(id)&&!isTrafficRule(id)&&!isReadinessRule(id)&&!isPassagesRule(id)&&!isVideoRule(id)&&!usesManifestRule(id)&&!isJourneyRule(id)),requiresStoredEvidence:true},fullRuleCompletionAssumed:o.fullRuleCompletionAssumed},catalog);
 if(base.supportedEvaluationPaths.includes('M-V1')||base.supportedEvaluationPaths.includes('N-49')||all.length!==base.supportedEvaluationPathCount+39)throw invalid();
 return {...base,liveHttp:{revision:'live-http-audit-v6',ruleIds:expectedLive,requiresExplicitEnablement:true},storedImport:{revision:'stored-import-evaluator-v28',ruleIds:expectedStored,requiresStoredEvidence:true},contractRevision:'evaluation-paths-v2',supportedEvaluationPaths:all as string[],supportedEvaluationPathCount:all.length,storedGeoSample:{revision:'elmo-local-observed-sample-v2',ruleIds:['M-V1','N-49'],requiresStoredEvidence:true,authorizesMetricPass:false}};
}
export async function getEvaluationPathsV2(catalog:Catalog,signal:AbortSignal){return parseEvaluationPathsV2(await fetchJson('/api/v1/catalog/versions/current/evaluation-paths/v2',signal),catalog)}
export function pathBadgeV2(paths:EvaluationPathsV2|null,id:string){if(!paths)return 'Сведения о пути оценки недоступны';if(paths.storedGeoSample.ruleIds.some(rule=>rule===id))return 'Путь оценки локальной GEO-выборки';if(paths.liveHttp.ruleIds.includes(id))return 'Путь оценки HTTP';if(paths.storedImport.ruleIds.includes(id))return 'Путь оценки сохранённых импортов';return 'Нет реализованного пути оценки'}
