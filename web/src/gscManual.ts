import {fetchJson,postJson} from './api';
import {canonicalScopeUrl} from './setup';
export const GSC_MAX_FILE_BYTES=1048576;
export const searchTypes=['WEB','IMAGE','VIDEO','NEWS','DISCOVER','GOOGLE_NEWS','WEB_MULTIMODAL'] as const;
export type SearchType=typeof searchTypes[number];
export type Scope='OVERALL'|'GENERATIVE_AI';
export type Locale='EN'|'RU'|'OTHER';
export type Delimiter='COMMA'|'SEMICOLON';
export type DecimalSeparator='DOT'|'COMMA';
export type CtrFormat='PERCENT_SUFFIX'|'FRACTION';
export type Device='DESKTOP'|'MOBILE'|'TABLET';
export type ColumnMap={page:number;clicks:number;impressions:number;ctr:number;position:number|null};
export type Metadata={configVersionId:string;property:string;searchType:SearchType;scope:Scope;startDate:string;endDate:string;country:string|null;device:Device|null;pageEquals:string|null;ownerDeclaredFinal:boolean;confirmOnlyDeclaredFilters:true;locale:Locale;delimiter:Delimiter;decimalSeparator:DecimalSeparator;ctrFormat:CtrFormat;columnMap:ColumnMap};
export type Row={ordinal:number;urlSha256:string;clicks:number|null;impressions:number|null;ctr:number|null;position:number|null;zeroEncoded:('CLICKS'|'IMPRESSIONS'|'CTR'|'POSITION')[]};
export type Receipt={sourceTrust:'OWNER_UPLOADED_UNVERIFIED';normalizerRevision:'gsc-page-csv-v1';propertyKind:'URL_PREFIX'|'DOMAIN';propertySha256:string;expectedDomain:string;searchType:SearchType;scope:Scope;startDate:string;endDate:string;timezone:'America/Los_Angeles';country:string|null;device:Device|null;pageEqualsSha256:string|null;ownerDeclaredFinal:boolean;locale:Locale;delimiter:Delimiter;decimalSeparator:DecimalSeparator;ctrFormat:CtrFormat;columnMap:ColumnMap;rowCount:number;coverage:'OWNER_EXPORTED_TOP_ROWS_UNKNOWN';rawFileSha256:string;rawFileBytes:number;populationCoverageKnown:false;authorizesMetricPass:false;rows:Row[]};
export type Preview={previewId:string;previewHash:string;projectId:string;configVersionId:string;createdAt:string;expiresAt:string;result:Receipt};
export type ImportRun={importId:string;previewId:string;projectId:string;configVersionId:string;createdAt:string;status:'COMPLETED';result:Receipt};
export type PendingGsc={previewId:string;previewHash:string;key:string};
export type FileDescriptor={sha256:string;bytes:number;headers:string[]};
const invalid=()=>new Error('Отчёт или ответ импорта GSC не соответствует контракту');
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
function country(v:unknown){const s=str(v);if(!/^[A-Z]{3}$/.test(s))throw invalid();return s}
const device=(v:unknown)=>one(v,['DESKTOP','MOBILE','TABLET'] as const);
export function hasPosition(type:SearchType,scope:Scope){return scope==='OVERALL'&&!['DISCOVER','GOOGLE_NEWS'].includes(type)}
function dimensions(type:SearchType,scope:Scope,start:string,end:string){if(Date.parse(end)-Date.parse(start)<0||Date.parse(end)-Date.parse(start)>89*86400000||scope==='GENERATIVE_AI'&&(!['WEB','WEB_MULTIMODAL','DISCOVER'].includes(type)||start<'2026-05-18'))throw invalid()}
function columnMap(v:unknown,withPosition:boolean):ColumnMap{const o=object(v);keys(o,['page','clicks','impressions','ctr','position']);const map={page:int(o.page,4),clicks:int(o.clicks,4),impressions:int(o.impressions,4),ctr:int(o.ctr,4),position:nullable(o.position,x=>int(x,4))},values=[map.page,map.clicks,map.impressions,map.ctr,...(map.position===null?[]:[map.position])];
 if(withPosition!==(map.position!==null)||new Set(values).size!==values.length||values.length!==(withPosition?5:4)||values.some(n=>n>=values.length))throw invalid();return map
}
function host(v:unknown){const s=str(v);if(s.length>239||s!==s.toLowerCase()||!/^([a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\.)+[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?$/.test(s))throw invalid();return s}
function point(v:string,expectedDomain:string){let u:URL;try{u=new URL(v)}catch{throw invalid()}const raw=/^(https?):\/\/([^/?#]+)(\/[^?#]*)/.exec(v);const authority=raw?.[2],path=raw?.[3];if(v.length>8192||!raw||!path||!authority||!(authority===expectedDomain||authority===expectedDomain+(raw[1]==='https'?':443':':80'))||u.username||u.password||u.port||u.hash||u.hostname!==expectedDomain||v.includes('\\')||/[\u0000-\u0020\u007f]/.test(v)||path.split('/').some(s=>s==='.'||s==='..')||/%(?:2f|5c|2e)/i.test(path))throw invalid();return u}
export function normalizeMetadata(v:unknown,expectedDomain:string):Metadata{
 const o=object(v);keys(o,['configVersionId','property','searchType','scope','startDate','endDate','country','device','pageEquals','ownerDeclaredFinal','confirmOnlyDeclaredFilters','locale','delimiter','decimalSeparator','ctrFormat','columnMap']);
 const configVersionId=uuid(o.configVersionId),property=str(o.property),searchType=one(o.searchType,searchTypes),scope=one(o.scope,['OVERALL','GENERATIVE_AI']),startDate=day(o.startDate),endDate=day(o.endDate),pageEquals=nullable(o.pageEquals,str);
 dimensions(searchType,scope,startDate,endDate);host(expectedDomain);
 if(property.startsWith('sc-domain:')){if(property!=='sc-domain:'+expectedDomain)throw invalid()}else{const u=point(property,expectedDomain);if(property.length>4096||u.search||!u.pathname.endsWith('/')||canonicalScopeUrl(property).url!==property)throw invalid()}
 if(pageEquals!==null){const u=point(pageEquals,expectedDomain);if(!property.startsWith('sc-domain:')&&(!pageEquals.startsWith(property)||u.protocol!==new URL(property).protocol))throw invalid()}
 if(o.confirmOnlyDeclaredFilters!==true)throw invalid();
 return {configVersionId,property,searchType,scope,startDate,endDate,country:nullable(o.country,country),device:nullable(o.device,device),pageEquals,ownerDeclaredFinal:bool(o.ownerDeclaredFinal),confirmOnlyDeclaredFilters:true,locale:one(o.locale,['EN','RU','OTHER']),delimiter:one(o.delimiter,['COMMA','SEMICOLON']),decimalSeparator:one(o.decimalSeparator,['DOT','COMMA']),ctrFormat:one(o.ctrFormat,['PERCENT_SUFFIX','FRACTION']),columnMap:columnMap(o.columnMap,hasPosition(searchType,scope))}
}
/** Only the first CSV record is parsed locally; raw data rows are never rendered. */
export function safeHeader(text:string,delimiter:Delimiter):string[]{
 const separator=delimiter==='COMMA'?',':';';let value='',quoted=false,closed=false,started=false;const parts:string[]=[];
 const push=()=>{parts.push(value);value='';quoted=false;closed=false;started=false;if(parts.length>5)throw invalid()};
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
 if(!/[\r\n]/.test(text)&&parts.length<5&&(closed||!started&&text.endsWith(separator)))push();
 if(parts.length<4||parts.length>5||new Set(parts).size!==parts.length||parts.some(v=>{const leading=v.replace(/^[\p{White_Space}\p{Cc}\p{Cf}]+/u,'');return !leading||v.length>128||/^[=+@-]/.test(leading)}))throw invalid();
 return parts.map((v,i)=>{const label=v.trim();const safe=label.length>0&&label.length<=80&&/^[\p{L}\p{N}][\p{L}\p{N} _()%.,-]*$/u.test(label)&&!/[a-z0-9-]+\.[a-z]{2,}/i.test(label);return 'Столбец '+(i+1)+(safe?' · '+label:' (название скрыто)')})
}
function checkFile(file:Blob){if(file.size<1||file.size>GSC_MAX_FILE_BYTES)throw invalid()}
export async function digest(data:BufferSource):Promise<string>{if(!globalThis.crypto?.subtle)throw new Error('Для проверки SHA-256 нужен защищённый контекст браузера (HTTPS или localhost).');const hash=await crypto.subtle.digest('SHA-256',data);return [...new Uint8Array(hash)].map(x=>x.toString(16).padStart(2,'0')).join('')}
export const textSha=(value:string)=>digest(new TextEncoder().encode(value));
export async function describeFile(file:Blob,delimiter:Delimiter):Promise<FileDescriptor>{checkFile(file);const bytes=await file.arrayBuffer();if(bytes.byteLength!==file.size)throw invalid();const text=new TextDecoder('utf-8',{fatal:true}).decode(bytes);if(!text||text.includes('\uFEFF')||/[\u0000-\u0009\u000b\u000c\u000e-\u001f\u007f-\u009f]/.test(text))throw invalid();return {sha256:await digest(bytes),bytes:bytes.byteLength,headers:safeHeader(text,delimiter)}}
function base64(bytes:ArrayBuffer){const a=new Uint8Array(bytes),chunks:string[]=[];for(let i=0;i<a.length;i+=8192)chunks.push(String.fromCharCode(...a.subarray(i,i+8192)));return btoa(chunks.join(''))}
function metric(v:unknown,max=Number.MAX_SAFE_INTEGER){if(typeof v!=='number'||!Number.isFinite(v)||v<=0||v>max)throw invalid();return v}
function parseRow(v:unknown,ordinal:number,withPosition:boolean):Row{const o=object(v);keys(o,['ordinal','urlSha256','clicks','impressions','ctr','position','zeroEncoded']);const clicks=nullable(o.clicks,x=>{const n=int(x);if(!n)throw invalid();return n}),impressions=nullable(o.impressions,x=>{const n=int(x);if(!n)throw invalid();return n}),ctr=nullable(o.ctr,x=>metric(x,1)),position=nullable(o.position,x=>{const n=metric(x,1000000);if(n<1)throw invalid();return n}),zeroEncoded=arr(o.zeroEncoded,v=>one(v,['CLICKS','IMPRESSIONS','CTR','POSITION'] as const));
 uniq(zeroEncoded);const values={CLICKS:clicks,IMPRESSIONS:impressions,CTR:ctr,POSITION:position};if(o.ordinal!==ordinal||!withPosition&&(position!==null||zeroEncoded.includes('POSITION'))||zeroEncoded.some(k=>values[k]!==null)||zeroEncoded.some((k,i)=>i>0&&['CLICKS','IMPRESSIONS','CTR','POSITION'].indexOf(k)<=['CLICKS','IMPRESSIONS','CTR','POSITION'].indexOf(zeroEncoded[i-1]!))||clicks!==null&&(impressions!==null&&clicks>impressions||zeroEncoded.includes('IMPRESSIONS'))||ctr!==null&&(zeroEncoded.includes('CLICKS')||zeroEncoded.includes('IMPRESSIONS')))throw invalid();
 return {ordinal,urlSha256:sha(o.urlSha256),clicks,impressions,ctr,position,zeroEncoded}
}
export function parseReceipt(v:unknown):Receipt{
 const o=object(v);keys(o,['sourceTrust','normalizerRevision','propertyKind','propertySha256','expectedDomain','searchType','scope','startDate','endDate','timezone','country','device','pageEqualsSha256','ownerDeclaredFinal','locale','delimiter','decimalSeparator','ctrFormat','columnMap','rowCount','coverage','rawFileSha256','rawFileBytes','populationCoverageKnown','authorizesMetricPass','rows']);
 const propertyKind=one(o.propertyKind,['URL_PREFIX','DOMAIN']),propertySha256=sha(o.propertySha256),expectedDomain=host(o.expectedDomain),searchType=one(o.searchType,searchTypes),scope=one(o.scope,['OVERALL','GENERATIVE_AI']),startDate=day(o.startDate),endDate=day(o.endDate),pageEqualsSha256=nullable(o.pageEqualsSha256,sha),withPosition=hasPosition(searchType,scope),map=columnMap(o.columnMap,withPosition),rowCount=int(o.rowCount,1000),rawFileBytes=int(o.rawFileBytes,GSC_MAX_FILE_BYTES);
 dimensions(searchType,scope,startDate,endDate);
 if(!Array.isArray(o.rows)||o.rows.length!==rowCount||rawFileBytes<1||o.sourceTrust!=='OWNER_UPLOADED_UNVERIFIED'||o.normalizerRevision!=='gsc-page-csv-v1'||o.timezone!=='America/Los_Angeles'||o.coverage!=='OWNER_EXPORTED_TOP_ROWS_UNKNOWN'||o.populationCoverageKnown!==false||o.authorizesMetricPass!==false)throw invalid();
 const rows=o.rows.map((v,i)=>parseRow(v,i+1,withPosition));uniq(rows.map(r=>r.urlSha256));if(pageEqualsSha256!==null&&rows.some(r=>r.urlSha256!==pageEqualsSha256))throw invalid();
 return {sourceTrust:'OWNER_UPLOADED_UNVERIFIED',normalizerRevision:'gsc-page-csv-v1',propertyKind,propertySha256,expectedDomain,searchType,scope,startDate,endDate,timezone:'America/Los_Angeles',country:nullable(o.country,country),device:nullable(o.device,device),pageEqualsSha256,ownerDeclaredFinal:bool(o.ownerDeclaredFinal),locale:one(o.locale,['EN','RU','OTHER']),delimiter:one(o.delimiter,['COMMA','SEMICOLON']),decimalSeparator:one(o.decimalSeparator,['DOT','COMMA']),ctrFormat:one(o.ctrFormat,['PERCENT_SUFFIX','FRACTION']),columnMap:map,rowCount,coverage:'OWNER_EXPORTED_TOP_ROWS_UNKNOWN',rawFileSha256:sha(o.rawFileSha256),rawFileBytes,populationCoverageKnown:false,authorizesMetricPass:false,rows}
}
export function parsePreview(v:unknown,projectId:string):Preview{const o=object(v);keys(o,['previewId','previewHash','projectId','configVersionId','createdAt','expiresAt','result']);const createdAt=instant(o.createdAt),expiresAt=instant(o.expiresAt);if(o.projectId!==projectId||Date.parse(expiresAt)-Date.parse(createdAt)!==900000)throw invalid();return {previewId:uuid(o.previewId),previewHash:sha(o.previewHash),projectId,configVersionId:uuid(o.configVersionId),createdAt,expiresAt,result:parseReceipt(o.result)}}
function matchesMetadata(r:Receipt,m:Metadata,propertySha:string,pageSha:string|null,file:FileDescriptor,domain:string){return r.expectedDomain===domain&&r.propertyKind===(m.property.startsWith('sc-domain:')?'DOMAIN':'URL_PREFIX')&&r.propertySha256===propertySha&&r.pageEqualsSha256===pageSha&&r.rawFileBytes===file.bytes&&r.rawFileSha256===file.sha256&&r.searchType===m.searchType&&r.scope===m.scope&&r.startDate===m.startDate&&r.endDate===m.endDate&&r.country===m.country&&r.device===m.device&&r.ownerDeclaredFinal===m.ownerDeclaredFinal&&r.locale===m.locale&&r.delimiter===m.delimiter&&r.decimalSeparator===m.decimalSeparator&&r.ctrFormat===m.ctrFormat&&JSON.stringify(r.columnMap)===JSON.stringify(m.columnMap)}
export function parseImport(v:unknown,projectId:string,preview?:Preview):ImportRun{const o=object(v);keys(o,['importId','previewId','projectId','configVersionId','createdAt','status','result']);const previewId=uuid(o.previewId),configVersionId=uuid(o.configVersionId),createdAt=instant(o.createdAt),result=parseReceipt(o.result);if(o.projectId!==projectId||o.status!=='COMPLETED'||preview&&(previewId!==preview.previewId||configVersionId!==preview.configVersionId||JSON.stringify(result)!==JSON.stringify(preview.result)||Date.parse(createdAt)<Date.parse(preview.createdAt)))throw invalid();return {importId:uuid(o.importId),previewId,projectId,configVersionId,createdAt,status:'COMPLETED',result}}
const path=(p:string)=>'/api/v1/projects/'+uuid(p);
export async function createPreview(w:string,p:string,metadata:Metadata,domain:string,file:Blob,expected:FileDescriptor,signal:AbortSignal){const m=normalizeMetadata(metadata,domain);checkFile(file);const bytes=await file.arrayBuffer();if(bytes.byteLength!==expected.bytes||await digest(bytes)!==expected.sha256||signal.aborted)throw invalid();const encoded=base64(bytes);if(encoded.length>1398104)throw invalid();const [propertySha,pageSha]=await Promise.all([textSha(m.property),m.pageEquals===null?Promise.resolve(null):textSha(m.pageEquals)]);const result=parsePreview(await postJson(path(p)+'/gsc-page-import-previews',{...m,fileBase64:encoded},signal,undefined,w),p);if(result.configVersionId!==m.configVersionId||!matchesMetadata(result.result,m,propertySha,pageSha,expected,domain))throw invalid();return result}
export async function getPreview(w:string,p:string,id:string,signal:AbortSignal){const preview=parsePreview(await fetchJson(path(p)+'/gsc-page-import-previews/'+uuid(id),signal,w),p);if(preview.previewId!==id)throw invalid();return preview}
export async function commitImport(w:string,p:string,pending:PendingGsc,preview:Preview,signal:AbortSignal){if(pending.previewId!==preview.previewId||pending.previewHash!==preview.previewHash)throw invalid();return parseImport(await postJson(path(p)+'/gsc-page-imports',{previewId:pending.previewId,previewHash:pending.previewHash,confirmOwnerUpload:true},signal,pending.key,w),p,preview)}
export async function getImport(w:string,p:string,id:string,signal:AbortSignal){const r=parseImport(await fetchJson(path(p)+'/gsc-page-imports/'+uuid(id),signal,w),p);if(r.importId!==id)throw invalid();return r}
export async function listImports(w:string,p:string,signal:AbortSignal){const o=object(await fetchJson(path(p)+'/gsc-page-imports',signal,w));keys(o,['items','total']);const items=arr(o.items,v=>parseImport(v,p)),total=int(o.total,1000);if(total<items.length||items.length>100)throw invalid();uniq(items.map(i=>i.importId));return {items,total}}
const key=(w:string,p:string,actor:string)=>'adops:s3f:gsc:'+encodeURIComponent(actor)+':'+uuid(w)+':'+uuid(p);
const idem=(v:unknown)=>{const s=str(v);if(!/^[A-Za-z0-9._:-]{16,128}$/.test(s))throw invalid();return s};
export function readPending(storage:Storage,w:string,p:string,actor:string):PendingGsc|null{const raw=storage.getItem(key(w,p,actor));if(!raw)return null;const o=object(JSON.parse(raw));keys(o,['previewId','previewHash','key']);return {previewId:uuid(o.previewId),previewHash:sha(o.previewHash),key:idem(o.key)}}
export function savePending(storage:Storage,w:string,p:string,actor:string,preview:Preview,requestKey:string):PendingGsc{const old=readPending(storage,w,p,actor);if(old){if(old.previewId!==preview.previewId||old.previewHash!==preview.previewHash)throw invalid();return old}const v={previewId:uuid(preview.previewId),previewHash:sha(preview.previewHash),key:idem(requestKey)};storage.setItem(key(w,p,actor),JSON.stringify(v));return v}
export function clearPending(storage:Storage,w:string,p:string,actor:string){storage.removeItem(key(w,p,actor))}
/** These exact transactional rejections follow the server's same-key replay lookup. */
export function definiteNoGscImport(status:number,code:string|undefined){return status===409&&['GSC_PREVIEW_STALE','GSC_PREVIEW_MISMATCH','GSC_PREVIEW_ALREADY_CONFIRMED'].includes(code??'')}

