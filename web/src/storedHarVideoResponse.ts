
import {SOURCE,SOURCE_VERSION,REVISION,BINDING,CATALOG,parseReceiptSummary,parseReceipt,parseVideoRow,originSha,projectOrigin,verifyReceiptSummary,verifiedReceipt,importSummaryOf,type Receipt,type ReceiptSummary,type ImportRun,type Row} from './harVideoResponse';
import {serpMicros} from './storedSerpAdvanced';
export const videoSource=SOURCE,videoKind='HAR_VIDEO_RESPONSE_ROW' as const,videoRuleId='M-68' as const;
export const isVideoRule=(id:string)=>id===videoRuleId;
export const videoPositive='RETAINED_HAR_VIDEO_RESPONSE_CANDIDATE',videoUnavailable='FRESH_COMPATIBLE_HAR_VIDEO_RESPONSE_REQUIRED',videoNoWitness='NO_RETAINED_HAR_VIDEO_RESPONSE_ROW';
const baseMissing=['ACTUAL_BOT_ACCESS','ACTUAL_DOM_LINKS','ACTUAL_VIDEO_PLAYBACK','INDEPENDENT_NATIVE_REPORT_VERIFICATION','REPRESENTATIVE_ASSET_COVERAGE','VERIFIED_WIRE_HTTP_AND_MIME'];
export const videoMissingFor=(reason:string)=>[...baseMissing,...(reason===videoUnavailable?['FRESH_COMPATIBLE_IMPORT']:reason===videoNoWitness?['RETAINED_REPORTED_VIDEO_RESPONSE']:[])].sort();
export type VideoSourceSnapshot={source:typeof videoSource;importId:string;configVersionId:string;sourceVersion:typeof SOURCE_VERSION;normalizerRevision:typeof REVISION;bindingRevision:typeof BINDING;normalizedSha256:string;importedAt:string;observationAt:string;ageBasis:'OWNER_DECLARED_HAR_CAPTURE_ANCHOR';freshness:'FRESH'|'STALE';sourceTrust:'OWNER_UPLOADED_UNVERIFIED';populationCoverageKnown:false;authorizesMetricPass:false;receiptSummary:ReceiptSummary};
export type VideoRow=Row;
export type VideoEvidence={evidenceId:string;source:typeof videoSource;importId:string;normalizedSha256:string;kind:typeof videoKind;ordinal:number;sourceTrust:'OWNER_UPLOADED_UNVERIFIED';harVideoResponseRow:VideoRow};
const invalid=()=>new Error('Несовместимые ссылки HAR Video Response');
const obj=(v:unknown,keys:readonly string[])=>{if(!v||typeof v!=='object'||Array.isArray(v))throw invalid();const o=v as Record<string,unknown>;if(Object.keys(o).length!==keys.length||keys.some(k=>!Object.prototype.hasOwnProperty.call(o,k)))throw invalid();return o};
const uuid=(v:unknown)=>{if(typeof v!=='string'||!/^[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}$/.test(v)||v.length!==36)throw invalid();return v};
const sha=(v:unknown)=>{if(typeof v!=='string'||!/^[a-f0-9]{64}$/.test(v)||v.length!==64)throw invalid();return v};
const exact=<T extends string|boolean>(v:unknown,e:T):T=>{if(v!==e)throw invalid();return e};
const one=<T extends string>(v:unknown,e:readonly T[]):T=>{if(typeof v!=='string'||!e.includes(v as T))throw invalid();return v as T};
const int=(v:unknown,min:number,max:number)=>{if(typeof v!=='number'||!Number.isSafeInteger(v)||Object.is(v,-0)||v<min||v>max)throw invalid();return v};
const fixed=(v:unknown)=>{if(typeof v!=='string'||!/^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}\.\d{6}Z$/.test(v)||v.length!==27)throw invalid();serpMicros(v);return v};
const eq=(a:unknown,b:unknown)=>JSON.stringify(a)===JSON.stringify(b);
export function parseVideoSource(v:unknown,p:string,config:string,created:string,maxAge:number):VideoSourceSnapshot{
 int(maxAge,1,90);const o=obj(v,['source','importId','configVersionId','sourceVersion','normalizerRevision','bindingRevision','normalizedSha256','importedAt','observationAt','ageBasis','freshness','sourceTrust','populationCoverageKnown','authorizesMetricPass','receiptSummary']),summaryRaw=o.receiptSummary as Record<string,unknown>,workspace=uuid(summaryRaw?.workspaceId),receiptSummary=parseReceiptSummary(summaryRaw,workspace,p),importId=uuid(o.importId),configVersionId=uuid(o.configVersionId),importedAt=fixed(o.importedAt),observationAt=fixed(o.observationAt),freshness=one(o.freshness,['FRESH','STALE']),normalizedSha256=sha(o.normalizedSha256),age=serpMicros(created)-serpMicros(observationAt);
 if(configVersionId!==config||receiptSummary.configVersionId!==config||receiptSummary.receiptId===importId||receiptSummary.normalizedSha256!==normalizedSha256||observationAt!==(receiptSummary.pageStartedAt<receiptSummary.documentStartedAt?receiptSummary.pageStartedAt:receiptSummary.documentStartedAt)||serpMicros(receiptSummary.pageStartedAt)>serpMicros(importedAt)||serpMicros(receiptSummary.documentStartedAt)>serpMicros(importedAt)||serpMicros(receiptSummary.parsedAt)>serpMicros(importedAt)||serpMicros(importedAt)>serpMicros(created)||freshness!==(age<=BigInt(Math.min(30,maxAge))*86400000000n?'FRESH':'STALE'))throw invalid();
 return {source:exact(o.source,videoSource),importId,configVersionId,sourceVersion:exact(o.sourceVersion,SOURCE_VERSION),normalizerRevision:exact(o.normalizerRevision,REVISION),bindingRevision:exact(o.bindingRevision,BINDING),normalizedSha256,importedAt,observationAt,ageBasis:exact(o.ageBasis,'OWNER_DECLARED_HAR_CAPTURE_ANCHOR'),freshness,sourceTrust:exact(o.sourceTrust,'OWNER_UPLOADED_UNVERIFIED'),populationCoverageKnown:exact(o.populationCoverageKnown,false),authorizesMetricPass:exact(o.authorizesMetricPass,false),receiptSummary}
}
export function pinnedVideo(source:VideoSourceSnapshot|undefined,imported:ImportRun|undefined,w:string,p:string,config:string,catalog:string):Receipt|undefined{
 if(!source){if(imported)throw invalid();return undefined}if(!imported||imported.importId!==source.importId||imported.projectId!==p||imported.configVersionId!==config||source.configVersionId!==config||imported.previewId!==imported.receipt.receiptId||imported.importId===imported.previewId||imported.status!=='COMMITTED'||imported.createdAt!==source.importedAt||source.receiptSummary.workspaceId!==w||source.receiptSummary.catalogVersionId!==catalog||catalog!==CATALOG)throw invalid();
 const receipt=parseReceipt(imported.receipt,w,p);if(receipt.configVersionId!==config||serpMicros(receipt.pageStartedAt)>serpMicros(imported.createdAt)||serpMicros(receipt.documentStartedAt)>serpMicros(imported.createdAt)||receipt.rows.some(row=>serpMicros(row.startedAt)>serpMicros(imported.createdAt))||serpMicros(receipt.parsedAt)>serpMicros(imported.createdAt)||!eq(importSummaryOf({...imported,receipt}).receipt,source.receiptSummary))throw invalid();return receipt
}
export async function verifySelectedVideo(source:VideoSourceSnapshot,imported:ImportRun,w:string,p:string,currentOrigin?:string){
 if(source.receiptSummary.workspaceId!==w||currentOrigin!==undefined&&(projectOrigin(currentOrigin)!==currentOrigin||source.receiptSummary.expectedOriginSha256!==await originSha(currentOrigin)))throw invalid();await verifyReceiptSummary(source.receiptSummary);await verifiedReceipt(parseReceipt(imported.receipt,w,p));return pinnedVideo(source,imported,w,p,source.configVersionId,source.receiptSummary.catalogVersionId)!
}
export function videoRows(receipt:Receipt):VideoRow[]{return receipt.rows}
export function deriveVideo(source:VideoSourceSnapshot|undefined,rows:VideoRow[]){
 if(!source&&rows.length||rows.length>100||source&&rows.length!==source.receiptSummary.counts.retainedCount)throw invalid();
 const refs=source?.freshness==='FRESH'?rows.map(r=>r.ordinal):[],reason=source?.freshness!=='FRESH'?videoUnavailable:refs.length?videoPositive:videoNoWitness;
 return {verdict:refs.length?'PARTIAL' as const:'NO_DATA' as const,reasonCodes:[reason],missingSources:videoMissingFor(reason),refs,matchedEvidenceCount:refs.length,omittedEvidenceCount:0}
}
export function parseVideoEvidence(v:unknown,source:VideoSourceSnapshot):VideoEvidence{
 const o=obj(v,['evidenceId','source','importId','normalizedSha256','kind','ordinal','sourceTrust','harVideoResponseRow']),harVideoResponseRow=parseVideoRow(o.harVideoResponseRow,source.receiptSummary),ordinal=int(o.ordinal,1,source.receiptSummary.counts.nativeEntriesCount);
 if(o.importId!==source.importId||o.normalizedSha256!==source.normalizedSha256||ordinal!==harVideoResponseRow.ordinal||serpMicros(harVideoResponseRow.startedAt)>serpMicros(source.importedAt)||source.freshness!=='FRESH')throw invalid();return {evidenceId:uuid(o.evidenceId),source:exact(o.source,videoSource),importId:source.importId,normalizedSha256:source.normalizedSha256,kind:exact(o.kind,videoKind),ordinal,sourceTrust:exact(o.sourceTrust,'OWNER_UPLOADED_UNVERIFIED'),harVideoResponseRow}
}
export function matchesVideoEvidence(e:VideoEvidence,rows:VideoRow[]){return rows.some(r=>r.ordinal===e.ordinal&&eq(r,e.harVideoResponseRow))}
