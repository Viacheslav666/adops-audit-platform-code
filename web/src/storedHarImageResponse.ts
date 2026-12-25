
import {SOURCE,SOURCE_VERSION,REVISION,BINDING,CATALOG,parseReceiptSummary,parseReceipt,verifyReceiptSummary,verifiedReceipt,importSummaryOf,type Receipt,type ReceiptSummary,type ImportRun,type Row} from './harImageResponse';
import {serpMicros} from './storedSerpAdvanced';
export const harSource=SOURCE,harKind='HAR_IMAGE_RESPONSE_ROW' as const,harRuleId='M-07' as const;
export const isHarRule=(id:string)=>id===harRuleId;
export const harPositive='RETAINED_HAR_IMAGE_RESPONSE_CANDIDATE',harUnavailable='FRESH_COMPATIBLE_HAR_IMAGE_RESPONSE_REQUIRED',harNoWitness='NO_RETAINED_HAR_IMAGE_RESPONSE';
const baseMissing=['DOM_IMAGE_MEMBERSHIP','FINAL_RESOURCE_AND_MIME_VERIFICATION','IMAGE_DECODE_AND_NATURAL_WIDTH','INDEPENDENT_REPORT_VERIFICATION','LAZY_LOAD_AND_VIEWPORT_COVERAGE','REPEATED_CLEAN_CONTEXT','REPRESENTATIVE_COVERAGE'];
export const harMissingFor=(reason:string)=>[...baseMissing,...(reason===harUnavailable?['FRESH_COMPATIBLE_IMPORT']:reason===harNoWitness?['RETAINED_POSITIVE_HAR_IMAGE_RESPONSE']:[])].sort();
export type HarSourceSnapshot={source:typeof harSource;importId:string;configVersionId:string;sourceVersion:typeof SOURCE_VERSION;normalizerRevision:typeof REVISION;bindingRevision:typeof BINDING;normalizedSha256:string;importedAt:string;observationAt:string;ageBasis:'SOURCE_OBSERVED_AT';freshness:'FRESH'|'STALE';sourceTrust:'OWNER_UPLOADED_UNVERIFIED';populationCoverageKnown:false;authorizesMetricPass:false;receiptSummary:ReceiptSummary};
export type HarRow=Row;
export type HarEvidence={evidenceId:string;source:typeof harSource;importId:string;normalizedSha256:string;kind:typeof harKind;ordinal:number;sourceTrust:'OWNER_UPLOADED_UNVERIFIED';harImageResponseRow:HarRow};
const invalid=()=>new Error('Несовместимые доказательства сохранённой диагностики доставки HAR');
const obj=(v:unknown,keys:readonly string[])=>{if(!v||typeof v!=='object'||Array.isArray(v))throw invalid();const o=v as Record<string,unknown>;if(Object.keys(o).length!==keys.length||keys.some(k=>!Object.prototype.hasOwnProperty.call(o,k)))throw invalid();return o};
const uuid=(v:unknown)=>{if(typeof v!=='string'||!/^[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}$/.test(v)||v.length!==36)throw invalid();return v};
const sha=(v:unknown)=>{if(typeof v!=='string'||!/^[a-f0-9]{64}$/.test(v)||v.length!==64)throw invalid();return v};
const nonemptySha=(v:unknown)=>{const s=sha(v);if(s==='e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855')throw invalid();return s};
const exact=<T extends string|boolean>(v:unknown,e:T):T=>{if(v!==e)throw invalid();return e};
const one=<T extends string>(v:unknown,e:readonly T[]):T=>{if(typeof v!=='string'||!e.includes(v as T))throw invalid();return v as T};
const int=(v:unknown,min:number,max:number)=>{if(typeof v!=='number'||!Number.isSafeInteger(v)||Object.is(v,-0)||v<min||v>max)throw invalid();return v};
const fixed=(v:unknown)=>{if(typeof v!=='string'||!/^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}\.\d{6}Z$/.test(v)||v.length!==27)throw invalid();serpMicros(v);return v};
const eq=(a:unknown,b:unknown)=>JSON.stringify(a)===JSON.stringify(b);
export function parseHarSource(v:unknown,p:string,config:string,created:string,maxAge:number):HarSourceSnapshot{
 int(maxAge,1,90);const o=obj(v,['source','importId','configVersionId','sourceVersion','normalizerRevision','bindingRevision','normalizedSha256','importedAt','observationAt','ageBasis','freshness','sourceTrust','populationCoverageKnown','authorizesMetricPass','receiptSummary']),summaryRaw=o.receiptSummary as Record<string,unknown>,workspace=uuid(summaryRaw?.workspaceId),receiptSummary=parseReceiptSummary(summaryRaw,workspace,p),importId=uuid(o.importId),configVersionId=uuid(o.configVersionId),importedAt=fixed(o.importedAt),observationAt=fixed(o.observationAt),freshness=one(o.freshness,['FRESH','STALE']),normalizedSha256=sha(o.normalizedSha256),age=serpMicros(created)-serpMicros(observationAt);
 if(configVersionId!==config||receiptSummary.configVersionId!==config||receiptSummary.receiptId===importId||receiptSummary.normalizedSha256!==normalizedSha256||observationAt!==receiptSummary.documentStartedAt||serpMicros(observationAt)>serpMicros(importedAt)||serpMicros(receiptSummary.pageStartedAt)>serpMicros(importedAt)||serpMicros(receiptSummary.parsedAt)>serpMicros(importedAt)||serpMicros(importedAt)>serpMicros(created)||freshness!==(age<=BigInt(Math.min(30,maxAge))*86400000000n?'FRESH':'STALE'))throw invalid();
 return {source:exact(o.source,harSource),importId,configVersionId,sourceVersion:exact(o.sourceVersion,SOURCE_VERSION),normalizerRevision:exact(o.normalizerRevision,REVISION),bindingRevision:exact(o.bindingRevision,BINDING),normalizedSha256,importedAt,observationAt,ageBasis:exact(o.ageBasis,'SOURCE_OBSERVED_AT'),freshness,sourceTrust:exact(o.sourceTrust,'OWNER_UPLOADED_UNVERIFIED'),populationCoverageKnown:exact(o.populationCoverageKnown,false),authorizesMetricPass:exact(o.authorizesMetricPass,false),receiptSummary}
}
export function pinnedHar(source:HarSourceSnapshot|undefined,imported:ImportRun|undefined,w:string,p:string,config:string,catalog:string):Receipt|undefined{
 if(!source){if(imported)throw invalid();return undefined}if(!imported||imported.importId!==source.importId||imported.projectId!==p||imported.configVersionId!==config||source.configVersionId!==config||imported.previewId!==imported.receipt.receiptId||imported.importId===imported.previewId||imported.status!=='COMMITTED'||imported.createdAt!==source.importedAt||source.receiptSummary.workspaceId!==w||source.receiptSummary.catalogVersionId!==catalog||catalog!==CATALOG)throw invalid();
 const receipt=parseReceipt(imported.receipt,w,p);if(receipt.configVersionId!==config||serpMicros(receipt.documentStartedAt)>serpMicros(imported.createdAt)||serpMicros(receipt.pageStartedAt)>serpMicros(imported.createdAt)||receipt.rows.some(row=>serpMicros(row.startedAt)>serpMicros(imported.createdAt))||serpMicros(receipt.parsedAt)>serpMicros(imported.createdAt)||!eq(importSummaryOf({...imported,receipt}).receipt,source.receiptSummary))throw invalid();return receipt
}
export async function verifySelectedHar(source:HarSourceSnapshot,imported:ImportRun,w:string,p:string,currentOriginHash?:string){
 if(source.receiptSummary.workspaceId!==w||currentOriginHash!==undefined&&source.receiptSummary.expectedOriginSha256!==currentOriginHash)throw invalid();await verifyReceiptSummary(source.receiptSummary);await verifiedReceipt(parseReceipt(imported.receipt,w,p));return pinnedHar(source,imported,w,p,source.configVersionId,source.receiptSummary.catalogVersionId)!
}
export function harRows(receipt:Receipt):HarRow[]{return receipt.rows}
export function deriveHar(source:HarSourceSnapshot|undefined,rows:HarRow[]){
 if(!source&&rows.length||rows.length>100||source&&rows.length!==source.receiptSummary.counts.retainedCount)throw invalid();
 const refs=source?.freshness==='FRESH'?rows.map(r=>r.ordinal):[],reason=source?.freshness!=='FRESH'?harUnavailable:refs.length?harPositive:harNoWitness;
 return {verdict:refs.length?'PARTIAL' as const:'NO_DATA' as const,reasonCodes:[reason],missingSources:harMissingFor(reason),refs,matchedEvidenceCount:refs.length,omittedEvidenceCount:0}
}
export function parseHarEvidence(v:unknown,source:HarSourceSnapshot):HarEvidence{
 const o=obj(v,['evidenceId','source','importId','normalizedSha256','kind','ordinal','sourceTrust','harImageResponseRow']),r=obj(o.harImageResponseRow,['ordinal','resourceUrlSha256','startedAt','reportedStatus']),startedAt=fixed(r.startedAt),ordinal=int(o.ordinal,1,source.receiptSummary.counts.nativeEntriesCount),anchor=serpMicros(source.observationAt);
 if(r.reportedStatus!==404&&r.reportedStatus!==410||startedAt.slice(23,26)!=='000'||serpMicros(startedAt)<anchor||serpMicros(startedAt)>anchor+3600000000n||serpMicros(startedAt)>serpMicros(source.importedAt)||ordinal===source.receiptSummary.documentOrdinal)throw invalid();
 const harImageResponseRow:HarRow={ordinal:int(r.ordinal,1,source.receiptSummary.counts.nativeEntriesCount),resourceUrlSha256:nonemptySha(r.resourceUrlSha256),startedAt,reportedStatus:r.reportedStatus};
 if(o.importId!==source.importId||o.normalizedSha256!==source.normalizedSha256||ordinal!==harImageResponseRow.ordinal||source.freshness!=='FRESH')throw invalid();return {evidenceId:uuid(o.evidenceId),source:exact(o.source,harSource),importId:source.importId,normalizedSha256:source.normalizedSha256,kind:exact(o.kind,harKind),ordinal,sourceTrust:exact(o.sourceTrust,'OWNER_UPLOADED_UNVERIFIED'),harImageResponseRow}
}
export function matchesHarEvidence(e:HarEvidence,rows:HarRow[]){return rows.some(r=>r.ordinal===e.ordinal&&eq(r,e.harImageResponseRow))}
