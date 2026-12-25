
import {canonicalScopeUrl} from './setup';
import {staticRuleIds,type StaticRuleId} from './liveStaticPolicy';
const bad=()=>new Error('Некорректное статическое наблюдение HTTP v3');
function object(v:unknown){if(!v||typeof v!=='object'||Array.isArray(v))throw bad();return v as Record<string,unknown>}
function exact(o:Record<string,unknown>,fields:string[]){if(Object.keys(o).length!==fields.length||fields.some(k=>!Object.prototype.hasOwnProperty.call(o,k)))throw bad()}
function integer(v:unknown,max=1048576,min=0){if(typeof v!=='number'||!Number.isSafeInteger(v)||v<min||v>max)throw bad();return v}
function boolean(v:unknown){if(typeof v!=='boolean')throw bad();return v}
function one<T extends string>(v:unknown,values:readonly T[]):T{if(typeof v!=='string'||!values.includes(v as T))throw bad();return v as T}
function sha(v:unknown){if(typeof v!=='string'||!/^[a-f0-9]{64}$/.test(v))throw bad();return v}
function uuid(v:unknown){if(typeof v!=='string'||!/^[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}$/.test(v))throw bad();return v}
function nullable<T>(v:unknown,p:(v:unknown)=>T):T|null{return v===null?null:p(v)}
function array<T>(v:unknown,p:(v:unknown)=>T,max:number){if(!Array.isArray(v)||v.length>max)throw bad();const a=v.map(p);if(new Set(a).size!==a.length)throw bad();return a}
const state=(v:unknown)=>one(v,['OBSERVED','ABSENT','INVALID','PARTIAL','UNSUPPORTED','NO_DATA'] as const);
const verdict=(v:unknown)=>one(v,['FAIL','PARTIAL','NO_DATA'] as const);
const charset=(v:unknown)=>one(v,['UTF8','OTHER','ABSENT','INVALID','CONFLICT'] as const);
const reasonCodes=['HSTS_MISSING','HSTS_INVALID','HSTS_MAX_AGE_BELOW_POLICY','HSTS_SUBDOMAINS_REQUIRED','HSTS_OBSERVED','HTML_BYTES_OVER_LIMIT','ICON_DECLARATIONS_OBSERVED','HTML_SIZE_OBSERVED','COMMENT_BUDGET_EXCEEDED','COMMENT_METRICS_OBSERVED','HTML_UTF8_INVALID','CHARSET_CONFLICT','CHARSET_OBSERVED','META_KEYWORD_LIST','META_KEYWORDS_OBSERVED','JSON_LD_INVALID','EXPECTED_SCHEMA_TYPE_UNCONFIRMED','SCHEMA_TYPE_OBSERVED','SOURCE_UNAVAILABLE','BODY_INCOMPLETE','UNSUPPORTED_MEDIA','PARSER_LIMIT','POLICY_MISSING'] as const;
const missing=['TEMPLATE_INVENTORY','RENDERED_DOM','NU_VALIDATOR','SCHEMA_VALIDATOR','ICON_HTTP_TARGETS','PRIOR_RELEASE','EXPLICIT_HSTS_SCOPE'] as const;
const parts=(o:Record<string,unknown>)=>({state:state(o.state),localVerdict:verdict(o.localVerdict)});
function observation(v:unknown){
 const o=object(v);exact(o,['revision','bodyState','bodySha256','hsts','sizeIcons','comments','encoding','keywords','jsonLd','findings','parentMetricPassAuthorized']);
 if(o.revision!=='static-html-evidence-v1'||o.parentMetricPassAuthorized!==false)throw bad();
 const h=object(o.hsts);exact(h,['state','localVerdict','reason','fieldCount','maxAgeSeconds','includeSubdomains']);
 const hsts={...parts(h),reason:one(h.reason,['HSTS_OBSERVED','HSTS_MISSING','HSTS_MAX_AGE_BELOW_POLICY','HSTS_SUBDOMAINS_REQUIRED','HSTS_INVALID','SOURCE_UNAVAILABLE','BODY_INCOMPLETE','POLICY_MISSING','PARSER_LIMIT'] as const),fieldCount:integer(h.fieldCount,128),maxAgeSeconds:nullable(h.maxAgeSeconds,x=>integer(x,Number.MAX_SAFE_INTEGER)),includeSubdomains:boolean(h.includeSubdomains)};
 const si=object(o.sizeIcons);exact(si,['state','localVerdict','identityHtmlBytes','iconDeclarations','appleIconDeclarations','iconAvailabilityKnown']);if(si.iconAvailabilityKnown!==false)throw bad();
 const sizeIcons={...parts(si),identityHtmlBytes:nullable(si.identityHtmlBytes,integer),iconDeclarations:integer(si.iconDeclarations,10000),appleIconDeclarations:integer(si.appleIconDeclarations,10000),iconAvailabilityKnown:false as const};
 const c=object(o.comments);exact(c,['state','localVerdict','observedComments','commentBytes','bodyBytes','basisPoints']);
 const comments={...parts(c),observedComments:integer(c.observedComments,10000),commentBytes:nullable(c.commentBytes,integer),bodyBytes:nullable(c.bodyBytes,integer),basisPoints:nullable(c.basisPoints,x=>integer(x,10000))};
 if(comments.commentBytes!==null&&comments.bodyBytes!==null&&comments.commentBytes>comments.bodyBytes||comments.basisPoints!==null&&(comments.commentBytes===null||!comments.bodyBytes||comments.basisPoints!==Math.floor(comments.commentBytes*10000/comments.bodyBytes)))throw bad();
 const en=object(o.encoding);exact(en,['state','localVerdict','header','meta','utf8Bom','strictUtf8','charsetDeclarations','first1024','nuValidationAvailable']);if(en.nuValidationAvailable!==false)throw bad();
 const encoding={...parts(en),header:charset(en.header),meta:charset(en.meta),utf8Bom:boolean(en.utf8Bom),strictUtf8:nullable(en.strictUtf8,boolean),charsetDeclarations:integer(en.charsetDeclarations,10000),first1024:boolean(en.first1024),nuValidationAvailable:false as const};
 const k=object(o.keywords);exact(k,['state','tags','phrases','repeatedPhrases','largestList','localVerdict','manualSpamJudgmentAvailable']);if(k.manualSpamJudgmentAvailable!==false)throw bad();
 const keywords={...parts(k),tags:integer(k.tags,10000),phrases:integer(k.phrases,10000),repeatedPhrases:integer(k.repeatedPhrases,10000),largestList:integer(k.largestList,10000),manualSpamJudgmentAvailable:false as const};
 if(keywords.repeatedPhrases>keywords.phrases||keywords.largestList>keywords.phrases)throw bad();
 const j=object(o.jsonLd);exact(j,['state','localVerdict','blocks','validBlocks','invalidBlocks','unsupportedContexts','jsonBytes','nodes','matchedExpectedTypes','externalValidationAvailable']);if(j.externalValidationAvailable!==false)throw bad();
 const jsonLd={...parts(j),blocks:integer(j.blocks,10000),validBlocks:integer(j.validBlocks,10000),invalidBlocks:integer(j.invalidBlocks,10000),unsupportedContexts:integer(j.unsupportedContexts,10000),jsonBytes:integer(j.jsonBytes,65536),nodes:integer(j.nodes,10000),matchedExpectedTypes:array(j.matchedExpectedTypes,x=>one(x,['Organization','BreadcrumbList'] as const),2),externalValidationAvailable:false as const};
 if(jsonLd.validBlocks+jsonLd.invalidBlocks>jsonLd.blocks||jsonLd.unsupportedContexts>jsonLd.blocks)throw bad();
 const f=object(o.findings),ids=Object.keys(f);if(!ids.length||ids.some(id=>!staticRuleIds.includes(id as StaticRuleId)))throw bad();const localVerdicts:Record<StaticRuleId,string>={'X-01':hsts.localVerdict,'M-X1':sizeIcons.localVerdict,'M-15':comments.localVerdict,'M-21':encoding.localVerdict,'M-37':keywords.localVerdict,'M-48a':jsonLd.localVerdict};
 const findings=Object.fromEntries((ids as StaticRuleId[]).map(id=>{const r=object(f[id]);exact(r,['verdict','complete','reasons','missingSources']);if(r.complete!==false||r.verdict!==localVerdicts[id])throw bad();const reasons=array(r.reasons,x=>one(x,reasonCodes),10),missingSources=array(r.missingSources,x=>one(x,missing),7);if(reasons.length!==1||!missingSources.length)throw bad();return [id,{verdict:verdict(r.verdict),complete:false as const,reasons,missingSources}]}));
 return {revision:'static-html-evidence-v1' as const,bodyState:one(o.bodyState,['COMPLETE_UTF8_HTML','INCOMPLETE','NON_HTML','NON_IDENTITY','INVALID_UTF8','UNSUPPORTED_CHARSET','INVALID_HEADERS','NON_SUCCESS'] as const),bodySha256:sha(o.bodySha256),hsts,sizeIcons,comments,encoding,keywords,jsonLd,findings,parentMetricPassAuthorized:false as const}
}
export function parseStaticFacts(v:unknown){
 const o=object(v);exact(o,['rootOrdinal','hopIndex','walkId','dialIntentId','targetUrl','bodySha256','bodyBytes','status','tlsVerified','bodyComplete','facts']);
 if(typeof o.targetUrl!=='string'||canonicalScopeUrl(o.targetUrl).url!==o.targetUrl)throw bad();
 const bodySha256=sha(o.bodySha256),bodyBytes=integer(o.bodyBytes),status=integer(o.status,599,200),tlsVerified=boolean(o.tlsVerified),bodyComplete=boolean(o.bodyComplete),facts=observation(o.facts);
 if(facts.bodySha256!==bodySha256||tlsVerified!==o.targetUrl.startsWith('https://')||facts.bodyState==='COMPLETE_UTF8_HTML'&&(!bodyComplete||status!==200)||facts.sizeIcons.identityHtmlBytes!==null&&(facts.sizeIcons.identityHtmlBytes!==bodyBytes||facts.bodyState!=='COMPLETE_UTF8_HTML')||facts.comments.bodyBytes!==facts.sizeIcons.identityHtmlBytes)throw bad();
 return {rootOrdinal:integer(o.rootOrdinal,8,1),hopIndex:integer(o.hopIndex,0),walkId:uuid(o.walkId),dialIntentId:uuid(o.dialIntentId),targetUrl:o.targetUrl,bodySha256,bodyBytes,status,tlsVerified,bodyComplete,facts}
}
export type StaticFacts=ReturnType<typeof parseStaticFacts>;
