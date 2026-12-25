import {afterEach,describe,it,expect,vi} from 'vitest';
import {ApiError} from './api';
import {canonicalInstant,normalizeMetadata,parseReceipt,declarationSha,normalizedSha,parsePreview,parseImport,parseImports,createPreview,getImport,commitImport,describeFile,textSha,readPending,savePending,clearPending,definiteNoImport,validProblem,importSummaryOf,type Metadata,type Receipt,type Preview,type ImportRun,type Pending} from './ga4AiReferral';
const w='10000000-0000-0000-0000-000000000001',p='20000000-0000-0000-0000-000000000001',cv='30000000-0000-0000-0000-000000000001',pid='40000000-0000-0000-0000-000000000001',iid='50000000-0000-0000-0000-000000000001',signal=new AbortController().signal,key='fixture-same-key-123456',base='/api/v1/projects/'+p,previewPath=base+'/ga4-ai-referral-import-previews',importPath=base+'/ga4-ai-referral-imports';
const metadata:Metadata={configVersionId:cv,catalogVersionId:'2026-12-23-v1',propertyId:'9876543210987654321',declaredOrigin:'https://example.com/',propertyTimezone:'UTC',currentStartDate:'2026-01-01',currentEndDate:'2026-01-28',priorStartDate:'2025-12-04',priorEndDate:'2025-12-31',declaredExportedAt:'2026-02-01T10:20:30.123456Z',sourceSelection:'OWNER_SELECTED_ROWS',thresholding:'UNKNOWN',sampling:'YES',dataLossFromOtherRow:'NO',declaredProviderRowCount:null,confirmSingleWebHostname:true,confirmSamePropertySessionScopeAndFilters:true,confirmLandingPathWithoutQueryAndNoSensitiveData:true,confirmExistingExportNoJoinedRows:true};
const receipt:Receipt={configVersionId:cv,catalogVersionId:'2026-12-23-v1',propertyTimezone:'UTC',currentStartDate:'2026-01-01',currentEndDate:'2026-01-28',priorStartDate:'2025-12-04',priorEndDate:'2025-12-31',declaredExportedAt:'2026-02-01T10:20:30.123456Z',sourceSelection:'OWNER_SELECTED_ROWS',thresholding:'UNKNOWN',sampling:'YES',dataLossFromOtherRow:'NO',declaredProviderRowCount:null,confirmSingleWebHostname:true,confirmSamePropertySessionScopeAndFilters:true,confirmLandingPathWithoutQueryAndNoSensitiveData:true,confirmExistingExportNoJoinedRows:true,workspaceId:w,projectId:p,receiptId:pid,sourceTrust:'OWNER_UPLOADED_UNVERIFIED',normalizerRevision:'ga4-ai-referral-csv-v1',bindingRevision:'ga4-ai-referral-owner-v1',hostListRevision:'ai-hosts-exact-v1',expectedOriginSha256:'a'.repeat(64),propertyIdSha256:'b'.repeat(64),currentEndExclusiveAt:'2026-01-29T00:00:00.000000Z',parsedAt:'2026-02-01T11:00:00.000000Z',rawFileSha256:'c'.repeat(64),rawFileBytes:1000,declarationSha256:'fda910a3ada1b020af182c4c42849841823a7c9a461714bd752054fbfac04f7d',normalizedSha256:'eb88996b75602ec131c220c7ddbaf77fd7e24a8978726e850f8445dd54315c0b',returnedRows:6,knownReferralPathRows:3,knownReferralNoPathRows:1,knownNonReferralRows:1,unrecognizedSourceRows:1,coverage:'OWNER_EXPORTED_ROWS_UNKNOWN',populationCoverageKnown:false,authorizesMetricPass:false,
 rows:[{ordinal:1,date:'2026-01-01',classification:'KNOWN_REFERRAL_PATH',sourceHost:'chatgpt.com',landingKind:'PATH',landingPathSha256:'d'.repeat(64),sessionsState:'POSITIVE',reportedSessions:7},
 {ordinal:2,date:'2025-12-31',classification:'KNOWN_REFERRAL_PATH',sourceHost:'claude.ai',landingKind:'PATH',landingPathSha256:'e'.repeat(64),sessionsState:'EXPLICIT_ZERO',reportedSessions:0},
 {ordinal:3,date:'2026-01-01',classification:'KNOWN_REFERRAL_PATH',sourceHost:'claude.ai',landingKind:'PATH',landingPathSha256:'f'.repeat(64),sessionsState:'UNAVAILABLE',reportedSessions:null},
 {ordinal:4,date:'2026-01-02',classification:'KNOWN_REFERRAL_NO_PATH',sourceHost:'perplexity.ai',landingKind:'NOT_SET',landingPathSha256:null,sessionsState:'NOT_RETAINED',reportedSessions:null},
 {ordinal:5,date:'2026-01-03',classification:'KNOWN_NON_REFERRAL',sourceHost:'gemini.google.com',landingKind:null,landingPathSha256:null,sessionsState:'NOT_RETAINED',reportedSessions:null},
 {ordinal:6,date:'2026-01-04',classification:'UNRECOGNIZED_SOURCE',sourceHost:null,landingKind:null,landingPathSha256:null,sessionsState:'NOT_RETAINED',reportedSessions:null}]};
const preview:Preview={previewId:pid,previewHash:'1'.repeat(64),projectId:p,configVersionId:cv,catalogVersionId:'2026-12-23-v1',createdAt:'2026-02-01T11:00:00.123456Z',expiresAt:'2026-02-01T11:15:00.123456Z',receipt};
const pending:Pending={previewId:pid,previewHash:preview.previewHash,key};
const committed:ImportRun={importId:iid,previewId:pid,previewHash:preview.previewHash,projectId:p,configVersionId:cv,catalogVersionId:'2026-12-23-v1',createdAt:'2026-02-01T11:05:00.000000Z',status:'COMMITTED',receipt};
const summary=importSummaryOf(committed);
const storage=():Storage=>{const values=new Map<string,string>();return {get length(){return values.size},getItem:k=>values.get(k)??null,setItem:(k,v)=>{values.set(k,v)},removeItem:k=>{values.delete(k)},key:i=>[...values.keys()][i]??null,clear:()=>values.clear()}};
const json=(v:unknown,status=200,headers:Record<string,string>={'Cache-Control':'no-store'})=>Response.json(v,{status,headers});
const csrf={headerName:'X-CSRF-TOKEN',parameterName:'_csrf',token:'fixture'};
const csvHeader='date,sessionSource,sessionMedium,landingPage,sessions';
const conflict={type:'about:blank',status:409,title:'Conflict',detail:'GA4 AI referral import conflict',code:'GA4_AI_REFERRAL_PREVIEW_STALE',row:null};
async function rehash(r:Receipt):Promise<Receipt>{const d={...r,declarationSha256:await declarationSha(r)};return {...d,normalizedSha256:await normalizedSha(d)}}
afterEach(()=>vi.unstubAllGlobals());
describe('S3m GA4 AI-referral owner existing normalized upload',()=>{
 it('owner declaration exact dates, timezone, origin, counts and flags',()=>{
  const now=new Date('2026-02-02T00:00:00Z');expect(normalizeMetadata(metadata,'https://example.com/',now)).toEqual(metadata);
  for(const x of [{...metadata,propertyId:'01'},{...metadata,propertyId:'G-123456'},{...metadata,propertyId:123},{...metadata,declaredOrigin:'https://example.com/private'},{...metadata,propertyTimezone:'+03:00'},{...metadata,currentStartDate:'2026-01-02'},{...metadata,priorEndDate:'2025-12-30'},{...metadata,declaredExportedAt:'2026-01-30T23:59:59Z'},{...metadata,declaredExportedAt:'2026-02-01T10:20:30.1234560Z'},{...metadata,declaredExportedAt:'2026-02-03T00:00:00Z'},{...metadata,declaredProviderRowCount:-1},{...metadata,confirmSingleWebHostname:false},{...metadata,confirmSamePropertySessionScopeAndFilters:false},{...metadata,confirmLandingPathWithoutQueryAndNoSensitiveData:false},{...metadata,confirmExistingExportNoJoinedRows:false},{...metadata,fileBase64:'fake'}])expect(()=>normalizeMetadata(x,'https://example.com/',now)).toThrow();
 });
 it('independent fixed signed-big-endian digest vectors, including null and zero',async()=>{
  const r=parseReceipt(receipt,w,p);expect(await declarationSha(r)).toBe(receipt.declarationSha256);expect(await normalizedSha(r)).toBe(receipt.normalizedSha256);expect(await parsePreview(preview,w,p)).toEqual(preview);expect(await parseImport(committed,w,p,pending,preview)).toEqual(committed);
  const x:Receipt={...receipt,rows:receipt.rows.map(r=>r.ordinal===2?{...r,sessionsState:'UNAVAILABLE',reportedSessions:null}:r)};expect(await normalizedSha(x)).not.toBe(receipt.normalizedSha256);
  expect(canonicalInstant('2026-02-01T10:20:30.1Z')).toBe('2026-02-01T10:20:30.100000Z');
  for(const t of ['2026-02-30T00:00:00Z','1969-12-31T23:59:59Z','2026-02-01T10:20:30.1234560Z','2026-02-01T10:20:30+01:00'])expect(()=>canonicalInstant(t)).toThrow();
 });
 it('rejects unknown fields, wrong scope, counts, contradiction and forged rows independently of hash',()=>{
  const change=(n:number,patch:Record<string,unknown>)=>({...receipt,rows:receipt.rows.map(r=>r.ordinal===n?{...r,...patch}:r)});
  for(const x of [{...receipt,propertyId:'987654321'}, {...receipt,workspaceId:p}, {...receipt,projectId:w},{...receipt,authorizesMetricPass:true},{...receipt,coverage:'COMPLETE'},{...receipt,knownReferralPathRows:4},{...receipt,returnedRows:5},{...receipt,sourceSelection:'OWNER_EXPORTED_ALL_AVAILABLE_ROWS',declaredProviderRowCount:7},{...receipt,declaredProviderRowCount:5},{...receipt,declaredExportedAt:'2026-02-02T00:00:00Z'},{...receipt,currentEndExclusiveAt:'2026-01-29T00:00:01.000000Z'},{...receipt,parsedAt:'2026-02-01T11:00:00.0000000Z'},change(1,{sourceHost:'chatgpt.com.evil.example'}),change(1,{reportedSessions:0}),change(1,{reportedSessions:9007199254740992}),change(2,{reportedSessions:null}),change(3,{reportedSessions:0}),change(4,{landingPathSha256:'d'.repeat(64)}),change(5,{sourceHost:null}),change(5,{landingKind:'PATH'}),change(6,{sourceHost:'claude.ai'}),change(6,{reportedSessions:0}),change(1,{ordinal:2}),change(1,{date:'2026-02-01'}),change(3,{sourceHost:'chatgpt.com',landingPathSha256:'d'.repeat(64)})])expect(()=>parseReceipt(x,w,p)).toThrow();
  expect(parseReceipt({...receipt,sourceSelection:'OWNER_EXPORTED_ALL_AVAILABLE_ROWS',declaredProviderRowCount:6},w,p).returnedRows).toBe(6);
 });
 it('fails closed on both digests, Web Crypto, invalid preview scope and microsecond TTL',async()=>{
  for(const x of [{...preview,previewId:iid},{...preview,configVersionId:w},{...preview,catalogVersionId:'unknown'},{...preview,createdAt:'2026-02-01T10:59:59Z',expiresAt:'2026-02-01T11:14:59Z'},{...preview,expiresAt:'2026-02-01T11:15:00.123457Z'},{...preview,receipt:{...receipt,declarationSha256:'0'.repeat(64)}},{...preview,receipt:{...receipt,normalizedSha256:'0'.repeat(64)}},{...preview,receipt:{...receipt,rows:receipt.rows.map(r=>r.ordinal===1?{...r,reportedSessions:8}:r)}}])await expect(parsePreview(x,w,p)).rejects.toThrow();
  vi.stubGlobal('crypto',{});await expect(parsePreview(preview,w,p)).rejects.toThrow();
 });
 it('committed proof binds exact preview and time, no new key replay',async()=>{
  for(const x of [{...committed,importId:pid},{...committed,previewHash:'0'.repeat(64)},{...committed,createdAt:preview.expiresAt},{...committed,createdAt:'2026-02-01T11:00:00.123455Z'},{...committed,createdAt:'2026-02-01T11:05:00.0000000Z'},{...committed,receipt:{...receipt,receiptId:iid}}])await expect(parseImport(x,w,p,pending,preview)).rejects.toThrow();
  const s=storage();expect(savePending(s,w,p,'owner',preview,key)).toEqual(pending);
  expect(Object.keys(JSON.parse(s.getItem(s.key(0)!)!)).sort()).toEqual(['key','previewHash','previewId']);
  expect(readPending(s,w,p,'other')).toBeNull();expect(readPending(s,w,p,'owner')).toEqual(pending);expect(()=>savePending(s,w,p,'owner',{...preview,previewHash:'0'.repeat(64)},key)).toThrow();
  expect(()=>clearPending(s,w,p,'owner',{...pending,key:'another-fixture-key'})).toThrow();clearPending(s,w,p,'owner',pending);expect(s.length).toBe(0);
 });
 it('history summaries have no rows and verify declaration, ordering and uniqueness',async()=>{
  expect(await parseImports({items:[summary],total:1},w,p)).toEqual({items:[summary],total:1});
  await expect(parseImports({items:[committed],total:1},w,p)).rejects.toThrow();
  await expect(parseImports({items:[summary,summary],total:2},w,p)).rejects.toThrow();
  await expect(parseImports({items:[{...summary,receipt:{...summary.receipt,propertyIdSha256:'0'.repeat(64)}}],total:1},w,p)).rejects.toThrow();
  const details=await rehash({...receipt,rows:receipt.rows.map(r=>r.ordinal===1?{...r,reportedSessions:8}:r)});
  vi.stubGlobal('fetch',vi.fn(async()=>json({...committed,receipt:details})));
  await expect(getImport(w,p,summary,signal)).rejects.toThrow();
  vi.stubGlobal('fetch',vi.fn(async()=>json(committed)));expect(await getImport(w,p,summary,signal)).toEqual(committed);
 });
 it('header-only/BOM valid, oversize/quoted/localized headers and malformed UTF-8 blocked',async()=>{
  for(const f of [new Blob([csvHeader]),new Blob(['\ufeff'+csvHeader+'\r\n'])])expect((await describeFile(f)).bytes).toBe(f.size);
  for(const f of [new Blob([]),new Blob(['x'.repeat(1048577)]),new Blob(['"date",sessionSource,sessionMedium,landingPage,sessions\n']),new Blob(['wrong\n']),new Blob([new Uint8Array([0xff,0xfe])])])await expect(describeFile(f)).rejects.toThrow();
 });
 it('preview transfers only declared request, actual file binding, no-store required',async()=>{
  const f=new Blob([csvHeader+'\n20260101,chatgpt.com,referral,/synthetic-a,7\n20251231,claude.ai,referral,/synthetic-b,0\n20260101,claude.ai,referral,/synthetic-c,~\n20260102,perplexity.ai,referral,(not set),8\n20260103,gemini.google.com,other,/synthetic-unused,1\n20260104,synthetic-source,referral,/synthetic-unknown,2\n']);
  const descriptor=await describeFile(f),pathHashes=await Promise.all(['/synthetic-a','/synthetic-b','/synthetic-c'].map(textSha)),r=await rehash({...receipt,rows:receipt.rows.map((row,i)=>i<3?{...row,landingPathSha256:pathHashes[i]!}:row),rawFileBytes:descriptor.bytes,rawFileSha256:descriptor.sha256,expectedOriginSha256:await textSha(metadata.declaredOrigin),propertyIdSha256:await textSha(metadata.propertyId)});
  const expected={...preview,receipt:r};const fetcher=vi.fn(async(url:string,init?:RequestInit)=>{if(url==='/api/v1/csrf')return json(csrf);expect(url).toBe(previewPath);expect(init?.cache).toBe('no-store');const sent=JSON.parse(String(init?.body));expect(Object.keys(sent).sort()).toEqual([...Object.keys(metadata),'fileBase64'].sort());expect(sent.propertyId).toBe(metadata.propertyId);expect(new Headers(init?.headers).get('X-Workspace-Id')).toBe(w);return json(expected,201)});
  vi.stubGlobal('fetch',fetcher);expect(await createPreview(w,p,metadata,metadata.declaredOrigin,f,descriptor,signal)).toEqual(expected);
  vi.stubGlobal('fetch',vi.fn(async(url:string)=>url==='/api/v1/csrf'?json(csrf):json(expected,201,{})));
  await expect(createPreview(w,p,metadata,metadata.declaredOrigin,f,descriptor,signal)).rejects.toThrow();
  vi.stubGlobal('fetch',vi.fn(async(url:string)=>url==='/api/v1/csrf'?json(csrf):json(preview,201)));
  await expect(createPreview(w,p,metadata,metadata.declaredOrigin,f,descriptor,signal)).rejects.toThrow();
 });
 it('exact confirmation key/body, typed conflict only clears definite rejection',async()=>{
  const fetcher=vi.fn(async(url:string,init?:RequestInit)=>{if(url==='/api/v1/csrf')return json(csrf);expect(url).toBe(importPath);expect(JSON.parse(String(init?.body))).toEqual({previewId:pid,previewHash:preview.previewHash,confirmOwnerUpload:true});expect(new Headers(init?.headers).get('Idempotency-Key')).toBe(key);return json(committed,201)});
  vi.stubGlobal('fetch',fetcher);expect(await commitImport(w,p,pending,signal,preview)).toEqual(committed);
  expect(validProblem(conflict,409)).toBe(true);expect(validProblem({...conflict,row:1},409)).toBe(false);expect(validProblem({...conflict,extra:'raw'},409)).toBe(false);
  const invalidPath={type:'about:blank',status:400,title:'Bad Request',detail:'GA4 AI referral request rejected',code:'GA4_AI_REFERRAL_INVALID_PATH',row:1};expect(validProblem(invalidPath,400)).toBe(true);expect(validProblem({...invalidPath,row:null},400)).toBe(false);expect(validProblem({...invalidPath,row:1001},400)).toBe(false);expect(validProblem({...invalidPath,code:'GA4_AI_REFERRAL_INVALID_HEADER',row:0},400)).toBe(true);expect(validProblem({...invalidPath,code:'GA4_AI_REFERRAL_INVALID_HEADER',row:1},400)).toBe(false);
  for(const [problem,headers,definite] of [[conflict,{'Content-Type':'application/problem+json','Cache-Control':'no-store'},true],[{...conflict,extra:'raw'},{'Content-Type':'application/problem+json','Cache-Control':'no-store'},false],[conflict,{'Content-Type':'application/problem+json'},false],[{...conflict,code:'IDEMPOTENCY_CONFLICT'},{'Content-Type':'application/problem+json','Cache-Control':'no-store'},false]] as const){
   vi.stubGlobal('fetch',vi.fn(async(url:string)=>url==='/api/v1/csrf'?json(csrf):new Response(JSON.stringify(problem),{status:409,headers:{...headers}})));
   let error:unknown;try{await commitImport(w,p,pending,signal)}catch(e){error=e}expect(error).toBeInstanceOf(ApiError);expect(definiteNoImport(error,p)).toBe(definite)
  }
 });
});
