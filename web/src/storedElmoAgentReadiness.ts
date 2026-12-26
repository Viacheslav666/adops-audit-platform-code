
import {SOURCE,SOURCE_VERSION,REVISION,BINDING,CATALOG,parseReceiptSummary,parseReceipt,parsePage,originSha,projectOrigin,verifyReceiptSummary,verifiedReceipt,importSummaryOf,type Receipt,type ReceiptSummary,type ImportRun,type Row} from './elmoAgentReadiness';
import {serpMicros} from './storedSerpAdvanced';
export const readinessSource=SOURCE,readinessKind='ELMO_AGENT_READINESS_ROW' as const,readinessRuleId='M-66' as const;
export const isReadinessRule=(id:string)=>id===readinessRuleId;
export const readinessPositive='RETAINED_ELMO_AGENT_READINESS_PAGE_CANDIDATE',readinessUnavailable='FRESH_COMPATIBLE_ELMO_AGENT_READINESS_REQUIRED',readinessNoWitness='NO_RETAINED_ELMO_AGENT_READINESS_PAGE';
const baseMissing=['ACTUAL_PAGE_CONTENT','BROWSER_RENDER_COMPARISON','IMPORTANT_FACT_VERIFICATION','INDEPENDENT_NATIVE_REPORT_VERIFICATION','REPRESENTATIVE_PAGE_COVERAGE'];
export const readinessMissingFor=(reason:string)=>[...baseMissing,...(reason===readinessUnavailable?['FRESH_COMPATIBLE_IMPORT']:reason===readinessNoWitness?['RETAINED_AFFECTED_PAGE_REFERENCE']:[])].sort();
export type ReadinessSourceSnapshot={source:typeof readinessSource;importId:string;configVersionId:string;sourceVersion:typeof SOURCE_VERSION;normalizerRevision:typeof REVISION;bindingRevision:typeof BINDING;normalizedSha256:string;importedAt:string;observationAt:string;ageBasis:'OWNER_DECLARED_REPORT_END';freshness:'FRESH'|'STALE';sourceTrust:'OWNER_UPLOADED_UNVERIFIED';populationCoverageKnown:false;authorizesMetricPass:false;receiptSummary:ReceiptSummary};
export type ReadinessRow=Row;
export type ReadinessEvidence={evidenceId:string;source:typeof readinessSource;importId:string;normalizedSha256:string;kind:typeof readinessKind;ordinal:number;sourceTrust:'OWNER_UPLOADED_UNVERIFIED';elmoAgentReadinessRow:ReadinessRow};
const invalid=()=>new Error('Несовместимые ссылки Elmo Agent Readiness');
const obj=(v:unknown,keys:readonly string[])=>{if(!v||typeof v!=='object'||Array.isArray(v))throw invalid();const o=v as Record<string,unknown>;if(Object.keys(o).length!==keys.length||keys.some(k=>!Object.prototype.hasOwnProperty.call(o,k)))throw invalid();return o};
const uuid=(v:unknown)=>{if(typeof v!=='string'||!/^[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}$/.test(v)||v.length!==36)throw invalid();return v};
const sha=(v:unknown)=>{if(typeof v!=='string'||!/^[a-f0-9]{64}$/.test(v)||v.length!==64)throw invalid();return v};
const exact=<T extends string|boolean>(v:unknown,e:T):T=>{if(v!==e)throw invalid();return e};
const one=<T extends string>(v:unknown,e:readonly T[]):T=>{if(typeof v!=='string'||!e.includes(v as T))throw invalid();return v as T};
const int=(v:unknown,min:number,max:number)=>{if(typeof v!=='number'||!Number.isSafeInteger(v)||Object.is(v,-0)||v<min||v>max)throw invalid();return v};
const fixed=(v:unknown)=>{if(typeof v!=='string'||!/^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}\.\d{6}Z$/.test(v)||v.length!==27)throw invalid();serpMicros(v);return v};
const eq=(a:unknown,b:unknown)=>JSON.stringify(a)===JSON.stringify(b);
export function parseReadinessSource(v:unknown,p:string,config:string,created:string,maxAge:number):ReadinessSourceSnapshot{
 int(maxAge,1,90);const o=obj(v,['source','importId','configVersionId','sourceVersion','normalizerRevision','bindingRevision','normalizedSha256','importedAt','observationAt','ageBasis','freshness','sourceTrust','populationCoverageKnown','authorizesMetricPass','receiptSummary']),summaryRaw=o.receiptSummary as Record<string,unknown>,workspace=uuid(summaryRaw?.workspaceId),receiptSummary=parseReceiptSummary(summaryRaw,workspace,p),importId=uuid(o.importId),configVersionId=uuid(o.configVersionId),importedAt=fixed(o.importedAt),observationAt=fixed(o.observationAt),freshness=one(o.freshness,['FRESH','STALE']),normalizedSha256=sha(o.normalizedSha256),age=serpMicros(created)-serpMicros(observationAt);
 if(configVersionId!==config||receiptSummary.configVersionId!==config||receiptSummary.receiptId===importId||receiptSummary.normalizedSha256!==normalizedSha256||observationAt!==receiptSummary.auditedAt||serpMicros(observationAt)>serpMicros(importedAt)||serpMicros(receiptSummary.parsedAt)>serpMicros(importedAt)||serpMicros(importedAt)>serpMicros(created)||freshness!==(age<=BigInt(Math.min(30,maxAge))*86400000000n?'FRESH':'STALE'))throw invalid();
 return {source:exact(o.source,readinessSource),importId,configVersionId,sourceVersion:exact(o.sourceVersion,SOURCE_VERSION),normalizerRevision:exact(o.normalizerRevision,REVISION),bindingRevision:exact(o.bindingRevision,BINDING),normalizedSha256,importedAt,observationAt,ageBasis:exact(o.ageBasis,'OWNER_DECLARED_REPORT_END'),freshness,sourceTrust:exact(o.sourceTrust,'OWNER_UPLOADED_UNVERIFIED'),populationCoverageKnown:exact(o.populationCoverageKnown,false),authorizesMetricPass:exact(o.authorizesMetricPass,false),receiptSummary}
}
export function pinnedReadiness(source:ReadinessSourceSnapshot|undefined,imported:ImportRun|undefined,w:string,p:string,config:string,catalog:string):Receipt|undefined{
 if(!source){if(imported)throw invalid();return undefined}if(!imported||imported.importId!==source.importId||imported.projectId!==p||imported.configVersionId!==config||source.configVersionId!==config||imported.previewId!==imported.receipt.receiptId||imported.importId===imported.previewId||imported.status!=='COMMITTED'||imported.createdAt!==source.importedAt||source.receiptSummary.workspaceId!==w||source.receiptSummary.catalogVersionId!==catalog||catalog!==CATALOG)throw invalid();
 const receipt=parseReceipt(imported.receipt,w,p);if(receipt.configVersionId!==config||serpMicros(receipt.auditedAt)>serpMicros(imported.createdAt)||serpMicros(receipt.parsedAt)>serpMicros(imported.createdAt)||!eq(importSummaryOf({...imported,receipt}).receipt,source.receiptSummary))throw invalid();return receipt
}
export async function verifySelectedReadiness(source:ReadinessSourceSnapshot,imported:ImportRun,w:string,p:string,currentOrigin?:string){
 if(source.receiptSummary.workspaceId!==w||currentOrigin!==undefined&&(projectOrigin(currentOrigin)!==currentOrigin||source.receiptSummary.expectedOriginSha256!==await originSha(currentOrigin)||imported.receipt.pages[0]?.pageUrlSha256!==await originSha(currentOrigin+'/')))throw invalid();await verifyReceiptSummary(source.receiptSummary);await verifiedReceipt(parseReceipt(imported.receipt,w,p));return pinnedReadiness(source,imported,w,p,source.configVersionId,source.receiptSummary.catalogVersionId)!
}
export function readinessRows(receipt:Receipt):ReadinessRow[]{return receipt.rows}
export function deriveReadiness(source:ReadinessSourceSnapshot|undefined,rows:ReadinessRow[]){
 if(!source&&rows.length||rows.length>100||source&&rows.length!==source.receiptSummary.affectedPageCount)throw invalid();
 const refs=source?.freshness==='FRESH'?rows.map(r=>r.ordinal):[],reason=source?.freshness!=='FRESH'?readinessUnavailable:refs.length?readinessPositive:readinessNoWitness;
 return {verdict:refs.length?'PARTIAL' as const:'NO_DATA' as const,reasonCodes:[reason],missingSources:readinessMissingFor(reason),refs,matchedEvidenceCount:refs.length,omittedEvidenceCount:0}
}
export function parseReadinessEvidence(v:unknown,source:ReadinessSourceSnapshot):ReadinessEvidence{
 const o=obj(v,['evidenceId','source','importId','normalizedSha256','kind','ordinal','sourceTrust','elmoAgentReadinessRow']),elmoAgentReadinessRow=parsePage(o.elmoAgentReadinessRow,source.receiptSummary.sampledPageCount),ordinal=int(o.ordinal,1,source.receiptSummary.sampledPageCount);
 if(o.importId!==source.importId||o.normalizedSha256!==source.normalizedSha256||ordinal!==elmoAgentReadinessRow.ordinal||source.freshness!=='FRESH')throw invalid();return {evidenceId:uuid(o.evidenceId),source:exact(o.source,readinessSource),importId:source.importId,normalizedSha256:source.normalizedSha256,kind:exact(o.kind,readinessKind),ordinal,sourceTrust:exact(o.sourceTrust,'OWNER_UPLOADED_UNVERIFIED'),elmoAgentReadinessRow}
}
export function matchesReadinessEvidence(e:ReadinessEvidence,rows:ReadinessRow[]){return rows.some(r=>r.ordinal===e.ordinal&&eq(r,e.elmoAgentReadinessRow))}
