import {fetchJson,postJson} from './api';
import {canonicalScopeUrl} from './setup';
export const GA4_MAX_FILE_BYTES=1048576;
export const declarations=['APPLIED','NOT_APPLIED','UNKNOWN'] as const;
export type Declaration=typeof declarations[number];
export type Locale='EN'|'RU'|'OTHER';
export type Delimiter='COMMA'|'SEMICOLON';
export type ColumnMap={landingPage:number;sessions:number;engagedSessions:number};
export type Metadata={configVersionId:string;propertyId:string;propertyTimezone:string;declaredOrigin:string;startDate:string;endDate:string;sessionSource:'google';sessionMedium:'organic';confirmSingleWebHostname:true;confirmOnlyDeclaredFilters:true;thresholding:Declaration;sampling:Declaration;locale:Locale;delimiter:Delimiter;columnMap:ColumnMap};
export type Row={ordinal:number;landingKind:'PATH'|'NOT_SET'|'OTHER';landingPathSha256:string|null;sessions:number|null;engagedSessions:number|null;zeroEncoded:('SESSIONS'|'ENGAGED_SESSIONS')[]};
export type Receipt={sourceTrust:'OWNER_UPLOADED_UNVERIFIED';normalizerRevision:'ga4-landing-csv-v1';attribution:'PROPERTY_DECLARED_SINGLE_HOST';propertyIdSha256:string;propertyTimezone:string;originSha256:string;expectedOrigin:string;startDate:string;endDate:string;sessionSource:'google';sessionMedium:'organic';confirmSingleWebHostname:true;confirmOnlyDeclaredFilters:true;thresholding:Declaration;sampling:Declaration;locale:Locale;delimiter:Delimiter;columnMap:ColumnMap;rowCount:number;coverage:'OWNER_EXPORTED_ROWS_UNKNOWN';rawFileSha256:string;rawFileBytes:number;populationCoverageKnown:false;authorizesMetricPass:false;rows:Row[]};
export type Preview={previewId:string;previewHash:string;projectId:string;configVersionId:string;createdAt:string;expiresAt:string;result:Receipt};
export type ImportRun={importId:string;previewId:string;projectId:string;configVersionId:string;createdAt:string;status:'COMPLETED';result:Receipt};
export type PendingGa4={previewId:string;previewHash:string;key:string};
export type FileDescriptor={sha256:string;bytes:number;headers:string[]};
const invalid=()=>new Error('Отчёт или ответ импорта GA4 не соответствует контракту');
const UUID=/^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
function object(v:unknown):Record<string,unknown>{if(!v||typeof v!=='object'||Array.isArray(v))throw invalid();return v as Record<string,unknown>}
function keys(o:Record<string,unknown>,expected:string[]){if(Object.keys(o).length!==expected.length||expected.some(k=>!Object.prototype.hasOwnProperty.call(o,k)))throw invalid()}
function str(v:unknown){if(typeof v!=='string'||!v.trim())throw invalid();return v}
function uuid(v:unknown){const s=str(v);if(!UUID.test(s)||s!==s.toLowerCase())throw invalid();return s}
function sha(v:unknown){const s=str(v);if(!/^[a-f0-9]{64}$/.test(s))throw invalid();return s}
function instant(v:unknown){const s=str(v);if(!/^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(\.\d{1,9})?Z$/.test(s)||!Number.isFinite(Date.parse(s)))throw invalid();return s}
function day(v:unknown){const s=str(v);if(!/^\d{4}-\d{2}-\d{2}$/.test(s)||!Number.isFinite(Date.parse(s+'T00:00:00Z'))||new Date(s+'T00:00:00Z').toISOString().slice(0,10)!==s)throw invalid();return s}
function int(v:unknown,max=Number.MAX_SAFE_INTEGER){if(typeof v!=='number'||!Number.isSafeInteger(v)||v<0||v>max)throw invalid();return v}
function bool(v:unknown){if(typeof v!=='boolean')throw invalid();return v}
function arr<T>(v:unknown,parse:(x:unknown)=>T):T[]{if(!Array.isArray(v))throw invalid();return v.map(parse)}
function uniq(v:string[]){if(new Set(v).size!==v.length)throw invalid();return v}
function one<T extends string>(v:unknown,values:readonly T[]):T{const s=str(v);if(!values.includes(s as T))throw invalid();return s as T}
const nullable=<T>(v:unknown,f:(x:unknown)=>T):T|null=>v===null?null:f(v);

function zone(v:unknown){const s=str(v);if(s.length>128||!/^[-A-Za-z0-9_+./]+$/.test(s)||/^[+-]/.test(s))throw invalid();try{new Intl.DateTimeFormat('en',{timeZone:s}).format()}catch{throw invalid()}return s}
function localDay(when:Date,z:string){const parts=new Intl.DateTimeFormat('en-CA',{timeZone:z,year:'numeric',month:'2-digit',day:'2-digit'}).formatToParts(when);return ['year','month','day'].map(name=>parts.find(p=>p.type===name)?.value).join('-')}
function dates(start:string,end:string,timezone:string,when:Date){const span=Date.parse(end)-Date.parse(start);if(span<0||span>89*86400000||end>=localDay(when,timezone))throw invalid()}
function origin(v:unknown){const s=str(v);try{const u=new URL(s);if(u.origin+'/'!==s||canonicalScopeUrl(s).url!==s)throw invalid()}catch{throw invalid()}return s}
export function projectOrigin(siteUrl:string){return origin(new URL(siteUrl).origin+'/')}
function columnMap(v:unknown):ColumnMap{const o=object(v);keys(o,['landingPage','sessions','engagedSessions']);const map={landingPage:int(o.landingPage,2),sessions:int(o.sessions,2),engagedSessions:int(o.engagedSessions,2)};if(new Set(Object.values(map)).size!==3)throw invalid();return map}
export function normalizeMetadata(v:unknown,expectedOrigin:string,when=new Date()):Metadata{
 const o=object(v);keys(o,['configVersionId','propertyId','propertyTimezone','declaredOrigin','startDate','endDate','sessionSource','sessionMedium','confirmSingleWebHostname','confirmOnlyDeclaredFilters','thresholding','sampling','locale','delimiter','columnMap']);
 const configVersionId=uuid(o.configVersionId),propertyId=str(o.propertyId),propertyTimezone=zone(o.propertyTimezone),declaredOrigin=origin(o.declaredOrigin),startDate=day(o.startDate),endDate=day(o.endDate);
 dates(startDate,endDate,propertyTimezone,when);
 if(!/^[1-9][0-9]{0,19}$/.test(propertyId)||declaredOrigin!==expectedOrigin||o.sessionSource!=='google'||o.sessionMedium!=='organic'||o.confirmSingleWebHostname!==true||o.confirmOnlyDeclaredFilters!==true)throw invalid();
 return {configVersionId,propertyId,propertyTimezone,declaredOrigin,startDate,endDate,sessionSource:'google',sessionMedium:'organic',confirmSingleWebHostname:true,confirmOnlyDeclaredFilters:true,thresholding:one(o.thresholding,declarations),sampling:one(o.sampling,declarations),locale:one(o.locale,['EN','RU','OTHER']),delimiter:one(o.delimiter,['COMMA','SEMICOLON']),columnMap:columnMap(o.columnMap)}
}
/** Only the first CSV record is parsed locally; raw data rows are never rendered. */
export function safeHeader(text:string,delimiter:Delimiter):string[]{
 const separator=delimiter==='COMMA'?',':';';let value='',quoted=false,closed=false,started=false;const parts:string[]=[];
 const push=()=>{parts.push(value);value='';quoted=false;closed=false;started=false;if(parts.length>3)throw invalid()};
 outer:for(let i=text.charCodeAt(0)===0xfeff?1:0;i<text.length;i++){const ch=text[i]!;if(quoted){if(ch==='\r'||ch==='\n')throw invalid();if(ch==='"'){if(text[i+1]==='"'){value+='"';i++}else{quoted=false;closed=true}}else{value+=ch}if(value.length>4096)throw invalid();continue}
  if(ch==='\r'||ch==='\n'){push();break outer}
  if(ch===separator){push();continue}
  if(closed)throw invalid();
  if(!started&&ch==='"'){quoted=true;started=true;continue}
  if(ch==='"')throw invalid();value+=ch;started=true;if(value.length>4096)throw invalid();
  if(i===text.length-1)push()
 }
 if(quoted)throw invalid();
 // Header-only CSV ending in closing quote/delimiter needs final cell.
 if(!/[\r\n]/.test(text)&&parts.length<3&&(closed||!started&&text.endsWith(separator)))push();
 if(parts.length!==3||new Set(parts).size!==parts.length||parts.some(v=>{const leading=v.replace(/^[\p{White_Space}\p{Cc}\p{Cf}]+/u,'');return !leading||v.length>128||/^[=+@-]/.test(leading)}))throw invalid();
 return parts.map((v,i)=>{void v;return 'Столбец '+(i+1)+' (название скрыто)'})
}
function checkFile(file:Blob){if(file.size<1||file.size>GA4_MAX_FILE_BYTES)throw invalid()}
export async function digest(data:BufferSource):Promise<string>{if(!globalThis.crypto?.subtle)throw new Error('Для проверки SHA-256 нужен защищённый контекст браузера (HTTPS или localhost).');const hash=await crypto.subtle.digest('SHA-256',data);return [...new Uint8Array(hash)].map(x=>x.toString(16).padStart(2,'0')).join('')}
export const textSha=(value:string)=>digest(new TextEncoder().encode(value));
export async function describeFile(file:Blob,delimiter:Delimiter):Promise<FileDescriptor>{checkFile(file);const bytes=await file.arrayBuffer();if(bytes.byteLength!==file.size)throw invalid();const text=new TextDecoder('utf-8',{fatal:true}).decode(bytes);if(!text||text.includes('\uFEFF')||/[\u0000-\u0009\u000b\u000c\u000e-\u001f\u007f-\u009f]/.test(text))throw invalid();return {sha256:await digest(bytes),bytes:bytes.byteLength,headers:safeHeader(text,delimiter)}}
function base64(bytes:ArrayBuffer){const a=new Uint8Array(bytes),chunks:string[]=[];for(let i=0;i<a.length;i+=8192)chunks.push(String.fromCharCode(...a.subarray(i,i+8192)));return btoa(chunks.join(''))}

function parseRow(v:unknown,ordinal:number):Row{const o=object(v);keys(o,['ordinal','landingKind','landingPathSha256','sessions','engagedSessions','zeroEncoded']);const landingKind=one(o.landingKind,['PATH','NOT_SET','OTHER']),landingPathSha256=nullable(o.landingPathSha256,sha),positive=(x:unknown)=>{const n=int(x);if(!n)throw invalid();return n},sessions=nullable(o.sessions,positive),engagedSessions=nullable(o.engagedSessions,positive),zeroEncoded=arr(o.zeroEncoded,x=>one(x,['SESSIONS','ENGAGED_SESSIONS'] as const));
 uniq(zeroEncoded);if(o.ordinal!==ordinal||(landingKind==='PATH')!==(landingPathSha256!==null)||zeroEncoded.includes('SESSIONS')&&sessions!==null||zeroEncoded.includes('ENGAGED_SESSIONS')&&engagedSessions!==null||zeroEncoded.length===2&&zeroEncoded[0]!=='SESSIONS'||engagedSessions!==null&&(zeroEncoded.includes('SESSIONS')||sessions!==null&&engagedSessions>sessions))throw invalid();
 return {ordinal,landingKind,landingPathSha256,sessions,engagedSessions,zeroEncoded}
}
export function parseReceipt(v:unknown):Receipt{
 const o=object(v);keys(o,['sourceTrust','normalizerRevision','attribution','propertyIdSha256','propertyTimezone','originSha256','expectedOrigin','startDate','endDate','sessionSource','sessionMedium','confirmSingleWebHostname','confirmOnlyDeclaredFilters','thresholding','sampling','locale','delimiter','columnMap','rowCount','coverage','rawFileSha256','rawFileBytes','populationCoverageKnown','authorizesMetricPass','rows']);
 const propertyIdSha256=sha(o.propertyIdSha256),propertyTimezone=zone(o.propertyTimezone),originSha256=sha(o.originSha256),expectedOrigin=origin(o.expectedOrigin),startDate=day(o.startDate),endDate=day(o.endDate),map=columnMap(o.columnMap),rowCount=int(o.rowCount,1000),rawFileBytes=int(o.rawFileBytes,GA4_MAX_FILE_BYTES);
 if(Date.parse(endDate)-Date.parse(startDate)<0||Date.parse(endDate)-Date.parse(startDate)>89*86400000||!Array.isArray(o.rows)||o.rows.length!==rowCount||rawFileBytes<1||o.sourceTrust!=='OWNER_UPLOADED_UNVERIFIED'||o.normalizerRevision!=='ga4-landing-csv-v1'||o.attribution!=='PROPERTY_DECLARED_SINGLE_HOST'||o.coverage!=='OWNER_EXPORTED_ROWS_UNKNOWN'||o.populationCoverageKnown!==false||o.authorizesMetricPass!==false||o.sessionSource!=='google'||o.sessionMedium!=='organic'||o.confirmSingleWebHostname!==true||o.confirmOnlyDeclaredFilters!==true)throw invalid();
 const rows=o.rows.map((v,i)=>parseRow(v,i+1));uniq(rows.map(r=>r.landingKind+':'+r.landingPathSha256));
 return {sourceTrust:'OWNER_UPLOADED_UNVERIFIED',normalizerRevision:'ga4-landing-csv-v1',attribution:'PROPERTY_DECLARED_SINGLE_HOST',propertyIdSha256,propertyTimezone,originSha256,expectedOrigin,startDate,endDate,sessionSource:'google',sessionMedium:'organic',confirmSingleWebHostname:true,confirmOnlyDeclaredFilters:true,thresholding:one(o.thresholding,declarations),sampling:one(o.sampling,declarations),locale:one(o.locale,['EN','RU','OTHER']),delimiter:one(o.delimiter,['COMMA','SEMICOLON']),columnMap:map,rowCount,coverage:'OWNER_EXPORTED_ROWS_UNKNOWN',rawFileSha256:sha(o.rawFileSha256),rawFileBytes,populationCoverageKnown:false,authorizesMetricPass:false,rows}
}
function matchesMetadata(r:Receipt,m:Metadata,propertySha:string,originSha:string,file:FileDescriptor,expectedOrigin:string){return r.expectedOrigin===expectedOrigin&&r.propertyIdSha256===propertySha&&r.originSha256===originSha&&r.propertyTimezone===m.propertyTimezone&&r.rawFileBytes===file.bytes&&r.rawFileSha256===file.sha256&&r.startDate===m.startDate&&r.endDate===m.endDate&&r.sessionSource===m.sessionSource&&r.sessionMedium===m.sessionMedium&&r.confirmSingleWebHostname===m.confirmSingleWebHostname&&r.confirmOnlyDeclaredFilters===m.confirmOnlyDeclaredFilters&&r.thresholding===m.thresholding&&r.sampling===m.sampling&&r.locale===m.locale&&r.delimiter===m.delimiter&&JSON.stringify(r.columnMap)===JSON.stringify(m.columnMap)}
export function parsePreview(v:unknown,projectId:string):Preview{const o=object(v);keys(o,['previewId','previewHash','projectId','configVersionId','createdAt','expiresAt','result']);const createdAt=instant(o.createdAt),expiresAt=instant(o.expiresAt),result=parseReceipt(o.result);dates(result.startDate,result.endDate,result.propertyTimezone,new Date(createdAt));if(o.projectId!==projectId||Date.parse(expiresAt)-Date.parse(createdAt)!==900000)throw invalid();return {previewId:uuid(o.previewId),previewHash:sha(o.previewHash),projectId,configVersionId:uuid(o.configVersionId),createdAt,expiresAt,result}}
export function parseImport(v:unknown,projectId:string,preview?:Preview):ImportRun{const o=object(v);keys(o,['importId','previewId','projectId','configVersionId','createdAt','status','result']);const previewId=uuid(o.previewId),configVersionId=uuid(o.configVersionId),createdAt=instant(o.createdAt),result=parseReceipt(o.result);dates(result.startDate,result.endDate,result.propertyTimezone,new Date(createdAt));if(o.projectId!==projectId||o.status!=='COMPLETED'||preview&&(previewId!==preview.previewId||configVersionId!==preview.configVersionId||JSON.stringify(result)!==JSON.stringify(preview.result)||Date.parse(createdAt)<Date.parse(preview.createdAt)))throw invalid();return {importId:uuid(o.importId),previewId,projectId,configVersionId,createdAt,status:'COMPLETED',result}}
const path=(p:string)=>'/api/v1/projects/'+uuid(p);
export async function createPreview(w:string,p:string,metadata:Metadata,origin:string,file:Blob,expected:FileDescriptor,signal:AbortSignal){const m=normalizeMetadata(metadata,origin);checkFile(file);const bytes=await file.arrayBuffer();if(bytes.byteLength!==expected.bytes||await digest(bytes)!==expected.sha256||signal.aborted)throw invalid();const encoded=base64(bytes);if(encoded.length>1398104)throw invalid();const [propertySha,originSha]=await Promise.all([textSha(m.propertyId),textSha(m.declaredOrigin)]);const result=parsePreview(await postJson(path(p)+'/ga4-landing-import-previews',{...m,fileBase64:encoded},signal,undefined,w),p);if(result.configVersionId!==m.configVersionId||!matchesMetadata(result.result,m,propertySha,originSha,expected,origin))throw invalid();return result}
export async function getPreview(w:string,p:string,id:string,signal:AbortSignal){const preview=parsePreview(await fetchJson(path(p)+'/ga4-landing-import-previews/'+uuid(id),signal,w),p);if(preview.previewId!==id)throw invalid();return preview}
export async function commitImport(w:string,p:string,pending:PendingGa4,preview:Preview,signal:AbortSignal){if(pending.previewId!==preview.previewId||pending.previewHash!==preview.previewHash)throw invalid();return parseImport(await postJson(path(p)+'/ga4-landing-imports',{previewId:pending.previewId,previewHash:pending.previewHash,confirmOwnerUpload:true},signal,pending.key,w),p,preview)}
export async function getImport(w:string,p:string,id:string,signal:AbortSignal){const r=parseImport(await fetchJson(path(p)+'/ga4-landing-imports/'+uuid(id),signal,w),p);if(r.importId!==id)throw invalid();return r}
export async function listImports(w:string,p:string,signal:AbortSignal){const o=object(await fetchJson(path(p)+'/ga4-landing-imports',signal,w));keys(o,['items','total']);const items=arr(o.items,v=>parseImport(v,p)),total=int(o.total,1000);if(total<items.length||items.length>100)throw invalid();uniq(items.map(i=>i.importId));return {items,total}}
const key=(w:string,p:string,actor:string)=>'adops:s3h:ga4-landing:'+encodeURIComponent(actor)+':'+uuid(w)+':'+uuid(p);
const idem=(v:unknown)=>{const s=str(v);if(!/^[A-Za-z0-9._:-]{16,128}$/.test(s))throw invalid();return s};
export function readPending(storage:Storage,w:string,p:string,actor:string):PendingGa4|null{const raw=storage.getItem(key(w,p,actor));if(!raw)return null;const o=object(JSON.parse(raw));keys(o,['previewId','previewHash','key']);return {previewId:uuid(o.previewId),previewHash:sha(o.previewHash),key:idem(o.key)}}
export function savePending(storage:Storage,w:string,p:string,actor:string,preview:Preview,requestKey:string):PendingGa4{const old=readPending(storage,w,p,actor);if(old){if(old.previewId!==preview.previewId||old.previewHash!==preview.previewHash)throw invalid();return old}const v={previewId:uuid(preview.previewId),previewHash:sha(preview.previewHash),key:idem(requestKey)};storage.setItem(key(w,p,actor),JSON.stringify(v));return v}
export function clearPending(storage:Storage,w:string,p:string,actor:string){storage.removeItem(key(w,p,actor))}
/** These exact transactional rejections follow the server's same-key replay lookup. */
export function definiteNoGa4Import(status:number,code:string|undefined){return status===409&&['GA4_LANDING_PREVIEW_STALE','GA4_LANDING_PREVIEW_MISMATCH','GA4_LANDING_PREVIEW_ALREADY_CONFIRMED'].includes(code??'')}

