import {parseReceiptSummary,parseNormalizedProfile,parseReceipt,importSummaryOf,verifyReceiptSummary,verifiedReceipt,type ReceiptSummary,type Receipt,type Profile,type Group,type ImportRun} from './browserComparison';
export const browserSource='BROWSER_COMPARISON_REPORT' as const,browserKind='BROWSER_PROFILE' as const;
export const browserRuleIds=['M-18','M-19','M-25'] as const;
export type BrowserRuleId=typeof browserRuleIds[number];
export const isBrowserRule=(r:string):r is BrowserRuleId=>browserRuleIds.some(id=>id===r);
export const browserPositive:Record<BrowserRuleId,string>={'M-18':'OWNER_DECLARED_MOBILE_HORIZONTAL_OVERFLOW_CANDIDATE','M-19':'OWNER_DECLARED_DESKTOP_MOBILE_MEASURED_SIGNAL_MISMATCH','M-25':'OWNER_DECLARED_JS_TOGGLE_MAIN_TEXT_EMPTY_NONEMPTY'};
export const browserUnavailable='BROWSER_COMPARISON_SOURCE_MISSING_OR_STALE',browserNoWitness='NO_ELIGIBLE_RETAINED_BROWSER_WITNESS';
export const browserMissing:Record<BrowserRuleId,string[]>={'M-18':['MANUAL_MOBILE_USABILITY','PRIMARY_CONTROL_VISIBILITY','TEMPLATE_DEVICE_INVENTORY','VERIFIED_BROWSER_CAPTURE'],'M-19':['CRITICAL_CONTENT_SEMANTIC_REVIEW','FULL_RENDERED_DOM_AND_LINKS','ROBOTS_SCHEMA_PARITY','TEMPLATE_DEVICE_INVENTORY','VERIFIED_BROWSER_CAPTURE','VERIFIED_RELEASE_CONTEXT'],'M-25':['GSC_URL_INSPECTION','IMPORTANT_FACTS_REVIEW','SOURCE_HTML_COMPARISON','TEMPLATE_URL_INVENTORY','VERIFIED_BROWSER_CAPTURE','VERIFIED_RELEASE_CONTEXT']};
export const browserMissingFor=(id:BrowserRuleId,reason:string)=>[...browserMissing[id],...(reason===browserUnavailable?['FRESH_COMPATIBLE_BROWSER_REPORT']:reason===browserNoWitness?['FRESH_COMPATIBLE_POSITIVE_OBSERVATION']:[])].sort();
export type BrowserSourceSnapshot={source:typeof browserSource;importId:string;configVersionId:string;sourceVersion:'owner-upload-v1';normalizerRevision:'browser-comparison-normalized-v1';bindingRevision:'browser-comparison-owner-v1';normalizedSha256:string;importedAt:string;observationAt:string;ageBasis:'OWNER_DECLARED_BROWSER_CAPTURE_END';freshness:'FRESH'|'STALE';sourceTrust:'OWNER_UPLOADED_UNVERIFIED';receipt:ReceiptSummary};
export type BrowserProfileEvidence={groupOrdinal:number;pageUrlSha256:string;mainSelectorSha256:string;pairDesktopMobile360Eligible:boolean;pairDesktopMobile390Eligible:boolean;pairDesktopJsToggleEligible:boolean;profile:Profile};
export type BrowserEvidence={evidenceId:string;source:typeof browserSource;importId:string;normalizedSha256:string;kind:typeof browserKind;ordinal:number;sourceTrust:'OWNER_UPLOADED_UNVERIFIED';browserProfile:BrowserProfileEvidence};
const fields=['CANONICAL','H1_COUNT','MAIN_TEXT','TITLE'] as const;
export type DifferingField=typeof fields[number];
export type BrowserWitness={kind:'MOBILE_OVERFLOW';groupOrdinal:number;profileOrdinal:2|3;evidenceId:string;clientWidthCssPx:number;scrollWidthCssPx:number;deltaCssPx:number}|{kind:'DESKTOP_MOBILE_SIGNAL_MISMATCH';groupOrdinal:number;desktopProfileOrdinal:1;mobileProfileOrdinal:2|3;desktopEvidenceId:string;mobileEvidenceId:string;differingFields:DifferingField[]}|{kind:'JS_TOGGLE_MAIN_TEXT_GAP';groupOrdinal:number;jsOffProfileOrdinal:4;jsOnProfileOrdinal:1;jsOffEvidenceId:string;jsOnEvidenceId:string};
type Candidate={kind:'MOBILE_OVERFLOW';groupOrdinal:number;profileOrdinal:2|3;clientWidthCssPx:number;scrollWidthCssPx:number;deltaCssPx:number}|{kind:'DESKTOP_MOBILE_SIGNAL_MISMATCH';groupOrdinal:number;desktopProfileOrdinal:1;mobileProfileOrdinal:2|3;differingFields:DifferingField[]}|{kind:'JS_TOGGLE_MAIN_TEXT_GAP';groupOrdinal:number;jsOffProfileOrdinal:4;jsOnProfileOrdinal:1};
const invalid=()=>new Error('Ответ сохранённых браузерных наблюдений не соответствует контракту');
function obj(v:unknown,keys:readonly string[]){if(!v||typeof v!=='object'||Array.isArray(v))throw invalid();const o=v as Record<string,unknown>;if(Object.keys(o).length!==keys.length||keys.some(k=>!Object.prototype.hasOwnProperty.call(o,k)))throw invalid();return o}
function str(v:unknown){if(typeof v!=='string')throw invalid();return v}
function uuid(v:unknown){const s=str(v);if(!/^[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}$/.test(s))throw invalid();return s}
function sha(v:unknown){const s=str(v);if(!/^[a-f0-9]{64}$/.test(s))throw invalid();return s}
const emptySha='e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855';
function nonemptySha(v:unknown){const s=sha(v);if(s===emptySha)throw invalid();return s}
function one<K extends string>(v:unknown,allowed:readonly K[]):K{if(typeof v!=='string'||!allowed.includes(v as K))throw invalid();return v as K}
function int(v:unknown,min:number,max:number){if(typeof v!=='number'||!Number.isSafeInteger(v)||Object.is(v,-0)||v<min||v>max)throw invalid();return v}
function bool(v:unknown){if(typeof v!=='boolean')throw invalid();return v}
function exact<T extends string|number>(v:unknown,e:T):T{if(v!==e)throw invalid();return e}
function arr<T>(v:unknown,min:number,max:number,parse:(x:unknown,i:number)=>T):T[]{if(!Array.isArray(v)||v.length<min||v.length>max)throw invalid();return v.map(parse)}
const eq=(a:unknown,b:unknown)=>JSON.stringify(a)===JSON.stringify(b);
export function planMicros(v:string){const m=/^(\d{4}-\d{2}-\d{2}T(?:[01]\d|2[0-3]):[0-5]\d:[0-5]\d)(?:\.(\d{1,6}))?Z$/.exec(v);if(!m||Number(v.slice(0,4))<1970||!Number.isFinite(Date.parse(v))||new Date(v).toISOString().slice(0,19)!==m[1])throw invalid();return BigInt(Date.parse(m[1]+'Z'))*1000n+BigInt((m[2]??'').padEnd(6,'0'))}
function microStamp(v:unknown){const s=str(v);if(!/\.\d{6}Z$/.test(s))throw invalid();planMicros(s);return s}
export function cutoff(created:string,days:number){return planMicros(created)-BigInt(Math.min(int(days,1,90),30))*86400000000n}
export function parseBrowserSource(v:unknown,p:string,config:string,created:string,maxAge:number):BrowserSourceSnapshot{
 const o=obj(v,['source','importId','configVersionId','sourceVersion','normalizerRevision','bindingRevision','normalizedSha256','importedAt','observationAt','ageBasis','freshness','sourceTrust','receipt']),r0=o.receipt;if(!r0||typeof r0!=='object'||Array.isArray(r0))throw invalid();const receipt=parseReceiptSummary(r0,uuid((r0 as Record<string,unknown>).workspaceId),p),importId=uuid(o.importId),importedAt=microStamp(o.importedAt),observationAt=microStamp(o.observationAt),normalizedSha256=sha(o.normalizedSha256),freshness=one(o.freshness,['FRESH','STALE']);
 if(o.configVersionId!==config||receipt.configVersionId!==config||receipt.receiptId===importId||normalizedSha256!==receipt.normalizedSha256||observationAt!==receipt.capturedEndAt||receipt.capturedEndAt>importedAt||receipt.parsedAt>importedAt||planMicros(importedAt)>planMicros(created)||freshness!==(planMicros(observationAt)>=cutoff(created,maxAge)?'FRESH':'STALE'))throw invalid();
 return {source:exact(o.source,browserSource),importId,configVersionId:config,sourceVersion:exact(o.sourceVersion,'owner-upload-v1'),normalizerRevision:exact(o.normalizerRevision,'browser-comparison-normalized-v1'),bindingRevision:exact(o.bindingRevision,'browser-comparison-owner-v1'),normalizedSha256,importedAt,observationAt,ageBasis:exact(o.ageBasis,'OWNER_DECLARED_BROWSER_CAPTURE_END'),freshness,sourceTrust:exact(o.sourceTrust,'OWNER_UPLOADED_UNVERIFIED'),receipt}
}
export async function verifySelectedBrowser(source:BrowserSourceSnapshot,imported:ImportRun,w:string,p:string,expectedOriginHash?:string){
 if(source.receipt.workspaceId!==w||expectedOriginHash!==undefined&&source.receipt.expectedOriginSha256!==expectedOriginHash)throw invalid();
 await verifyReceiptSummary(source.receipt);await verifiedReceipt(parseReceipt(imported.receipt,w,p));return pinnedBrowser(source,imported,p,source.configVersionId,source.receipt.catalogVersionId)!
}
export function pinnedBrowser(source:BrowserSourceSnapshot|undefined,imported:ImportRun|undefined,p:string,config:string,catalog:string):Receipt|undefined{
 if(!source){if(imported)throw invalid();return undefined}
 if(!imported||imported.status!=='COMMITTED'||imported.importId!==source.importId||imported.projectId!==p||imported.configVersionId!==config||source.configVersionId!==config||imported.catalogVersionId!==catalog||imported.previewId!==source.receipt.receiptId||imported.previewId===imported.importId||imported.createdAt!==source.importedAt||imported.receipt.workspaceId!==source.receipt.workspaceId||source.receipt.catalogVersionId!==catalog||!eq(importSummaryOf(imported).receipt,source.receipt))throw invalid();
 const receipt=parseReceipt(imported.receipt,source.receipt.workspaceId,p);if(receipt.normalizedSha256!==source.normalizedSha256||receipt.capturedEndAt!==source.observationAt)throw invalid();return receipt
}
const flat=(group:number,profile:number)=>(group-1)*4+profile;
const profileProjection=(g:Group,p:Profile):BrowserProfileEvidence=>({groupOrdinal:g.groupOrdinal,pageUrlSha256:g.pageUrlSha256,mainSelectorSha256:g.mainSelectorSha256,pairDesktopMobile360Eligible:g.pairDesktopMobile360Eligible,pairDesktopMobile390Eligible:g.pairDesktopMobile390Eligible,pairDesktopJsToggleEligible:g.pairDesktopJsToggleEligible,profile:p});
export function parseBrowserEvidence(v:unknown,source:BrowserSourceSnapshot):BrowserEvidence{
 const o=obj(v,['evidenceId','source','importId','normalizedSha256','kind','ordinal','sourceTrust','browserProfile']),ordinal=int(o.ordinal,1,200),p=obj(o.browserProfile,['groupOrdinal','pageUrlSha256','mainSelectorSha256','pairDesktopMobile360Eligible','pairDesktopMobile390Eligible','pairDesktopJsToggleEligible','profile']),groupOrdinal=int(p.groupOrdinal,1,50),profile=parseNormalizedProfile(p.profile,(ordinal-1)%4,source.receipt);
 if(o.importId!==source.importId||o.normalizedSha256!==source.normalizedSha256||Math.floor((ordinal-1)/4)+1!==groupOrdinal||groupOrdinal>source.receipt.groupsReturned||profile.state!=='CAPTURED')throw invalid();
 return {evidenceId:uuid(o.evidenceId),source:exact(o.source,browserSource),importId:source.importId,normalizedSha256:source.normalizedSha256,kind:exact(o.kind,browserKind),ordinal,sourceTrust:exact(o.sourceTrust,'OWNER_UPLOADED_UNVERIFIED'),browserProfile:{groupOrdinal,pageUrlSha256:nonemptySha(p.pageUrlSha256),mainSelectorSha256:nonemptySha(p.mainSelectorSha256),pairDesktopMobile360Eligible:bool(p.pairDesktopMobile360Eligible),pairDesktopMobile390Eligible:bool(p.pairDesktopMobile390Eligible),pairDesktopJsToggleEligible:bool(p.pairDesktopJsToggleEligible),profile}}
}
export function matchesBrowserEvidence(e:BrowserEvidence,source:BrowserSourceSnapshot,r:Receipt){const g=r.groups[Math.floor((e.ordinal-1)/4)],p=g?.profiles[(e.ordinal-1)%4];return !!g&&!!p&&e.source===browserSource&&e.importId===source.importId&&e.normalizedSha256===source.normalizedSha256&&e.kind===browserKind&&e.sourceTrust==='OWNER_UPLOADED_UNVERIFIED'&&p.state==='CAPTURED'&&eq(e.browserProfile,profileProjection(g,p))}
function mobile(v:unknown):2|3{if(v!==2&&v!==3)throw invalid();return v}
export function parseBrowserGroups(v:unknown,id:BrowserRuleId):BrowserWitness[]{
 return arr(v,0,100,(x)=>{
  if(id==='M-18'){const o=obj(x,['kind','groupOrdinal','profileOrdinal','evidenceId','clientWidthCssPx','scrollWidthCssPx','deltaCssPx']),clientWidthCssPx=int(o.clientWidthCssPx,1,10000000),scrollWidthCssPx=int(o.scrollWidthCssPx,1,10000000),deltaCssPx=int(o.deltaCssPx,2,10000000);if(scrollWidthCssPx-clientWidthCssPx!==deltaCssPx)throw invalid();return {kind:exact(o.kind,'MOBILE_OVERFLOW'),groupOrdinal:int(o.groupOrdinal,1,50),profileOrdinal:mobile(o.profileOrdinal),evidenceId:uuid(o.evidenceId),clientWidthCssPx,scrollWidthCssPx,deltaCssPx}}
  if(id==='M-19'){const o=obj(x,['kind','groupOrdinal','desktopProfileOrdinal','mobileProfileOrdinal','desktopEvidenceId','mobileEvidenceId','differingFields']),desktopEvidenceId=uuid(o.desktopEvidenceId),mobileEvidenceId=uuid(o.mobileEvidenceId),differingFields=arr(o.differingFields,1,4,v=>one(v,fields));if(desktopEvidenceId===mobileEvidenceId||!differingFields.every((f,i)=>i===0||differingFields[i-1]!<f))throw invalid();return {kind:exact(o.kind,'DESKTOP_MOBILE_SIGNAL_MISMATCH'),groupOrdinal:int(o.groupOrdinal,1,50),desktopProfileOrdinal:exact(o.desktopProfileOrdinal,1),mobileProfileOrdinal:mobile(o.mobileProfileOrdinal),desktopEvidenceId,mobileEvidenceId,differingFields}}
  const o=obj(x,['kind','groupOrdinal','jsOffProfileOrdinal','jsOnProfileOrdinal','jsOffEvidenceId','jsOnEvidenceId']),jsOffEvidenceId=uuid(o.jsOffEvidenceId),jsOnEvidenceId=uuid(o.jsOnEvidenceId);if(jsOffEvidenceId===jsOnEvidenceId)throw invalid();return {kind:exact(o.kind,'JS_TOGGLE_MAIN_TEXT_GAP'),groupOrdinal:int(o.groupOrdinal,1,50),jsOffProfileOrdinal:exact(o.jsOffProfileOrdinal,4),jsOnProfileOrdinal:exact(o.jsOnProfileOrdinal,1),jsOffEvidenceId,jsOnEvidenceId}
 })
}
function candidateRefs(c:Candidate):number[]{return c.kind==='MOBILE_OVERFLOW'?[flat(c.groupOrdinal,c.profileOrdinal)]:c.kind==='DESKTOP_MOBILE_SIGNAL_MISMATCH'?[flat(c.groupOrdinal,1),flat(c.groupOrdinal,c.mobileProfileOrdinal)]:[flat(c.groupOrdinal,4),flat(c.groupOrdinal,1)]}
function measuredMismatch(a:Profile['title'],b:Profile['title']){return !!a&&!!b&&a.state!=='NOT_MEASURED'&&b.state!=='NOT_MEASURED'&&a.sha256!==b.sha256}
function differs(a:Profile,b:Profile):DifferingField[]{
 const out:DifferingField[]=[],x=a.canonical,y=b.canonical;
 if(x&&y&&(x.state==='SINGLE'&&y.state==='SINGLE'&&x.hrefSha256!==y.hrefSha256||x.state==='SINGLE'&&y.state==='ABSENT'||x.state==='ABSENT'&&y.state==='SINGLE'))out.push('CANONICAL');
 if(a.h1Count!==null&&b.h1Count!==null&&a.h1Count!==b.h1Count)out.push('H1_COUNT');
 if(measuredMismatch(a.mainText,b.mainText))out.push('MAIN_TEXT');if(measuredMismatch(a.title,b.title))out.push('TITLE');return out
}
export function deriveBrowserWitnesses(id:BrowserRuleId,source:BrowserSourceSnapshot|undefined,receipt:Receipt|undefined,created:string,maxAge:number){
 const at=cutoff(created,maxAge),fresh=(p:Profile)=>p.state==='CAPTURED'&&p.capturedAt!==null&&planMicros(p.capturedAt)>=at;
 if((source===undefined)!==(receipt===undefined))throw invalid();
 const all:Candidate[]=[];
 if(source&&receipt&&source.freshness==='FRESH')for(const g of receipt.groups){
  const [desktop,m360,m390,off]=g.profiles;if(!desktop||!m360||!m390||!off)throw invalid();
  if(id==='M-18'){for(const p of [m360,m390])if(fresh(p)&&p.documentClientWidthCssPx!==null&&p.documentScrollWidthCssPx!==null&&p.documentScrollWidthCssPx-p.documentClientWidthCssPx>=2)all.push({kind:'MOBILE_OVERFLOW',groupOrdinal:g.groupOrdinal,profileOrdinal:mobile(p.profileOrdinal),clientWidthCssPx:p.documentClientWidthCssPx,scrollWidthCssPx:p.documentScrollWidthCssPx,deltaCssPx:p.documentScrollWidthCssPx-p.documentClientWidthCssPx})}
  else if(id==='M-19'&&fresh(desktop)){for(const p of [m360,m390]){const n=mobile(p.profileOrdinal),eligible=n===2?g.pairDesktopMobile360Eligible:g.pairDesktopMobile390Eligible;if(!eligible||!fresh(p))continue;const differingFields=differs(desktop,p);if(differingFields.length)all.push({kind:'DESKTOP_MOBILE_SIGNAL_MISMATCH',groupOrdinal:g.groupOrdinal,desktopProfileOrdinal:1,mobileProfileOrdinal:n,differingFields})}}
  else if(id==='M-25'&&g.pairDesktopJsToggleEligible&&fresh(desktop)&&fresh(off)&&off.mainText?.state==='MEASURED_EMPTY'&&desktop.mainText?.state==='MEASURED_NONEMPTY')all.push({kind:'JS_TOGGLE_MAIN_TEXT_GAP',groupOrdinal:g.groupOrdinal,jsOffProfileOrdinal:4,jsOnProfileOrdinal:1})
 }
 const matchedEvidenceCount=new Set(all.flatMap(candidateRefs)).size,kept:Candidate[]=[],refs=new Set<number>();for(const g of all){const union=new Set([...refs,...candidateRefs(g)]);if(union.size>100)break;kept.push(g);candidateRefs(g).forEach(n=>refs.add(n))}
 const reason=all.length?browserPositive[id]:!source||source.freshness==='STALE'?browserUnavailable:browserNoWitness,verdict: 'PARTIAL'|'NO_DATA'=all.length?'PARTIAL':'NO_DATA';
 return {verdict,reasonCodes:[reason],missingSources:browserMissingFor(id,reason),groups:kept,refs:[...refs].sort((a,b)=>a-b),matchedEvidenceCount,omittedEvidenceCount:matchedEvidenceCount-refs.size}
}
export function resolveBrowserGroups(groups:Candidate[],refs:ReadonlyMap<number,string>):BrowserWitness[]{const id=(g:number,p:number)=>{const x=refs.get(flat(g,p));if(!x)throw invalid();return x};return groups.map(c=>c.kind==='MOBILE_OVERFLOW'?{kind:c.kind,groupOrdinal:c.groupOrdinal,profileOrdinal:c.profileOrdinal,evidenceId:id(c.groupOrdinal,c.profileOrdinal),clientWidthCssPx:c.clientWidthCssPx,scrollWidthCssPx:c.scrollWidthCssPx,deltaCssPx:c.deltaCssPx}:c.kind==='DESKTOP_MOBILE_SIGNAL_MISMATCH'?{kind:c.kind,groupOrdinal:c.groupOrdinal,desktopProfileOrdinal:1,mobileProfileOrdinal:c.mobileProfileOrdinal,desktopEvidenceId:id(c.groupOrdinal,1),mobileEvidenceId:id(c.groupOrdinal,c.mobileProfileOrdinal),differingFields:c.differingFields}:{kind:c.kind,groupOrdinal:c.groupOrdinal,jsOffProfileOrdinal:4,jsOnProfileOrdinal:1,jsOffEvidenceId:id(c.groupOrdinal,4),jsOnEvidenceId:id(c.groupOrdinal,1)})}
