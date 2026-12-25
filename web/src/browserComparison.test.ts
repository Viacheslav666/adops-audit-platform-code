import {afterEach,describe,it,expect,vi} from 'vitest';
import {ApiError} from './api';
import {MAX_FILE,CATALOG,REVISION,BINDING,parseReceipt,verifiedReceipt,bindingSha,declarationSha,normalizedSha,hashTokens,textSha,describeFile,createPreview,parsePreview,parseImport,parseImports,importSummaryOf,getImport,getPreview,commitImport,readPending,savePending,clearPending,definiteNoImport,validProblem,projectOrigin,type Receipt,type Profile,type Group,type Preview,type ImportRun,type Consent} from './browserComparison';
const w='10000000-0000-0000-0000-000000000001',p='20000000-0000-0000-0000-000000000001',cv='30000000-0000-0000-0000-000000000001',pid='40000000-0000-0000-0000-000000000001',iid='50000000-0000-0000-0000-000000000001',h='a'.repeat(64),b='b'.repeat(64),start='2026-12-23T12:00:00.000000Z',end='2026-12-23T12:10:00.000000Z',created='2026-12-23T13:00:00.000000Z',expires='2026-12-23T13:15:00.000000Z',committed='2026-12-23T13:01:00.000000Z',empty='e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855';
const consent:Consent={confirmExistingOwnerReport:true,confirmPublicNonSensitiveTargetsAndNoCredentials:true,confirmNoLiveCollectionRequested:true,confirmDeclaredCaptureConditionsAccurateAndUnknownExplicit:true};
const emptyProfile:Profile={profileOrdinal:4,profile:'DESKTOP_JS_OFF',state:'CAPTURED',capturedAt:end,finalMatchesTarget:true,httpStatus:200,userAgentSha256:h,documentClientWidthCssPx:null,documentScrollWidthCssPx:null,title:{state:'NOT_MEASURED',codePointCount:null,sha256:null},mainText:{state:'MEASURED_EMPTY',codePointCount:0,sha256:empty},h1Count:0,canonical:{state:'ABSENT',hrefSha256:null}};
const desktop:Profile={...emptyProfile,profileOrdinal:1,profile:'DESKTOP_JS_ON',capturedAt:start,title:{state:'MEASURED_NONEMPTY',codePointCount:1,sha256:h},mainText:{state:'MEASURED_NONEMPTY',codePointCount:2,sha256:b},h1Count:1,canonical:{state:'SINGLE',hrefSha256:h}};
const mobile:Profile={...desktop,profileOrdinal:2,profile:'MOBILE_360_JS_ON',capturedAt:end,userAgentSha256:b,documentClientWidthCssPx:360,documentScrollWidthCssPx:362};
const failed:Profile={profileOrdinal:3,profile:'MOBILE_390_JS_ON',state:'TIMEOUT',capturedAt:end,finalMatchesTarget:null,httpStatus:null,userAgentSha256:null,documentClientWidthCssPx:null,documentScrollWidthCssPx:null,title:null,mainText:null,h1Count:null,canonical:null};
const group:Group={groupOrdinal:1,pageUrlSha256:h,mainSelectorSha256:b,pairDesktopMobile360Eligible:true,pairDesktopMobile390Eligible:false,pairDesktopJsToggleEligible:true,profiles:[desktop,mobile,failed,emptyProfile]};
async function receipt():Promise<Receipt>{const r:Receipt={workspaceId:w,projectId:p,configVersionId:cv,catalogVersionId:CATALOG,receiptId:pid,sourceTrust:'OWNER_UPLOADED_UNVERIFIED',normalizerRevision:REVISION,bindingRevision:BINDING,expectedOriginSha256:h,bindingSha256:h,rawFileSha256:h,rawFileBytes:10,declarationSha256:h,normalizedSha256:h,parsedAt:created,...consent,capturedStartAt:start,capturedEndAt:end,browserFamily:'CHROMIUM',browserVersion:'130.1',runSha256:h,releaseSha256:b,locale:'ru-RU',region:'RU',contextSha256:h,groupsReturned:1,capturedProfiles:3,notCapturedProfiles:0,failedProfiles:1,navigationErrorProfiles:0,timeoutProfiles:1,blockedProfiles:0,redirectedProfiles:0,pairDesktopMobile360Eligible:1,pairDesktopMobile390Eligible:0,pairDesktopJsToggleEligible:1,mobileWidthMeasuredProfiles:1,titleMeasuredProfiles:2,mainTextMeasuredProfiles:3,h1MeasuredProfiles:3,canonicalMeasuredProfiles:3,populationCoverageKnown:false,authorizesMetricPass:false,historicalReleaseVerified:false,captureProvenanceVerified:false,groups:[group]};return reseal(r)}
async function reseal(r:Receipt):Promise<Receipt>{r.bindingSha256=await bindingSha(r);r.declarationSha256=await declarationSha(r);r.normalizedSha256=await normalizedSha(r);return r}
const preview=(r:Receipt):Preview=>({previewId:pid,previewHash:h,projectId:p,configVersionId:cv,catalogVersionId:CATALOG,createdAt:created,expiresAt:expires,receipt:r});
const run=(r:Receipt):ImportRun=>({importId:iid,previewId:pid,previewHash:h,projectId:p,configVersionId:cv,catalogVersionId:CATALOG,createdAt:committed,status:'COMMITTED',receipt:r});
const signal=new AbortController().signal;
const json=(data:unknown,status=200,ct='application/json')=>new Response(JSON.stringify(data),{status,headers:{'content-type':ct,'cache-control':'no-store'}});
const csrf={token:'fixture',headerName:'X-CSRF-TOKEN',parameterName:'_csrf'};
const problem={type:'about:blank',title:'Conflict',status:409,detail:'Browser comparison import conflict',code:'BROWSER_COMPARISON_PREVIEW_STALE',groupOrdinal:null,profileOrdinal:null};
function storage(){const m=new Map<string,string>();return {m,storage:{getItem:(k:string)=>m.get(k)??null,setItem:(k:string,v:string)=>m.set(k,v),removeItem:(k:string)=>m.delete(k)} as Storage}}
afterEach(()=>vi.unstubAllGlobals());
describe('V041 strict browser comparison owner report contract',()=>{
 it('exact token vectors, typed receipt, valid measured empty, failed state and declared pair',async()=>{
  expect(await hashTokens([null,'','é',true,0,'2026-12-23T00:00:00.000000Z'])).toBe('52cb449f111a3b12bdc8f18ba8d2752435bd446141af469b5d65edf75eb19ebb');
  const r=await receipt();expect(r.bindingSha256).toBe('fe5edc3ac8e00d4775f3b2c213e5ff23bb74bf796cf21978c3595b091c86d0fa');expect(await verifiedReceipt(parseReceipt(r,w,p))).toEqual(r);expect(await parsePreview(preview(r),w,p)).toEqual(preview(r));
  expect(parseReceipt(r,w,p).groups[0]!.profiles[3]!.mainText?.state).toBe('MEASURED_EMPTY');expect(parseReceipt(r,w,p).groups[0]!.profiles[2]!.title).toBeNull();
 });
 it('rejects forged fields, counts, flags, region, timestamps, profile/null states even with recomputed hashes',async()=>{
  const r=await receipt();
  for(const candidate of [{...r,groupsReturned:2},{...r,authorizesMetricPass:true},{...r,region:'ZZ'},{...r,capturedStartAt:'2026-12-23T12:00:00.000001Z'},{...r,capturedStartAt:'2026-12-23T12:00:00Z'},{...r,releaseSha256:null},{...r,groups:[{...group,pairDesktopJsToggleEligible:false}]},{...r,groups:[{...group,profiles:[mobile,desktop,failed,emptyProfile]}]},{...r,groups:[{...group,profiles:[desktop,{...mobile,documentScrollWidthCssPx:359},failed,emptyProfile]}]},{...r,groups:[{...group,profiles:[desktop,mobile,{...failed,mainText:emptyProfile.mainText},emptyProfile]}]},{...r,groups:[{...group,profiles:[desktop,mobile,failed,{...emptyProfile,mainText:{state:'MEASURED_NONEMPTY',codePointCount:1,sha256:empty}}]}]},{...r,groups:[{...group,profiles:[desktop,mobile,failed,{...emptyProfile,mainText:null}]}]},{...r,groups:[{...group,rawUrl:'https://example.com/',profiles:group.profiles}]}])expect(()=>parseReceipt(candidate,w,p)).toThrow();
  const emptyRaw=await reseal({...r,rawFileSha256:empty});expect(()=>parseReceipt(emptyRaw,w,p)).toThrow();await expect(parseImports({items:[importSummaryOf(run(emptyRaw))],total:1},w,p)).rejects.toThrow();
  const emptyPage=await reseal({...r,groups:[{...group,pageUrlSha256:empty}]});expect(()=>parseReceipt(emptyPage,w,p)).toThrow();
  const tampered={...r,rawFileBytes:r.rawFileBytes+1};await expect(verifiedReceipt(parseReceipt(tampered,w,p))).rejects.toThrow();
  const unknown=await reseal({...r,region:null,pairDesktopMobile360Eligible:0,pairDesktopJsToggleEligible:0,groups:[{...group,pairDesktopMobile360Eligible:false,pairDesktopJsToggleEligible:false}]});expect(await verifiedReceipt(parseReceipt(unknown,w,p))).toEqual(unknown);
 });
 it('declared capture end independently bounded by preview/commit created time, not earlier parse time',async()=>{
  const parsedAt='2026-12-23T12:05:00.000000Z',r=await reseal({...await receipt(),parsedAt});
  expect(await parsePreview(preview(r),w,p)).toEqual(preview(r));expect(await parseImport(run(r),w,p)).toEqual(run(r));expect(await parseImports({items:[importSummaryOf(run(r))],total:1},w,p)).toEqual({items:[importSummaryOf(run(r))],total:1});
  const equalBoundary={...preview(r),createdAt:end,expiresAt:'2026-12-23T12:25:00.000000Z'};expect(await parsePreview(equalBoundary,w,p)).toEqual(equalBoundary);
  await expect(parsePreview({...preview(r),createdAt:parsedAt,expiresAt:'2026-12-23T12:20:00.000000Z'},w,p)).rejects.toThrow();
  await expect(parseImport({...run(r),createdAt:parsedAt},w,p)).rejects.toThrow();
  await expect(parseImports({items:[{...importSummaryOf(run(r)),createdAt:parsedAt}],total:1},w,p)).rejects.toThrow();
 });
 it('preflight bounded exact bytes, strict UTF8/BOM, rejects malformed scope',async()=>{
  expect(projectOrigin('HTTPS://Example.com:443/admin')).toBe('https://example.com');expect(projectOrigin('https://example.com/AbC/a+b=1')).toBe('https://example.com');
  for(const x of ['http://example.com/','https://127.0.0.1/','https://example.com/?q=1','https://user:pass@example.com/','https://example.com:8443/','https://example.com/a%2Fb','https://example.com/a/../b','https://example.com/a/./b','https://example.com/a//b','https://example.com/a;b','https://example.com/a\\\\b','https://example.private/','https://example.com/'+ 'x'.repeat(2049)])expect(()=>projectOrigin(x)).toThrow();
  const f=new Blob(['{"a":1,"a":2}']);expect(await describeFile(f)).toEqual({sha256:await textSha('{"a":1,"a":2}'),bytes:f.size});
  for(const bytes of [new Uint8Array([0xef,0xbb,0xbf,0x7b,0x7d]),new Uint8Array([0xc3,0x28]),new Uint8Array(0)])await expect(describeFile(new Blob([bytes]))).rejects.toThrow();
  const oversized={size:MAX_FILE+1,arrayBuffer:()=>{throw Error('must not read')}} as Blob;await expect(describeFile(oversized)).rejects.toThrow();expect((await describeFile(new Blob([new Uint8Array(MAX_FILE).fill(32)]))).bytes).toBe(MAX_FILE);
 });
 it('exact original bytes submitted only with consent and response pinned by original SHA/size/config/origin',async()=>{
  const f=new Blob(['{"a":1,"a":2}']),d=await describeFile(f),r=await reseal({...await receipt(),expectedOriginSha256:await textSha('https://example.com'),rawFileSha256:d.sha256,rawFileBytes:d.bytes}),calls:unknown[]=[];
  vi.stubGlobal('fetch',async(path:string,opts:RequestInit)=>{if(path==='/api/v1/csrf')return json(csrf);calls.push(JSON.parse(opts.body as string));return json(preview(r),201)});
  await expect(createPreview(w,p,cv,'https://example.com',f,d,{...consent,confirmNoLiveCollectionRequested:false} as unknown as Consent,signal)).rejects.toThrow();expect(calls).toEqual([]);
  expect(await createPreview(w,p,cv,'https://example.com',f,d,consent,signal)).toEqual(preview(r));expect(calls).toEqual([{configVersionId:cv,catalogVersionId:CATALOG,fileBase64:btoa('{"a":1,"a":2}'),...consent}]);
  await expect(createPreview(w,p,cv,'https://example.com',f,{sha256:b,bytes:d.bytes},consent,signal)).rejects.toThrow();
 });
 it('history summary groups absent, exact selected receipt; frozen preview/key replay including expired scope',async()=>{
  const r=await receipt(),v=run(r),summary=importSummaryOf(v);expect(await parseImports({items:[summary],total:1},w,p)).toEqual({items:[summary],total:1});await expect(parseImports({items:[v],total:1},w,p)).rejects.toThrow();
  await expect(parseImports({items:[summary,{...summary,importId:'50000000-0000-0000-0000-000000000002',previewId:'40000000-0000-0000-0000-000000000002',receipt:{...summary.receipt,receiptId:'40000000-0000-0000-0000-000000000002'}}],total:2},w,p)).rejects.toThrow();
  const st=storage(),saved=savePending(st.storage,w,p,'owner',preview(r),'fixture-replay-key-123');expect(readPending(st.storage,w,p,'owner')).toEqual(saved);expect(readPending(st.storage,w,p,'viewer')).toBeNull();expect(JSON.parse([...st.m.values()][0]!)).toEqual(saved);
  const mutations:unknown[]=[];vi.stubGlobal('fetch',async(path:string,opts:RequestInit)=>{if(path==='/api/v1/csrf')return json(csrf);if(path.endsWith('/browser-comparison-import-previews/'+pid))return json(preview(r));if(path.endsWith('/browser-comparison-imports/'+iid))return json(v);mutations.push([JSON.parse(opts.body as string),(opts.headers as Headers).get('idempotency-key')]);return json(v,201)});
  const frozen=await getPreview(w,p,pid,signal);expect(await commitImport(w,p,saved,signal,frozen)).toEqual(v);expect(mutations).toEqual([[{previewId:pid,previewHash:h,confirmExistingReport:true},saved.key]]);expect(await getImport(w,p,summary,signal)).toEqual(v);await expect(getImport(w,p,{...summary,previewHash:b},signal)).rejects.toThrow();clearPending(st.storage,w,p,'owner',saved);expect(readPending(st.storage,w,p,'owner')).toBeNull();
  await expect(parseImport({...v,createdAt:expires},w,p,saved,frozen)).rejects.toThrow();
 });
 it('definitive conflict only validated redacted problem with exact route/status',()=>{
  expect(validProblem(problem,409)).toBe(true);expect(validProblem({...problem,groupOrdinal:1},409)).toBe(false);expect(validProblem({...problem,detail:'raw URL xyz'},409)).toBe(false);expect(validProblem({...problem,status:500},409)).toBe(false);expect(validProblem({type:'about:blank',title:'Bad Request',status:400,detail:'Browser comparison request rejected',code:'BROWSER_COMPARISON_INVALID_MEASUREMENT',groupOrdinal:50,profileOrdinal:4},400)).toBe(true);
  const path='/api/v1/projects/'+p+'/browser-comparison-imports';expect(definiteNoImport(new ApiError(409,problem.code,{method:'POST',path},true),p)).toBe(true);for(const error of [new ApiError(409,problem.code,{method:'GET',path},true),new ApiError(409,problem.code,{method:'POST',path:path+'/suffix'},true),new ApiError(409,problem.code,{method:'POST',path},false),new ApiError(500,problem.code,{method:'POST',path},true)])expect(definiteNoImport(error,p)).toBe(false);
 });
});
