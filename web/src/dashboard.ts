import {expectedVersion,expectedRuleCount,type Rule} from './model';
import {consistentLiveEvidence,consistentLiveRun,loadLiveRun,parseLiveEvidence,parseLiveRule,parseLiveRun,type LiveRun,type LiveRule,type LiveEvidence} from './livePilot';
import {getImport,parseImport,type ImportRun,type Issue} from './crawlseo';

import {getImport as getCanonryImport,parseImport as parseCanonryImport,type ImportRun as CanonryImport,type Issue as CanonryIssue} from './canonry';

import {getImport as getOpenSeoImport,parseImport as parseOpenSeoImport,type ImportRun as OpenSeoImport,type Issue as OpenSeoIssue} from './openseo';
import {getImport as getElmoImport,parseImport as parseElmoImport,type ImportRun as ElmoImport,type Observation as ElmoObservation} from './elmo';
import {fetchDetail,parseSummary,type Summary as GeoSummary,type Detail as GeoDetail} from './geoSample';
import type {Result as GeoResult,CellResult as GeoCell,Selected as GeoSelected} from './geoSampleResult';
import {ticks as geoTicks} from './geoSampleCore';
import {loadStored,type StoredRun,type StoredPlan,type StoredRule,type StoredEvidence,type StoredSnapshot,type SourceSnapshot,type EvaluatorRevision} from './storedImport';

export type DashboardLive={run:LiveRun;rules:LiveRule[];evidence:LiveEvidence[]};
export type Comparison='SAME_CONFIG'|'DIFFERENT_CONFIG'|'SINGLE_SOURCE'|'EMPTY';
export type DashboardSnapshotV1={schemaVersion:'adops-dashboard-v1';projectId:string;assembledAt:string;live:DashboardLive|null;crawlseo:{import:ImportRun}|null;catalogVersion:string;comparison:Comparison};
export type DashboardSnapshotV2=Omit<DashboardSnapshotV1,'schemaVersion'>&{schemaVersion:'adops-dashboard-v2';canonry:{import:CanonryImport}};
export type DashboardSnapshotV3=Omit<DashboardSnapshotV1,'schemaVersion'>&{schemaVersion:'adops-dashboard-v3';canonry:{import:CanonryImport}|null;openseo:{import:OpenSeoImport}|null;elmo:{import:ElmoImport}|null};
export type DashboardSnapshotV4=Omit<DashboardSnapshotV3,'schemaVersion'>&{schemaVersion:'adops-dashboard-v4'};
export type DashboardSnapshotV5=Omit<DashboardSnapshotV4,'schemaVersion'>&{schemaVersion:'adops-dashboard-v5'};
export type DashboardSnapshotV6=Omit<DashboardSnapshotV5,'schemaVersion'>&{schemaVersion:'adops-dashboard-v6'};
export type DashboardSnapshotV7=Omit<DashboardSnapshotV6,'schemaVersion'>&{schemaVersion:'adops-dashboard-v7'};
export type LegacyDashboardSnapshot=DashboardSnapshotV1|DashboardSnapshotV2|DashboardSnapshotV3|DashboardSnapshotV4|DashboardSnapshotV5|DashboardSnapshotV6|DashboardSnapshotV7;
export type DashboardStoredSource=Pick<SourceSnapshot,'source'|'importId'|'configVersionId'|'sourceVersion'|'normalizerRevision'|'bindingRevision'|'normalizedSha256'|'importedAt'|'observationAt'|'ageBasis'|'freshness'>&{sourceTrust:'OWNER_UPLOADED_UNVERIFIED'|null};
export type DashboardStoredPlan=Pick<StoredPlan,'planId'|'planHash'|'projectId'|'configVersionId'|'catalogVersionId'|'createdAt'|'expiresAt'|'mode'|'ruleIds'|'supportedRuleIds'|'unsupportedRuleIds'|'maxAgeDays'>&{evaluatorRevision:EvaluatorRevision;sources:DashboardStoredSource[]};
export type DashboardStoredRule=Pick<StoredRule,'ruleId'|'status'|'verdict'|'complete'|'reasonCodes'|'missingSources'|'evidenceIds'|'matchedEvidenceCount'|'omittedEvidenceCount'|'authorizesMetricPass'>;
export type DashboardStoredEvidence=Pick<StoredEvidence,'evidenceId'|'source'|'importId'|'normalizedSha256'|'kind'|'ordinal'>&{sourceTrust:'OWNER_UPLOADED_UNVERIFIED'|null};
export type DashboardStored={run:StoredRun;plan:DashboardStoredPlan;rules:DashboardStoredRule[];evidence:DashboardStoredEvidence[]};
export type DashboardSnapshotV8=Omit<DashboardSnapshotV7,'schemaVersion'>&{schemaVersion:'adops-dashboard-v8';stored:DashboardStored};
export type DashboardGeoBinding=Pick<GeoResult['binding'],'configVersionId'|'catalogVersionId'|'bindingRevision'>;
export type DashboardGeoRef=Pick<GeoSelected,'importId'|'normalizedSha256'|'observedAt'|'fetchedAt'|'answerState'|'eligible'|'reportedBrandMentioned'|'withOwnDomainCitation'>;
export type DashboardGeoCell=Omit<GeoCell,'selected'>&{selected:DashboardGeoRef[]};
export type DashboardGeo=Pick<GeoSummary,'sampleId'|'planId'|'planSha256'|'resultSha256'|'createdAt'>&Pick<GeoResult,'normalizerRevision'|'sourceTrust'|'authorizesMetricPass'|'windowStart'|'windowEnd'|'plannedAt'|'declarationTrust'|'sampleCoverageKnown'|'historicalBrandDomainVerified'|'historicalPromptVersionVerified'|'historicalLanguageVerified'|'modelVersionVerified'|'metric'>&{binding:DashboardGeoBinding;cells:DashboardGeoCell[]};
export type DashboardSnapshotV9=Omit<DashboardSnapshotV8,'schemaVersion'|'stored'>&{schemaVersion:'adops-dashboard-v9';stored:DashboardStored|null;geo:DashboardGeo};
export type DashboardSnapshot=LegacyDashboardSnapshot|DashboardSnapshotV8|DashboardSnapshotV9;
export const selectedGeo=(snapshot:DashboardSnapshot):DashboardGeo|null=>snapshot.schemaVersion==='adops-dashboard-v9'?snapshot.geo:null;
export const selectedStored=(snapshot:DashboardSnapshot):DashboardStored|null=>(snapshot.schemaVersion==='adops-dashboard-v8'||snapshot.schemaVersion==='adops-dashboard-v9')?snapshot.stored:null;
export const selectedCanonry=(snapshot:DashboardSnapshot)=>snapshot.schemaVersion==='adops-dashboard-v1'?null:snapshot.canonry?.import??null;
export const selectedOpenSeo=(snapshot:DashboardSnapshot)=>(snapshot.schemaVersion==='adops-dashboard-v3'||snapshot.schemaVersion==='adops-dashboard-v4'||snapshot.schemaVersion==='adops-dashboard-v5'||snapshot.schemaVersion==='adops-dashboard-v6'||snapshot.schemaVersion==='adops-dashboard-v7'||snapshot.schemaVersion==='adops-dashboard-v8'||snapshot.schemaVersion==='adops-dashboard-v9')?snapshot.openseo?.import??null:null;
export const selectedElmo=(snapshot:DashboardSnapshot)=>(snapshot.schemaVersion==='adops-dashboard-v3'||snapshot.schemaVersion==='adops-dashboard-v4'||snapshot.schemaVersion==='adops-dashboard-v5'||snapshot.schemaVersion==='adops-dashboard-v6'||snapshot.schemaVersion==='adops-dashboard-v7'||snapshot.schemaVersion==='adops-dashboard-v8'||snapshot.schemaVersion==='adops-dashboard-v9')?snapshot.elmo?.import??null:null;
export type Finding=
 {id:string;source:'LIVE_HTTP_ONLY';ruleId:string;title:string;level:string;status:string;complete:boolean|null;reasonCodes:string[];missingSources:string[];evidenceIds:string[]}|
 {id:string;source:'STORED_IMPORT_ONLY';ruleId:string;title:string;level:string;status:StoredRule['verdict'];complete:false;reasonCodes:string[];missingSources:string[];evidenceIds:string[];executionStatus:StoredRule['status'];matchedEvidenceCount:number;omittedEvidenceCount:number;authorizesMetricPass?:false}|
 {id:string;source:'STORED_GEO_SAMPLE_ONLY';ruleId:'M-V1';title:string;level:string;status:GeoResult['metric']['verdict'];complete:false;authorizesMetricPass:false;metric:DashboardGeo['metric']}|
 {id:string;source:'CRAWLSEO';issue:Issue;title:string;level:string;status:string;ordinal:number}|
 {id:string;source:'CANONRY';issue:CanonryIssue;title:string;level:string;status:string}|
 {id:string;source:'OPENSEO';issue:OpenSeoIssue;title:string;level:string;status:string;ordinal:number}|
 {id:string;source:'ELMO';observation:ElmoObservation;title:string;level:'UNCLASSIFIED';status:'OBSERVATION'};
export const terminalLive=(status:string)=>['COMPLETED','COMPLETED_PARTIAL','CANCELLED'].includes(status);
const bad=()=>new Error('Сохранённые источники не соответствуют контракту сводного аудита');
const UUID=/^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
function validId(id:string){if(!UUID.test(id))throw bad();return id}
function timestamp(v:string){if(!Number.isFinite(Date.parse(v)))throw bad();return v}
function freeze<T>(value:T):T{if(value&&typeof value==='object'){for(const v of Object.values(value as Record<string,unknown>))freeze(v);Object.freeze(value)}return value}
export function assembleDashboard(projectId:string,rules:readonly Rule[],live:DashboardLive|null,crawlseo:ImportRun|null,assembledAt:string,canonry:CanonryImport|null=null,openseo:OpenSeoImport|null=null,elmo:ElmoImport|null=null):LegacyDashboardSnapshot{
 validId(projectId);timestamp(assembledAt);
 const known=rules.map(r=>r.id);if(known.length!==expectedRuleCount||new Set(known).size!==known.length)throw bad();
 let validatedLive:DashboardLive|null=null;
 if(live){
  const run=parseLiveRun(live.run,projectId,known);if(!terminalLive(run.status)||!Array.isArray(live.rules)||!Array.isArray(live.evidence))throw bad();
  const resultRows=live.rules.map(r=>parseLiveRule(r,run.quotaRevision)),evidence=live.evidence.map(e=>parseLiveEvidence(e,run.quotaRevision));
  if(!consistentLiveRun(run,resultRows)||!consistentLiveEvidence(resultRows,evidence,run.quotaRevision))throw bad();
  validatedLive={run,rules:resultRows,evidence}
 }
 const validatedImport=crawlseo?parseImport(crawlseo,projectId):null;
 if(validatedImport&&(validatedImport.status!=='COMPLETED'||!validatedImport.result))throw bad();
 const validatedCanonry=canonry?parseCanonryImport(canonry,projectId):null;
 if(validatedCanonry&&(validatedCanonry.status!=='COMPLETED'||!validatedCanonry.result))throw bad();
 const validatedOpenSeo=openseo?parseOpenSeoImport(openseo,projectId):null,validatedElmo=elmo?parseElmoImport(elmo,projectId):null;
 if(validatedOpenSeo&&(validatedOpenSeo.status!=='COMPLETED'||!validatedOpenSeo.result)||validatedElmo&&(validatedElmo.status!=='COMPLETED'||!validatedElmo.result))throw bad();
 const configIds=[validatedLive?.run.configVersionId,validatedImport?.configVersionId,validatedCanonry?.configVersionId,validatedOpenSeo?.configVersionId,validatedElmo?.configVersionId].filter((v):v is string=>v!==undefined);
 const comparison:Comparison=configIds.length===0?'EMPTY':configIds.length===1?'SINGLE_SOURCE':new Set(configIds).size===1?'SAME_CONFIG':'DIFFERENT_CONFIG';
 // Snapshot contains only strict parsed public DTOs. Copy/freeze once; UI filters never
 // mutate source data or synthesize new observations. Nothing is written to the server.
 const v1:DashboardSnapshotV1={schemaVersion:'adops-dashboard-v1',projectId,assembledAt,live:validatedLive,crawlseo:validatedImport?{import:validatedImport}:null,catalogVersion:expectedVersion,comparison};
 if(validatedLive?.run.quotaRevision==='live-http-audit-v6')return freeze<DashboardSnapshotV7>({...v1,schemaVersion:'adops-dashboard-v7',canonry:validatedCanonry?{import:validatedCanonry}:null,openseo:validatedOpenSeo?{import:validatedOpenSeo}:null,elmo:validatedElmo?{import:validatedElmo}:null});
 if(validatedLive?.run.quotaRevision==='live-http-audit-v5')return freeze<DashboardSnapshotV6>({...v1,schemaVersion:'adops-dashboard-v6',canonry:validatedCanonry?{import:validatedCanonry}:null,openseo:validatedOpenSeo?{import:validatedOpenSeo}:null,elmo:validatedElmo?{import:validatedElmo}:null});
 if(validatedLive?.run.quotaRevision==='live-http-audit-v4')return freeze<DashboardSnapshotV5>({...v1,schemaVersion:'adops-dashboard-v5',canonry:validatedCanonry?{import:validatedCanonry}:null,openseo:validatedOpenSeo?{import:validatedOpenSeo}:null,elmo:validatedElmo?{import:validatedElmo}:null});
 if(validatedLive?.run.quotaRevision==='live-http-audit-v3')return freeze<DashboardSnapshotV4>({...v1,schemaVersion:'adops-dashboard-v4',canonry:validatedCanonry?{import:validatedCanonry}:null,openseo:validatedOpenSeo?{import:validatedOpenSeo}:null,elmo:validatedElmo?{import:validatedElmo}:null});
 if(validatedOpenSeo||validatedElmo)return freeze<DashboardSnapshotV3>({...v1,schemaVersion:'adops-dashboard-v3',canonry:validatedCanonry?{import:validatedCanonry}:null,openseo:validatedOpenSeo?{import:validatedOpenSeo}:null,elmo:validatedElmo?{import:validatedElmo}:null});
 return validatedCanonry?freeze<DashboardSnapshotV2>({...v1,schemaVersion:'adops-dashboard-v2',canonry:{import:validatedCanonry}}):freeze(v1)
}
/** Only actual loadStored output reaches this private projection, never caller-asserted proof. */
function attachStored(legacy:LegacyDashboardSnapshot,verified:StoredSnapshot,selectedRunId:string,known:readonly string[]):DashboardSnapshotV8{
 const {run,plan,rules,evidence}=verified,revision=plan.evaluatorRevision??'stored-import-evaluator-v1';
 if(run.runId!==selectedRunId||run.projectId!==legacy.projectId||plan.projectId!==legacy.projectId||run.planId!==plan.planId||run.mode!=='STORED_IMPORT_ONLY'||plan.mode!=='STORED_IMPORT_ONLY'||run.status!=='COMPLETED_PARTIAL'||
    run.configVersionId!==plan.configVersionId||run.catalogVersionId!==legacy.catalogVersion||plan.catalogVersionId!==legacy.catalogVersion||(run.evaluatorRevision??'stored-import-evaluator-v1')!==revision||
    run.selected!==plan.ruleIds.length||run.coverage.denominator!==run.selected||run.coverage.numerator!==0||run.coverage.value!==0||run.informative!==0||run.quality!==null)throw bad();
 const orderedIds=new Set(plan.ruleIds),knownIds=new Set(known),byRule=new Map(rules.map(row=>[row.ruleId,row]));
 if(orderedIds.size!==plan.ruleIds.length||rules.length!==orderedIds.size||byRule.size!==rules.length||plan.ruleIds.some(id=>!knownIds.has(id)||!byRule.has(id)))throw bad();
 const sources=new Map(plan.sources.map(source=>[source.source+':'+source.importId,source]));
 const byEvidence=new Map(evidence.map(ref=>[ref.evidenceId,ref]));
 const refs=new Set(evidence.map(ref=>[ref.source,ref.importId,ref.kind,ref.ordinal??''].join(':')));
 if(sources.size!==plan.sources.length||byEvidence.size!==evidence.length||refs.size!==evidence.length)throw bad();
 for(const ref of evidence){const source=sources.get(ref.source+':'+ref.importId);if(!source||source.configVersionId!==plan.configVersionId||source.normalizedSha256!==ref.normalizedSha256||('sourceTrust' in source?source.sourceTrust:undefined)!==ref.sourceTrust)throw bad()}
 const execution:Record<string,number>={},verdicts:Record<string,number>={},used=new Set<string>();
 const projectedRules:DashboardStoredRule[]=plan.ruleIds.map(id=>{
  const row=byRule.get(id)!;
  if(row.complete!==false||new Set(row.evidenceIds).size!==row.evidenceIds.length||row.evidenceIds.some(e=>!byEvidence.has(e)))throw bad();
  execution[row.status]=(execution[row.status]??0)+1;verdicts[row.verdict]=(verdicts[row.verdict]??0)+1;row.evidenceIds.forEach(e=>used.add(e));
  return {ruleId:row.ruleId,status:row.status,verdict:row.verdict,complete:row.complete,reasonCodes:[...row.reasonCodes],missingSources:[...row.missingSources],evidenceIds:[...row.evidenceIds],matchedEvidenceCount:row.matchedEvidenceCount,omittedEvidenceCount:row.omittedEvidenceCount,...(row.authorizesMetricPass===false?{authorizesMetricPass:false as const}:{})}
 });
 const equalCounts=(a:Record<string,number>,b:Record<string,number>)=>[...new Set([...Object.keys(a),...Object.keys(b)])].every(k=>(a[k]??0)===(b[k]??0));
 if(used.size!==byEvidence.size||!equalCounts(execution,run.executionCounts)||!equalCounts(verdicts,run.verdictCounts))throw bad();
 // Each selected dataset contributes exactly one config ID, not its nested imports.
 const canonry=selectedCanonry(legacy),openseo=selectedOpenSeo(legacy),elmo=selectedElmo(legacy);
 const configs=[legacy.live?.run.configVersionId,legacy.crawlseo?.import.configVersionId,canonry?.configVersionId,openseo?.configVersionId,elmo?.configVersionId,run.configVersionId].filter((v):v is string=>v!==undefined);
 const comparison:Comparison=configs.length===1?'SINGLE_SOURCE':new Set(configs).size===1?'SAME_CONFIG':'DIFFERENT_CONFIG';
 const projectedPlan:DashboardStoredPlan={planId:plan.planId,planHash:plan.planHash,projectId:plan.projectId,configVersionId:plan.configVersionId,catalogVersionId:plan.catalogVersionId,createdAt:plan.createdAt,expiresAt:plan.expiresAt,mode:plan.mode,evaluatorRevision:revision,ruleIds:[...plan.ruleIds],supportedRuleIds:[...plan.supportedRuleIds],unsupportedRuleIds:[...plan.unsupportedRuleIds],maxAgeDays:plan.maxAgeDays,sources:plan.sources.map(source=>({source:source.source,importId:source.importId,configVersionId:source.configVersionId,sourceVersion:source.sourceVersion,normalizerRevision:source.normalizerRevision,bindingRevision:source.bindingRevision,normalizedSha256:source.normalizedSha256,importedAt:source.importedAt,observationAt:source.observationAt,ageBasis:source.ageBasis,freshness:source.freshness,sourceTrust:'sourceTrust' in source?source.sourceTrust:null}))};
 const stored:DashboardStored={run:{...run,executionCounts:{...run.executionCounts},verdictCounts:{...run.verdictCounts},coverage:{...run.coverage}},plan:projectedPlan,rules:projectedRules,evidence:evidence.map(ref=>({evidenceId:ref.evidenceId,source:ref.source,importId:ref.importId,normalizedSha256:ref.normalizedSha256,kind:ref.kind,ordinal:ref.ordinal,sourceTrust:ref.sourceTrust??null}))};
 return freeze<DashboardSnapshotV8>({schemaVersion:'adops-dashboard-v8',projectId:legacy.projectId,assembledAt:legacy.assembledAt,live:legacy.live,crawlseo:legacy.crawlseo,catalogVersion:legacy.catalogVersion,comparison,canonry:canonry?{import:canonry}:null,openseo:openseo?{import:openseo}:null,elmo:elmo?{import:elmo}:null,stored})
}
/** Only actual fetchDetail output reaches this private masked projection.
 * The server preserves original PostgreSQL commitments; this index does not rehash JSONB or authenticate historical labels. */
function attachGeo(snapshot:LegacyDashboardSnapshot|DashboardSnapshotV8,detail:GeoDetail,w:string,selectedId:string,expected:GeoSummary|null,known:readonly string[]):DashboardSnapshotV9{
 const r=detail.result,b=r.binding,m=r.metric;
 if(detail.sampleId!==selectedId||b.workspaceId!==w||b.projectId!==snapshot.projectId||b.catalogVersionId!==snapshot.catalogVersion||
    !exactStoredId(b.configVersionId)||!known.includes('M-V1')||m.ruleId!=='M-V1'||m.complete!==false||geoTicks(detail.createdAt)<geoTicks(r.plannedAt)||
    detail.sourceTrust!==r.sourceTrust||detail.authorizesMetricPass!==false||r.authorizesMetricPass!==false)throw bad();
 if(expected&&(detail.sampleId!==expected.sampleId||detail.planId!==expected.planId||detail.planSha256!==expected.planSha256||
    detail.resultSha256!==expected.resultSha256||detail.createdAt!==expected.createdAt||detail.sourceTrust!==expected.sourceTrust||detail.authorizesMetricPass!==expected.authorizesMetricPass))throw bad();
 const canonry=selectedCanonry(snapshot),openseo=selectedOpenSeo(snapshot),elmo=selectedElmo(snapshot),stored=selectedStored(snapshot);
 const configs=[snapshot.live?.run.configVersionId,snapshot.crawlseo?.import.configVersionId,canonry?.configVersionId,openseo?.configVersionId,elmo?.configVersionId,stored?.run.configVersionId,b.configVersionId].filter((v):v is string=>v!==undefined);
 const comparison:Comparison=configs.length===1?'SINGLE_SOURCE':new Set(configs).size===1?'SAME_CONFIG':'DIFFERENT_CONFIG';
 const geo:DashboardGeo={sampleId:detail.sampleId,planId:detail.planId,planSha256:detail.planSha256,resultSha256:detail.resultSha256,createdAt:detail.createdAt,
  normalizerRevision:r.normalizerRevision,sourceTrust:r.sourceTrust,authorizesMetricPass:r.authorizesMetricPass,binding:{configVersionId:b.configVersionId,catalogVersionId:b.catalogVersionId,bindingRevision:b.bindingRevision},
  windowStart:r.windowStart,windowEnd:r.windowEnd,plannedAt:r.plannedAt,declarationTrust:r.declarationTrust,sampleCoverageKnown:r.sampleCoverageKnown,historicalBrandDomainVerified:r.historicalBrandDomainVerified,
  historicalPromptVersionVerified:r.historicalPromptVersionVerified,historicalLanguageVerified:r.historicalLanguageVerified,modelVersionVerified:r.modelVersionVerified,
  cells:r.cells.map(c=>({key:{...c.key},expectedCount:c.expectedCount,selectedCount:c.selectedCount,eligibleCount:c.eligibleCount,noExtractedTextCount:c.noExtractedTextCount,
    unselectedExpectedCount:c.unselectedExpectedCount,reportedBrandMentions:c.reportedBrandMentions,withOwnDomainCitation:c.withOwnDomainCitation,selectionCoverage:{...c.selectionCoverage},
    observedMentionRate:c.observedMentionRate?{...c.observedMentionRate}:null,observedOwnDomainCitationRate:c.observedOwnDomainCitationRate?{...c.observedOwnDomainCitationRate}:null,
    selected:c.selected.map(ref=>({importId:ref.importId,normalizedSha256:ref.normalizedSha256,observedAt:ref.observedAt,fetchedAt:ref.fetchedAt,answerState:ref.answerState,eligible:ref.eligible,reportedBrandMentioned:ref.reportedBrandMentioned,withOwnDomainCitation:ref.withOwnDomainCitation}))})),
  metric:{ruleId:m.ruleId,verdict:m.verdict,reason:m.reason,qualifyingCells:m.qualifyingCells.map(k=>({...k})),eligibleSourceImportIds:[...m.eligibleSourceImportIds],complete:m.complete}};
 return freeze<DashboardSnapshotV9>({schemaVersion:'adops-dashboard-v9',projectId:snapshot.projectId,assembledAt:snapshot.assembledAt,live:snapshot.live,crawlseo:snapshot.crawlseo,catalogVersion:snapshot.catalogVersion,
  comparison,canonry:canonry?{import:canonry}:null,openseo:openseo?{import:openseo}:null,elmo:elmo?{import:elmo}:null,stored,geo})
}
const exactStoredId=(id:string)=>typeof id==='string'&&id.length===36&&/^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/.test(id);
export async function loadDashboard(w:string,p:string,rules:Rule[],liveRunId:string|null,crawlseoImportId:string|null,signal:AbortSignal,canonryImportId:string|null=null,openseoImportId:string|null=null,elmoImportId:string|null=null,storedRunId:string|null=null,geoSampleId:string|null=null,geoExpectedSummary:GeoSummary|null=null):Promise<DashboardSnapshot>{
 if(liveRunId)validId(liveRunId);if(crawlseoImportId)validId(crawlseoImportId);if(canonryImportId)validId(canonryImportId);if(openseoImportId)validId(openseoImportId);if(elmoImportId)validId(elmoImportId);
 const known=rules.map(r=>r.id);
 if(geoSampleId===null&&geoExpectedSummary!==null)throw bad();
 const expected=geoExpectedSummary===null?null:parseSummary(geoExpectedSummary);
 if(geoSampleId!==null&&(!exactStoredId(geoSampleId)||!known.includes('M-V1')||expected&&expected.sampleId!==geoSampleId))throw bad();
 if(storedRunId!==null||geoSampleId!==null){if(storedRunId!==null&&!exactStoredId(storedRunId)||known.length!==expectedRuleCount||new Set(known).size!==known.length||known.some(id=>typeof id!=='string'||id.length<1||id.length>64||/[^A-Za-z0-9_-]/.test(id)))throw bad();signal.throwIfAborted()}
 const [live,provider,canonry,openseo,elmo,stored,geo]=await Promise.all([liveRunId?loadLiveRun(w,p,liveRunId,rules.map(r=>r.id),signal):Promise.resolve(null),crawlseoImportId?getImport(w,p,crawlseoImportId,signal):Promise.resolve(null),canonryImportId?getCanonryImport(w,p,canonryImportId,signal):Promise.resolve(null),openseoImportId?getOpenSeoImport(w,p,openseoImportId,signal):Promise.resolve(null),elmoImportId?getElmoImport(w,p,elmoImportId,signal):Promise.resolve(null),storedRunId!==null?loadStored(w,p,storedRunId,known,signal):Promise.resolve(null),geoSampleId!==null?fetchDetail(w,p,geoSampleId,signal):Promise.resolve(null)]);
 if(live&&(!terminalLive(live.run.status)||live.run.runId!==liveRunId||live.evidence===null)||provider&&(provider.importId!==crawlseoImportId||provider.status!=='COMPLETED'||provider.result===null)||canonry&&(canonry.importId!==canonryImportId||canonry.status!=='COMPLETED'||canonry.result===null)||openseo&&(openseo.importId!==openseoImportId||openseo.status!=='COMPLETED'||openseo.result===null)||elmo&&(elmo.importId!==elmoImportId||elmo.status!=='COMPLETED'||elmo.result===null))throw bad();
 const legacy=assembleDashboard(p,rules,live?{run:live.run,rules:live.rules,evidence:live.evidence!}:null,provider,new Date().toISOString(),canonry,openseo,elmo);
 if(storedRunId===null&&geoSampleId===null)return legacy;
 signal.throwIfAborted();
 let snapshot:LegacyDashboardSnapshot|DashboardSnapshotV8=legacy;
 if(storedRunId!==null){if(!stored)throw bad();snapshot=attachStored(legacy,stored,storedRunId,known)}
 if(geoSampleId===null)return snapshot;
 if(!geo)throw bad();return attachGeo(snapshot,geo,w,geoSampleId,expected,known)
}
export function findings(snapshot:DashboardSnapshot,catalog:readonly Rule[]):Finding[]{
 const names=new Map(catalog.map(r=>[r.id,r]));
 const live:Finding[]=snapshot.live?snapshot.live.rules.map(r=>{const rule=names.get(r.ruleId);if(!rule||r.verdict===null)throw bad();return {id:'live:'+snapshot.live!.run.runId+':'+r.ruleId,source:'LIVE_HTTP_ONLY',ruleId:r.ruleId,title:rule.title,level:rule.level,status:r.verdict,complete:r.complete,reasonCodes:[...r.reasonCodes],missingSources:[...r.missingSources],evidenceIds:[...r.evidenceIds]}}):[];
 const provider:Finding[]=snapshot.crawlseo?.import.result?.issues.map((issue,index)=>({id:'crawlseo:'+snapshot.crawlseo!.import.importId+':'+(index+1),ordinal:index+1,source:'CRAWLSEO',issue,title:issue.type,level:issue.severity,status:issue.severity}))??[];
 const canonry=selectedCanonry(snapshot);
 const other:Finding[]=canonry?.result?.issues.map(issue=>({id:'canonry:'+canonry.importId+':'+issue.idSha256,source:'CANONRY',issue,title:issue.code,level:issue.severity??'UNCLASSIFIED',status:issue.disposition}))??[];
 const openseo=selectedOpenSeo(snapshot),elmo=selectedElmo(snapshot);
 const openRows:Finding[]=openseo?.result?.issues.map((issue,index)=>({id:'openseo:'+openseo.importId+':'+(index+1),ordinal:index+1,source:'OPENSEO',issue,title:issue.issueType,level:issue.severity,status:issue.severity}))??[];
 const elmoRow:Finding[]=elmo?.result?[{id:'elmo:'+elmo.importId+':'+elmo.providerRunId,source:'ELMO',observation:elmo.result.observation,title:'Историческое наблюдение Elmo',level:'UNCLASSIFIED',status:'OBSERVATION'}]:[];
 const stored=selectedStored(snapshot);
 const storedRows:Finding[]=stored?stored.rules.map(r=>{const rule=names.get(r.ruleId);if(!rule)throw bad();return {id:'stored:'+stored.run.runId+':'+r.ruleId,source:'STORED_IMPORT_ONLY',ruleId:r.ruleId,title:rule.title,level:rule.level||'UNCLASSIFIED',status:r.verdict,complete:r.complete,reasonCodes:[...r.reasonCodes],missingSources:[...r.missingSources],evidenceIds:[...r.evidenceIds],executionStatus:r.status,matchedEvidenceCount:r.matchedEvidenceCount,omittedEvidenceCount:r.omittedEvidenceCount,...(r.authorizesMetricPass===false?{authorizesMetricPass:false as const}:{})}}):[];
 const geo=selectedGeo(snapshot),geoRows:Finding[]=[];
 if(geo){const rule=names.get(geo.metric.ruleId);if(!rule)throw bad();geoRows.push({id:'geo:'+geo.sampleId+':M-V1',source:'STORED_GEO_SAMPLE_ONLY',ruleId:geo.metric.ruleId,title:rule.title,level:rule.level||'UNCLASSIFIED',status:geo.metric.verdict,complete:false,authorizesMetricPass:false,metric:geo.metric})}
 return [...live,...provider,...other,...openRows,...elmoRow,...storedRows,...geoRows]
}
export function liveMetrics(live:DashboardLive){
 const run=live.run,verdicts=run.verdictCounts;
 return {selected:run.selected,catalogTotal:expectedRuleCount,informative:run.informative,coverageNumerator:run.coverage.numerator,coverageDenominator:run.coverage.denominator,coverage:run.coverage.value,completePass:live.rules.filter(r=>r.verdict==='PASS'&&r.complete).length,quality:run.quality,fail:verdicts.FAIL??0,incompleteFail:live.rules.filter(r=>r.verdict==='FAIL'&&r.complete===false).length,noData:verdicts.NO_DATA??0,partial:verdicts.PARTIAL??0,notApplicable:verdicts.NOT_APPLICABLE??0}
}
export function storedMetrics(stored:DashboardStored){
 const run=stored.run,verdicts=run.verdictCounts;
 return {selected:run.selected,informative:run.informative,coverageNumerator:run.coverage.numerator,coverageDenominator:run.coverage.denominator,coverage:run.coverage.value,quality:run.quality,fail:verdicts.FAIL??0,partial:verdicts.PARTIAL??0,noData:verdicts.NO_DATA??0,skipped:run.executionCounts.SKIPPED??0}
}
export function observations(live:DashboardLive):{first:string;last:string}|null{
 const dates=live.evidence.map(e=>e.observedAt).sort((a,b)=>Date.parse(a)-Date.parse(b));
 return dates.length?{first:dates[0]!,last:dates[dates.length-1]!}:null
}
export function ageMs(assembledAt:string,observedAt:string){return Date.parse(timestamp(assembledAt))-Date.parse(timestamp(observedAt))}
// The v7 public export deliberately omits previously authorized raw root URLs
// from inherited static evidence families. Internal parsed snapshots remain
// intact for exact validation; historical v1–v6 serialized shapes are unchanged.
function withoutTargetUrl<T extends {targetUrl:string}>(facts:T):Omit<T,'targetUrl'>{const {targetUrl:_targetUrl,...masked}=facts;return masked}
export function exportDashboard(snapshot:DashboardSnapshot):string{
 if((snapshot.schemaVersion!=='adops-dashboard-v7'&&snapshot.schemaVersion!=='adops-dashboard-v8'&&snapshot.schemaVersion!=='adops-dashboard-v9')||!snapshot.live)return JSON.stringify(snapshot,null,2);
 const evidence=snapshot.live.evidence.map(e=>{const {staticFacts,contentFacts,structureFacts,...common}=e;return {...common,...(staticFacts?{staticFacts:withoutTargetUrl(staticFacts)}:{}),...(contentFacts?{contentFacts:withoutTargetUrl(contentFacts)}:{}),...(structureFacts?{structureFacts:withoutTargetUrl(structureFacts)}:{})}});
 return JSON.stringify({...snapshot,live:{...snapshot.live,evidence}},null,2)
}



