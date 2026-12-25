
import {SOURCE,SOURCE_VERSION,REVISION,BINDING,CATALOG,parseReceiptSummary,parseReceipt,parseTrafficRow,verifyReceiptSummary,verifiedReceipt,importSummaryOf,type Receipt,type ReceiptSummary,type ImportRun,type Row} from './canonryTrafficEvents';
import {serpMicros} from './storedSerpAdvanced';
export const trafficSource=SOURCE,trafficKind='CANONRY_TRAFFIC_ROW' as const,trafficRuleId='M-65' as const;
export const isTrafficRule=(id:string)=>id===trafficRuleId;
export const trafficPositive='RETAINED_CANONRY_TRAFFIC_EVENT_CANDIDATE',trafficUnavailable='FRESH_COMPATIBLE_CANONRY_TRAFFIC_EVENTS_REQUIRED',trafficNoWitness='NO_RETAINED_CANONRY_TRAFFIC_EVENT';
const baseMissing=['ACTUAL_CRAWLER_IDENTITY','COMPLETE_TRAFFIC_COVERAGE','INDEPENDENT_MANIFEST_VERIFICATION','INDEPENDENT_NATIVE_REPORT_VERIFICATION','REPRESENTATIVE_TIME_WINDOW'];
export const trafficMissingFor=(reason:string)=>[...baseMissing,...(reason===trafficUnavailable?['FRESH_COMPATIBLE_IMPORT']:reason===trafficNoWitness?['RETAINED_POSITIVE_CANONRY_TRAFFIC_EVENT']:[])].sort();
export type TrafficSourceSnapshot={source:typeof trafficSource;importId:string;configVersionId:string;sourceVersion:typeof SOURCE_VERSION;normalizerRevision:typeof REVISION;bindingRevision:typeof BINDING;normalizedSha256:string;importedAt:string;observationAt:string;ageBasis:'SOURCE_OBSERVED_AT';freshness:'FRESH'|'STALE';sourceTrust:'OWNER_UPLOADED_UNVERIFIED';populationCoverageKnown:false;authorizesMetricPass:false;receiptSummary:ReceiptSummary};
export type TrafficRow=Row;
export type TrafficEvidence={evidenceId:string;source:typeof trafficSource;importId:string;normalizedSha256:string;kind:typeof trafficKind;ordinal:number;sourceTrust:'OWNER_UPLOADED_UNVERIFIED';canonryTrafficRow:TrafficRow};
const invalid=()=>new Error('Несовместимые доказательства сохранённых почасовых наблюдений Canonry');
const obj=(v:unknown,keys:readonly string[])=>{if(!v||typeof v!=='object'||Array.isArray(v))throw invalid();const o=v as Record<string,unknown>;if(Object.keys(o).length!==keys.length||keys.some(k=>!Object.prototype.hasOwnProperty.call(o,k)))throw invalid();return o};
const uuid=(v:unknown)=>{if(typeof v!=='string'||!/^[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}$/.test(v)||v.length!==36)throw invalid();return v};
const sha=(v:unknown)=>{if(typeof v!=='string'||!/^[a-f0-9]{64}$/.test(v)||v.length!==64)throw invalid();return v};
const exact=<T extends string|boolean>(v:unknown,e:T):T=>{if(v!==e)throw invalid();return e};
const one=<T extends string>(v:unknown,e:readonly T[]):T=>{if(typeof v!=='string'||!e.includes(v as T))throw invalid();return v as T};
const int=(v:unknown,min:number,max:number)=>{if(typeof v!=='number'||!Number.isSafeInteger(v)||Object.is(v,-0)||v<min||v>max)throw invalid();return v};
const fixed=(v:unknown)=>{if(typeof v!=='string'||!/^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}\.\d{6}Z$/.test(v)||v.length!==27)throw invalid();serpMicros(v);return v};
const eq=(a:unknown,b:unknown)=>JSON.stringify(a)===JSON.stringify(b);
export function parseTrafficSource(v:unknown,p:string,config:string,created:string,maxAge:number):TrafficSourceSnapshot{
 int(maxAge,1,90);const o=obj(v,['source','importId','configVersionId','sourceVersion','normalizerRevision','bindingRevision','normalizedSha256','importedAt','observationAt','ageBasis','freshness','sourceTrust','populationCoverageKnown','authorizesMetricPass','receiptSummary']),summaryRaw=o.receiptSummary as Record<string,unknown>,workspace=uuid(summaryRaw?.workspaceId),receiptSummary=parseReceiptSummary(summaryRaw,workspace,p),importId=uuid(o.importId),configVersionId=uuid(o.configVersionId),importedAt=fixed(o.importedAt),observationAt=fixed(o.observationAt),freshness=one(o.freshness,['FRESH','STALE']),normalizedSha256=sha(o.normalizedSha256),age=serpMicros(created)-serpMicros(observationAt);
 if(configVersionId!==config||receiptSummary.configVersionId!==config||receiptSummary.receiptId===importId||receiptSummary.normalizedSha256!==normalizedSha256||observationAt!==receiptSummary.windowStart||serpMicros(observationAt)>serpMicros(importedAt)||serpMicros(receiptSummary.windowEnd)>serpMicros(importedAt)||serpMicros(receiptSummary.parsedAt)>serpMicros(importedAt)||serpMicros(importedAt)>serpMicros(created)||freshness!==(age<=BigInt(Math.min(30,maxAge))*86400000000n?'FRESH':'STALE'))throw invalid();
 return {source:exact(o.source,trafficSource),importId,configVersionId,sourceVersion:exact(o.sourceVersion,SOURCE_VERSION),normalizerRevision:exact(o.normalizerRevision,REVISION),bindingRevision:exact(o.bindingRevision,BINDING),normalizedSha256,importedAt,observationAt,ageBasis:exact(o.ageBasis,'SOURCE_OBSERVED_AT'),freshness,sourceTrust:exact(o.sourceTrust,'OWNER_UPLOADED_UNVERIFIED'),populationCoverageKnown:exact(o.populationCoverageKnown,false),authorizesMetricPass:exact(o.authorizesMetricPass,false),receiptSummary}
}
export function pinnedTraffic(source:TrafficSourceSnapshot|undefined,imported:ImportRun|undefined,w:string,p:string,config:string,catalog:string):Receipt|undefined{
 if(!source){if(imported)throw invalid();return undefined}if(!imported||imported.importId!==source.importId||imported.projectId!==p||imported.configVersionId!==config||source.configVersionId!==config||imported.previewId!==imported.receipt.receiptId||imported.importId===imported.previewId||imported.status!=='COMMITTED'||imported.createdAt!==source.importedAt||source.receiptSummary.workspaceId!==w||source.receiptSummary.catalogVersionId!==catalog||catalog!==CATALOG)throw invalid();
 const receipt=parseReceipt(imported.receipt,w,p);if(receipt.configVersionId!==config||serpMicros(receipt.windowStart)>serpMicros(imported.createdAt)||serpMicros(receipt.windowEnd)>serpMicros(imported.createdAt)||receipt.rows.some(row=>serpMicros(row.tsHour)>serpMicros(imported.createdAt))||serpMicros(receipt.parsedAt)>serpMicros(imported.createdAt)||!eq(importSummaryOf({...imported,receipt}).receipt,source.receiptSummary))throw invalid();return receipt
}
export async function verifySelectedTraffic(source:TrafficSourceSnapshot,imported:ImportRun,w:string,p:string,currentOriginHash?:string){
 if(source.receiptSummary.workspaceId!==w||currentOriginHash!==undefined&&source.receiptSummary.expectedOriginSha256!==currentOriginHash)throw invalid();await verifyReceiptSummary(source.receiptSummary);await verifiedReceipt(parseReceipt(imported.receipt,w,p));return pinnedTraffic(source,imported,w,p,source.configVersionId,source.receiptSummary.catalogVersionId)!
}
export function trafficRows(receipt:Receipt):TrafficRow[]{return receipt.rows}
export function deriveTraffic(source:TrafficSourceSnapshot|undefined,rows:TrafficRow[]){
 if(!source&&rows.length||rows.length>100||source&&rows.length!==source.receiptSummary.counts.retainedCount)throw invalid();
 const refs=source?.freshness==='FRESH'?rows.map(r=>r.ordinal):[],reason=source?.freshness!=='FRESH'?trafficUnavailable:refs.length?trafficPositive:trafficNoWitness;
 return {verdict:refs.length?'PARTIAL' as const:'NO_DATA' as const,reasonCodes:[reason],missingSources:trafficMissingFor(reason),refs,matchedEvidenceCount:refs.length,omittedEvidenceCount:0}
}
export function parseTrafficEvidence(v:unknown,source:TrafficSourceSnapshot):TrafficEvidence{
 const o=obj(v,['evidenceId','source','importId','normalizedSha256','kind','ordinal','sourceTrust','canonryTrafficRow']),canonryTrafficRow=parseTrafficRow(o.canonryTrafficRow,source.receiptSummary),ordinal=int(o.ordinal,1,source.receiptSummary.counts.nativeEventRowsCount);
 if(o.importId!==source.importId||o.normalizedSha256!==source.normalizedSha256||ordinal!==canonryTrafficRow.ordinal||source.freshness!=='FRESH')throw invalid();return {evidenceId:uuid(o.evidenceId),source:exact(o.source,trafficSource),importId:source.importId,normalizedSha256:source.normalizedSha256,kind:exact(o.kind,trafficKind),ordinal,sourceTrust:exact(o.sourceTrust,'OWNER_UPLOADED_UNVERIFIED'),canonryTrafficRow}
}
export function matchesTrafficEvidence(e:TrafficEvidence,rows:TrafficRow[]){return rows.some(r=>r.ordinal===e.ordinal&&eq(r,e.canonryTrafficRow))}
