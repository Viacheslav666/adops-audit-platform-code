import assert from 'node:assert/strict'
import crypto from 'node:crypto'
import {DatabaseSync} from 'node:sqlite'
import {stripTypeScriptTypes} from 'node:module'
import {readFileSync} from 'node:fs'
// Offline pinned producer execution only: route registration callback and CLI JSON
// command executed unmodified. No HTTP, no provider clients, no browser, no ingestion.
const pins={
  "packages/api-routes/src/traffic.ts": "70086a5bf52f7264fed91841b487159c7942fe93",
  "packages/api-routes/src/traffic-events-read.ts": "5e64d0b9e7b2b3c79dc6e82fb705968218d55dbd",
  "packages/api-routes/src/traffic-recording.ts": "91c6dff6bf24733b0f3d40d98f811603de6b91de",
  "packages/api-routes/src/ai-user-fetch-counting.ts": "66f4027faba14152cf8ab9abe649d801431e1106",
  "packages/api-routes/src/ai-referral-arrivals.ts": "14a8ada8ce9f86160e281c128ca41a446f51d662",
  "packages/api-routes/src/helpers.ts": "1caf6163e41c0c336982a54fdcf2eebb7e493d50",
  "packages/contracts/src/traffic.ts": "0f5b8123dcf64a8c7ebf34d673f433773b815cde",
  "packages/contracts/src/traffic-path.ts": "5cb146bf44558c630d6f47b3a3754fa51406542b",
  "packages/contracts/src/traffic-class.ts": "c32c76f954b51887e7f2e6804cb96f268b345a18",
  "packages/contracts/src/statistics.ts": "fa1ff5acec063ba5bd27161bf86247d61cf74d16",
  "packages/db/src/schema.ts": "213ab96b313459760c64c3033d0331f2f3bc315f",
  "packages/canonry/src/commands/traffic.ts": "6d1f1e84e9ff2d2ddd015fbda6f745631a2f2dab",
  "packages/canonry/src/cli-output.ts": "5f456d6c8c994bc497ee120c0ae9dafe5158c58e",
  "LICENSE": "6bb8c9e55c17b2ccb4b975e916b0f8ef0ca04289"
}
const base=new URL('../adops-api/src/test/resources/canonry-v7.200.0/upstream/',import.meta.url)
const files=Object.fromEntries(Object.entries(pins).map(([path,expected])=>{
 const b=readFileSync(new URL(path,base))
 assert.equal(crypto.createHash('sha1').update('blob '+b.length+'\0').update(b).digest('hex'),expected,path)
 return [path,b.toString('utf8')]
}))
const part=(source,begin,end,includeEnd=false)=>{const a=source.indexOf(begin),b=source.indexOf(end,a+begin.length);assert(a>=0&&b>a,begin); return source.slice(a,b+(includeEnd?end.length:0))}
const route=files['packages/api-routes/src/traffic.ts']
const contracts=files['packages/contracts/src/traffic.ts']
const stats=files['packages/contracts/src/statistics.ts']
const helpers=files['packages/api-routes/src/helpers.ts']
const cli=files['packages/canonry/src/commands/traffic.ts']
const output=files['packages/canonry/src/cli-output.ts']
const read=files['packages/api-routes/src/traffic-events-read.ts']
const recording=files['packages/api-routes/src/traffic-recording.ts']
const schema=files['packages/db/src/schema.ts']
// Map ONLY pinned table definitions to SQLite columns, preserving names, scalar
// types, JSON decoding. This isn't full Drizzle migration/constraint testing.
const backing=new DatabaseSync(':memory:')
const tables={}
const ident=s=>{assert.match(s,/^[a-zA-Z_][a-zA-Z0-9_]*$/);return '"'+s+'"'}
for(const name of ['projects','trafficSources','crawlerEventsHourly','crawlerVerificationManifestsHourly','aiUserFetchEventsHourly','aiUserFetchVerificationManifestsHourly','aiReferralEventsHourly','socialReferralEventsHourly']){
 const def=part(schema,'export const '+name+" = sqliteTable('",'\n},')
 const tableName=def.match(/sqliteTable\('([^']+)'/)[1]
 const table={tableName,columns:{}}
 for(const m of def.matchAll(/^  (\w+): (text|integer|real)\('([^']+)'([^\n]*)/gm)){
   const [_,key,type,col,rest]=m
   const c={kind:'column',sql:ident(col),args:[],json:rest.includes("mode: 'json'"),type,key}
   table.columns[key]=c; table[key]=c
 }
 assert(Object.keys(table.columns).length>0,name)
 backing.exec('CREATE TABLE '+ident(tableName)+' ('+Object.values(table.columns).map(c=>c.sql+' '+({text:'TEXT',integer:'INTEGER',real:'REAL'}[c.type])).join(',')+')')
 tables[name]=table
}
const raw=(sql,args=[])=>({sql,args,kind:'sql'})
const asSql=v=>v?.kind==='sql'||v?.kind==='column'?v:raw('?', [v])
function sql(strings,...vals){let r=raw(strings[0]);vals.forEach((v,i)=>{const f=asSql(v);r.sql+=f.sql+strings[i+1];r.args.push(...f.args)});return r}
sql.raw=s=>raw(s)
sql.join=(xs,sep)=>raw(xs.map(x=>asSql(x).sql).join(sep.sql),xs.flatMap(x=>asSql(x).args))
const and=(...xs)=>{const q=sql.join(xs.filter(Boolean),raw(' AND '));return raw('('+q.sql+')',q.args)}
const or=(...xs)=>{const q=sql.join(xs.filter(Boolean),raw(' OR '));return raw('('+q.sql+')',q.args)}
const eq=(a,b)=>sql`${a} = ${b}`, gte=(a,b)=>sql`${a} >= ${b}`, lte=(a,b)=>sql`${a} <= ${b}`, lt=(a,b)=>sql`${a} < ${b}`, desc=a=>sql`${a} DESC`
const inArray=(a,vs)=>sql`${a} IN (${sql.join(vs.map(asSql),raw(','))})`
const notInArray=(a,vs)=>sql`${a} NOT IN (${sql.join(vs.map(asSql),raw(','))})`
const queries=[]
function select(fields){let table,where,group=[],order=[],limit=null;const q={from(t){table=t;return q},where(w){where=w;return q},groupBy(...g){group=g;return q},orderBy(...o){order=o;return q},limit(l){limit=l;return q},all(){
 const projection=fields??table.columns
 const selected=sql.join(Object.entries(projection).map(([key,v])=>sql`${v} AS ${raw(ident(key))}`),raw(','))
 let query=sql`SELECT ${selected} FROM ${raw(ident(table.tableName))}`
 const append=f=>{query.sql+=f.sql;query.args.push(...f.args)}
 if(where)append(sql` WHERE ${where}`)
 if(group.length)append(sql` GROUP BY ${sql.join(group,raw(','))}`)
 if(order.length)append(sql` ORDER BY ${sql.join(order,raw(','))}`)
 if(limit!==null)append(sql` LIMIT ${limit}`)
 queries.push(query.sql)
 return backing.prepare(query.sql).all(...query.args).map(r=>Object.fromEntries(Object.entries(r).map(([k,v])=>[k,projection[k].json&&v!==null?JSON.parse(v):v])))
 },get(){return q.all()[0]}};return q}
const db={select}
function insert(name,values){const t=tables[name],pairs=Object.entries(values);for(const [k] of pairs)assert(t.columns[k],name+'.'+k);backing.prepare('INSERT INTO '+ident(t.tableName)+' ('+pairs.map(([k])=>t.columns[k].sql).join(',')+') VALUES ('+pairs.map(()=>'?').join(',')+')').run(...pairs.map(([k,v])=>t.columns[k].json?JSON.stringify(v):v))}
const project='synthetic-project', sourceId='synthetic-source', hour='2026-01-02T10:00:00.000Z', until='2026-01-02T11:00:00.000Z'
insert('projects',{id:'synthetic-project-id',name:project})
insert('projects',{id:'synthetic-other-id',name:'synthetic-other'})
for(const [id,projectId] of [[sourceId,'synthetic-project-id'],['synthetic-other-source','synthetic-project-id'],['synthetic-other-project-source','synthetic-other-id']])insert('trafficSources',{id,projectId,sourceType:'generic-log',status:'connected',configJson:{},lastSyncedAt:until})
const seed={projectId:'synthetic-project-id',sourceId,tsHour:hour,botId:'openai-gptbot',operator:'OpenAI',status:200}
for(const [pathNormalized,verificationStatus,hits] of [['/synthetic-page','verified',5],['/synthetic-claimed','claimed_unverified',3],['/synthetic-unattributed','verified',2]])insert('crawlerEventsHourly',{...seed,pathNormalized,verificationStatus,hits})
const {operator,...manifestSeed}=seed
for(const [manifestId,hits] of [['synthetic-manifest-a',2],['synthetic-manifest-b',3]])insert('crawlerVerificationManifestsHourly',{...manifestSeed,pathNormalized:'/synthetic-page',verificationStatus:'verified',hits,manifestId,manifestJson:{id:manifestId,source:'https://example.com/manifest.json',version:'synthetic-v1'}})
for(const extra of [{sourceId:'synthetic-other-source'},{projectId:'synthetic-other-id',sourceId:'synthetic-other-project-source'},{tsHour:'2026-01-02T12:00:00.000Z'}]){
 insert('crawlerEventsHourly',{...seed,...extra,pathNormalized:'/synthetic-poison',verificationStatus:'verified',hits:99})
 insert('crawlerVerificationManifestsHourly',{...manifestSeed,...extra,pathNormalized:'/synthetic-poison',verificationStatus:'verified',hits:99,manifestId:'synthetic-poison-manifest',manifestJson:{id:'synthetic-poison-manifest',source:'https://example.com/manifest.json',version:'synthetic-v1'}})
}
// Tiny enum boundary shim, uses actual pinned enum declarations and actual
// parsing functions. General Zod/HTTP error handling not exercised here.
const z={enum(options){return {options,enum:Object.fromEntries(options.map(v=>[v,v])),safeParse(v){return options.includes(v)?{success:true,data:v}:{success:false}}}}}
const enumDecl=name=>contracts.match(new RegExp('export const '+name+' = [^;]*?\\)\\n'))?.[0]??(()=>{throw Error(name)})()
const constants=['trafficSourceTypeSchema','trafficSourceStatusSchema','cloudflareTrafficDeliveryModeSchema','trafficEventKindSchema','trafficEventGroupFieldSchema','trafficSeriesGranularitySchema'].map(enumDecl).join('\n')
const aliases=['TrafficSourceTypes','TrafficSourceStatuses','CloudflareTrafficDeliveryModes','TrafficEventKinds','TrafficEventGroupFields','TrafficSeriesGranularities','TRAFFIC_EVENT_KIND_FILTER_HINT','TRAFFIC_EVENT_GROUP_BY_HINT'].map(name=>contracts.match(new RegExp('^export const '+name+' = .*$', 'm'))[0]).join('\n')
const simple=(s,name)=>part(s,'export function '+name+'(', '\n}\n',true)
const code=[constants,aliases,simple(contracts,'parseTrafficEventKindFilter'),simple(contracts,'parseTrafficEventGroupBy'),
 files['packages/contracts/src/traffic-path.ts'],simple(files['packages/contracts/src/traffic-class.ts'],'aiReferralClassCounts'),
 part(stats,'function round(', '\n}',true),part(stats,'function roundSignificant(', '\n}',true),simple(stats,'linearTrend'),
 part(recording,'export function isCloudflareDirectPush(', '\n}',true),simple(recording,'trafficSourcePullWatermark'),simple(recording,'trafficRecordedThrough'),
 simple(files['packages/api-routes/src/ai-user-fetch-counting.ts'],'aiUserFetchOlderCountUntil'),simple(files['packages/api-routes/src/ai-referral-arrivals.ts'],'aiReferralOlderCountUntil'),
 simple(helpers,'resolveProject'),read.slice(read.indexOf('/**\n * The columns')),part(route,'function emptyTrafficSeriesPoint(', 'function wordpressRedactionValues('),
 part(route,'  // GET /projects/:name/traffic/events\n','\n  })',true),
 part(cli,'export async function trafficEvents(', '\n}\n',true),
 part(output,'let activeOutputFormat:', '\n\n/** Run a command'),
 simple(output,'printJson'),part(output,'let activeFieldSelection:', '\n\n/** Run'),part(output,'function selectDocument(', '\n}',true)
].join('\n').replace(/^export /gm,'')
let handler
const app={db,get(path,cb){assert.equal(path,'/projects/:name/traffic/events');assert(!handler);handler=cb}}
let printed=[]
const localConsole={log(v){assert.equal(typeof v,'string');printed.push(v)},error(){throw Error('unexpected CLI stderr')}}
const localProcess={stdout:{isTTY:false}}
const localClient=()=>({trafficListEvents(name,params){assert.equal(name,project);assert.equal(params.kind,'crawler');return handler({params:{name},query:Object.fromEntries(Object.entries(params).map(([k,v])=>[k,String(v)]))})}})
const reject=(...args)=>{throw Error(args.join(' '))}
const exports=Function(...Object.keys(tables),'app','db','z','crypto','sql','eq','gte','lte','lt','desc','and','or','inArray','notInArray','validationError','notFound','createApiClient','console','process',stripTypeScriptTypes(code,{mode:'transform'})+'\nreturn {trafficEvents};')(...Object.values(tables),app,db,z,crypto,sql,eq,gte,lte,lt,desc,and,or,inArray,notInArray,reject,reject,localClient,localConsole,localProcess)
assert(handler)
async function produce(limit=10){printed=[];await exports.trafficEvents(project,{kind:'crawler',since:hour,until,source:sourceId,granularity:'hour',limit,format:'json'});assert.equal(printed.length,1);return printed[0]+'\n'}
const bytes=await produce(), result=JSON.parse(bytes)
assert.deepEqual(Object.keys(result),['windowStart','windowEnd','series','totals','filters','eventRows','events'])
assert.deepEqual(result.filters,{kinds:['crawler'],sourceId,path:null,agent:null})
assert.deepEqual(result.eventRows,{total:3,returned:3,truncated:false,nextCursor:null})
assert.equal(result.windowStart,hour);assert.equal(result.windowEnd,until)
assert.equal(result.totals.crawlerHits,10);assert.equal(result.totals.crawlerContentHits,10)
assert.equal(result.events.length,3);assert.equal(result.series.points[0].crawlerHits,10)
const verified=result.events.find(x=>x.pathNormalized==='/synthetic-page')
assert.equal(verified.verificationStatus,'verified');assert.equal(verified.botId,'openai-gptbot')
assert.equal(verified.verificationUnattributedHits,0);assert.equal(verified.verificationManifests.length,2)
assert.equal(verified.verificationManifests.reduce((a,x)=>a+x.hits,0),verified.hits)
for(const [path,status,hits] of [['/synthetic-claimed','claimed_unverified',3],['/synthetic-unattributed','verified',2]]){const r=result.events.find(x=>x.pathNormalized===path);assert.equal(r.verificationStatus,status);assert.equal(r.verificationUnattributedHits,hits);assert.deepEqual(r.verificationManifests,[])}
assert(!bytes.includes('synthetic-poison'));assert(queries.some(q=>q.includes('json_each(')));assert(queries.some(q=>q.includes('GROUP BY')))
// Independent closed projection check against pinned trafficEventsResponseSchema,
// trafficCrawlerEventEntrySchema, trafficVerificationManifestUsageSchema,
// trafficSeriesPointSchema and trafficCrawlerSegmentsSchema. This checks only
// the complete crawler-only shape used here, not general Zod runtime behavior.
const exact=(obj,keys)=>{assert(obj&&typeof obj==='object'&&!Array.isArray(obj));assert.deepEqual(Object.keys(obj).sort(),keys.split(' ').sort())}
const count=n=>assert(Number.isSafeInteger(n)&&n>=0)
const timestamp=s=>assert(typeof s==='string'&&new Date(s).toISOString()===s)
exact(result,'windowStart windowEnd series totals filters eventRows events')
exact(result.series,'granularity points coverageStart aiReferralCountingChangedAt aiUserFetchCountingChangedAt recordedThrough partialBuckets trends')
assert.equal(result.series.granularity,'hour');timestamp(result.series.coverageStart);timestamp(result.series.recordedThrough)
assert.equal(result.series.aiReferralCountingChangedAt,null);assert.equal(result.series.aiUserFetchCountingChangedAt,null)
assert.deepEqual(result.series.partialBuckets,[])
exact(result.series.trends,'crawlerContentHits aiUserFetchHits aiReferralLandedHits')
assert(Object.values(result.series.trends).every(x=>x===null))
assert.equal(result.series.points.length,2)
for(const [i,p] of result.series.points.entries()){exact(p,'bucket crawlerHits aiUserFetchHits aiReferralHits aiReferralLandedHits crawlerContentHits measured');timestamp(p.bucket);assert.equal(p.bucket,i===0?hour:until);assert.equal(p.measured,i===0);for(const [k,v] of Object.entries(p))if(k!=='bucket'&&k!=='measured')count(v)}
exact(result.totals,'crawlerHits crawlerContentHits crawlerInfraHits crawlerSegments aiUserFetchHits aiReferralHits aiReferralLandedHits aiReferralRedirectedHits aiReferralPaidHits aiReferralOrganicHits aiReferralUnknownHits')
exact(result.totals.crawlerSegments,'content sitemap robots asset other')
for(const [k,v] of Object.entries(result.totals))if(k!=='crawlerSegments')count(v)
for(const v of Object.values(result.totals.crawlerSegments))count(v)
assert.equal(Object.values(result.totals.crawlerSegments).reduce((a,b)=>a+b),result.totals.crawlerHits)
assert.equal(result.totals.crawlerSegments.content,result.totals.crawlerContentHits)
assert.equal(result.totals.crawlerSegments.sitemap+result.totals.crawlerSegments.robots+result.totals.crawlerSegments.asset,result.totals.crawlerInfraHits)
assert.equal(result.events.reduce((a,e)=>a+e.hits,0),result.totals.crawlerHits)
for(const row of result.events){exact(row,'kind sourceId tsHour botId operator verificationStatus verificationManifests verificationUnattributedHits pathNormalized pathClass status hits');assert.equal(row.kind,'crawler');assert.equal(row.sourceId,sourceId);assert.equal(row.tsHour,hour);timestamp(row.tsHour);assert.equal(row.botId,'openai-gptbot');assert.equal(row.operator,'OpenAI');assert(['verified','claimed_unverified','unknown_ai_like'].includes(row.verificationStatus));assert.equal(row.pathClass,'content');assert.match(row.pathNormalized,/^\/synthetic-[a-z]+$/);assert.equal(row.status,200);count(row.hits);count(row.verificationUnattributedHits);assert(Array.isArray(row.verificationManifests));const ids=new Set();for(const usage of row.verificationManifests){exact(usage,'manifestId manifest hits');exact(usage.manifest,'id source version');assert.equal(usage.manifest.id,usage.manifestId);assert(!ids.has(usage.manifestId));ids.add(usage.manifestId);assert.match(usage.manifestId,/^synthetic-manifest-[ab]$/);assert.equal(usage.manifest.source,'https://example.com/manifest.json');assert.equal(usage.manifest.version,'synthetic-v1');count(usage.hits)}assert.equal(row.verificationManifests.reduce((a,m)=>a+m.hits,0)+row.verificationUnattributedHits,row.hits)}
assert.equal(result.events.filter(e=>e.verificationStatus==='verified'&&e.verificationUnattributedHits===0&&e.verificationManifests.length>0).length,1)

assert.equal(await produce(),bytes)
const limited=JSON.parse(await produce(1));assert.equal(limited.eventRows.returned,1);assert.equal(limited.eventRows.total,3);assert(limited.eventRows.truncated);assert(limited.eventRows.nextCursor)
backing.close()
const fixture=new URL('../adops-api/src/test/resources/canonry-v7.200.0/synthetic-traffic-events.json',import.meta.url)
assert.equal(readFileSync(fixture,'utf8'),bytes)
console.log('Pinned Canonry traffic route + CLI JSON mock passed; '+Buffer.byteLength(bytes)+' bytes SHA256 '+crypto.createHash('sha256').update(bytes).digest('hex'))
