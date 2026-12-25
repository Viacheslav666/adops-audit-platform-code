import {fetchJson,type JsonResponsePolicy} from './api';
import {bad,record,one,uuid,utc,ticks,models,providers,countries,type CellKey} from './geoSampleCore';
import {parseDetail,parseSummary,type Detail,type Summary} from './geoSample';
import type {CellResult,Selected} from './geoSampleResult';
import {hashTokens} from './canonryTrafficEvents';

export const comparisonRevision='elmo-local-observed-model-comparison-v1' as const;
export const comparisonRule='N-49' as const;
export const comparisonMetrics=['REPORTED_BRAND_MENTION','REPORTED_OWN_DOMAIN_CITATION'] as const;
export type Pair={leftModel:CellKey['model'];rightModel:CellKey['model'];provider:CellKey['provider'];country:string;webSearchEnabled:boolean};
export type ComparisonSelection=Pair&{utcDay:string;metric:typeof comparisonMetrics[number]};
type Ratio={numerator:number;denominator:number};
type Ref={importId:string;normalizedSha256:string;observedAt:string;fetchedAt:string;reportedLabel:boolean};
export type Side={model:Pair['leftModel'];selectedCountInDay:number;eligibleCount:number;ineligibleCount:number;reportedPositiveCount:number;observedRate:Ratio;refs:Ref[]};
const baseMissing=['ACTUAL_MODEL_VERSION_VERIFICATION','HISTORICAL_BRAND_DOMAIN_VERIFICATION','HISTORICAL_LANGUAGE_VERIFICATION','HISTORICAL_PROMPT_VERSION_VERIFICATION','INDEPENDENT_ACQUISITION_CHANNEL_VERIFICATION','RECOMMENDATION_LABEL_EVIDENCE','REPRESENTATIVE_SAMPLE_COVERAGE'] as const;
const reasons={GEO_COMPARISON_DECLARATIONS_REQUIRED:'GEO_COMPARISON_DECLARED_PROMPT_LANGUAGE_DICTIONARY',GEO_COMPARISON_DAY_UNAVAILABLE:'FULL_DECLARED_DAY_WINDOW',GEO_COMPARISON_MATCHED_CELLS_REQUIRED:'MATCHED_REPORTED_MODEL_CELLS',GEO_COMPARISON_REPEATS_REQUIRED:'TWO_ELIGIBLE_REPEATS_PER_CELL',NO_RETAINED_POSITIVE_MODEL_LABEL_CONTRAST:'BOTH_POSITIVE_UNEQUAL_REPORTED_LABEL_FRACTIONS',RETAINED_SAME_DAY_MODEL_LABEL_CONTRAST_CANDIDATE:null} as const;
export type Reason=keyof typeof reasons;
type Presence={promptText:boolean;language:boolean;brandDictionary:boolean};
type Limits={sampleCoverageKnown:false;historicalBrandDomainVerified:false;historicalPromptVersionVerified:false;historicalLanguageVerified:false;modelVersionVerified:false};
export type Comparison={comparisonRevision:typeof comparisonRevision;ruleId:typeof comparisonRule;sampleId:string;planId:string;planSha256:string;resultSha256:string;comparisonSha256:string;configVersionId:string;catalogVersionId:'2026-12-23-v1';bindingRevision:string;sourceTrust:'STORED_GEO_SAMPLE_ONLY';declarationTrust:'OWNER_DECLARED_HISTORICAL_METADATA_UNVERIFIED';declaredMetadataPresent:Presence;windowStart:string;windowEnd:string;sampleCreatedAt:string;plannedAt:string;selection:ComparisonSelection;limitations:Limits;verdict:'PARTIAL'|'NO_DATA';reason:Reason;missingSources:string[];sides:Side[];absoluteDifference:Ratio|null;complete:false;authorizesMetricPass:false};
const selectionKeys=['leftModel','rightModel','provider','country','webSearchEnabled','utcDay','metric'] as const;
const topKeys=['comparisonRevision','ruleId','sampleId','planId','planSha256','resultSha256','comparisonSha256','configVersionId','catalogVersionId','bindingRevision','sourceTrust','declarationTrust','declaredMetadataPresent','windowStart','windowEnd','sampleCreatedAt','plannedAt','selection','limitations','verdict','reason','missingSources','sides','absoluteDifference','complete','authorizesMetricPass'] as const;
const emptySha='e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855';
const NS_DAY=86400000000000n;
function strictUuid(v:unknown){const id=uuid(v);if(id.length!==36)return bad();return id}
function strictSha(v:string){if(v.length!==64||!/^[a-f0-9]{64}$/.test(v))return bad();return v}
function time(v:unknown){const t=utc(v);if(!t.endsWith('Z')||Number(t.slice(0,4))<1||!/^\d{4}-\d{2}-\d{2}T(?:[01]\d|2[0-3]):[0-5]\d:[0-5]\d(?:\.\d{1,9})?Z$/.test(t))return bad();return t}
export function dayBounds(v:unknown){if(typeof v!=='string'||v.length!==10||!/^\d{4}-\d{2}-\d{2}$/.test(v)||Number(v.slice(0,4))<1970||v==='9999-12-31')return bad();const start=time(v+'T00:00:00Z');if(start.slice(0,10)!==v)return bad();return {day:v,start:ticks(start),end:ticks(start)+NS_DAY}}
export function parseSelection(v:unknown):ComparisonSelection{const o=record(v,selectionKeys),leftModel=one(o.leftModel,models),rightModel=one(o.rightModel,models);if(leftModel>=rightModel||typeof o.webSearchEnabled!=='boolean')return bad();return {leftModel,rightModel,provider:one(o.provider,providers),country:one(o.country,countries),webSearchEnabled:o.webSearchEnabled,utcDay:dayBounds(o.utcDay).day,metric:one(o.metric,comparisonMetrics)}}
export function pairKey(v:Pair){return JSON.stringify([v.leftModel,v.rightModel,v.provider,v.country,v.webSearchEnabled])}
const ordering=(k:CellKey)=>[k.model,k.provider,k.country??'',String(k.webSearchEnabled)].join('\u0001');
function ascending(a:string[]){if(a.some((x,i)=>i>0&&a[i-1]!>=x))bad()}
function exact(a:unknown,b:unknown):boolean{
 if(a===null||b===null||typeof a!=='object'||typeof b!=='object')return Object.is(a,b);
 if(Array.isArray(a)||Array.isArray(b))return Array.isArray(a)&&Array.isArray(b)&&a.length===b.length&&Array.from({length:a.length},(_,i)=>i).every(i=>Object.prototype.hasOwnProperty.call(a,i)&&Object.prototype.hasOwnProperty.call(b,i)&&exact(a[i],b[i]));
 const x=a as Record<string,unknown>,y=b as Record<string,unknown>,keys=Object.keys(y);return Object.keys(x).length===keys.length&&keys.every(k=>Object.prototype.hasOwnProperty.call(x,k)&&exact(x[k],y[k]))
}
export function verifiedOriginal(v:unknown,w:string,p:string,id:string,expected?:Summary|null):Detail{
 const d=parseDetail(v,strictUuid(w),strictUuid(p),strictUuid(id)),{result,...summary}=d;
 if(expected&&!exact(summary,parseSummary(expected)))return bad();
 [d.sampleId,d.planId,result.binding.workspaceId,result.binding.projectId,result.binding.configVersionId,result.binding.connectorId,result.binding.providerPromptId,result.declarations.expectedPromptId].forEach(strictUuid);
 [d.planSha256,d.resultSha256,result.binding.bindingRevision,result.binding.expectedDomainSha256,...[result.declarations.declaredPromptTextSha256,result.declarations.declaredBrandDictionarySha256].filter((x):x is string=>x!==null)].forEach(strictSha);
 if([result.binding.providerOrganizationId,result.binding.providerBrandId].some(x=>x.trim()!==x||!/^[A-Za-z0-9_-]{1,128}$/.test(x)))return bad();
 // V031 proof is server/SQL authoritative. This new-only check validates the
 // available immutable typed projection, not native answer chars/SHA or old JSONB digests.
 [d.createdAt,result.windowStart,result.windowEnd,result.plannedAt].forEach(time);
 ascending(result.cells.map(c=>ordering(c.key)));
 for(const c of result.cells){if([c.expectedCount,c.selectedCount,c.eligibleCount,c.noExtractedTextCount,c.unselectedExpectedCount,c.reportedBrandMentions,c.withOwnDomainCitation,c.selectionCoverage.numerator,c.selectionCoverage.denominator,c.observedMentionRate?.numerator,c.observedMentionRate?.denominator,c.observedOwnDomainCitationRate?.numerator,c.observedOwnDomainCitationRate?.denominator].some(n=>Object.is(n,-0)))return bad();ascending(c.selected.map(ref=>ref.importId));for(const ref of c.selected){strictUuid(ref.importId);strictUuid(ref.providerRunId);strictSha(ref.normalizedSha256);time(ref.observedAt);time(ref.fetchedAt);if(ref.eligible&&(ref.answerState!=='TEXT_RETAINED'||typeof ref.reportedBrandMentioned!=='boolean'||typeof ref.withOwnDomainCitation!=='boolean')||!ref.eligible&&(ref.reportedBrandMentioned!==null||ref.withOwnDomainCitation!==null))return bad()}}
 const qualifying=result.cells.filter(c=>c.key.country!==null&&c.eligibleCount>=2);if(!exact(result.metric.qualifyingCells,qualifying.map(c=>c.key))||!exact(result.metric.eligibleSourceImportIds,qualifying.flatMap(c=>c.selected.filter(x=>x.eligible).map(x=>x.importId))))return bad();
 return d
}
export function selectablePairs(detail:Detail):Pair[]{const cells=detail.result.cells, pairs:Pair[]=[];for(let i=0;i<cells.length;i++)for(let j=i+1;j<cells.length;j++){const a=cells[i]!.key,b=cells[j]!.key;if(a.model<b.model&&a.country!==null&&a.country===b.country&&a.provider===b.provider&&a.webSearchEnabled===b.webSearchEnabled)pairs.push({leftModel:a.model,rightModel:b.model,provider:a.provider,country:a.country,webSearchEnabled:a.webSearchEnabled})}return pairs}
export function selectableDays(detail:Detail):string[]{const lo=ticks(detail.result.windowStart),hi=ticks(detail.result.windowEnd);const days:string[]=[];let ms=Date.parse(detail.result.windowStart.slice(0,10)+'T00:00:00Z');for(let i=0;i<=90;i++,ms+=86400000){const t=BigInt(ms)*1000000n;if(t+NS_DAY>hi)break;const day=new Date(ms).toISOString().slice(0,10);if(t>=lo&&ms>=0&&day!=='9999-12-31')days.push(day)}return days}
type Token=string|number|boolean|null;
const tk=(v:unknown):Token=>{if(v===null||typeof v==='string'||typeof v==='boolean'||typeof v==='number'&&Number.isSafeInteger(v)&&!Object.is(v,-0))return v as Token;return bad()};
const objectTokens=(v:object,keys:readonly string[]):Token[]=>['1',...keys.map(k=>tk((v as Record<string,unknown>)[k]))];
const ratioTokens=(r:Ratio):Token[]=>objectTokens(r,['numerator','denominator']);
const sideTokens=(s:Side):Token[]=>['1',s.model,s.selectedCountInDay,s.eligibleCount,s.ineligibleCount,s.reportedPositiveCount,...ratioTokens(s.observedRate),s.refs.length,...s.refs.flatMap(r=>objectTokens(r,['importId','normalizedSha256','observedAt','fetchedAt','reportedLabel']))];
export function comparisonDigest(c:Comparison,w:string,p:string){return hashTokens(['elmo-local-observed-model-comparison-proof-v1',strictUuid(w),strictUuid(p),...topKeys.filter(k=>k!=='comparisonSha256').flatMap(k=>k==='declaredMetadataPresent'?objectTokens(c.declaredMetadataPresent,['promptText','language','brandDictionary']):k==='selection'?objectTokens(c.selection,selectionKeys):k==='limitations'?objectTokens(c.limitations,['sampleCoverageKnown','historicalBrandDomainVerified','historicalPromptVersionVerified','historicalLanguageVerified','modelVersionVerified']):k==='missingSources'?[c.missingSources.length,...c.missingSources]:k==='sides'?[c.sides.length,...c.sides.flatMap(sideTokens)]:k==='absoluteDifference'?c.absoluteDifference===null?[null]:ratioTokens(c.absoluteDifference):[tk(c[k])])])}
function selectSide(c:CellResult,s:ComparisonSelection,lo:bigint,hi:bigint):Side{
 const inDay=c.selected.filter(x=>ticks(x.observedAt)>=lo&&ticks(x.observedAt)<hi),eligible=inDay.filter(x=>x.eligible),flag=(x:Selected)=>s.metric==='REPORTED_BRAND_MENTION'?x.reportedBrandMentioned:x.withOwnDomainCitation;
 const refs=eligible.map(x=>{const value=flag(x);if(typeof value!=='boolean')return bad();return {importId:x.importId,normalizedSha256:x.normalizedSha256,observedAt:x.observedAt,fetchedAt:x.fetchedAt,reportedLabel:value}});
 const positive=refs.filter(x=>x.reportedLabel).length;
 return {model:c.key.model,selectedCountInDay:inDay.length,eligibleCount:eligible.length,ineligibleCount:inDay.length-eligible.length,reportedPositiveCount:positive,observedRate:{numerator:positive,denominator:eligible.length},refs}
}
export async function deriveComparison(w:string,p:string,id:string,original:unknown,input:unknown,expected?:Summary|null):Promise<Comparison>{
 const d=verifiedOriginal(original,w,p,id,expected),r=d.result,s=parseSelection(input),decl=r.declarations,metadata:Presence={promptText:decl.declaredPromptTextSha256!==null&&decl.declaredPromptTextSha256!==emptySha,language:decl.declaredLanguage!==null,brandDictionary:decl.declaredBrandDictionarySha256!==null&&decl.declaredBrandDictionarySha256!==emptySha},bounds=dayBounds(s.utcDay);
 let reason:Reason='RETAINED_SAME_DAY_MODEL_LABEL_CONTRAST_CANDIDATE',sides:Side[]=[],absoluteDifference:Ratio|null=null;
 if(!metadata.promptText||!metadata.language||!metadata.brandDictionary)reason='GEO_COMPARISON_DECLARATIONS_REQUIRED';
 else if(bounds.start<ticks(r.windowStart)||bounds.end>ticks(r.windowEnd))reason='GEO_COMPARISON_DAY_UNAVAILABLE';
 else{const match=(model:Pair['leftModel'])=>r.cells.find(c=>c.key.model===model&&c.key.provider===s.provider&&c.key.country===s.country&&c.key.webSearchEnabled===s.webSearchEnabled),left=match(s.leftModel),right=match(s.rightModel);
 if(!left||!right)reason='GEO_COMPARISON_MATCHED_CELLS_REQUIRED';else{const l=selectSide(left,s,bounds.start,bounds.end),rr=selectSide(right,s,bounds.start,bounds.end);
 if(l.eligibleCount<2||rr.eligibleCount<2)reason='GEO_COMPARISON_REPEATS_REQUIRED';else{const n=Math.abs(l.reportedPositiveCount*rr.eligibleCount-rr.reportedPositiveCount*l.eligibleCount),den=l.eligibleCount*rr.eligibleCount;if(l.reportedPositiveCount===0||rr.reportedPositiveCount===0||n===0)reason='NO_RETAINED_POSITIVE_MODEL_LABEL_CONTRAST';else{if(n>3600||den>3600||n>=den)return bad();sides=[l,rr];absoluteDifference={numerator:n,denominator:den}}}}}
 const extra=reasons[reason],result:Comparison={comparisonRevision,ruleId:comparisonRule,sampleId:d.sampleId,planId:d.planId,planSha256:d.planSha256,resultSha256:d.resultSha256,comparisonSha256:'',configVersionId:r.binding.configVersionId,catalogVersionId:r.binding.catalogVersionId,bindingRevision:r.binding.bindingRevision,sourceTrust:r.sourceTrust,declarationTrust:r.declarationTrust,declaredMetadataPresent:metadata,windowStart:r.windowStart,windowEnd:r.windowEnd,sampleCreatedAt:d.createdAt,plannedAt:r.plannedAt,selection:s,limitations:{sampleCoverageKnown:false,historicalBrandDomainVerified:false,historicalPromptVersionVerified:false,historicalLanguageVerified:false,modelVersionVerified:false},verdict:extra===null?'PARTIAL':'NO_DATA',reason,missingSources:[...baseMissing,...(extra===null?[]:[extra])].sort(),sides,absoluteDifference,complete:false,authorizesMetricPass:false};
 result.comparisonSha256=await comparisonDigest(result,w,p);return result
}
export async function parseComparison(v:unknown,w:string,p:string,id:string,original:unknown,s:unknown,expected?:Summary|null):Promise<Comparison>{const result=await deriveComparison(w,p,id,original,s,expected);if(!exact(v,result))return bad();return result}
export function comparisonPath(p:string,id:string,s:ComparisonSelection){const typed=parseSelection(s);return '/api/v1/projects/'+strictUuid(p)+'/geo-samples/'+strictUuid(id)+'/model-comparison/v1?'+selectionKeys.map(k=>k+'='+String(typed[k])).join('&')}
const problemCodes:Record<number,{title:string;codes:readonly string[]}>={400:{title:'Bad Request',codes:['INVALID_GEO_COMPARISON_SELECTION']},401:{title:'Unauthorized',codes:['GEO_SAMPLE_AUTH_REQUIRED']},404:{title:'Not Found',codes:['GEO_SAMPLE_NOT_FOUND','PROJECT_NOT_FOUND']},500:{title:'Internal Server Error',codes:['INVALID_STORED_GEO_COMPARISON_SOURCE']},503:{title:'Service Unavailable',codes:['SERVICE_UNAVAILABLE']}};
export function validComparisonProblem(v:unknown,status:number){try{const o=record(v,['type','title','status','detail','instance','code']),e=problemCodes[status];return !!e&&o.type==='about:blank'&&o.status===status&&o.title===e.title&&o.detail==='Stored GEO comparison unavailable or rejected'&&o.instance==='/api/v1/geo-model-comparison/v1'&&typeof o.code==='string'&&e.codes.includes(o.code)}catch{return false}}
const policy:JsonResponsePolicy={expectedStatus:200,problem:validComparisonProblem};
export async function fetchComparison(w:string,p:string,id:string,original:Detail,s:ComparisonSelection,signal:AbortSignal,expected?:Summary|null){const result=await deriveComparison(w,p,id,original,s,expected);if(signal.aborted)return bad();const raw=await fetchJson(comparisonPath(p,id,result.selection),signal,strictUuid(w),policy);if(signal.aborted||!exact(raw,result))return bad();return result}
