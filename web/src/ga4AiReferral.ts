import {ApiError,fetchJson,postJson,type JsonResponsePolicy} from './api';
import {canonicalScopeUrl} from './setup';
export const GA4_AI_MAX_FILE=1048576;
export const GA4_AI_CATALOG='2026-12-23-v1' as const;
export const GA4_AI_REVISION='ga4-ai-referral-csv-v1' as const;
export const GA4_AI_BINDING='ga4-ai-referral-owner-v1' as const;
export const GA4_AI_HOST_REVISION='ai-hosts-exact-v1' as const;
export const knownHosts=['chatgpt.com','chat.openai.com','claude.ai','perplexity.ai','gemini.google.com','copilot.microsoft.com'] as const;
export const sourceSelections=['OWNER_EXPORTED_ALL_AVAILABLE_ROWS','OWNER_SELECTED_ROWS'] as const;
export const qualityDeclarations=['YES','NO','UNKNOWN'] as const;
export type KnownHost=typeof knownHosts[number];
export type SourceSelection=typeof sourceSelections[number];
export type QualityDeclaration=typeof qualityDeclarations[number];
export type Classification='KNOWN_REFERRAL_PATH'|'KNOWN_REFERRAL_NO_PATH'|'KNOWN_NON_REFERRAL'|'UNRECOGNIZED_SOURCE';
export type Row={ordinal:number;date:string;classification:Classification;sourceHost:KnownHost|null;landingKind:'PATH'|'NOT_SET'|'OTHER'|'UNAVAILABLE'|null;landingPathSha256:string|null;sessionsState:'POSITIVE'|'EXPLICIT_ZERO'|'UNAVAILABLE'|'NOT_RETAINED';reportedSessions:number|null};
export type Declaration={configVersionId:string;catalogVersionId:typeof GA4_AI_CATALOG;propertyTimezone:string;currentStartDate:string;currentEndDate:string;priorStartDate:string;priorEndDate:string;declaredExportedAt:string;sourceSelection:SourceSelection;thresholding:QualityDeclaration;sampling:QualityDeclaration;dataLossFromOtherRow:QualityDeclaration;declaredProviderRowCount:number|null;confirmSingleWebHostname:true;confirmSamePropertySessionScopeAndFilters:true;confirmLandingPathWithoutQueryAndNoSensitiveData:true;confirmExistingExportNoJoinedRows:true};
export type Metadata=Declaration&{propertyId:string;declaredOrigin:string};
export type ReceiptSummary=Declaration&{workspaceId:string;projectId:string;receiptId:string;sourceTrust:'OWNER_UPLOADED_UNVERIFIED';normalizerRevision:typeof GA4_AI_REVISION;bindingRevision:typeof GA4_AI_BINDING;hostListRevision:typeof GA4_AI_HOST_REVISION;expectedOriginSha256:string;propertyIdSha256:string;currentEndExclusiveAt:string;parsedAt:string;rawFileSha256:string;rawFileBytes:number;declarationSha256:string;normalizedSha256:string;returnedRows:number;knownReferralPathRows:number;knownReferralNoPathRows:number;knownNonReferralRows:number;unrecognizedSourceRows:number;coverage:'OWNER_EXPORTED_ROWS_UNKNOWN';populationCoverageKnown:false;authorizesMetricPass:false};
export type Receipt=ReceiptSummary&{rows:Row[]};
export type Preview={previewId:string;previewHash:string;projectId:string;configVersionId:string;catalogVersionId:typeof GA4_AI_CATALOG;createdAt:string;expiresAt:string;receipt:Receipt};
export type ImportSummary={importId:string;previewId:string;previewHash:string;projectId:string;configVersionId:string;catalogVersionId:typeof GA4_AI_CATALOG;createdAt:string;status:'COMMITTED';receipt:ReceiptSummary};
export type ImportRun=Omit<ImportSummary,'receipt'>&{receipt:Receipt};
export type Pending={previewId:string;previewHash:string;key:string};
export type FileDescriptor={sha256:string;bytes:number};
const invalid=()=>new Error('Некорректный ответ или файл GA4 AI-referral');
const declarationKeys=['configVersionId','catalogVersionId','propertyTimezone','currentStartDate','currentEndDate','priorStartDate','priorEndDate','declaredExportedAt','sourceSelection','thresholding','sampling','dataLossFromOtherRow','declaredProviderRowCount','confirmSingleWebHostname','confirmSamePropertySessionScopeAndFilters','confirmLandingPathWithoutQueryAndNoSensitiveData','confirmExistingExportNoJoinedRows'] as const;
const receiptKeys=[...declarationKeys,'workspaceId','projectId','receiptId','sourceTrust','normalizerRevision','bindingRevision','hostListRevision','expectedOriginSha256','propertyIdSha256','currentEndExclusiveAt','parsedAt','rawFileSha256','rawFileBytes','declarationSha256','normalizedSha256','returnedRows','knownReferralPathRows','knownReferralNoPathRows','knownNonReferralRows','unrecognizedSourceRows','coverage','populationCoverageKnown','authorizesMetricPass'] as const;
const classKinds=['KNOWN_REFERRAL_PATH','KNOWN_REFERRAL_NO_PATH','KNOWN_NON_REFERRAL','UNRECOGNIZED_SOURCE'] as const;
const rowKeys=['ordinal','date','classification','sourceHost','landingKind','landingPathSha256','sessionsState','reportedSessions'] as const;
function obj(v:unknown,keys:readonly string[]){if(!v||typeof v!=='object'||Array.isArray(v))throw invalid();const o=v as Record<string,unknown>;if(Object.keys(o).length!==keys.length||keys.some(k=>!Object.prototype.hasOwnProperty.call(o,k)))throw invalid();return o}
function str(v:unknown,max=4096){if(typeof v!=='string'||!v||v.length>max)throw invalid();return v}
function uuid(v:unknown){const s=str(v);if(!/^[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}$/.test(s))throw invalid();return s}
function sha(v:unknown){const s=str(v);if(!/^[a-f0-9]{64}$/.test(s))throw invalid();return s}
function one<K extends string>(v:unknown,values:readonly K[]):K{if(typeof v!=='string'||!values.includes(v as K))throw invalid();return v as K}
function int(v:unknown,min:number,max=Number.MAX_SAFE_INTEGER){if(typeof v!=='number'||!Number.isSafeInteger(v)||v<min||v>max)throw invalid();return v}
function day(v:unknown){const s=str(v,10);if(!/^\d{4}-\d{2}-\d{2}$/.test(s)||s<'1970-01-01'||!Number.isFinite(Date.parse(s+'T00:00:00Z'))||new Date(s+'T00:00:00Z').toISOString().slice(0,10)!==s)throw invalid();return s}
function shiftDay(s:string,n:number){return new Date(Date.parse(s)+n*86400000).toISOString().slice(0,10)}
function instant(v:unknown){const s=str(v,27),m=/^(\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2})(?:\.(\d{1,6}))?Z$/.exec(s);if(!m||Number(s.slice(0,4))<1970||!Number.isFinite(Date.parse(s))||new Date(s).toISOString().slice(0,19)!==m[1])throw invalid();return s.slice(0,19)+'.'+(m[2]??'').padEnd(6,'0')+'Z'}
export function canonicalInstant(v:string){return instant(v)}
function micros(v:string){const s=canonicalInstant(v);return BigInt(Date.parse(s.slice(0,19)+'Z'))*1000n+BigInt(s.slice(20,26))}
function localDay(when:Date,z:string){const parts=new Intl.DateTimeFormat('en-CA',{timeZone:z,calendar:'gregory',numberingSystem:'latn',year:'numeric',month:'2-digit',day:'2-digit'}).formatToParts(when);return ['year','month','day'].map(name=>parts.find(p=>p.type===name)?.value).join('-')}
function zone(v:unknown){const s=str(v,128);if(!/^[A-Za-z][A-Za-z0-9_+./-]*$/.test(s))throw invalid();try{localDay(new Date(0),s)}catch{throw invalid()}return s}
function origin(v:unknown){const s=str(v);try{const u=new URL(s);if(u.origin+'/'!==s||canonicalScopeUrl(s).url!==s)throw invalid()}catch{throw invalid()}return s}
export function projectOrigin(siteUrl:string){return origin(new URL(siteUrl).origin+'/')}
function declaration(o:Record<string,unknown>):Declaration{
 if(o.catalogVersionId!==GA4_AI_CATALOG||o.confirmSingleWebHostname!==true||o.confirmSamePropertySessionScopeAndFilters!==true||o.confirmLandingPathWithoutQueryAndNoSensitiveData!==true||o.confirmExistingExportNoJoinedRows!==true)throw invalid();
 const d:Declaration={configVersionId:uuid(o.configVersionId),catalogVersionId:GA4_AI_CATALOG,propertyTimezone:zone(o.propertyTimezone),currentStartDate:day(o.currentStartDate),currentEndDate:day(o.currentEndDate),priorStartDate:day(o.priorStartDate),priorEndDate:day(o.priorEndDate),declaredExportedAt:instant(o.declaredExportedAt),sourceSelection:one(o.sourceSelection,sourceSelections),thresholding:one(o.thresholding,qualityDeclarations),sampling:one(o.sampling,qualityDeclarations),dataLossFromOtherRow:one(o.dataLossFromOtherRow,qualityDeclarations),declaredProviderRowCount:o.declaredProviderRowCount===null?null:int(o.declaredProviderRowCount,0),confirmSingleWebHostname:true,confirmSamePropertySessionScopeAndFilters:true,confirmLandingPathWithoutQueryAndNoSensitiveData:true,confirmExistingExportNoJoinedRows:true};
 if(d.currentEndDate>'9999-12-30'||Date.parse(d.currentEndDate)-Date.parse(d.currentStartDate)!==27*86400000||Date.parse(d.priorEndDate)-Date.parse(d.priorStartDate)!==27*86400000||shiftDay(d.priorEndDate,1)!==d.currentStartDate||Date.parse(localDay(new Date(d.declaredExportedAt),d.propertyTimezone))-Date.parse(d.currentEndDate)<3*86400000)throw invalid();
 return d
}
export function normalizeMetadata(v:unknown,expectedOrigin:string,now=new Date()):Metadata{
 const o=obj(v,[...declarationKeys,'propertyId','declaredOrigin']),d=declaration(o),propertyId=str(o.propertyId,20),declaredOrigin=origin(o.declaredOrigin);
 if(!/^[1-9][0-9]{0,19}$/.test(propertyId)||declaredOrigin!==expectedOrigin||micros(d.declaredExportedAt)>BigInt(now.getTime())*1000n)throw invalid();
 return {...d,propertyId,declaredOrigin}
}
function checkCount(d:Declaration,returned:number){if(d.declaredProviderRowCount!==null&&(d.sourceSelection==='OWNER_EXPORTED_ALL_AVAILABLE_ROWS'?d.declaredProviderRowCount!==returned:d.declaredProviderRowCount<returned))throw invalid()}
function parseSummary(v:unknown,w:string,p:string,full:boolean):ReceiptSummary{
 const o=obj(v,full?[...receiptKeys,'rows']:receiptKeys),d=declaration(o);
 if(uuid(o.workspaceId)!==uuid(w)||uuid(o.projectId)!==uuid(p)||o.sourceTrust!=='OWNER_UPLOADED_UNVERIFIED'||o.normalizerRevision!==GA4_AI_REVISION||o.bindingRevision!==GA4_AI_BINDING||o.hostListRevision!==GA4_AI_HOST_REVISION||o.coverage!=='OWNER_EXPORTED_ROWS_UNKNOWN'||o.populationCoverageKnown!==false||o.authorizesMetricPass!==false)throw invalid();
 const s:ReceiptSummary={...d,workspaceId:w,projectId:p,receiptId:uuid(o.receiptId),sourceTrust:'OWNER_UPLOADED_UNVERIFIED',normalizerRevision:GA4_AI_REVISION,bindingRevision:GA4_AI_BINDING,hostListRevision:GA4_AI_HOST_REVISION,expectedOriginSha256:sha(o.expectedOriginSha256),propertyIdSha256:sha(o.propertyIdSha256),currentEndExclusiveAt:instant(o.currentEndExclusiveAt),parsedAt:instant(o.parsedAt),rawFileSha256:sha(o.rawFileSha256),rawFileBytes:int(o.rawFileBytes,1,GA4_AI_MAX_FILE),declarationSha256:sha(o.declarationSha256),normalizedSha256:sha(o.normalizedSha256),returnedRows:int(o.returnedRows,0,1000),knownReferralPathRows:int(o.knownReferralPathRows,0,1000),knownReferralNoPathRows:int(o.knownReferralNoPathRows,0,1000),knownNonReferralRows:int(o.knownNonReferralRows,0,1000),unrecognizedSourceRows:int(o.unrecognizedSourceRows,0,1000),coverage:'OWNER_EXPORTED_ROWS_UNKNOWN',populationCoverageKnown:false,authorizesMetricPass:false};
 checkCount(s,s.returnedRows);
 const end=Date.parse(s.currentEndExclusiveAt);
 if(s.knownReferralPathRows+s.knownReferralNoPathRows+s.knownNonReferralRows+s.unrecognizedSourceRows!==s.returnedRows||micros(s.declaredExportedAt)>micros(s.parsedAt)||micros(s.currentEndExclusiveAt)>micros(s.declaredExportedAt)||micros(s.currentEndExclusiveAt)%1000000n!==0n||localDay(new Date(end),s.propertyTimezone)!==shiftDay(s.currentEndDate,1)||localDay(new Date(end-1),s.propertyTimezone)!==s.currentEndDate)throw invalid();
 return s
}
function parseRow(v:unknown,s:ReceiptSummary,i:number):Row{
 const o=obj(v,rowKeys),ordinal=int(o.ordinal,1,1000),date=day(o.date),classification=one(o.classification,classKinds);
 if(ordinal!==i+1||date<s.priorStartDate||date>s.currentEndDate)throw invalid();
 const sourceHost=classification==='UNRECOGNIZED_SOURCE'?null:one(o.sourceHost,knownHosts);
 if(classification==='UNRECOGNIZED_SOURCE'&&o.sourceHost!==null)throw invalid();
 if(classification==='KNOWN_REFERRAL_PATH'){
  if(o.landingKind!=='PATH')throw invalid();
  const landingPathSha256=sha(o.landingPathSha256),sessionsState=one(o.sessionsState,['POSITIVE','EXPLICIT_ZERO','UNAVAILABLE'] as const);
  const reportedSessions=sessionsState==='UNAVAILABLE'?null:int(o.reportedSessions,sessionsState==='POSITIVE'?1:0,sessionsState==='POSITIVE'?Number.MAX_SAFE_INTEGER:0);
  if(sessionsState==='UNAVAILABLE'&&o.reportedSessions!==null)throw invalid();
  return {ordinal,date,classification,sourceHost,landingKind:'PATH',landingPathSha256,sessionsState,reportedSessions}
 }
 const landingKind=classification==='KNOWN_REFERRAL_NO_PATH'?one(o.landingKind,['NOT_SET','OTHER','UNAVAILABLE'] as const):null;
 if(o.landingKind!==landingKind||o.landingPathSha256!==null||o.sessionsState!=='NOT_RETAINED'||o.reportedSessions!==null)throw invalid();
 return {ordinal,date,classification,sourceHost,landingKind,landingPathSha256:null,sessionsState:'NOT_RETAINED',reportedSessions:null}
}
export function parseReceipt(v:unknown,w:string,p:string):Receipt{
 const s=parseSummary(v,w,p,true),raw=(v as Record<string,unknown>).rows;
 if(!Array.isArray(raw)||raw.length!==s.returnedRows)throw invalid();
 const rows=raw.map((r,i)=>parseRow(r,s,i)),counts:Record<Classification,number>={KNOWN_REFERRAL_PATH:0,KNOWN_REFERRAL_NO_PATH:0,KNOWN_NON_REFERRAL:0,UNRECOGNIZED_SOURCE:0};const unique=new Set<string>();
 for(const r of rows){counts[r.classification]++;if(r.classification==='KNOWN_REFERRAL_PATH'){const key=JSON.stringify([r.date,r.sourceHost,r.landingPathSha256]);if(unique.has(key))throw invalid();unique.add(key)}}
 if(counts.KNOWN_REFERRAL_PATH!==s.knownReferralPathRows||counts.KNOWN_REFERRAL_NO_PATH!==s.knownReferralNoPathRows||counts.KNOWN_NON_REFERRAL!==s.knownNonReferralRows||counts.UNRECOGNIZED_SOURCE!==s.unrecognizedSourceRows)throw invalid();
 return {...s,rows}
}
export async function digest(data:BufferSource):Promise<string>{if(!globalThis.crypto?.subtle)throw invalid();return [...new Uint8Array(await crypto.subtle.digest('SHA-256',data))].map(x=>x.toString(16).padStart(2,'0')).join('')}
export const textSha=(s:string)=>digest(new TextEncoder().encode(s));
/** Signed big-endian int32 byte length; -1 is null; canonical text tokens, not Lighthouse V/N framing. */
async function hashTokens(tokens:(string|number|boolean|null)[]){
 const enc=new TextEncoder(),chunks=tokens.map(v=>v===null?null:enc.encode(String(v))),bytes=new Uint8Array(chunks.reduce((n,b)=>n+4+(b?.length??0),0)),view=new DataView(bytes.buffer);let offset=0;
 for(const chunk of chunks){view.setInt32(offset,chunk===null?-1:chunk.length,false);offset+=4;if(chunk){bytes.set(chunk,offset);offset+=chunk.length}}
 try{return await digest(bytes)}finally{bytes.fill(0)}
}
export function declarationSha(r:ReceiptSummary){return hashTokens([r.normalizerRevision,r.bindingRevision,r.hostListRevision,r.sourceTrust,r.workspaceId,r.projectId,r.configVersionId,r.catalogVersionId,r.expectedOriginSha256,r.propertyIdSha256,r.propertyTimezone,r.currentStartDate,r.currentEndDate,r.priorStartDate,r.priorEndDate,canonicalInstant(r.declaredExportedAt),canonicalInstant(r.currentEndExclusiveAt),r.sourceSelection,r.thresholding,r.sampling,r.dataLossFromOtherRow,r.declaredProviderRowCount,r.confirmSingleWebHostname,r.confirmSamePropertySessionScopeAndFilters,r.confirmLandingPathWithoutQueryAndNoSensitiveData,r.confirmExistingExportNoJoinedRows])}
export function normalizedSha(r:Receipt){return hashTokens([r.declarationSha256,r.receiptId,canonicalInstant(r.parsedAt),r.rawFileSha256,r.rawFileBytes,r.coverage,r.populationCoverageKnown,r.authorizesMetricPass,r.returnedRows,r.knownReferralPathRows,r.knownReferralNoPathRows,r.knownNonReferralRows,r.unrecognizedSourceRows,...r.rows.flatMap(x=>[x.ordinal,x.date,x.classification,x.sourceHost,x.landingKind,x.landingPathSha256,x.sessionsState,x.reportedSessions])])}
export async function verifiedReceipt(r:Receipt){if(await declarationSha(r)!==r.declarationSha256||await normalizedSha(r)!==r.normalizedSha256)throw invalid();return r}
function checkFile(f:Blob){if(f.size<1||f.size>GA4_AI_MAX_FILE)throw invalid()}
const header='date,sessionSource,sessionMedium,landingPage,sessions';
function checkHeader(bytes:ArrayBuffer){let text:string;try{text=new TextDecoder('utf-8',{fatal:true}).decode(bytes)}catch{throw invalid()}if(text!==header&&!text.startsWith(header+'\r\n')&&!text.startsWith(header+'\n'))throw invalid()}
export async function describeFile(f:Blob):Promise<FileDescriptor>{checkFile(f);const bytes=await f.arrayBuffer();try{if(bytes.byteLength!==f.size)throw invalid();checkHeader(bytes);return {sha256:await digest(bytes),bytes:bytes.byteLength}}finally{new Uint8Array(bytes).fill(0)}}
function base64(bytes:ArrayBuffer){const a=new Uint8Array(bytes),chunks:string[]=[];for(let i=0;i<a.length;i+=8192)chunks.push(String.fromCharCode(...a.subarray(i,i+8192)));return btoa(chunks.join(''))}
const prefix=(p:string)=>'/api/v1/projects/'+uuid(p);
const previews=(p:string)=>prefix(p)+'/ga4-ai-referral-import-previews';
const imports=(p:string)=>prefix(p)+'/ga4-ai-referral-imports';
const errors:Record<number,{title:string;detail:string;codes:readonly string[]}>={
 400:{title:'Bad Request',detail:'GA4 AI referral request rejected',codes:['WORKSPACE_REQUIRED','INVALID_WORKSPACE','INVALID_IDEMPOTENCY_KEY','INVALID_GA4_AI_REFERRAL_REQUEST','INVALID_GA4_AI_REFERRAL_RECEIPT','INVALID_GA4_AI_REFERRAL_CONFIRMATION','GA4_AI_REFERRAL_INVALID_METADATA','GA4_AI_REFERRAL_INVALID_ENCODING','GA4_AI_REFERRAL_INVALID_CSV','GA4_AI_REFERRAL_INVALID_HEADER','GA4_AI_REFERRAL_INVALID_ROW','GA4_AI_REFERRAL_INVALID_DATE','GA4_AI_REFERRAL_INVALID_SOURCE','GA4_AI_REFERRAL_INVALID_MEDIUM','GA4_AI_REFERRAL_INVALID_PATH','GA4_AI_REFERRAL_INVALID_SESSIONS','GA4_AI_REFERRAL_DUPLICATE_ROW']},
 404:{title:'Not Found',detail:'GA4 AI referral resource not found',codes:['GA4_AI_REFERRAL_NOT_FOUND']},
 409:{title:'Conflict',detail:'GA4 AI referral import conflict',codes:['GA4_AI_REFERRAL_PREVIEW_STALE','GA4_AI_REFERRAL_PREVIEW_MISMATCH','GA4_AI_REFERRAL_PREVIEW_ALREADY_CONFIRMED','GA4_AI_REFERRAL_FILE_ALREADY_IMPORTED','GA4_AI_REFERRAL_PREVIEW_LIMIT','IDEMPOTENCY_CONFLICT']},
 413:{title:'Payload Too Large',detail:'GA4 AI referral size limit exceeded',codes:['GA4_AI_REFERRAL_REQUEST_LIMIT','GA4_AI_REFERRAL_FILE_LIMIT','GA4_AI_REFERRAL_ROW_LIMIT']},
 429:{title:'Too Many Requests',detail:'GA4 AI referral rate limit exceeded',codes:['GA4_AI_REFERRAL_PREVIEW_RATE_LIMIT']},
 503:{title:'Service Unavailable',detail:'GA4 AI referral import temporarily unavailable',codes:['GA4_AI_REFERRAL_SERVICE_UNAVAILABLE']}
};
const parseRowErrors=['GA4_AI_REFERRAL_INVALID_CSV','GA4_AI_REFERRAL_INVALID_ROW','GA4_AI_REFERRAL_INVALID_DATE','GA4_AI_REFERRAL_INVALID_SOURCE','GA4_AI_REFERRAL_INVALID_MEDIUM','GA4_AI_REFERRAL_INVALID_PATH','GA4_AI_REFERRAL_INVALID_SESSIONS','GA4_AI_REFERRAL_DUPLICATE_ROW'];
export function validProblem(v:unknown,status:number){try{const o=obj(v,['type','title','status','detail','code','row']),e=errors[status];if(!e||o.type!=='about:blank'||o.title!==e.title||o.detail!==e.detail||o.status!==status||typeof o.code!=='string'||!e.codes.includes(o.code))return false;
 if(o.code==='GA4_AI_REFERRAL_INVALID_HEADER')return o.row===0;
 if(o.code==='GA4_AI_REFERRAL_ROW_LIMIT')return o.row===1001;
 if(parseRowErrors.includes(o.code)){int(o.row,1,1000);return true}
 return o.row===null}catch{return false}}
const policy=(expectedStatus:number):JsonResponsePolicy=>({expectedStatus,problem:validProblem});
export async function parsePreview(v:unknown,w:string,p:string):Promise<Preview>{const o=obj(v,['previewId','previewHash','projectId','configVersionId','catalogVersionId','createdAt','expiresAt','receipt']),createdAt=instant(o.createdAt),expiresAt=instant(o.expiresAt),receipt=await verifiedReceipt(parseReceipt(o.receipt,w,p)),previewHash=sha(o.previewHash),previewId=uuid(o.previewId),configVersionId=uuid(o.configVersionId);
 if(o.projectId!==p||configVersionId!==receipt.configVersionId||o.catalogVersionId!==receipt.catalogVersionId||previewId!==receipt.receiptId||micros(expiresAt)-micros(createdAt)!==900000000n||micros(receipt.parsedAt)>micros(createdAt))throw invalid();
 return {previewId,previewHash,projectId:p,configVersionId,catalogVersionId:GA4_AI_CATALOG,createdAt,expiresAt,receipt}}
function parseImportEnvelope(v:unknown,w:string,p:string,full:boolean):ImportSummary{const o=obj(v,['importId','previewId','previewHash','projectId','configVersionId','catalogVersionId','createdAt','status','receipt']),receipt=parseSummary(o.receipt,w,p,full),importId=uuid(o.importId),previewId=uuid(o.previewId),previewHash=sha(o.previewHash),configVersionId=uuid(o.configVersionId),createdAt=instant(o.createdAt);
 if(o.projectId!==p||o.status!=='COMMITTED'||o.catalogVersionId!==receipt.catalogVersionId||configVersionId!==receipt.configVersionId||previewId!==receipt.receiptId||importId===previewId||micros(receipt.parsedAt)>micros(createdAt))throw invalid();return {importId,previewId,previewHash,projectId:p,configVersionId,catalogVersionId:GA4_AI_CATALOG,createdAt,status:'COMMITTED',receipt}}
function summaryOf(r:Receipt):ReceiptSummary{const {rows:_,...s}=r;return s}
export function importSummaryOf(run:ImportRun):ImportSummary{return {...run,receipt:summaryOf(run.receipt)}}
function eq(a:unknown,b:unknown){return JSON.stringify(a)===JSON.stringify(b)}
export async function parseImport(v:unknown,w:string,p:string,pending?:Pending,preview?:Preview):Promise<ImportRun>{
 const s=parseImportEnvelope(v,w,p,true),receipt=await verifiedReceipt(parseReceipt((v as Record<string,unknown>).receipt,w,p));
 if(pending&&(s.previewId!==pending.previewId||s.previewHash!==pending.previewHash)||preview&&(s.previewId!==preview.previewId||s.previewHash!==preview.previewHash||s.configVersionId!==preview.configVersionId||s.catalogVersionId!==preview.catalogVersionId||micros(s.createdAt)<micros(preview.createdAt)||micros(s.createdAt)>=micros(preview.expiresAt)||!eq(receipt,preview.receipt)))throw invalid();
 return {...s,receipt}
}
export async function createPreview(w:string,p:string,metadata:Metadata,expectedOrigin:string,f:Blob,expected:FileDescriptor,signal:AbortSignal){
 const m=normalizeMetadata(metadata,expectedOrigin),propertyIdSha256=await textSha(m.propertyId),expectedOriginSha256=await textSha(m.declaredOrigin);checkFile(f);const bytes=await f.arrayBuffer();
 let encoded='';try{if(bytes.byteLength!==expected.bytes||await digest(bytes)!==expected.sha256||signal.aborted)throw invalid();checkHeader(bytes);encoded=base64(bytes)}finally{new Uint8Array(bytes).fill(0)}
 const body={...m,fileBase64:encoded};try{const wireBytes=new TextEncoder().encode(JSON.stringify(body)),wireLength=wireBytes.length;wireBytes.fill(0);if(wireLength>1450000||signal.aborted)throw invalid();
 const preview=await parsePreview(await postJson(previews(p),body,signal,undefined,w,policy(201)),w,p),r=preview.receipt;
 for(const k of declarationKeys){if(k==='declaredExportedAt'?micros(r[k])!==micros(m[k]):r[k]!==m[k])throw invalid()}
 if(r.expectedOriginSha256!==expectedOriginSha256||r.propertyIdSha256!==propertyIdSha256||r.rawFileSha256!==expected.sha256||r.rawFileBytes!==expected.bytes)throw invalid();
 return preview
 }finally{encoded='';body.fileBase64='';body.propertyId='';m.propertyId=''}
}
export async function getPreview(w:string,p:string,id:string,signal:AbortSignal){const r=await parsePreview(await fetchJson(previews(p)+'/'+uuid(id),signal,w,policy(200)),w,p);if(r.previewId!==id)throw invalid();return r}
export async function commitImport(w:string,p:string,pending:Pending,signal:AbortSignal,preview?:Preview){return parseImport(await postJson(imports(p),{previewId:uuid(pending.previewId),previewHash:sha(pending.previewHash),confirmOwnerUpload:true},signal,idem(pending.key),w,policy(201)),w,p,pending,preview)}
export async function getImportById(w:string,p:string,id:string,signal:AbortSignal){const r=await parseImport(await fetchJson(imports(p)+'/'+uuid(id),signal,w,policy(200)),w,p);if(r.importId!==id)throw invalid();return r}
export async function getImport(w:string,p:string,expected:ImportSummary,signal:AbortSignal){const r=await getImportById(w,p,expected.importId,signal);if(!eq(importSummaryOf(r),expected))throw invalid();return r}
export async function parseImports(v:unknown,w:string,p:string){
 const o=obj(v,['items','total']),total=int(o.total,0,100);if(!Array.isArray(o.items)||o.items.length!==total)throw invalid();const items=o.items.map(v=>parseImportEnvelope(v,w,p,false));
 if(new Set(items.map(i=>i.importId)).size!==items.length||new Set(items.map(i=>i.previewId)).size!==items.length||new Set(items.map(i=>JSON.stringify([i.configVersionId,i.catalogVersionId,i.receipt.rawFileSha256,i.receipt.declarationSha256]))).size!==items.length)throw invalid();
 for(let i=0;i<items.length;i++){const a=items[i]!,b=items[i-1];if(await declarationSha(a.receipt)!==a.receipt.declarationSha256||b&&(micros(b.createdAt)<micros(a.createdAt)||micros(b.createdAt)===micros(a.createdAt)&&b.importId>=a.importId))throw invalid()}
 return {items,total}
}
export async function listImports(w:string,p:string,signal:AbortSignal){return parseImports(await fetchJson(imports(p),signal,w,policy(200)),w,p)}
const storageKey=(w:string,p:string,actor:string)=>'adops:ga4-ai-referral-v1:'+encodeURIComponent(actor)+':'+uuid(w)+':'+uuid(p);
function idem(v:unknown){const s=str(v,128);if(!/^[A-Za-z0-9._:-]{16,128}$/.test(s))throw invalid();return s}
export function readPending(storage:Storage,w:string,p:string,actor:string):Pending|null{const raw=storage.getItem(storageKey(w,p,actor));if(!raw)return null;const o=obj(JSON.parse(raw),['previewId','previewHash','key']);return {previewId:uuid(o.previewId),previewHash:sha(o.previewHash),key:idem(o.key)}}
export function savePending(storage:Storage,w:string,p:string,actor:string,preview:Preview,requestKey:string):Pending{const old=readPending(storage,w,p,actor);if(old){if(old.previewId!==preview.previewId||old.previewHash!==preview.previewHash)throw invalid();return old}const v={previewId:uuid(preview.previewId),previewHash:sha(preview.previewHash),key:idem(requestKey)};storage.setItem(storageKey(w,p,actor),JSON.stringify(v));return v}
export function clearPending(storage:Storage,w:string,p:string,actor:string,exact:Pending){const stored=readPending(storage,w,p,actor);if(!stored||stored.previewHash!==exact.previewHash||stored.previewId!==exact.previewId||stored.key!==exact.key)throw invalid();storage.removeItem(storageKey(w,p,actor))}
export function definiteNoImport(e:unknown,p:string){return e instanceof ApiError&&e.request?.method==='POST'&&e.request.path===imports(p)&&e.problemStatusMatches&&e.status===409&&['GA4_AI_REFERRAL_PREVIEW_STALE','GA4_AI_REFERRAL_PREVIEW_MISMATCH','GA4_AI_REFERRAL_PREVIEW_ALREADY_CONFIRMED','GA4_AI_REFERRAL_FILE_ALREADY_IMPORTED'].includes(e.problemCode??'')}
