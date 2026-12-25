import {bad,record,one,bool,integer,list,nullable,uuid,sha,utc,ticks,distinct,key,keyId,declarations,ratio,ratioMatches,validateWindow,declarationTrust,sampleTrust,revision,type CellKey,type Declarations,type Ratio} from './geoSampleCore';
export const answerStates=['TEXT_RETAINED','NO_EXTRACTED_TEXT'] as const;
export type AnswerState=typeof answerStates[number];
export type SourceRef={importId:string;normalizedSha256:string;providerRunId:string;observedAt:string;fetchedAt:string;answerState:AnswerState;eligible:boolean};
export const referenceKeys=['importId','normalizedSha256','providerRunId','observedAt','fetchedAt','answerState','eligible'] as const;
export function referenceFields(o:Record<string,unknown>):SourceRef{
 const s={importId:uuid(o.importId),normalizedSha256:sha(o.normalizedSha256),providerRunId:uuid(o.providerRunId),observedAt:utc(o.observedAt),fetchedAt:utc(o.fetchedAt),answerState:one(o.answerState,answerStates),eligible:bool(o.eligible)};
 if(ticks(s.observedAt)>ticks(s.fetchedAt)||s.eligible&&s.answerState!=='TEXT_RETAINED')return bad();return s;
}
export type Selected=SourceRef&{reportedBrandMentioned:boolean|null;withOwnDomainCitation:boolean|null};
function selected(v:unknown):Selected{
 const o=record(v,[...referenceKeys,'reportedBrandMentioned','withOwnDomainCitation']);
 const s={...referenceFields(o),reportedBrandMentioned:nullable(o.reportedBrandMentioned,bool),withOwnDomainCitation:nullable(o.withOwnDomainCitation,bool)};
 if(s.eligible?(s.reportedBrandMentioned===null||s.withOwnDomainCitation===null):(s.reportedBrandMentioned!==null||s.withOwnDomainCitation!==null))return bad();return s;
}
export type CellResult={key:CellKey;expectedCount:number;selectedCount:number;eligibleCount:number;noExtractedTextCount:number;unselectedExpectedCount:number;reportedBrandMentions:number;withOwnDomainCitation:number;selectionCoverage:Ratio;observedMentionRate:Ratio|null;observedOwnDomainCitationRate:Ratio|null;selected:Selected[]};
function cellResult(v:unknown):CellResult{
 const o=record(v,['key','expectedCount','selectedCount','eligibleCount','noExtractedTextCount','unselectedExpectedCount','reportedBrandMentions','withOwnDomainCitation','selectionCoverage','observedMentionRate','observedOwnDomainCitationRate','selected']);
 const c:CellResult={key:key(o.key),expectedCount:integer(o.expectedCount,1,60),selectedCount:integer(o.selectedCount,0,60),eligibleCount:integer(o.eligibleCount,0,60),noExtractedTextCount:integer(o.noExtractedTextCount,0,60),unselectedExpectedCount:integer(o.unselectedExpectedCount,0,60),reportedBrandMentions:integer(o.reportedBrandMentions,0,60),withOwnDomainCitation:integer(o.withOwnDomainCitation,0,60),selectionCoverage:ratio(o.selectionCoverage),observedMentionRate:nullable(o.observedMentionRate,ratio),observedOwnDomainCitationRate:nullable(o.observedOwnDomainCitationRate,ratio),selected:list(o.selected,60,selected)};
 const eligible=c.selected.filter(s=>s.eligible);if(c.selectedCount!==c.selected.length||c.selectedCount>c.expectedCount||c.eligibleCount!==eligible.length||c.noExtractedTextCount!==c.selectedCount-c.eligibleCount||c.unselectedExpectedCount!==c.expectedCount-c.selectedCount||c.reportedBrandMentions!==eligible.filter(s=>s.reportedBrandMentioned).length||c.withOwnDomainCitation!==eligible.filter(s=>s.withOwnDomainCitation).length)return bad();
 ratioMatches(c.selectionCoverage,c.selectedCount,c.expectedCount);
 ratioMatches(c.observedMentionRate,c.reportedBrandMentions,c.eligibleCount,c.key.country!==null);
 ratioMatches(c.observedOwnDomainCitationRate,c.withOwnDomainCitation,c.eligibleCount,c.key.country!==null);
 return c;
}
const catalog='2026-12-23-v1' as const;
function opaqueId(v:unknown){if(typeof v!=='string'||!/^[A-Za-z0-9_-]{1,128}$/.test(v))return bad();return v}
function binding(v:unknown){
 const o=record(v,['workspaceId','projectId','configVersionId','catalogVersionId','connectorId','bindingRevision','providerOrganizationId','providerBrandId','providerPromptId','expectedDomainSha256']);
 return {workspaceId:uuid(o.workspaceId),projectId:uuid(o.projectId),configVersionId:uuid(o.configVersionId),catalogVersionId:one(o.catalogVersionId,[catalog]),connectorId:uuid(o.connectorId),bindingRevision:sha(o.bindingRevision),providerOrganizationId:opaqueId(o.providerOrganizationId),providerBrandId:opaqueId(o.providerBrandId),providerPromptId:uuid(o.providerPromptId),expectedDomainSha256:sha(o.expectedDomainSha256)}
}
export type Metric={ruleId:'M-V1';verdict:'PARTIAL'|'NO_DATA';reason:'REPEATED_OBSERVED_LABEL_SAMPLE'|'NO_REPEATED_KNOWN_CELL';qualifyingCells:CellKey[];eligibleSourceImportIds:string[];complete:false};
function metric(v:unknown,cells:CellResult[]):Metric{
 const o=record(v,['ruleId','verdict','reason','qualifyingCells','eligibleSourceImportIds','complete']);
 const qualifying=cells.filter(c=>c.key.country!==null&&c.eligibleCount>=2),qualIds=qualifying.map(c=>keyId(c.key)),eligible=qualifying.flatMap(c=>c.selected.filter(s=>s.eligible).map(s=>s.importId));
 const m:Metric={ruleId:one(o.ruleId,['M-V1']),verdict:one(o.verdict,['PARTIAL','NO_DATA']),reason:one(o.reason,['REPEATED_OBSERVED_LABEL_SAMPLE','NO_REPEATED_KNOWN_CELL']),qualifyingCells:list(o.qualifyingCells,8,key),eligibleSourceImportIds:list(o.eligibleSourceImportIds,120,uuid),complete:false};
 if(o.complete!==false||m.verdict!==(qualifying.length?'PARTIAL':'NO_DATA')||m.reason!==(qualifying.length?'REPEATED_OBSERVED_LABEL_SAMPLE':'NO_REPEATED_KNOWN_CELL'))return bad();
 const eq=(a:string[],b:string[])=>JSON.stringify([...a].sort())===JSON.stringify([...b].sort());
 if(!eq(m.qualifyingCells.map(keyId),qualIds)||!eq(m.eligibleSourceImportIds,eligible))return bad();return m;
}
const limitations=['authorizesMetricPass','sampleCoverageKnown','historicalBrandDomainVerified','historicalPromptVersionVerified','historicalLanguageVerified','modelVersionVerified'] as const;
export type Result={normalizerRevision:typeof revision;sourceTrust:typeof sampleTrust;binding:ReturnType<typeof binding>;windowStart:string;windowEnd:string;plannedAt:string;declarations:Declarations;declarationTrust:typeof declarationTrust;cells:CellResult[];metric:Metric}&Record<typeof limitations[number],false>;
export function parseResult(v:unknown):Result{
 const o=record(v,['normalizerRevision','sourceTrust','binding','windowStart','windowEnd','plannedAt','declarations','declarationTrust','cells','metric',...limitations]);
 const cells=list(o.cells,8,cellResult),b=binding(o.binding),d=declarations(o.declarations),windowStart=utc(o.windowStart),windowEnd=utc(o.windowEnd),plannedAt=utc(o.plannedAt);
 validateWindow(windowStart,windowEnd,plannedAt);
 const refs=cells.flatMap(c=>c.selected);
 if(cells.length<1||refs.length<1||cells.reduce((n,c)=>n+c.expectedCount,0)>120||cells.some(c=>c.selected.some(s=>ticks(s.observedAt)<ticks(windowStart)||ticks(s.observedAt)>=ticks(windowEnd)||ticks(s.fetchedAt)>ticks(plannedAt)))||d.expectedPromptId!==b.providerPromptId||limitations.some(k=>o[k]!==false))return bad();
 distinct(cells.map(c=>keyId(c.key)));distinct(refs.map(s=>s.importId));distinct(refs.map(s=>s.providerRunId));
 return {normalizerRevision:one(o.normalizerRevision,[revision]),sourceTrust:one(o.sourceTrust,[sampleTrust]),binding:b,windowStart,windowEnd,plannedAt,declarations:d,declarationTrust:one(o.declarationTrust,[declarationTrust]),cells,metric:metric(o.metric,cells),authorizesMetricPass:false,sampleCoverageKnown:false,historicalBrandDomainVerified:false,historicalPromptVersionVerified:false,historicalLanguageVerified:false,modelVersionVerified:false}
}
