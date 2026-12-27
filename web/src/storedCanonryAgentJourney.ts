import {SOURCE,SOURCE_VERSION,REVISION,BINDING,CATALOG,parseReceiptSummary,parseReceipt,parseJourneyRow,originSha,projectOrigin,verifyReceiptSummary,verifiedReceipt,importSummaryOf,type Receipt,type ReceiptSummary,type ImportRun,type Row} from './canonryAgentJourney';
import {serpMicros} from './storedSerpAdvanced';
export const journeySource=SOURCE,journeyKind='CANONRY_AGENT_EVENT_ROW' as const,journeyRuleId='S-02' as const;
export const isJourneyRule=(id:string)=>id===journeyRuleId;
export const journeyPositive='RETAINED_CANONRY_AGENT_JOURNEY_ERROR_SEQUENCE',journeyUnavailable='FRESH_COMPATIBLE_CANONRY_AGENT_JOURNEY_REQUIRED',journeyNoWitness='RETAINED_CANONRY_AGENT_JOURNEY_SEQUENCE_INSUFFICIENT',journeyNoError='NO_REPORTED_CANONRY_AGENT_JOURNEY_HTTP_ERROR';
const baseMissing=['ACTUAL_AGENT_AUTHENTICATION','ACTUAL_HTTP_RESPONSE_VERIFICATION','ACTUAL_TASK_SESSION_CONTINUITY','INDEPENDENT_NATIVE_REPORT_VERIFICATION','REPRESENTATIVE_SEQUENCE_COVERAGE'];
export const journeyMissingFor=(reason:string)=>[...baseMissing,...(reason===journeyUnavailable?['FRESH_COMPATIBLE_IMPORT']:reason===journeyNoWitness?['REPORTED_VERIFIED_SEQUENCE']:reason===journeyNoError?['RETAINED_REPORTED_HTTP_ERROR']:[])].sort();
export type JourneySourceSnapshot={source:typeof journeySource;importId:string;configVersionId:string;sourceVersion:typeof SOURCE_VERSION;normalizerRevision:typeof REVISION;bindingRevision:typeof BINDING;normalizedSha256:string;importedAt:string;observationAt:string;ageBasis:'OWNER_DECLARED_JOURNEY_WINDOW_START';freshness:'FRESH'|'STALE';sourceTrust:'OWNER_UPLOADED_UNVERIFIED';populationCoverageKnown:false;authorizesMetricPass:false;receiptSummary:ReceiptSummary};
export type JourneyRow=Row;
export type JourneyEvidence={evidenceId:string;source:typeof journeySource;importId:string;normalizedSha256:string;kind:typeof journeyKind;ordinal:number;sourceTrust:'OWNER_UPLOADED_UNVERIFIED';canonryAgentJourneyRow:JourneyRow};
const invalid=()=>new Error('Несовместимые ссылки Canonry Agent Journey');
const obj=(v:unknown,keys:readonly string[])=>{if(!v||typeof v!=='object'||Array.isArray(v))throw invalid();const o=v as Record<string,unknown>;if(Object.keys(o).length!==keys.length||keys.some(k=>!Object.prototype.hasOwnProperty.call(o,k)))throw invalid();return o};
const uuid=(v:unknown)=>{if(typeof v!=='string'||!/^[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}$/.test(v)||v.length!==36)throw invalid();return v};
const sha=(v:unknown)=>{if(typeof v!=='string'||!/^[a-f0-9]{64}$/.test(v)||v.length!==64)throw invalid();return v};
const exact=<T extends string|boolean>(v:unknown,e:T):T=>{if(v!==e)throw invalid();return e};
const one=<T extends string>(v:unknown,e:readonly T[]):T=>{if(typeof v!=='string'||!e.includes(v as T))throw invalid();return v as T};
const int=(v:unknown,min:number,max:number)=>{if(typeof v!=='number'||!Number.isSafeInteger(v)||Object.is(v,-0)||v<min||v>max)throw invalid();return v};
const fixed=(v:unknown)=>{if(typeof v!=='string'||!/^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}\.\d{6}Z$/.test(v)||v.length!==27)throw invalid();serpMicros(v);return v};
const eq=(a:unknown,b:unknown)=>JSON.stringify(a)===JSON.stringify(b);
export function parseJourneySource(v:unknown,p:string,config:string,created:string,maxAge:number):JourneySourceSnapshot{
 int(maxAge,1,90);const o=obj(v,['source','importId','configVersionId','sourceVersion','normalizerRevision','bindingRevision','normalizedSha256','importedAt','observationAt','ageBasis','freshness','sourceTrust','populationCoverageKnown','authorizesMetricPass','receiptSummary']),summaryRaw=o.receiptSummary as Record<string,unknown>,workspace=uuid(summaryRaw?.workspaceId),receiptSummary=parseReceiptSummary(summaryRaw,workspace,p),importId=uuid(o.importId),configVersionId=uuid(o.configVersionId),importedAt=fixed(o.importedAt),observationAt=fixed(o.observationAt),freshness=one(o.freshness,['FRESH','STALE']),normalizedSha256=sha(o.normalizedSha256),age=serpMicros(created)-serpMicros(observationAt);
 if(configVersionId!==config||receiptSummary.configVersionId!==config||receiptSummary.receiptId===importId||receiptSummary.normalizedSha256!==normalizedSha256||observationAt!==receiptSummary.windowStart||serpMicros(receiptSummary.windowEnd)>serpMicros(importedAt)||serpMicros(receiptSummary.parsedAt)>serpMicros(importedAt)||serpMicros(importedAt)>serpMicros(created)||freshness!==(age<=BigInt(Math.min(30,maxAge))*86400000000n?'FRESH':'STALE'))throw invalid();
 return {source:exact(o.source,journeySource),importId,configVersionId,sourceVersion:exact(o.sourceVersion,SOURCE_VERSION),normalizerRevision:exact(o.normalizerRevision,REVISION),bindingRevision:exact(o.bindingRevision,BINDING),normalizedSha256,importedAt,observationAt,ageBasis:exact(o.ageBasis,'OWNER_DECLARED_JOURNEY_WINDOW_START'),freshness,sourceTrust:exact(o.sourceTrust,'OWNER_UPLOADED_UNVERIFIED'),populationCoverageKnown:exact(o.populationCoverageKnown,false),authorizesMetricPass:exact(o.authorizesMetricPass,false),receiptSummary}
}
export function pinnedJourney(source:JourneySourceSnapshot|undefined,imported:ImportRun|undefined,w:string,p:string,config:string,catalog:string):Receipt|undefined{
 if(!source){if(imported)throw invalid();return undefined}if(!imported||imported.importId!==source.importId||imported.projectId!==p||imported.configVersionId!==config||source.configVersionId!==config||imported.previewId!==imported.receipt.receiptId||imported.importId===imported.previewId||imported.status!=='COMMITTED'||imported.createdAt!==source.importedAt||source.receiptSummary.workspaceId!==w||source.receiptSummary.catalogVersionId!==catalog||catalog!==CATALOG)throw invalid();
 const receipt=parseReceipt(imported.receipt,w,p);if(receipt.configVersionId!==config||serpMicros(receipt.windowEnd)>serpMicros(imported.createdAt)||serpMicros(receipt.parsedAt)>serpMicros(imported.createdAt)||!eq(importSummaryOf({...imported,receipt}).receipt,source.receiptSummary))throw invalid();return receipt
}
export async function verifySelectedJourney(source:JourneySourceSnapshot,imported:ImportRun,w:string,p:string,currentOrigin?:string){
 if(source.receiptSummary.workspaceId!==w||currentOrigin!==undefined&&(projectOrigin(currentOrigin)!==currentOrigin||source.receiptSummary.expectedOriginSha256!==await originSha(currentOrigin)))throw invalid();await verifyReceiptSummary(source.receiptSummary);await verifiedReceipt(parseReceipt(imported.receipt,w,p));return pinnedJourney(source,imported,w,p,source.configVersionId,source.receiptSummary.catalogVersionId)!
}
export function journeyRows(receipt:Receipt):JourneyRow[]{return receipt.rows}
export function deriveJourney(source:JourneySourceSnapshot|undefined,rows:JourneyRow[]){
 if(!source){if(rows.length)throw invalid();return {verdict:'NO_DATA' as const,reasonCodes:[journeyUnavailable],missingSources:journeyMissingFor(journeyUnavailable),refs:[] as number[],firstErrorOrdinal:null,matchedEvidenceCount:0,omittedEvidenceCount:0}}
 const summary=source.receiptSummary;
 if(rows.length!==summary.reportedEventCount)throw invalid();
 const exactRows=rows.map(r=>parseJourneyRow(r,summary));
 if(exactRows.some((r,i)=>r.ordinal!==i+1||i>0&&(serpMicros(r.observedAt)<=serpMicros(exactRows[i-1]!.observedAt)||serpMicros(r.observedAt)-serpMicros(exactRows[i-1]!.observedAt)>=1800000000n))||exactRows[0]?.observedAt!==summary.reportedStartedAt||exactRows.at(-1)?.observedAt!==summary.reportedEndedAt||exactRows.filter(r=>r.reportedStatus>=400&&r.reportedStatus<=599).length!==summary.reportedErrorCount)throw invalid();
 const qualifying=exactRows.length>=2&&exactRows.every(r=>r.reportedMethod==='GET'&&r.reportedVerificationStatus==='verified'&&r.reportedTrust==='verified'&&eq(r.reportedTrustReasons,['ip-in-published-list','documented-user-agent'])&&r.verificationManifestSha256!==null);
 const first=exactRows.find(r=>r.reportedStatus>=400&&r.reportedStatus<=599);
 const reason=source.freshness!=='FRESH'?journeyUnavailable:!qualifying?journeyNoWitness:!first?journeyNoError:journeyPositive;
 const refs=reason===journeyPositive?exactRows.map(r=>r.ordinal):[];
 return {verdict:refs.length?'PARTIAL' as const:'NO_DATA' as const,reasonCodes:[reason],missingSources:journeyMissingFor(reason),refs,firstErrorOrdinal:reason===journeyPositive?first!.ordinal:null,matchedEvidenceCount:refs.length,omittedEvidenceCount:0}
}
export function parseJourneyEvidence(v:unknown,source:JourneySourceSnapshot):JourneyEvidence{
 const o=obj(v,['evidenceId','source','importId','normalizedSha256','kind','ordinal','sourceTrust','canonryAgentJourneyRow']),ordinal=int(o.ordinal,1,source.receiptSummary.reportedEventCount),canonryAgentJourneyRow=parseJourneyRow(o.canonryAgentJourneyRow,source.receiptSummary);
 if(o.importId!==source.importId||o.normalizedSha256!==source.normalizedSha256||ordinal!==canonryAgentJourneyRow.ordinal||source.freshness!=='FRESH')throw invalid();return {evidenceId:uuid(o.evidenceId),source:exact(o.source,journeySource),importId:source.importId,normalizedSha256:source.normalizedSha256,kind:exact(o.kind,journeyKind),ordinal,sourceTrust:exact(o.sourceTrust,'OWNER_UPLOADED_UNVERIFIED'),canonryAgentJourneyRow}
}
export function matchesJourneyEvidence(e:JourneyEvidence,rows:JourneyRow[]){return rows.some(r=>r.ordinal===e.ordinal&&eq(r,e.canonryAgentJourneyRow))}
