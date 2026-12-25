import {structureRuleIds,structureMissing,structureUrl,type StructureRuleId} from './liveStructurePolicy';
const bad=()=>new Error('Некорректное наблюдение статической структуры HTTP v5');
function obj(v:unknown){if(!v||typeof v!=='object'||Array.isArray(v))throw bad();return v as Record<string,unknown>}
function keys(o:Record<string,unknown>,fields:string[]){if(Object.keys(o).length!==fields.length||fields.some(k=>!Object.prototype.hasOwnProperty.call(o,k)))throw bad()}
function integer(v:unknown,max=1048576,min=0){if(typeof v!=='number'||!Number.isSafeInteger(v)||v<min||v>max)throw bad();return v}
function boolean(v:unknown){if(typeof v!=='boolean')throw bad();return v}
function one<T extends string>(v:unknown,values:readonly T[]):T{if(typeof v!=='string'||!values.includes(v as T))throw bad();return v as T}
function sha(v:unknown){if(typeof v!=='string'||!/^[a-f0-9]{64}$/.test(v))throw bad();return v}
function uuid(v:unknown){if(typeof v!=='string'||!/^[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}$/.test(v))throw bad();return v}
const bodyStates=['COMPLETE_UTF8_HTML','COMPLETE_UTF8_TEXT','NON_SUCCESS','BODY_INCOMPLETE','NON_IDENTITY','UNSUPPORTED_MEDIA','INVALID_UTF8','UNSUPPORTED_CHARSET','INVALID_HEADERS','PARSER_LIMIT'] as const;
function counts<T extends string>(v:unknown,fields:readonly T[],max:number):Record<T,number>{const o=obj(v);keys(o,[...fields]);return Object.fromEntries(fields.map(k=>[k,integer(o[k],max)])) as Record<T,number>}
function observation(v:unknown,targetUrl:string){
 const o=obj(v);keys(o,['revision','bodyState','bodySha256','relative','htmlSitemap','urlPath','anchors','breadcrumbs','imageAttributes','hidden','external','hreflang','snippets','contentSignals','findings','parentMetricPassAuthorized']);if(o.revision!=='static-structure-evidence-v1'||o.parentMetricPassAuthorized!==false)throw bad();
 const bodyState=one(o.bodyState,bodyStates),html=bodyState==='COMPLETE_UTF8_HTML',text=bodyState==='COMPLETE_UTF8_TEXT';
 const r=obj(o.relative);keys(r,['relativeDeclarations','matchedExpected','matchedTarget','mismatchedTarget','unsupportedExpected','baseAmbiguous']);
 const relative={relativeDeclarations:integer(r.relativeDeclarations,1000),matchedExpected:integer(r.matchedExpected,1000),matchedTarget:integer(r.matchedTarget,1000),mismatchedTarget:integer(r.mismatchedTarget,1000),unsupportedExpected:integer(r.unsupportedExpected,1000),baseAmbiguous:boolean(r.baseAmbiguous)};
 if(relative.matchedExpected>relative.relativeDeclarations||relative.matchedTarget+relative.mismatchedTarget+relative.unsupportedExpected!==relative.matchedExpected||relative.baseAmbiguous&&(relative.matchedTarget!==0||relative.mismatchedTarget!==0))throw bad();
 const sm=obj(o.htmlSitemap);keys(sm,['declarations','classified','distinctMatchedSections','expectedSections','unsupported']);
 const htmlSitemap={declarations:integer(sm.declarations,1000),classified:integer(sm.classified,1000),distinctMatchedSections:integer(sm.distinctMatchedSections,100),expectedSections:integer(sm.expectedSections,100),unsupported:integer(sm.unsupported,1000)};
 if(htmlSitemap.classified+htmlSitemap.unsupported!==htmlSitemap.declarations||htmlSitemap.distinctMatchedSections>Math.min(htmlSitemap.classified,htmlSitemap.expectedSections)||relative.relativeDeclarations>htmlSitemap.declarations)throw bad();
 const p=obj(o.urlPath);keys(p,['pathChars','tokenCount','distinctTokens','maxOccurrences','repeatedOverPolicy','longerThanPolicy','excludedOccurrences']);
 const urlPath={pathChars:integer(p.pathChars,8192),tokenCount:integer(p.tokenCount,8192),distinctTokens:integer(p.distinctTokens,8192),maxOccurrences:integer(p.maxOccurrences,8192),repeatedOverPolicy:boolean(p.repeatedOverPolicy),longerThanPolicy:boolean(p.longerThanPolicy),excludedOccurrences:integer(p.excludedOccurrences,8192)};
 if(urlPath.distinctTokens>urlPath.tokenCount||urlPath.maxOccurrences>urlPath.tokenCount||urlPath.tokenCount+urlPath.excludedOccurrences>urlPath.pathChars)throw bad();
 const anchors=counts(o.anchors,['internalAnchors','emptySourceText','genericSourceText','withAriaLabel','withAriaLabelledby','withImageAlt','unsupported'] as const,1000);
 if(anchors.internalAnchors>htmlSitemap.declarations||anchors.unsupported>htmlSitemap.declarations||Math.max(anchors.emptySourceText,anchors.genericSourceText,anchors.withAriaLabel,anchors.withAriaLabelledby,anchors.withImageAlt)>anchors.internalAnchors)throw bad();
 const b=obj(o.breadcrumbs);keys(b,['blocks','applicableLists','expectedItems','comparableItems','matchingItems','mismatchingItems','unsupportedItems','invalidJson','jsonCapped']);
 const breadcrumbs={blocks:integer(b.blocks,1000),applicableLists:integer(b.applicableLists,1000),expectedItems:integer(b.expectedItems,20),comparableItems:integer(b.comparableItems,20),matchingItems:integer(b.matchingItems,20),mismatchingItems:integer(b.mismatchingItems,20),unsupportedItems:integer(b.unsupportedItems,1000),invalidJson:integer(b.invalidJson,1000),jsonCapped:boolean(b.jsonCapped)};
 if(breadcrumbs.invalidJson>breadcrumbs.blocks||breadcrumbs.comparableItems>breadcrumbs.expectedItems||breadcrumbs.matchingItems+breadcrumbs.mismatchingItems!==breadcrumbs.comparableItems||breadcrumbs.comparableItems>0&&(breadcrumbs.applicableLists!==1||breadcrumbs.jsonCapped||breadcrumbs.invalidJson!==0))throw bad();
 const im=obj(o.imageAttributes);keys(im,['imageDeclarations','excludedImages','attributeSamples','repeatCandidates','listCandidates','unsupportedAttributes']);
 const imageAttributes={imageDeclarations:integer(im.imageDeclarations,1000),excludedImages:integer(im.excludedImages,1000),attributeSamples:integer(im.attributeSamples,2000),repeatCandidates:integer(im.repeatCandidates,2000),listCandidates:integer(im.listCandidates,2000),unsupportedAttributes:integer(im.unsupportedAttributes,2000)};
 if(imageAttributes.excludedImages>imageAttributes.imageDeclarations||imageAttributes.attributeSamples+imageAttributes.unsupportedAttributes>2*(imageAttributes.imageDeclarations-imageAttributes.excludedImages)||Math.max(imageAttributes.repeatCandidates,imageAttributes.listCandidates)>imageAttributes.attributeSamples)throw bad();
 const hidden=counts(o.hidden,['hiddenAttributeElements','displayNoneDeclarations','visibilityHiddenDeclarations','ariaHiddenTrueElements','unsupportedStyle'] as const,10000);
 const external=counts(o.external,['externalDeclarations','registeredMatches','matchingRel','mismatchingRel','unsupported'] as const,1000);
 if(external.externalDeclarations>htmlSitemap.declarations||external.registeredMatches>external.externalDeclarations||external.matchingRel+external.mismatchingRel>external.registeredMatches||external.unsupported>htmlSitemap.declarations)throw bad();
 const h=obj(o.hreflang);keys(h,['htmlDeclarations','headerDeclarations','matchedLanguage','matchingTarget','mismatchingTarget','duplicateLanguage','unsupported']);
 const hreflang={htmlDeclarations:integer(h.htmlDeclarations,1000),headerDeclarations:integer(h.headerDeclarations,1000),matchedLanguage:integer(h.matchedLanguage,1000),matchingTarget:integer(h.matchingTarget,1000),mismatchingTarget:integer(h.mismatchingTarget,1000),duplicateLanguage:integer(h.duplicateLanguage,1000),unsupported:integer(h.unsupported,10000)},totalHreflang=hreflang.htmlDeclarations+hreflang.headerDeclarations;
 if(totalHreflang>1000||Math.max(hreflang.matchedLanguage,hreflang.duplicateLanguage)>totalHreflang||hreflang.matchingTarget+hreflang.mismatchingTarget!==hreflang.matchedLanguage)throw bad();
 const sn=obj(o.snippets);keys(sn,['metaDeclarations','headerDeclarations','noindexObserved','nosnippetObserved','minMaxSnippet','unlimitedObserved','dataNosnippetElements','unsupported','policyMismatchCandidate']);
 const snippets={metaDeclarations:integer(sn.metaDeclarations,1000),headerDeclarations:integer(sn.headerDeclarations,128),noindexObserved:boolean(sn.noindexObserved),nosnippetObserved:boolean(sn.nosnippetObserved),minMaxSnippet:sn.minMaxSnippet===null?null:integer(sn.minMaxSnippet,1000000),unlimitedObserved:boolean(sn.unlimitedObserved),dataNosnippetElements:integer(sn.dataNosnippetElements,10000),unsupported:integer(sn.unsupported,10000),policyMismatchCandidate:boolean(sn.policyMismatchCandidate)};
 if(snippets.minMaxSnippet===0&&!snippets.nosnippetObserved)throw bad();
 const cs=obj(o.contentSignals);keys(cs,['groups','signalLines','knownFields','matchingExpected','mismatchingExpected','conflictingExpected','unspecifiedExpected','experimentalUseFields','unsupported']);
 const contentSignals={groups:integer(cs.groups,10000),signalLines:integer(cs.signalLines,10000),knownFields:integer(cs.knownFields,10000),matchingExpected:integer(cs.matchingExpected,60),mismatchingExpected:integer(cs.mismatchingExpected,60),conflictingExpected:integer(cs.conflictingExpected,60),unspecifiedExpected:integer(cs.unspecifiedExpected,60),experimentalUseFields:integer(cs.experimentalUseFields,10000),unsupported:integer(cs.unsupported,10000)},signalCount=contentSignals.matchingExpected+contentSignals.mismatchingExpected+contentSignals.conflictingExpected+contentSignals.unspecifiedExpected;
 if(signalCount>60||!text&&signalCount!==0)throw bad();
 const unavailable=bodyState==='BODY_INCOMPLETE'?'BODY_INCOMPLETE':bodyState==='PARSER_LIMIT'?'PARSER_LIMIT':['UNSUPPORTED_MEDIA','NON_IDENTITY','UNSUPPORTED_CHARSET'].includes(bodyState)?'UNSUPPORTED_MEDIA':'SOURCE_UNAVAILABLE';
 const f=obj(o.findings),ids=Object.keys(f);if(!ids.length||ids.some(id=>!structureRuleIds.includes(id as StructureRuleId)))throw bad();
 const findings=Object.fromEntries((ids as StructureRuleId[]).map(id=>{
  const q=obj(f[id]);keys(q,['verdict','complete','reasons','missingSources']);const verdict=one(q.verdict,['FAIL','PARTIAL','NO_DATA'] as const),mm=structureMissing[id];
  if(q.complete!==false||!Array.isArray(q.reasons)||q.reasons.length!==1||!Array.isArray(q.missingSources)||q.missingSources.length!==mm.length||q.missingSources.some((x,i)=>x!==mm[i]))throw bad();
  let expectedVerdict:string=html?'PARTIAL':'NO_DATA',expectedReason:string=unavailable;
  if(html)switch(id){
   case 'M-22':if(!relative.baseAmbiguous&&relative.mismatchedTarget>0){expectedVerdict='FAIL';expectedReason='RELATIVE_TARGET_MISMATCH'}else expectedReason='RELATIVE_LINK_DECLARATIONS_OBSERVED';break;
   case 'M-29':expectedReason='HTML_SITEMAP_DECLARATIONS_OBSERVED';break;
   case 'M-32':expectedReason=urlPath.repeatedOverPolicy||urlPath.longerThanPolicy?'URL_PATH_LEXICAL_CANDIDATE':'URL_PATH_LEXICAL_OBSERVED';if(!urlPath.pathChars){expectedVerdict='NO_DATA';expectedReason='UNSUPPORTED_MEDIA'}break;
   case 'M-39':expectedReason='ANCHOR_DECLARATIONS_OBSERVED';break;
   case 'M-40':expectedReason='BREADCRUMB_DECLARATIONS_OBSERVED';break;
   case 'M-42':expectedReason=imageAttributes.repeatCandidates>0||imageAttributes.listCandidates>0?'IMAGE_ATTRIBUTE_LEXICAL_CANDIDATE':'IMAGE_ATTRIBUTE_LEXICAL_OBSERVED';break;
   case 'M-43':expectedReason='HIDDEN_DECLARATIONS_OBSERVED';break;
   case 'M-45':expectedReason=external.mismatchingRel>0?'EXTERNAL_REL_DECLARATION_CANDIDATE':'EXTERNAL_LINK_DECLARATIONS_OBSERVED';break;
   case 'M-49':expectedReason='HREFLANG_DECLARATIONS_OBSERVED';break;
   case 'M-67':expectedReason=snippets.policyMismatchCandidate?'SNIPPET_RESTRICTION_CANDIDATE':'SNIPPET_DECLARATIONS_OBSERVED';break;
  }
  if(id==='M-29'&&htmlSitemap.expectedSections<1||id==='M-40'&&breadcrumbs.expectedItems<1)throw bad();
  if(id==='M-32'){
   const rawPath=new URL(targetUrl).pathname,supported=/^[A-Za-z0-9/._-]*$/.test(rawPath);
   if(supported?urlPath.pathChars!==rawPath.length:urlPath.pathChars!==0||urlPath.repeatedOverPolicy||urlPath.longerThanPolicy)throw bad();
  }
  if(id==='M-71'){if(new URL(targetUrl).pathname!=='/robots.txt'||text&&signalCount<1)throw bad();expectedVerdict=text?'PARTIAL':'NO_DATA';expectedReason=text?contentSignals.mismatchingExpected>0||contentSignals.conflictingExpected>0?'CONTENT_SIGNAL_DECLARATION_CANDIDATE':'CONTENT_SIGNAL_DECLARATIONS_OBSERVED':unavailable}
  if(verdict!==expectedVerdict||q.reasons[0]!==expectedReason)throw bad();
  return [id,{verdict,complete:false as const,reasons:[expectedReason],missingSources:[...mm]}]
 }));
 return {revision:'static-structure-evidence-v1' as const,bodyState,bodySha256:sha(o.bodySha256),relative,htmlSitemap,urlPath,anchors,breadcrumbs,imageAttributes,hidden,external,hreflang,snippets,contentSignals,findings,parentMetricPassAuthorized:false as const}
}
export function parseStructureFacts(v:unknown){
 const o=obj(v);keys(o,['rootOrdinal','hopIndex','walkId','dialIntentId','targetUrl','bodySha256','bodyBytes','status','tlsVerified','bodyComplete','facts']);const targetUrl=structureUrl(o.targetUrl);
 const bodySha256=sha(o.bodySha256),bodyBytes=integer(o.bodyBytes),status=integer(o.status,599,200),tlsVerified=boolean(o.tlsVerified),bodyComplete=boolean(o.bodyComplete),facts=observation(o.facts,targetUrl);
 if(facts.bodySha256!==bodySha256||tlsVerified!==targetUrl.startsWith('https://')||['COMPLETE_UTF8_HTML','COMPLETE_UTF8_TEXT','PARSER_LIMIT','UNSUPPORTED_CHARSET','INVALID_UTF8','NON_IDENTITY','UNSUPPORTED_MEDIA'].includes(facts.bodyState)&&(!bodyComplete||status!==200)||facts.bodyState==='NON_SUCCESS'&&status===200||facts.bodyState==='BODY_INCOMPLETE'&&(bodyComplete||status!==200))throw bad();
 return {rootOrdinal:integer(o.rootOrdinal,8,1),hopIndex:integer(o.hopIndex,0),walkId:uuid(o.walkId),dialIntentId:uuid(o.dialIntentId),targetUrl,bodySha256,bodyBytes,status,tlsVerified,bodyComplete,facts}
}
export type StructureFacts=ReturnType<typeof parseStructureFacts>;
