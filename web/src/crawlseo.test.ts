import {afterEach,describe,expect,it,vi} from 'vitest';
import {cancelImport,createImport,definiteNoImport,getConnection,getImport,listImports,localPreview,matchesPending,parseConnection,parseImport,parseReceipt,readPending,savePending,validCrawlId,type Connection,type ImportRun,type Receipt,type Issue} from './crawlseo';
import {initialConfig,type Project} from './s1';
const w='10000000-0000-0000-0000-000000000001',p='20000000-0000-0000-0000-000000000001',c='30000000-0000-0000-0000-000000000001',cv='40000000-0000-0000-0000-000000000001',i='50000000-0000-0000-0000-000000000001',revision='d'.repeat(64);
const project:Project={id:p,workspaceId:w,name:'Synthetic',createdAt:'2026-12-23T12:00:00Z',configVersionId:cv,configVersion:1,config:{...initialConfig,siteUrl:'https://example.com/'}};
const connection:Connection={available:true,connectorId:c,sourceVersion:'v0.4.0',siteId:'site_123',expectedDomain:'example.com',configVersionId:cv,bindingRevision:revision,blockers:[]};
const disabled:Connection={available:false,connectorId:null,sourceVersion:'v0.4.0',siteId:null,expectedDomain:null,configVersionId:cv,bindingRevision:null,blockers:['CRAWLSEO_DISABLED']};
const issue:Issue={severity:'CRITICAL',type:'BROKEN_LINK',urlSha256:'a'.repeat(64),sameDomain:true};
const receipt:Receipt={fetchedAt:'2026-12-23T12:20:02Z',crawlStartedAt:'2026-12-22T11:00:00Z',crawlFinishedAt:'2026-12-22T11:30:00Z',pagesFound:42,providerIssuesFound:7,healthScore:88,visibleTotal:2,bySeverity:{CRITICAL:1,WARNING:1,INFO:0},noindexPages:5,noindexWarning:{noindexPages:4,fetchedPages:5},requestedLimit:500,coverage:'COMPLETE_VISIBLE_ISSUE_LIST',issues:[issue,{severity:'WARNING',type:'MISSING_H1',urlSha256:'b'.repeat(64),sameDomain:false}],rawResponseSha256:'c'.repeat(64),rawResponseBytes:2048,normalizerRevision:'crawlseo-issues-v1'};
const queued:ImportRun={importId:i,projectId:p,connectorId:c,configVersionId:cv,siteId:'site_123',expectedDomain:'example.com',bindingRevision:revision,crawlId:'crawl_456',sourceVersion:'v0.4.0',status:'QUEUED',createdAt:'2026-12-23T12:20:00Z',startedAt:null,finishedAt:null,reason:null,authorizesMetricPass:false,result:null};
const finished:ImportRun={...queued,status:'COMPLETED',startedAt:'2026-12-23T12:20:01Z',finishedAt:'2026-12-23T12:20:03Z',result:receipt};
const json=(data:unknown,status=200)=>new Response(JSON.stringify(data),{status,headers:{'content-type':'application/json'}});
const csrf={headerName:'X-CSRF-TOKEN',parameterName:'_csrf',token:'test'};
const signal=new AbortController().signal;
function storage():Storage{const values=new Map<string,string>();return {get length(){return values.size},clear:()=>values.clear(),getItem:k=>values.get(k)??null,key:i=>[...values.keys()][i]??null,removeItem:k=>values.delete(k),setItem:(k,v)=>values.set(k,v)}}
afterEach(()=>vi.unstubAllGlobals());
describe('S3a safe existing CrawlSEO import',()=>{
 it('masks server connection, defaults disabled and local preview sends no network request',()=>{
  const f=vi.fn();vi.stubGlobal('fetch',f);
  expect(parseConnection(disabled)).toEqual(disabled);expect(parseConnection(connection)).toEqual(connection);
  expect(()=>parseConnection({...connection,credentialRef:'secret'})).toThrow();expect(()=>parseConnection({...connection,origin:'https://provider.invalid'})).toThrow();expect(()=>parseConnection({...connection,siteId:null})).toThrow();expect(()=>parseConnection({...connection,bindingRevision:null})).toThrow();
  expect(()=>localPreview(disabled,project,'crawl_456')).toThrow();expect(()=>localPreview(connection,project,'LaTeSt')).toThrow();expect(()=>localPreview({...connection,configVersionId:p},project,'crawl_456')).toThrow();expect(()=>localPreview(connection,{...project,config:{...project.config,siteUrl:'https://example.org/'}},'crawl_456')).toThrow();
  expect(localPreview(connection,project,'crawl_456')).toEqual({connectorId:c,configVersionId:cv,siteId:'site_123',expectedDomain:'example.com',bindingRevision:revision,crawlId:'crawl_456',sourceVersion:'v0.4.0'});
  for(const id of ['latest','LATEST','crawl/id','https://example.com','x y','a'.repeat(129),''])expect(validCrawlId(id)).toBe(false);expect(validCrawlId('a'.repeat(128))).toBe(true);
  expect(f).not.toHaveBeenCalled()
 });
 it('keeps normalized rows as occurrences; validates exact coverage rather than assuming zero issues is a pass',()=>{
  expect(parseReceipt(receipt)).toEqual(receipt);
  const duplicate={...receipt,bySeverity:{CRITICAL:2,WARNING:0,INFO:0},issues:[issue,issue]};expect(parseReceipt(duplicate).issues).toHaveLength(2);
  const limited={...receipt,visibleTotal:501,bySeverity:{CRITICAL:501,WARNING:0,INFO:0},issues:Array.from({length:500},()=>issue),coverage:'PARTIAL_LIMIT'};expect(parseReceipt(limited).coverage).toBe('PARTIAL_LIMIT');expect(()=>parseReceipt({...limited,coverage:'COMPLETE_VISIBLE_ISSUE_LIST'})).toThrow();
  const inconsistent={...receipt,issues:[issue],coverage:'PARTIAL_INCONSISTENT_COUNTS'};expect(parseReceipt(inconsistent).coverage).toBe('PARTIAL_INCONSISTENT_COUNTS');
  expect(parseReceipt({...receipt,visibleTotal:0,bySeverity:{CRITICAL:0,WARNING:0,INFO:0},issues:[],healthScore:null,noindexWarning:null}).visibleTotal).toBe(0);
  expect(()=>parseReceipt({...receipt,bySeverity:{CRITICAL:3,WARNING:1,INFO:0}})).toThrow();
  expect(()=>parseReceipt({...receipt,coverage:'PARTIAL_LIMIT'})).toThrow();
  expect(()=>parseReceipt({...receipt,noindexWarning:{noindexPages:3,fetchedPages:5}})).toThrow();
  expect(()=>parseReceipt({...receipt,issues:[{...issue,message:'upstream raw content'},receipt.issues[1]]})).toThrow();
  expect(()=>parseReceipt({...receipt,rawResponseBytes:1048577})).toThrow();expect(()=>parseReceipt({...receipt,healthScore:101})).toThrow()
 });
 it('distinguishes durable completion from queued/running/failed/cancelled; historical result never authorizes metric pass',()=>{
  expect(parseImport(queued,p)).toEqual(queued);expect(parseImport(finished,p)).toEqual(finished);
  expect(parseImport({...queued,status:'FAILED',finishedAt:'2026-12-23T12:20:03Z',reason:'CRAWL_NOT_COMPLETED'},p).result).toBeNull();
  expect(parseImport({...queued,status:'CANCELLED',finishedAt:'2026-12-23T12:20:03Z',reason:'CANCELLED'},p).result).toBeNull();
  for(const bad of [{...queued,result:receipt},{...finished,result:null},{...finished,authorizesMetricPass:true},{...finished,projectId:w},{...finished,sourceVersion:'latest'},{...finished,finishedAt:'2026-12-23T12:20:01Z'},{...queued,status:'FAILED',finishedAt:'2026-12-23T12:20:03Z',reason:'EXTERNAL_CONTENT_TEXT'}])expect(()=>parseImport(bad,p)).toThrow()
 });
 it('persists immutable binding and same idempotency key before import; never replaces ambiguous attempt',()=>{
  const st=storage(),preview=localPreview(connection,project,'crawl_456'),saved=savePending(st,w,p,'alice',preview,'import-123456789012');
  expect(readPending(st,w,p,'alice')).toEqual(saved);expect(readPending(st,w,p,'bob')).toBeNull();expect(readPending(st,p,p,'alice')).toBeNull();
  expect(savePending(st,w,p,'alice',preview,'different-key-123456')).toEqual(saved);
  expect(()=>savePending(st,w,p,'alice',{...preview,crawlId:'other'},'other-import-123456')).toThrow();expect(()=>savePending(st,w,p,'alice',{...preview,bindingRevision:'e'.repeat(64)},'other-import-123456')).toThrow();
  expect(matchesPending(queued,saved)).toBe(true);expect(matchesPending({...queued,configVersionId:p},saved)).toBe(false);expect(matchesPending({...queued,bindingRevision:'e'.repeat(64)},saved)).toBe(false);
  expect(definiteNoImport(503,'CRAWLSEO_UNAVAILABLE',false)).toBe(true);expect(definiteNoImport(503,'CRAWLSEO_UNAVAILABLE',true)).toBe(false);
  expect(definiteNoImport(409,'IDEMPOTENCY_CONFLICT',false)).toBe(false);expect(definiteNoImport(409,'IMPORT_PREVIEW_STALE',false)).toBe(true);expect(definiteNoImport(409,'IMPORT_PREVIEW_STALE',true)).toBe(false)
 });
 it('only invokes scoped same-origin APIs, read-existing confirmation and same key; list clearly reports capped total',async()=>{
  const f=vi.fn().mockResolvedValueOnce(json(connection)).mockResolvedValueOnce(json({items:[finished],total:101})).mockResolvedValueOnce(json(csrf)).mockResolvedValueOnce(json(queued,202)).mockResolvedValueOnce(json(finished)).mockResolvedValueOnce(json(csrf)).mockResolvedValueOnce(json({...queued,status:'CANCELLED',finishedAt:'2026-12-23T12:20:03Z',reason:'CANCELLED'}));vi.stubGlobal('fetch',f);
  expect(await getConnection(w,p,signal)).toEqual(connection);expect(await listImports(w,p,signal)).toEqual({items:[finished],total:101});
  const saved=savePending(storage(),w,p,'alice',localPreview(connection,project,'crawl_456'),'import-123456789012');
  expect(await createImport(w,p,saved,signal)).toEqual(queued);expect(await getImport(w,p,i,signal)).toEqual(finished);expect((await cancelImport(w,p,i,signal)).status).toBe('CANCELLED');
  const path='/api/v1/projects/'+p;
  expect(f.mock.calls.map(x=>x[0])).toEqual([path+'/crawlseo-connection',path+'/crawlseo-imports','/api/v1/csrf',path+'/crawlseo-imports',path+'/crawlseo-imports/'+i,'/api/v1/csrf',path+'/crawlseo-imports/'+i+'/cancel']);
  for(const n of [0,1,3,4,6])expect(new Headers((f.mock.calls[n]?.[1] as RequestInit).headers).get('X-Workspace-Id')).toBe(w);
  expect(JSON.parse((f.mock.calls[3]?.[1] as RequestInit).body as string)).toEqual({connectorId:c,crawlId:'crawl_456',confirmReadExisting:true,configVersionId:cv,siteId:'site_123',expectedDomain:'example.com',bindingRevision:revision});expect(new Headers((f.mock.calls[3]?.[1] as RequestInit).headers).get('Idempotency-Key')).toBe(saved.key)
 });
 it('sends and retains frozen expected snapshot on stale response and explicit same-key recovery; never auto re-previews',async()=>{
 const st=storage(),saved=savePending(st,w,p,'alice',localPreview(connection,project,'crawl_456'),'import-123456789012');const f=vi.fn().mockResolvedValueOnce(json(csrf)).mockResolvedValueOnce(json({code:'IMPORT_PREVIEW_STALE'},409)).mockResolvedValueOnce(json(csrf)).mockResolvedValueOnce(json(queued,202));vi.stubGlobal('fetch',f);
 await expect(createImport(w,p,saved,signal)).rejects.toMatchObject({status:409,problemCode:'IMPORT_PREVIEW_STALE'});expect(f).toHaveBeenCalledTimes(2);expect(readPending(st,w,p,'alice')).toEqual(saved);const recovered=readPending(st,w,p,'alice')!;expect(await createImport(w,p,recovered,signal)).toEqual(queued);
 const req=(n:number)=>JSON.parse((f.mock.calls[n]?.[1] as RequestInit).body as string);expect(req(1)).toEqual(req(3));expect(req(3)).toEqual({connectorId:c,crawlId:'crawl_456',confirmReadExisting:true,configVersionId:cv,siteId:'site_123',expectedDomain:'example.com',bindingRevision:revision});expect(new Headers((f.mock.calls[3]?.[1] as RequestInit).headers).get('Idempotency-Key')).toBe(saved.key);
 });
 it('rejects altered snapshot or forbidden raw/secret fields and does not invent result on denied/error pages',async()=>{
  const saved=savePending(storage(),w,p,'alice',localPreview(connection,project,'crawl_456'),'import-123456789012');
  const f=vi.fn().mockResolvedValueOnce(json(csrf)).mockResolvedValueOnce(json({...queued,bindingRevision:'e'.repeat(64)},202)).mockResolvedValueOnce(json({code:'NOT_FOUND'},404)).mockResolvedValueOnce(json({items:[finished,finished],total:2}));vi.stubGlobal('fetch',f);
  await expect(createImport(w,p,saved,signal)).rejects.toThrow();await expect(getImport(w,p,i,signal)).rejects.toMatchObject({status:404});await expect(listImports(w,p,signal)).rejects.toThrow();
  expect(()=>parseImport({...finished,result:{...receipt,rawResponse:'secret'}},p)).toThrow()
 })
});

