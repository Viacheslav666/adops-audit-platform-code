// Closed masked shape of gsc-index-sitemaps-v1. No decoding of provider strings.
export const bad=():never=>{throw new Error('Несовместимые маскированные сведения тестового чтения GSC')};
type Obj=Record<string,unknown>;
export function record(value:unknown,keys:readonly string[]):Obj{
 if(value===null||typeof value!=='object'||Array.isArray(value))return bad();
 const o=value as Obj;
 if(Object.keys(o).length!==keys.length||keys.some(k=>!Object.prototype.hasOwnProperty.call(o,k)))return bad();
 return o;
}
export function one<const T extends readonly string[]>(v:unknown,values:T):T[number]{if(typeof v!=='string'||!values.includes(v))return bad();return v as T[number]}
export function bool(v:unknown):boolean{if(typeof v!=='boolean')return bad();return v}
export function integer(v:unknown,min:number,max:number):number{if(typeof v!=='number'||!Number.isSafeInteger(v)||v<min||v>max)return bad();return v}
export function bounded<T>(v:unknown,max:number,parser:(v:unknown)=>T):T[]{if(!Array.isArray(v)||v.length>max)return bad();return v.map(parser)}
export function nullable<T>(v:unknown,parser:(v:unknown)=>T):T|null{return v===null?null:parser(v)}
export const uuid=(v:unknown):string=>{if(typeof v!=='string'||!/^[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}$/.test(v))return bad();return v};
export const sha=(v:unknown):string=>{if(typeof v!=='string'||!/^[0-9a-f]{64}$/.test(v))return bad();return v};
export function utc(v:unknown):string{
 if(typeof v!=='string'||!/^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(?:\.\d{1,9})?Z$/.test(v))return bad();
 const d=new Date(v);if(!Number.isFinite(d.getTime())||d.toISOString().slice(0,19)!==v.slice(0,19))return bad();return v;
}
export function distinct<T>(a:readonly T[]):void{if(new Set(a).size!==a.length)bad()}
export function decimal(v:unknown):string|null{
 if(v===null)return null;if(typeof v!=='string'||!/^(0|[1-9][0-9]{0,18})$/.test(v)||v.length===19&&v>'9223372036854775807')return bad();return v;
}
const perms=['SITE_OWNER','SITE_FULL_USER','SITE_RESTRICTED_USER'] as const;
export type Permission=typeof perms[number];
export const permission=(v:unknown)=>one(v,perms);
export type PropertyType='DOMAIN'|'URL_PREFIX';
export const propertyType=(v:unknown)=>one(v,['DOMAIN','URL_PREFIX'] as const);
export type Endpoint='PROPERTY'|'INSPECT'|'SITEMAPS_LIST'|'SITEMAP_GET'|'PROPERTY_RECHECK';
export const endpoint=(v:unknown)=>one(v,['PROPERTY','INSPECT','SITEMAPS_LIST','SITEMAP_GET','PROPERTY_RECHECK'] as const);
type EnumValue={known:string|null;unknownSha256:string|null};
function enumValue(v:unknown,known:readonly string[]):EnumValue{
 const o=record(v,['known','unknownSha256']);const k=nullable(o.known,x=>one(x,known)),unknownSha256=nullable(o.unknownSha256,sha);
 if(k!==null&&unknownSha256!==null)return bad();return {known:k,unknownSha256};
}
const verdicts=['VERDICT_UNSPECIFIED','PASS','PARTIAL','FAIL','NEUTRAL'];
const robots=['ROBOTS_TXT_STATE_UNSPECIFIED','ALLOWED','DISALLOWED'];
const indexing=['INDEXING_STATE_UNSPECIFIED','INDEXING_ALLOWED','BLOCKED_BY_META_TAG','BLOCKED_BY_HTTP_HEADER','BLOCKED_BY_ROBOTS_TXT'];
const fetchStates=['PAGE_FETCH_STATE_UNSPECIFIED','SUCCESSFUL','SOFT_404','BLOCKED_ROBOTS_TXT','NOT_FOUND','ACCESS_DENIED','SERVER_ERROR','REDIRECT_ERROR','ACCESS_FORBIDDEN','BLOCKED_4XX','INTERNAL_CRAWL_ERROR','INVALID_URL'];
const crawled=['CRAWLING_USER_AGENT_UNSPECIFIED','DESKTOP','MOBILE'];
const sitemapTypes=['ATOM_FEED','NOT_SITEMAP','PATTERN_SITEMAP','RSS_FEED','SITEMAP','URL_LIST'];
const contentTypes=['ANDROID_APP','IMAGE','IOS_APP','MOBILE','NEWS','PATTERN','VIDEO','WEB'];
type UrlRef={urlSha256:string;sameDomain:boolean|null};
function urlRef(v:unknown):UrlRef{const o=record(v,['urlSha256','sameDomain']);return {urlSha256:sha(o.urlSha256),sameDomain:nullable(o.sameDomain,bool)}}
type CanonicalRef=UrlRef&{sameApprovedUrl:boolean|null;equalInspectedUrl:boolean|null};
function canonical(v:unknown,inspected:string):CanonicalRef{
 const o=record(v,['urlSha256','sameDomain','sameApprovedUrl','equalInspectedUrl']);
 const a={urlSha256:sha(o.urlSha256),sameDomain:nullable(o.sameDomain,bool),sameApprovedUrl:nullable(o.sameApprovedUrl,bool),equalInspectedUrl:nullable(o.equalInspectedUrl,bool)};
 if(a.sameDomain===null&&(a.sameApprovedUrl!==null||a.equalInspectedUrl!==null)||a.sameDomain!==null&&(a.sameApprovedUrl===null||a.equalInspectedUrl===null))return bad();
 if(a.urlSha256===inspected&&(a.sameDomain!==true||a.sameApprovedUrl!==true||a.equalInspectedUrl!==true)||a.urlSha256!==inspected&&a.equalInspectedUrl===true||a.sameApprovedUrl===true&&a.sameDomain!==true)return bad();
 return a;
}
type UrlList={present:boolean;reportedCount:number|null;retained:UrlRef[];omittedCount:number|null;exhaustive:false};
function urlList(v:unknown):UrlList{
 const o=record(v,['present','reportedCount','retained','omittedCount','exhaustive']);
 const present=bool(o.present),reportedCount=nullable(o.reportedCount,x=>integer(x,0,1000)),retained=bounded(o.retained,100,urlRef),omittedCount=nullable(o.omittedCount,x=>integer(x,0,1000));
 if(o.exhaustive!==false)return bad();
 if(present?reportedCount===null||retained.length!==Math.min(reportedCount,100)||omittedCount!==reportedCount-retained.length:reportedCount!==null||omittedCount!==null||retained.length!==0)return bad();
 return {present,reportedCount,retained,omittedCount,exhaustive:false};
}
export type InspectionRow={ordinal:number;inspectionUrlSha256:string;sourceOrdinal:number;inspectionResultPresent:true;indexStatusPresent:boolean;providerVerdict:EnumValue|null;coverageStateSha256:string|null;robotsTxtState:EnumValue|null;indexingState:EnumValue|null;pageFetchState:EnumValue|null;lastCrawlTime:string|null;googleCanonical:CanonicalRef|null;userCanonical:CanonicalRef|null;crawledAs:EnumValue|null;sitemaps:UrlList|null;referrers:UrlList|null;richResultsPresent:boolean;richResultsProviderVerdict:EnumValue|null};
function parseInspection(v:unknown):InspectionRow{
 const o=record(v,['ordinal','inspectionUrlSha256','sourceOrdinal','inspectionResultPresent','indexStatusPresent','providerVerdict','coverageStateSha256','robotsTxtState','indexingState','pageFetchState','lastCrawlTime','googleCanonical','userCanonical','crawledAs','sitemaps','referrers','richResultsPresent','richResultsProviderVerdict']);
 if(o.inspectionResultPresent!==true)return bad();
 const inspectionUrlSha256=sha(o.inspectionUrlSha256);
 const a={ordinal:integer(o.ordinal,1,20),inspectionUrlSha256,sourceOrdinal:integer(o.sourceOrdinal,1,28),inspectionResultPresent:true as const,indexStatusPresent:bool(o.indexStatusPresent),providerVerdict:nullable(o.providerVerdict,x=>enumValue(x,verdicts)),coverageStateSha256:nullable(o.coverageStateSha256,sha),robotsTxtState:nullable(o.robotsTxtState,x=>enumValue(x,robots)),indexingState:nullable(o.indexingState,x=>enumValue(x,indexing)),pageFetchState:nullable(o.pageFetchState,x=>enumValue(x,fetchStates)),lastCrawlTime:nullable(o.lastCrawlTime,utc),googleCanonical:nullable(o.googleCanonical,x=>canonical(x,inspectionUrlSha256)),userCanonical:nullable(o.userCanonical,x=>canonical(x,inspectionUrlSha256)),crawledAs:nullable(o.crawledAs,x=>enumValue(x,crawled)),sitemaps:nullable(o.sitemaps,urlList),referrers:nullable(o.referrers,urlList),richResultsPresent:bool(o.richResultsPresent),richResultsProviderVerdict:nullable(o.richResultsProviderVerdict,x=>enumValue(x,verdicts))};
 const index=[a.providerVerdict,a.coverageStateSha256,a.robotsTxtState,a.indexingState,a.pageFetchState,a.lastCrawlTime,a.googleCanonical,a.userCanonical,a.crawledAs,a.sitemaps,a.referrers];
 if(!a.indexStatusPresent&&index.some(x=>x!==null)||a.indexStatusPresent&&[a.providerVerdict,a.robotsTxtState,a.indexingState,a.pageFetchState,a.crawledAs,a.sitemaps,a.referrers].some(x=>x===null)||a.richResultsPresent!==(a.richResultsProviderVerdict!==null))return bad();
 return a;
}
type SitemapContent={type:EnumValue;submitted:string|null};
function sitemapContent(v:unknown):SitemapContent{const o=record(v,['type','submitted']);return {type:enumValue(o.type,contentTypes),submitted:decimal(o.submitted)}}
export type SitemapRow={ordinal:number;pathSha256:string;sourceOrdinal:number;sameDomain:true;exactApprovedUrl:true;lastSubmitted:string|null;lastDownloaded:string|null;isPending:boolean|null;isSitemapsIndex:boolean|null;type:EnumValue;errors:string|null;warnings:string|null;contentsPresent:boolean;contents:SitemapContent[]};
function sitemapRow(v:unknown):SitemapRow{
 const o=record(v,['ordinal','pathSha256','sourceOrdinal','sameDomain','exactApprovedUrl','lastSubmitted','lastDownloaded','isPending','isSitemapsIndex','type','errors','warnings','contentsPresent','contents']);
 if(o.sameDomain!==true||o.exactApprovedUrl!==true)return bad();
 const contents=bounded(o.contents,32,sitemapContent),contentsPresent=bool(o.contentsPresent);
 distinct(contents.map(x=>JSON.stringify(x.type)));if(!contentsPresent&&contents.length!==0)return bad();
 return {ordinal:integer(o.ordinal,1,1000),pathSha256:sha(o.pathSha256),sourceOrdinal:integer(o.sourceOrdinal,1,28),sameDomain:true,exactApprovedUrl:true,lastSubmitted:nullable(o.lastSubmitted,utc),lastDownloaded:nullable(o.lastDownloaded,utc),isPending:nullable(o.isPending,bool),isSitemapsIndex:nullable(o.isSitemapsIndex,bool),type:enumValue(o.type,sitemapTypes),errors:decimal(o.errors),warnings:decimal(o.warnings),contentsPresent,contents};
}
type SitemapList={sourceOrdinal:number;present:boolean;reportedCount:number|null;retainedCount:number|null;omittedUnapprovedCount:number|null;omittedLocalCapCount:number|null;rows:SitemapRow[];contentCoverageKnown:false};
function sitemapList(v:unknown):SitemapList{
 const o=record(v,['sourceOrdinal','present','reportedCount','retainedCount','omittedUnapprovedCount','omittedLocalCapCount','rows','contentCoverageKnown']);
 if(o.contentCoverageKnown!==false)return bad();const n=(x:unknown)=>nullable(x,v=>integer(v,0,1000));
 const a={sourceOrdinal:integer(o.sourceOrdinal,1,28),present:bool(o.present),reportedCount:n(o.reportedCount),retainedCount:n(o.retainedCount),omittedUnapprovedCount:n(o.omittedUnapprovedCount),omittedLocalCapCount:n(o.omittedLocalCapCount),rows:bounded(o.rows,100,sitemapRow),contentCoverageKnown:false as const};
 if(a.present){
  if(a.reportedCount===null||a.retainedCount===null||a.omittedUnapprovedCount===null||a.omittedLocalCapCount===null||a.retainedCount!==a.rows.length||a.reportedCount!==a.retainedCount+a.omittedUnapprovedCount+a.omittedLocalCapCount||a.omittedLocalCapCount>0&&a.rows.length!==100)return bad();
  let prev=0;for(const row of a.rows){if(row.ordinal<=prev||row.ordinal>a.reportedCount||row.sourceOrdinal!==a.sourceOrdinal)return bad();prev=row.ordinal;}
  distinct(a.rows.map(x=>x.pathSha256));
 }else if(a.reportedCount!==null||a.retainedCount!==null||a.omittedUnapprovedCount!==null||a.omittedLocalCapCount!==null||a.rows.length!==0)return bad();
 return a;
}
export type SourceEvidence={position:number;endpoint:Endpoint;requestSha256:string;rawResponseSha256:string;status:200;rawResponseBytes:number;fetchedAt:string};
function source(v:unknown):SourceEvidence{
 const o=record(v,['position','endpoint','requestSha256','rawResponseSha256','status','rawResponseBytes','fetchedAt']);if(o.status!==200)return bad();
 return {position:integer(o.position,1,28),endpoint:endpoint(o.endpoint),requestSha256:sha(o.requestSha256),rawResponseSha256:sha(o.rawResponseSha256),status:200,rawResponseBytes:integer(o.rawResponseBytes,1,1048576),fetchedAt:utc(o.fetchedAt)};
}
export type Receipt={mode:'FIXTURE_ONLY';normalizerRevision:'gsc-index-sitemaps-v1';productionEligible:false;authorizesMetricPass:false;workspaceId:string;projectId:string;configVersionId:string;scopeVersionId:string;propertyType:PropertyType;propertySha256:string;approvedInventorySha256:string;selectionSha256:string;permissionLevel:Permission;startedAt:string;finishedAt:string;inspectionRows:InspectionRow[];sitemapList:SitemapList|null;sitemapDetails:SitemapRow[];sources:SourceEvidence[]};
export function parseReceipt(v:unknown):Receipt{
 const o=record(v,['mode','normalizerRevision','productionEligible','authorizesMetricPass','workspaceId','projectId','configVersionId','scopeVersionId','propertyType','propertySha256','approvedInventorySha256','selectionSha256','permissionLevel','startedAt','finishedAt','inspectionRows','sitemapList','sitemapDetails','sources']);
 if(o.mode!=='FIXTURE_ONLY'||o.normalizerRevision!=='gsc-index-sitemaps-v1'||o.productionEligible!==false||o.authorizesMetricPass!==false)return bad();
 const a:Receipt={mode:'FIXTURE_ONLY',normalizerRevision:'gsc-index-sitemaps-v1',productionEligible:false,authorizesMetricPass:false,workspaceId:uuid(o.workspaceId),projectId:uuid(o.projectId),configVersionId:uuid(o.configVersionId),scopeVersionId:uuid(o.scopeVersionId),propertyType:propertyType(o.propertyType),propertySha256:sha(o.propertySha256),approvedInventorySha256:sha(o.approvedInventorySha256),selectionSha256:sha(o.selectionSha256),permissionLevel:permission(o.permissionLevel),startedAt:utc(o.startedAt),finishedAt:utc(o.finishedAt),inspectionRows:bounded(o.inspectionRows,20,parseInspection),sitemapList:nullable(o.sitemapList,sitemapList),sitemapDetails:bounded(o.sitemapDetails,5,sitemapRow),sources:bounded(o.sources,28,source)};
 const count=a.inspectionRows.length+(a.sitemapList!==null?1:0)+a.sitemapDetails.length+2;
 if(count<3||count!==a.sources.length||Date.parse(a.finishedAt)<Date.parse(a.startedAt)||Date.parse(a.finishedAt)-Date.parse(a.startedAt)>120000)return bad();
 const expected:Endpoint[]=['PROPERTY',...a.inspectionRows.map(()=>'INSPECT' as const),...(a.sitemapList?['SITEMAPS_LIST' as const]:[]),...a.sitemapDetails.map(()=>'SITEMAP_GET' as const),'PROPERTY_RECHECK'];
 let prev=Date.parse(a.startedAt),bytes=0;for(const [i,s] of a.sources.entries()){const t=Date.parse(s.fetchedAt);if(s.position!==i+1||s.endpoint!==expected[i]||t<prev||t>Date.parse(a.finishedAt))return bad();prev=t;bytes+=s.rawResponseBytes;}if(bytes>4194304)return bad();
 distinct(a.inspectionRows.map(x=>x.inspectionUrlSha256));distinct(a.sitemapDetails.map(x=>x.pathSha256));
 for(const [i,row] of a.inspectionRows.entries()){const s=a.sources[i+1];if(!s||row.ordinal!==i+1||row.sourceOrdinal!==s.position||row.lastCrawlTime!==null&&Date.parse(row.lastCrawlTime)>Date.parse(s.fetchedAt))return bad();}
 let offset=1+a.inspectionRows.length;
 if(a.sitemapList){const s=a.sources[offset++];if(!s||a.sitemapList.sourceOrdinal!==s.position)return bad();for(const row of a.sitemapList.rows)validateSitemapTimes(row,s);}
 for(const [i,row] of a.sitemapDetails.entries()){const s=a.sources[offset+i];if(!s||row.ordinal!==i+1||row.sourceOrdinal!==s.position)return bad();validateSitemapTimes(row,s);}
 return a;
}
function validateSitemapTimes(row:SitemapRow,source:SourceEvidence){for(const x of [row.lastSubmitted,row.lastDownloaded])if(x!==null&&Date.parse(x)>Date.parse(source.fetchedAt))bad()}
