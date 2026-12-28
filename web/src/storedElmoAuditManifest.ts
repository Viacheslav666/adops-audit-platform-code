
import {SOURCE,SOURCE_VERSION,REVISION,BINDING,CATALOG,parseReceiptSummary,parseReceipt,parseCheck,originSha,projectOrigin,verifyReceiptSummary,verifiedReceipt,importSummaryOf,type Receipt,type ReceiptSummary,type ImportRun,type Check} from './elmoAuditManifest';
import {serpMicros} from './storedSerpAdvanced';
export const manifestSource=SOURCE,manifestKind='ELMO_AUDIT_MANIFEST_ROW' as const,manifestRuleId='S-01' as const;
export const isManifestRule=(id:string)=>id===manifestRuleId;
export const manifestPositive='RETAINED_ELMO_AUDIT_STATUS_MANIFEST',manifestUnavailable='FRESH_COMPATIBLE_ELMO_AUDIT_MANIFEST_REQUIRED',manifestNoWitness='REPORTED_ELMO_AUDIT_STATUS_GROUPS_INSUFFICIENT';
const baseMissing=['ACTUAL_AUDIT_EXECUTION','CROSS_TOOL_CONCORDANCE','INDEPENDENT_NATIVE_REPORT_VERIFICATION','REPRESENTATIVE_AUDIT_COVERAGE'];
export const manifestMissingFor=(reason:string)=>[...baseMissing,...(reason===manifestUnavailable?['FRESH_COMPATIBLE_IMPORT']:reason===manifestNoWitness?['REPORTED_EVALUATED_STATUS_EACH_GROUP']:[])].sort();
export type ManifestSourceSnapshot={source:typeof manifestSource;importId:string;configVersionId:string;sourceVersion:typeof SOURCE_VERSION;normalizerRevision:typeof REVISION;bindingRevision:typeof BINDING;normalizedSha256:string;importedAt:string;observationAt:string;ageBasis:'OWNER_DECLARED_REPORT_END';freshness:'FRESH'|'STALE';sourceTrust:'OWNER_UPLOADED_UNVERIFIED';populationCoverageKnown:false;authorizesMetricPass:false;receiptSummary:ReceiptSummary};
export type ManifestRow=Check;
export type ManifestEvidence={evidenceId:string;source:typeof manifestSource;importId:string;normalizedSha256:string;kind:typeof manifestKind;ordinal:number;sourceTrust:'OWNER_UPLOADED_UNVERIFIED';elmoAuditManifestRow:ManifestRow};
const invalid=()=>new Error('Несовместимые ссылки Elmo Audit Manifest');
const obj=(v:unknown,keys:readonly string[])=>{if(!v||typeof v!=='object'||Array.isArray(v))throw invalid();const o=v as Record<string,unknown>;if(Object.keys(o).length!==keys.length||keys.some(k=>!Object.prototype.hasOwnProperty.call(o,k)))throw invalid();return o};
const uuid=(v:unknown)=>{if(typeof v!=='string'||!/^[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}$/.test(v)||v.length!==36)throw invalid();return v};
const sha=(v:unknown)=>{if(typeof v!=='string'||!/^[a-f0-9]{64}$/.test(v)||v.length!==64)throw invalid();return v};
const exact=<T extends string|boolean>(v:unknown,e:T):T=>{if(v!==e)throw invalid();return e};
const one=<T extends string>(v:unknown,e:readonly T[]):T=>{if(typeof v!=='string'||!e.includes(v as T))throw invalid();return v as T};
const int=(v:unknown,min:number,max:number)=>{if(typeof v!=='number'||!Number.isSafeInteger(v)||Object.is(v,-0)||v<min||v>max)throw invalid();return v};
const fixed=(v:unknown)=>{if(typeof v!=='string'||!/^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}\.\d{6}Z$/.test(v)||v.length!==27)throw invalid();serpMicros(v);return v};
const eq=(a:unknown,b:unknown)=>JSON.stringify(a)===JSON.stringify(b);
export function parseManifestSource(v:unknown,p:string,config:string,created:string,maxAge:number):ManifestSourceSnapshot{
 int(maxAge,1,90);const o=obj(v,['source','importId','configVersionId','sourceVersion','normalizerRevision','bindingRevision','normalizedSha256','importedAt','observationAt','ageBasis','freshness','sourceTrust','populationCoverageKnown','authorizesMetricPass','receiptSummary']),summaryRaw=o.receiptSummary as Record<string,unknown>,workspace=uuid(summaryRaw?.workspaceId),receiptSummary=parseReceiptSummary(summaryRaw,workspace,p),importId=uuid(o.importId),configVersionId=uuid(o.configVersionId),importedAt=fixed(o.importedAt),observationAt=fixed(o.observationAt),freshness=one(o.freshness,['FRESH','STALE']),normalizedSha256=sha(o.normalizedSha256),age=serpMicros(created)-serpMicros(observationAt);
 if(configVersionId!==config||receiptSummary.configVersionId!==config||receiptSummary.receiptId===importId||receiptSummary.normalizedSha256!==normalizedSha256||observationAt!==receiptSummary.auditedAt||serpMicros(observationAt)>serpMicros(importedAt)||serpMicros(receiptSummary.parsedAt)>serpMicros(importedAt)||serpMicros(importedAt)>serpMicros(created)||freshness!==(age<=BigInt(Math.min(30,maxAge))*86400000000n?'FRESH':'STALE'))throw invalid();
 return {source:exact(o.source,manifestSource),importId,configVersionId,sourceVersion:exact(o.sourceVersion,SOURCE_VERSION),normalizerRevision:exact(o.normalizerRevision,REVISION),bindingRevision:exact(o.bindingRevision,BINDING),normalizedSha256,importedAt,observationAt,ageBasis:exact(o.ageBasis,'OWNER_DECLARED_REPORT_END'),freshness,sourceTrust:exact(o.sourceTrust,'OWNER_UPLOADED_UNVERIFIED'),populationCoverageKnown:exact(o.populationCoverageKnown,false),authorizesMetricPass:exact(o.authorizesMetricPass,false),receiptSummary}
}
export function pinnedManifest(source:ManifestSourceSnapshot|undefined,imported:ImportRun|undefined,w:string,p:string,config:string,catalog:string):Receipt|undefined{
 if(!source){if(imported)throw invalid();return undefined}if(!imported||imported.importId!==source.importId||imported.projectId!==p||imported.configVersionId!==config||source.configVersionId!==config||imported.previewId!==imported.receipt.receiptId||imported.importId===imported.previewId||imported.status!=='COMMITTED'||imported.createdAt!==source.importedAt||source.receiptSummary.workspaceId!==w||source.receiptSummary.catalogVersionId!==catalog||catalog!==CATALOG)throw invalid();
 const receipt=parseReceipt(imported.receipt,w,p);if(receipt.configVersionId!==config||serpMicros(receipt.auditedAt)>serpMicros(imported.createdAt)||serpMicros(receipt.parsedAt)>serpMicros(imported.createdAt)||!eq(importSummaryOf({...imported,receipt}).receipt,source.receiptSummary))throw invalid();return receipt
}
export async function verifySelectedManifest(source:ManifestSourceSnapshot,imported:ImportRun,w:string,p:string,currentOrigin?:string){
 if(source.receiptSummary.workspaceId!==w||currentOrigin!==undefined&&(projectOrigin(currentOrigin)!==currentOrigin||source.receiptSummary.expectedOriginSha256!==await originSha(currentOrigin)||imported.receipt.pages[0]?.pageUrlSha256!==await originSha(currentOrigin+'/')))throw invalid();await verifyReceiptSummary(source.receiptSummary);await verifiedReceipt(parseReceipt(imported.receipt,w,p));return pinnedManifest(source,imported,w,p,source.configVersionId,source.receiptSummary.catalogVersionId)!
}
export function manifestRows(receipt:Receipt):ManifestRow[]{return receipt.checks}
export function deriveManifest(source:ManifestSourceSnapshot|undefined,rows:ManifestRow[]){
 if(!source&&rows.length||source&&rows.length!==39)throw invalid();const exactRows=rows.map((r,i)=>parseCheck(r,i+1));
 const eligible=(['reach','read','understand'] as const).every(group=>exactRows.some(row=>row.group===group&&['pass','warn','fail'].includes(row.reportedStatus)));
 const refs=source?.freshness==='FRESH'&&eligible?exactRows.map(r=>r.ordinal):[],reason=source?.freshness!=='FRESH'?manifestUnavailable:refs.length?manifestPositive:manifestNoWitness;
 return {verdict:refs.length?'PARTIAL' as const:'NO_DATA' as const,reasonCodes:[reason],missingSources:manifestMissingFor(reason),refs,matchedEvidenceCount:refs.length,omittedEvidenceCount:0}
}
export function parseManifestEvidence(v:unknown,source:ManifestSourceSnapshot):ManifestEvidence{
 const o=obj(v,['evidenceId','source','importId','normalizedSha256','kind','ordinal','sourceTrust','elmoAuditManifestRow']),ordinal=int(o.ordinal,1,39),elmoAuditManifestRow=parseCheck(o.elmoAuditManifestRow,ordinal);
 if(o.importId!==source.importId||o.normalizedSha256!==source.normalizedSha256||ordinal!==elmoAuditManifestRow.ordinal||source.freshness!=='FRESH')throw invalid();return {evidenceId:uuid(o.evidenceId),source:exact(o.source,manifestSource),importId:source.importId,normalizedSha256:source.normalizedSha256,kind:exact(o.kind,manifestKind),ordinal,sourceTrust:exact(o.sourceTrust,'OWNER_UPLOADED_UNVERIFIED'),elmoAuditManifestRow}
}
export function matchesManifestEvidence(e:ManifestEvidence,rows:ManifestRow[]){return rows.some(r=>r.ordinal===e.ordinal&&eq(r,e.elmoAuditManifestRow))}

export const sitemapLastmodRuleId='M-70' as const;
export const isSitemapLastmodRule=(id:string)=>id===sitemapLastmodRuleId;
export const usesManifestRule=(id:string)=>isManifestRule(id)||isSitemapLastmodRule(id)||isContentFreshnessRule(id)||isSameAsIssueRule(id)||isBotReachabilityRule(id)||isPricingRule(id);
export const sitemapLastmodPositive='RETAINED_ELMO_SITEMAP_LASTMOD_WARNING',sitemapLastmodUnavailable=manifestUnavailable,sitemapLastmodNoWarning='NO_RETAINED_ELMO_SITEMAP_LASTMOD_WARNING';
const sitemapLastmodBaseMissing=['ACTUAL_SITEMAP_ENTRY_VERIFICATION','CMS_CONTENT_CHANGE_HISTORY','INDEPENDENT_NATIVE_REPORT_VERIFICATION','LASTMOD_DATE_ACCURACY','REPRESENTATIVE_SITEMAP_COVERAGE'];
export const sitemapLastmodMissingFor=(reason:string)=>[...sitemapLastmodBaseMissing,...(reason===sitemapLastmodUnavailable?['FRESH_COMPATIBLE_IMPORT']:reason===sitemapLastmodNoWarning?['RETAINED_REPORTED_SITEMAP_LASTMOD_WARNING']:[])].sort();
export function deriveSitemapLastmod(source:ManifestSourceSnapshot|undefined,rows:ManifestRow[]){
 if(!source&&rows.length||source&&rows.length!==39)throw invalid();
 const exactRows=rows.map((r,i)=>parseCheck(r,i+1)),row=exactRows[23];
 const reason=source?.freshness!=='FRESH'?sitemapLastmodUnavailable:row?.checkId==='sitemap-lastmod'&&row.group==='read'&&row.reportedStatus==='warn'?sitemapLastmodPositive:sitemapLastmodNoWarning;
 const refs=reason===sitemapLastmodPositive?[24]:[];
 return {verdict:refs.length?'PARTIAL' as const:'NO_DATA' as const,reasonCodes:[reason],missingSources:sitemapLastmodMissingFor(reason),refs,matchedEvidenceCount:refs.length,omittedEvidenceCount:0}
}

export const contentFreshnessRuleId='N-10' as const;
export const isContentFreshnessRule=(id:string)=>id===contentFreshnessRuleId;
export const contentFreshnessPositive='RETAINED_ELMO_CONTENT_FRESHNESS_WARNING',contentFreshnessUnavailable=manifestUnavailable,contentFreshnessNoWarning='NO_RETAINED_ELMO_CONTENT_FRESHNESS_WARNING';
const contentFreshnessBaseMissing=['ACTUAL_CONTENT_FACT_VALIDITY','ACTUAL_PAGE_DATE_VERIFICATION','GSC_PAGE_TRAFFIC_PRIORITY','INDEPENDENT_NATIVE_REPORT_VERIFICATION','OWNER_CONTENT_VALIDITY_REGISTRY','REPRESENTATIVE_CONTENT_COVERAGE'];
export const contentFreshnessMissingFor=(reason:string)=>[...contentFreshnessBaseMissing,...(reason===contentFreshnessUnavailable?['FRESH_COMPATIBLE_IMPORT']:reason===contentFreshnessNoWarning?['RETAINED_REPORTED_CONTENT_FRESHNESS_WARNING']:[])].sort();
export function deriveContentFreshness(source:ManifestSourceSnapshot|undefined,rows:ManifestRow[]){
 if(!source&&rows.length||source&&rows.length!==39)throw invalid();
 const exactRows=rows.map((r,i)=>parseCheck(r,i+1)),row=exactRows[30];
 const reason=source?.freshness!=='FRESH'?contentFreshnessUnavailable:row?.checkId==='content-freshness'&&row.group==='understand'&&row.reportedStatus==='warn'?contentFreshnessPositive:contentFreshnessNoWarning;
 const refs=reason===contentFreshnessPositive?[31]:[];
 return {verdict:refs.length?'PARTIAL' as const:'NO_DATA' as const,reasonCodes:[reason],missingSources:contentFreshnessMissingFor(reason),refs,matchedEvidenceCount:refs.length,omittedEvidenceCount:0}
}

export const sameAsIssueRuleId='M-56' as const;
export const isSameAsIssueRule=(id:string)=>id===sameAsIssueRuleId;
export const sameAsIssuePositive='RETAINED_ELMO_JSON_LD_SAMEAS_ISSUE',sameAsIssueUnavailable=manifestUnavailable,sameAsIssueNoWitness='NO_RETAINED_ELMO_JSON_LD_SAMEAS_ISSUE';
const sameAsIssueBaseMissing=['ACTUAL_VISIBLE_SOCIAL_LINK_VERIFICATION','INDEPENDENT_NATIVE_REPORT_VERIFICATION','OWNER_SOCIAL_PROFILE_REGISTRY','PROFILE_OWNERSHIP_CONFIRMATION','PROFILE_STATUS_VERIFICATION','REPRESENTATIVE_MARKET_LANGUAGE_COVERAGE','SOCIAL_PROFILE_URL_CONCORDANCE'];
export const sameAsIssueMissingFor=(reason:string)=>[...sameAsIssueBaseMissing,...(reason===sameAsIssueUnavailable?['FRESH_COMPATIBLE_IMPORT']:reason===sameAsIssueNoWitness?['RETAINED_REPORTED_JSON_LD_SAMEAS_ISSUE']:[])].sort();
export function deriveSameAsIssue(source:ManifestSourceSnapshot|undefined,rows:ManifestRow[]){
 if(!source&&rows.length||source&&rows.length!==39)throw invalid();
 const exactRows=rows.map((r,i)=>parseCheck(r,i+1)),row=exactRows[27];
 const reason=source?.freshness!=='FRESH'?sameAsIssueUnavailable:row?.checkId==='json-ld-sameas'&&row.group==='understand'&&(row.reportedStatus==='warn'||row.reportedStatus==='fail')?sameAsIssuePositive:sameAsIssueNoWitness;
 const refs=reason===sameAsIssuePositive?[28]:[];
 return {verdict:refs.length?'PARTIAL' as const:'NO_DATA' as const,reasonCodes:[reason],missingSources:sameAsIssueMissingFor(reason),refs,matchedEvidenceCount:refs.length,omittedEvidenceCount:0}
}

export const botReachabilityRuleId='M-63' as const;
export const isBotReachabilityRule=(id:string)=>id===botReachabilityRuleId;
export const botReachabilityPositive='RETAINED_ELMO_BOT_REACHABILITY_STATUS',botReachabilityUnavailable=manifestUnavailable,botReachabilityNoWitness='NO_RETAINED_ELMO_BOT_REACHABILITY_STATUS';
const botReachabilityBaseMissing=['ACTUAL_AI_BOT_UA_RESPONSE_DETAILS','CURRENT_SITE_RESPONSE_VERIFICATION','INDEPENDENT_NATIVE_REPORT_VERIFICATION','PROBE_SCOPE_AND_COVERAGE_VERIFICATION','VERIFIED_REAL_BOT_AVAILABILITY'];
export const botReachabilityMissingFor=(reason:string)=>[...botReachabilityBaseMissing,...(reason===botReachabilityUnavailable?['FRESH_COMPATIBLE_IMPORT']:reason===botReachabilityNoWitness?['RETAINED_REPORTED_BOT_REACHABILITY_STATUS']:[])].sort();
export function deriveBotReachability(source:ManifestSourceSnapshot|undefined,rows:ManifestRow[]){
 if(!source&&rows.length||source&&rows.length!==39)throw invalid();
 const exactRows=rows.map((r,i)=>parseCheck(r,i+1)),row=exactRows[5];
 const reason=source?.freshness!=='FRESH'?botReachabilityUnavailable:row?.checkId==='bot-reachability'&&row.group==='reach'&&['pass','warn','fail'].includes(row.reportedStatus)?botReachabilityPositive:botReachabilityNoWitness;
 const refs=reason===botReachabilityPositive?[6]:[];
 return {verdict:refs.length?'PARTIAL' as const:'NO_DATA' as const,reasonCodes:[reason],missingSources:botReachabilityMissingFor(reason),refs,matchedEvidenceCount:refs.length,omittedEvidenceCount:0}
}

export const pricingRuleId='N-26' as const;
export const isPricingRule=(id:string)=>id===pricingRuleId;
export const pricingPositive='RETAINED_ELMO_HOMEPAGE_PRICING_LINK_STATUS',pricingUnavailable=manifestUnavailable,pricingNoWitness='NO_RETAINED_ELMO_HOMEPAGE_PRICING_LINK_STATUS';
const pricingBaseMissing=['ACTUAL_VISIBLE_PRICE_AND_TERMS','APPROVED_BUSINESS_REFERENCE','CONTACT_GUARANTEE_RETURN_VERIFICATION','INDEPENDENT_NATIVE_REPORT_VERIFICATION','MARKET_CURRENCY_OFFER_CONCORDANCE','PRICING_LINK_AND_DESTINATION_VERIFICATION','REPRESENTATIVE_PAGE_COVERAGE'];
export const pricingMissingFor=(reason:string)=>[...pricingBaseMissing,...(reason===pricingUnavailable?['FRESH_COMPATIBLE_IMPORT']:reason===pricingNoWitness?['RETAINED_REPORTED_HOMEPAGE_PRICING_LINK_STATUS']:[])].sort();
export function derivePricing(source:ManifestSourceSnapshot|undefined,rows:ManifestRow[]){
 if(!source&&rows.length||source&&rows.length!==39)throw invalid();
 const exactRows=rows.map((r,i)=>parseCheck(r,i+1)),row=exactRows[34];
 const reason=source?.freshness!=='FRESH'?pricingUnavailable:row?.checkId==='pricing'&&row.group==='understand'&&['info','pass','warn'].includes(row.reportedStatus)?pricingPositive:pricingNoWitness;
 const refs=reason===pricingPositive?[35]:[];
 return {verdict:refs.length?'PARTIAL' as const:'NO_DATA' as const,reasonCodes:[reason],missingSources:pricingMissingFor(reason),refs,matchedEvidenceCount:refs.length,omittedEvidenceCount:0}
}
