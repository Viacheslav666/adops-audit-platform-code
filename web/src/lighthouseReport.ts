import {ApiError,fetchJson,postJson} from './api';
import {canonicalScopeUrl} from './setup';
export const LIGHTHOUSE_VERSION='12.8.2' as const;
export const LIGHTHOUSE_REVISION='lighthouse-native-report-v1' as const;
export const LIGHTHOUSE_MAX_BYTES=4194304;
export const origins=['NATIVE_LOCAL','OPENSEO_NATIVE_EXPORT','PSI_NATIVE_LHR_EXPORT'] as const;
export type Origin=typeof origins[number];
export const auditKinds=['JS_UNUSED','CSS_UNUSED','IMAGE_RESPONSIVE'] as const;
export type AuditKind=typeof auditKinds[number];
export type AuditState='MISSING'|'UNAVAILABLE'|'MEASURED';
export type Viewport={width:number;height:number;dprMilli:number};
export type Item={ordinal:number;resourceUrlSha256:string;totalBytes:number;wastedBytes:number};
export type AuditSummary={auditKind:AuditKind;state:AuditState;reportedItemCount:number|null;retainedItemCount:number|null;omittedZeroCount:number|null;omittedUnsupportedCount:number|null;omittedLimitCount:number|null};
export type Audit=AuditSummary&{items:Item[]};
export type Summary={normalizerRevision:typeof LIGHTHOUSE_REVISION;sourceVersion:typeof LIGHTHOUSE_VERSION;sourceTrust:'OWNER_UPLOADED_UNVERIFIED';workspaceId:string;projectId:string;configVersionId:string;catalogVersionId:string;expectedDomain:string;declaredOrigin:Origin;pageUrlSha256:string;observedAt:string;rawFileSha256:string;rawFileBytes:number;formFactor:'mobile'|'desktop';configuredViewport:Viewport;populationCoverageKnown:false;authorizesMetricPass:false;audits:AuditSummary[];normalizedSha256:string};
export type Receipt=Omit<Summary,'audits'>&{audits:Audit[]};
export type Metadata={configVersionId:string;expectedDomain:string;declaredOrigin:Origin;confirmExistingOwnerReport:true};
export type Preview={previewId:string;previewHash:string;projectId:string;configVersionId:string;createdAt:string;expiresAt:string;receipt:Receipt};
export type ImportSummary={importId:string;previewId:string;previewHash:string;projectId:string;configVersionId:string;createdAt:string;status:'COMMITTED';receipt:Summary};
export type ImportRun=Omit<ImportSummary,'receipt'>&{receipt:Receipt};
export type Pending={previewId:string;previewHash:string;key:string};
export type FileDescriptor={sha256:string;bytes:number};
const invalid=()=>new Error('Некорректный сохранённый отчёт Lighthouse или ответ сервера');
function obj(v:unknown,keys:readonly string[]){if(!v||typeof v!=='object'||Array.isArray(v))throw invalid();const o=v as Record<string,unknown>;if(Object.keys(o).length!==keys.length||keys.some(k=>!Object.prototype.hasOwnProperty.call(o,k)))throw invalid();return o}
function str(v:unknown){if(typeof v!=='string'||!v||v.length>4096)throw invalid();return v}
function uuid(v:unknown){const s=str(v);if(!/^[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}$/.test(s))throw invalid();return s}
function sha(v:unknown){const s=str(v);if(!/^[a-f0-9]{64}$/.test(s))throw invalid();return s}
function one<T extends string>(v:unknown,values:readonly T[]):T{if(typeof v!=='string'||!values.includes(v as T))throw invalid();return v as T}
function int(v:unknown,min:number,max:number){if(typeof v!=='number'||!Number.isSafeInteger(v)||v<min||v>max)throw invalid();return v}
function host(v:unknown){const s=str(v);if(s.length>239||canonicalScopeUrl('https://'+s+'/').host!==s)throw invalid();return s}
function instant(v:unknown,maxFraction=9){const s=str(v),match=/^(\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2})(?:\.(\d{1,9}))?Z$/.exec(s);if(!match||Number(s.slice(0,4))<1970||(match[2]?.length??0)>maxFraction||!Number.isFinite(Date.parse(s))||new Date(s).toISOString().slice(0,19)!==match[1])throw invalid();return s}
function nanos(s:string){const exact=instant(s),fraction=exact.match(/\.(\d+)Z$/)?.[1]??'';return BigInt(Date.parse(exact.slice(0,19)+'Z'))*1000000n+BigInt(fraction.padEnd(9,'0'))}
export function normalizedObservedAt(s:string){const observed=instant(s,6),fraction=observed.match(/\.(\d+)Z$/)?.[1]??'';return observed.slice(0,19)+'.'+fraction.padEnd(6,'0')+'Z'}
export function normalizeMetadata(v:unknown,domain:string):Metadata{const o=obj(v,['configVersionId','expectedDomain','declaredOrigin','confirmExistingOwnerReport']),expectedDomain=host(o.expectedDomain);if(expectedDomain!==domain||o.confirmExistingOwnerReport!==true)throw invalid();return {configVersionId:uuid(o.configVersionId),expectedDomain,declaredOrigin:one(o.declaredOrigin,origins),confirmExistingOwnerReport:true}}
function viewport(v:unknown):Viewport{const o=obj(v,['width','height','dprMilli']);return {width:int(o.width,1,10000),height:int(o.height,1,10000),dprMilli:int(o.dprMilli,1,10000)}}
const auditFields=['auditKind','state','reportedItemCount','retainedItemCount','omittedZeroCount','omittedUnsupportedCount','omittedLimitCount'] as const;
function item(v:unknown,reported:number):Item{const o=obj(v,['ordinal','resourceUrlSha256','totalBytes','wastedBytes']),totalBytes=int(o.totalBytes,1,1000000000),wastedBytes=int(o.wastedBytes,1,totalBytes);return {ordinal:int(o.ordinal,1,reported),resourceUrlSha256:sha(o.resourceUrlSha256),totalBytes,wastedBytes}}
function auditSummary(v:unknown,kind:AuditKind,full:boolean):AuditSummary{
 const o=obj(v,full?[...auditFields,'items']:auditFields),state=one(o.state,['MISSING','UNAVAILABLE','MEASURED'] as const);if(o.auditKind!==kind)throw invalid();
 if(state!=='MEASURED'){if(auditFields.slice(2).some(k=>o[k]!==null))throw invalid();return {auditKind:kind,state,reportedItemCount:null,retainedItemCount:null,omittedZeroCount:null,omittedUnsupportedCount:null,omittedLimitCount:null}}
 const reportedItemCount=int(o.reportedItemCount,0,500),retainedItemCount=int(o.retainedItemCount,0,100),omittedZeroCount=int(o.omittedZeroCount,0,500),omittedUnsupportedCount=int(o.omittedUnsupportedCount,0,500),omittedLimitCount=int(o.omittedLimitCount,0,500);
 if(retainedItemCount+omittedZeroCount+omittedUnsupportedCount+omittedLimitCount!==reportedItemCount||omittedLimitCount>0&&retainedItemCount!==100)throw invalid();
 return {auditKind:kind,state,reportedItemCount,retainedItemCount,omittedZeroCount,omittedUnsupportedCount,omittedLimitCount}
}
function audit(v:unknown,kind:AuditKind):Audit{const s=auditSummary(v,kind,true),raw=(v as Record<string,unknown>).items;if(!Array.isArray(raw)||raw.length!==(s.retainedItemCount??0))throw invalid();const items=raw.map(x=>item(x,(s.reportedItemCount??0)-(s.omittedLimitCount??0)));if(items.some((x,i)=>i>0&&x.ordinal<=items[i-1]!.ordinal))throw invalid();return {...s,items}}
const summaryFields=['normalizerRevision','sourceVersion','sourceTrust','workspaceId','projectId','configVersionId','catalogVersionId','expectedDomain','declaredOrigin','pageUrlSha256','observedAt','rawFileSha256','rawFileBytes','formFactor','configuredViewport','populationCoverageKnown','authorizesMetricPass','audits','normalizedSha256'] as const;
function parseSummary(v:unknown,w:string,p:string,full:boolean):Summary{
 const o=obj(v,summaryFields);if(o.normalizerRevision!==LIGHTHOUSE_REVISION||o.sourceVersion!==LIGHTHOUSE_VERSION||o.sourceTrust!=='OWNER_UPLOADED_UNVERIFIED'||uuid(o.workspaceId)!==w||uuid(o.projectId)!==p||o.catalogVersionId!=='2026-12-23-v1'||o.populationCoverageKnown!==false||o.authorizesMetricPass!==false||!Array.isArray(o.audits)||o.audits.length!==3)throw invalid();
 const audits=o.audits.map((x,i)=>auditSummary(x,auditKinds[i]!,full));
 return {normalizerRevision:LIGHTHOUSE_REVISION,sourceVersion:LIGHTHOUSE_VERSION,sourceTrust:'OWNER_UPLOADED_UNVERIFIED',workspaceId:w,projectId:p,configVersionId:uuid(o.configVersionId),catalogVersionId:'2026-12-23-v1',expectedDomain:host(o.expectedDomain),declaredOrigin:one(o.declaredOrigin,origins),pageUrlSha256:sha(o.pageUrlSha256),observedAt:instant(o.observedAt,6),rawFileSha256:sha(o.rawFileSha256),rawFileBytes:int(o.rawFileBytes,1,LIGHTHOUSE_MAX_BYTES),formFactor:one(o.formFactor,['mobile','desktop'] as const),configuredViewport:viewport(o.configuredViewport),populationCoverageKnown:false,authorizesMetricPass:false,audits,normalizedSha256:sha(o.normalizedSha256)}
}
export function parseReceipt(v:unknown,w:string,p:string):Receipt{const s=parseSummary(v,w,p,true),raw=(v as Record<string,unknown>).audits;if(!Array.isArray(raw))throw invalid();return {...s,audits:raw.map((x,i)=>audit(x,auditKinds[i]!))}}
export async function digest(data:BufferSource):Promise<string>{if(!globalThis.crypto?.subtle)throw invalid();return [...new Uint8Array(await crypto.subtle.digest('SHA-256',data))].map(x=>x.toString(16).padStart(2,'0')).join('')}
export const textSha=(s:string)=>digest(new TextEncoder().encode(s));
/** Exact V/N primitive token grammar; observed time fixed six decimal places, null distinct from zero. */
export async function normalizedSha(r:Receipt):Promise<string>{
 const encoder=new TextEncoder(),tokens:string[]=[],add=(v:string|number|boolean|null)=>{if(v===null){tokens.push('N;');return}const value=String(v);tokens.push('V'+encoder.encode(value).length+':'+value+';')};
 for(const v of [r.normalizerRevision,r.sourceVersion,r.sourceTrust,r.workspaceId,r.projectId,r.configVersionId,r.catalogVersionId,r.expectedDomain,r.declaredOrigin,r.pageUrlSha256,normalizedObservedAt(r.observedAt),r.rawFileSha256,r.rawFileBytes,r.formFactor,r.configuredViewport.width,r.configuredViewport.height,r.configuredViewport.dprMilli,r.populationCoverageKnown,r.authorizesMetricPass,r.audits.length])add(v);
 for(const a of r.audits){for(const v of [a.auditKind,a.state,a.reportedItemCount,a.retainedItemCount,a.omittedZeroCount,a.omittedUnsupportedCount,a.omittedLimitCount,a.items.length])add(v);for(const x of a.items)for(const v of [x.ordinal,x.resourceUrlSha256,x.totalBytes,x.wastedBytes])add(v)}
 return digest(encoder.encode(tokens.join('')))
}
async function verified(r:Receipt){if(await normalizedSha(r)!==r.normalizedSha256)throw invalid();return r}
function checkFile(f:Blob){if(f.size<1||f.size>LIGHTHOUSE_MAX_BYTES)throw invalid()}
function checkBytes(bytes:ArrayBuffer){const a=new Uint8Array(bytes);if(a[0]===0xef&&a[1]===0xbb&&a[2]===0xbf)throw invalid();let n=0;while(n<a.length&&(a[n]===32||a[n]===9||a[n]===10||a[n]===13))n++;if(a[n]!==123)throw invalid();try{new TextDecoder('utf-8',{fatal:true}).decode(bytes)}catch{throw invalid()}}
export async function describeFile(f:Blob):Promise<FileDescriptor>{checkFile(f);const bytes=await f.arrayBuffer();if(bytes.byteLength!==f.size)throw invalid();checkBytes(bytes);return {sha256:await digest(bytes),bytes:bytes.byteLength}}
function base64(bytes:ArrayBuffer){const a=new Uint8Array(bytes),chunks:string[]=[];for(let i=0;i<a.length;i+=8192)chunks.push(String.fromCharCode(...a.subarray(i,i+8192)));return btoa(chunks.join(''))}
const prefix=(p:string)=>'/api/v1/projects/'+uuid(p);
const previews=(p:string)=>prefix(p)+'/lighthouse-report-import-previews';
const imports=(p:string)=>prefix(p)+'/lighthouse-report-imports';
export async function parsePreview(v:unknown,w:string,p:string):Promise<Preview>{const o=obj(v,['previewId','previewHash','projectId','configVersionId','createdAt','expiresAt','receipt']),createdAt=instant(o.createdAt),expiresAt=instant(o.expiresAt),receipt=await verified(parseReceipt(o.receipt,w,p)),previewHash=sha(o.previewHash),configVersionId=uuid(o.configVersionId);if(o.projectId!==p||configVersionId!==receipt.configVersionId||previewHash!==receipt.normalizedSha256||nanos(expiresAt)-nanos(createdAt)!==900000000000n||nanos(receipt.observedAt)>nanos(createdAt))throw invalid();return {previewId:uuid(o.previewId),previewHash,projectId:p,configVersionId,createdAt,expiresAt,receipt}}
function parseImportEnvelope(v:unknown,w:string,p:string,full:boolean){const o=obj(v,['importId','previewId','previewHash','projectId','configVersionId','createdAt','status','receipt']),receipt=parseSummary(o.receipt,w,p,full),previewHash=sha(o.previewHash),configVersionId=uuid(o.configVersionId),createdAt=instant(o.createdAt);if(o.projectId!==p||o.status!=='COMMITTED'||previewHash!==receipt.normalizedSha256||configVersionId!==receipt.configVersionId||nanos(receipt.observedAt)>nanos(createdAt))throw invalid();return {importId:uuid(o.importId),previewId:uuid(o.previewId),previewHash,projectId:p,configVersionId,createdAt,status:'COMMITTED' as const,receipt}}
export async function parseImport(v:unknown,w:string,p:string,expected?:Pending,preview?:Preview):Promise<ImportRun>{const s=parseImportEnvelope(v,w,p,true),receipt=await verified(parseReceipt((v as Record<string,unknown>).receipt,w,p));if(expected&&(s.previewId!==expected.previewId||s.previewHash!==expected.previewHash)||preview&&(s.previewId!==preview.previewId||s.previewHash!==preview.previewHash||s.configVersionId!==preview.configVersionId||nanos(s.createdAt)<nanos(preview.createdAt)||JSON.stringify(receipt)!==JSON.stringify(preview.receipt)))throw invalid();return {...s,receipt}}
export async function createPreview(w:string,p:string,metadata:Metadata,domain:string,f:Blob,expected:FileDescriptor,signal:AbortSignal){const m=normalizeMetadata(metadata,domain);checkFile(f);const bytes=await f.arrayBuffer();if(bytes.byteLength!==expected.bytes||await digest(bytes)!==expected.sha256||signal.aborted)throw invalid();checkBytes(bytes);const encoded=base64(bytes);if(encoded.length>5592408)throw invalid();const preview=await parsePreview(await postJson(previews(p),{...m,fileBase64:encoded},signal,undefined,w),w,p),r=preview.receipt;if(r.configVersionId!==m.configVersionId||r.expectedDomain!==m.expectedDomain||r.declaredOrigin!==m.declaredOrigin||r.rawFileSha256!==expected.sha256||r.rawFileBytes!==expected.bytes)throw invalid();return preview}
export async function getPreview(w:string,p:string,id:string,signal:AbortSignal){const r=await parsePreview(await fetchJson(previews(p)+'/'+uuid(id),signal,w),w,p);if(r.previewId!==id)throw invalid();return r}
export async function commitImport(w:string,p:string,pending:Pending,signal:AbortSignal,preview?:Preview){return parseImport(await postJson(imports(p),{previewId:pending.previewId,previewHash:pending.previewHash,confirmOwnerUpload:true},signal,pending.key,w),w,p,pending,preview)}
export async function getImport(w:string,p:string,id:string,signal:AbortSignal){const r=await parseImport(await fetchJson(imports(p)+'/'+uuid(id),signal,w),w,p);if(r.importId!==id)throw invalid();return r}
export async function listImports(w:string,p:string,signal:AbortSignal){const o=obj(await fetchJson(imports(p),signal,w),['items','total']),total=int(o.total,0,100);if(!Array.isArray(o.items)||o.items.length!==total)throw invalid();const items=o.items.map(v=>parseImportEnvelope(v,w,p,false));if(new Set(items.map(i=>i.importId)).size!==items.length||new Set(items.map(i=>i.previewId)).size!==items.length||new Set(items.map(i=>i.configVersionId+':'+i.receipt.rawFileSha256)).size!==items.length)throw invalid();return {items,total}}
const storageKey=(w:string,p:string,actor:string)=>'adops:lighthouse-report-v1:'+encodeURIComponent(actor)+':'+uuid(w)+':'+uuid(p);
function idem(v:unknown){const s=str(v);if(!/^[A-Za-z0-9._:-]{16,128}$/.test(s))throw invalid();return s}
export function readPending(storage:Storage,w:string,p:string,actor:string):Pending|null{const raw=storage.getItem(storageKey(w,p,actor));if(!raw)return null;const o=obj(JSON.parse(raw),['previewId','previewHash','key']);return {previewId:uuid(o.previewId),previewHash:sha(o.previewHash),key:idem(o.key)}}
export function savePending(storage:Storage,w:string,p:string,actor:string,preview:Preview,requestKey:string):Pending{const old=readPending(storage,w,p,actor);if(old){if(old.previewId!==preview.previewId||old.previewHash!==preview.previewHash)throw invalid();return old}const v={previewId:uuid(preview.previewId),previewHash:sha(preview.previewHash),key:idem(requestKey)};storage.setItem(storageKey(w,p,actor),JSON.stringify(v));return v}
export function clearPending(storage:Storage,w:string,p:string,actor:string,exact:Pending){const stored=readPending(storage,w,p,actor);if(!stored||stored.previewHash!==exact.previewHash||stored.previewId!==exact.previewId||stored.key!==exact.key)throw invalid();storage.removeItem(storageKey(w,p,actor))}
export function definiteNoImport(e:unknown,p:string){return e instanceof ApiError&&e.request?.method==='POST'&&e.request.path===imports(p)&&e.problemStatusMatches&&e.status===409&&['LIGHTHOUSE_PREVIEW_STALE','LIGHTHOUSE_PREVIEW_MISMATCH','LIGHTHOUSE_PREVIEW_ALREADY_CONFIRMED','LIGHTHOUSE_FILE_ALREADY_IMPORTED'].includes(e.problemCode??'')}
