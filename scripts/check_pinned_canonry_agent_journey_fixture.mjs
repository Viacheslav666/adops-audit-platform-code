import assert from 'node:assert/strict'
import crypto from 'node:crypto'
import {DatabaseSync} from 'node:sqlite'
import {stripTypeScriptTypes} from 'node:module'
import {readFileSync} from 'node:fs'
// Offline synthetic pinned route callback, real in-memory SQLite, actual CLI JSON emitter.
// No browser, HTTP, provider, ingestion, owner data, real IP or publisher range consultation.
const pins={
  "packages/api-routes/src/agent-journeys.ts": "f761e698c7e9644b3ee1c3dc06163399ca6c7333",
  "packages/contracts/src/agent-journeys.ts": "5b9b0994d659eec52199022f9cf6ae9c9d97740e",
  "packages/canonry/src/commands/agent-journeys.ts": "41950768e9695bbc94ec06b0db2d4adad0c5cf74",
  "packages/api-routes/src/helpers.ts": "1caf6163e41c0c336982a54fdcf2eebb7e493d50",
  "packages/api-routes/src/auth.ts": "b63d14df955a42f2f86088837ee5167eca2264b4",
  "packages/api-routes/src/measurement-overview.ts": "3e0e7654f76e43568d1427fcfc6e93c86088afa5",
  "packages/contracts/src/traffic.ts": "0f5b8123dcf64a8c7ebf34d673f433773b815cde",
  "packages/contracts/src/text-order.ts": "f5b9679f7708084132fed30d72db9a7499bcc95b",
  "packages/contracts/src/errors.ts": "9d90e2080753c58e5071fb14ee754337bafbbff0",
  "packages/db/src/schema.ts": "213ab96b313459760c64c3033d0331f2f3bc315f",
  "packages/canonry/src/cli-error.ts": "e2fbeeee44c8195ad1d5333271e15c2fa6070eb9",
  "packages/canonry/src/cli-output.ts": "5f456d6c8c994bc497ee120c0ae9dafe5158c58e",
  "packages/integration-traffic/src/rules.ts": "78c4715b118569f95132d220376f51bad092090d",
  "LICENSE": "6bb8c9e55c17b2ccb4b975e916b0f8ef0ca04289"
}
const base=new URL('../adops-api/src/test/resources/canonry-v7.200.0/upstream/',import.meta.url)
const files=Object.fromEntries(Object.entries(pins).map(([path,expected])=>{
 const b=readFileSync(new URL(path,base))
 assert.equal(crypto.createHash('sha1').update('blob '+b.length+'\0').update(b).digest('hex'),expected,path)
 return [path,b.toString('utf8')]
}))
const part=(source,begin,end,includeEnd=false)=>{const a=source.indexOf(begin),b=source.indexOf(end,a+begin.length);assert(a>=0&&b>a,begin); return source.slice(a,b+(includeEnd?end.length:0))}
const fn=(source,name)=>part(source,'export function '+name+'(','\n}',true)
const route=files['packages/api-routes/src/agent-journeys.ts']
const journey=files['packages/contracts/src/agent-journeys.ts']
const contracts=files['packages/contracts/src/traffic.ts']
const helpers=files['packages/api-routes/src/helpers.ts']
const auth=files['packages/api-routes/src/auth.ts']
const measurement=files['packages/api-routes/src/measurement-overview.ts']
const rules=files['packages/integration-traffic/src/rules.ts']
const errors=files['packages/contracts/src/errors.ts']
const cli=files['packages/canonry/src/commands/agent-journeys.ts']
const cliError=files['packages/canonry/src/cli-error.ts']
const output=files['packages/canonry/src/cli-output.ts']
const schema=files['packages/db/src/schema.ts']
// Map ONLY pinned table definitions to SQLite columns, preserving names, scalar
// types, JSON decoding. This isn't full Drizzle migration/constraint testing.
const backing=new DatabaseSync(':memory:')
const tables={}
const ident=s=>{assert.match(s,/^[a-zA-Z_][a-zA-Z0-9_]*$/);return '"'+s+'"'}
for(const name of ['projects','trafficSources','agentJourneyEvents','agentJourneyCaptureDays','aiUserFetchLikelyFakeHourly','measurementPlans','measurementPlanVersions']){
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
const asSql=v=>v?.kind==='sql'||v?.kind==='column'?v:raw('?', [typeof v==='boolean'?(v?1:0):v])
function sql(strings,...vals){let r=raw(strings[0]);vals.forEach((v,i)=>{const f=asSql(v);r.sql+=f.sql+strings[i+1];r.args.push(...f.args)});return r}
sql.raw=s=>raw(s)
sql.join=(xs,sep)=>raw(xs.map(x=>asSql(x).sql).join(sep.sql),xs.flatMap(x=>asSql(x).args))
const and=(...xs)=>{const q=sql.join(xs.filter(Boolean),raw(' AND '));return raw('('+q.sql+')',q.args)}
const or=(...xs)=>{const q=sql.join(xs.filter(Boolean),raw(' OR '));return raw('('+q.sql+')',q.args)}
const eq=(a,b)=>sql`${a} = ${b}`, gte=(a,b)=>sql`${a} >= ${b}`, lte=(a,b)=>sql`${a} <= ${b}`, lt=(a,b)=>sql`${a} < ${b}`, desc=a=>sql`${a} DESC`, asc=a=>sql`${a} ASC`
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
function insert(name,values){const t=tables[name],pairs=Object.entries(values);for(const [k] of pairs)assert(t.columns[k],name+'.'+k);backing.prepare('INSERT INTO '+ident(t.tableName)+' ('+pairs.map(([k])=>t.columns[k].sql).join(',')+') VALUES ('+pairs.map(()=>'?').join(',')+')').run(...pairs.map(([k,v])=>t.columns[k].json&&v!==null?JSON.stringify(v):typeof v==='boolean'?(v?1:0):v))}
const project='synthetic-project', sourceId='synthetic-source', agentId='openai-chatgpt-user', since='2026-01-02T10:00:00.000Z', until='2026-01-02T11:00:00.000Z'
const projectId='synthetic-project-id', otherProjectId='synthetic-other-id', otherSource='synthetic-other-source', foreignSource='synthetic-foreign-source'
insert('projects',{id:projectId,name:project})
insert('projects',{id:otherProjectId,name:'synthetic-other'})
for(const [id,p] of [[sourceId,projectId],[otherSource,projectId],[foreignSource,otherProjectId]])insert('trafficSources',{id,projectId:p,sourceType:'generic-log',displayName:'Synthetic local source',status:'connected',configJson:{},lastSyncedAt:until})
const manifestSource='https://openai.com/chatgpt-user.json', version='synthetic-v1'
const manifest={id:manifestSource+'#'+version+'#sha256:'+'a'.repeat(64),source:manifestSource,version}
const verified={verificationStatus:'verified',verificationManifest:manifest,trust:'verified',trustReasons:['ip-in-published-list','documented-user-agent']}
const claimed={verificationStatus:'claimed_unverified',verificationManifest:null,trust:'likely_real',trustReasons:['no-ip','documented-user-agent']}
const unknown={verificationStatus:'claimed_unverified',verificationManifest:null,trust:'unknown',trustReasons:['no-published-list']}
const seed={projectId,sourceId,agentId,operator:'OpenAI',product:'ChatGPT-User',correlationBasis:'ip-ua',host:'example.com',method:'GET',latencyMs:null,createdAt:until,...verified}
const time=(minute,second=0)=>'2026-01-02T10:'+String(minute).padStart(2,'0')+':'+String(second).padStart(2,'0')+'.000Z'
function event(id,group,ts,path,status,extra={}){
 insert('agentJourneyEvents',{...seed,id,sourceEventId:id,correlationKey:group,ts,path,status,...extra})
}
// Intentionally insert out of chronological order. Pinned SQL orders by ts then id.
// Two same path occurrences are distinct observed rows, not merged.
event('positive-d','positive',time(4),'/synthetic-note',500)
event('positive-b','positive',time(1),'/synthetic-guide',404)
event('positive-a','positive',time(0),'/synthetic-home',200)
event('positive-c','positive',time(2),'/synthetic-home',200)
event('ordinary-a','ordinary',time(12),'/synthetic-home',200)
event('ordinary-b','ordinary',time(13),'/synthetic-guide',200)
event('ordinary-c','ordinary',time(14),'/synthetic-note',200)
event('mixed-a','mixed',time(20),'/synthetic-home',200)
event('mixed-b','mixed',time(21),'/synthetic-guide',404,claimed)
event('mixed-c','mixed',time(22),'/synthetic-note',200,unknown)
event('mixed-d','mixed',time(23),'/synthetic-home',500,{verificationManifest:null})
event('unlinked-a','unlinked',time(24),'/synthetic-home',404,{correlationBasis:'unlinked',...claimed})
event('foreign-host-a','foreign-host',time(25),'/synthetic-home',200)
event('foreign-host-b','foreign-host',time(26),'/synthetic-guide',404,{host:'example.org'})
// These poison rows are real stored rows but must not contaminate the selected sequence.
event('poison-other-source','positive',time(1,10),'/synthetic-poison',500,{sourceId:otherSource})
event('poison-other-agent','positive',time(1,20),'/synthetic-poison',500,{agentId:'synthetic-other-agent',operator:'Synthetic',product:'Synthetic'})
event('poison-other-project','positive',time(1,30),'/synthetic-poison',500,{projectId:otherProjectId,sourceId:foreignSource})
event('poison-before-window','positive','2026-01-02T09:59:59.999Z','/synthetic-poison',500)
event('poison-after-window','positive','2026-01-02T11:00:00.001Z','/synthetic-poison',500)
event('poison-gap','positive',time(34),'/synthetic-poison',500) // exactly 30 min after positive-d
insert('agentJourneyCaptureDays',{projectId,sourceId,day:'2026-01-02',storedEvents:17,capped:false})
insert('agentJourneyCaptureDays',{projectId,sourceId:otherSource,day:'2026-01-02',storedEvents:10000,capped:true})
for(const [p,s,a,hits] of [[projectId,sourceId,agentId,2],[projectId,otherSource,agentId,99],[projectId,sourceId,'synthetic-other-agent',99],[otherProjectId,foreignSource,agentId,99]])insert('aiUserFetchLikelyFakeHourly',{projectId:p,sourceId:s,tsHour:since,botId:a,operator:'OpenAI',reason:'scanner-path',hits,createdAt:until,updatedAt:until})
// Narrow Zod boundary stand-in. Actual pinned enum and query schemas are executed;
// only the schema primitives traversed by the selected synthetic GET/CLI are implemented.
function scalar(test){
 const x={test,optional(){return scalar(v=>v===undefined||test(v))},min(n){return scalar(v=>test(v)&&(typeof v==='string'?v.length:v)>=n)},max(n){return scalar(v=>test(v)&&(typeof v==='string'?v.length:v)<=n)},int(){return scalar(v=>test(v)&&Number.isSafeInteger(v))},
 safeParse(v){return test(v)?{success:true,data:v}:{success:false,error:{issues:[{path:[],message:'invalid synthetic selection'}]}}},
 parse(v){assert(test(v),'invalid pinned schema value');return v}};return x
}
const z={enum(options){const x=scalar(v=>options.includes(v));return Object.assign(x,{enum:Object.fromEntries(options.map(v=>[v,v])),exclude(excluded){return z.enum(options.filter(v=>!excluded.includes(v)))}})},
 string:()=>scalar(v=>typeof v==='string'),number:()=>scalar(v=>typeof v==='number'&&Number.isFinite(v)),
 union:schemas=>scalar(v=>schemas.some(s=>s.test(v))),
 iso:{datetime:()=>scalar(v=>typeof v==='string'&&/^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(?:\.\d{3})?Z$/.test(v)&&Number.isFinite(Date.parse(v))),date:()=>scalar(v=>typeof v==='string'&&/^\d{4}-\d{2}-\d{2}$/.test(v)&&Number.isFinite(Date.parse(v)))},
 object(fields){const x=scalar(v=>v!==null&&typeof v==='object'&&!Array.isArray(v)&&Object.keys(v).every(k=>Object.hasOwn(fields,k))&&Object.entries(fields).every(([k,s])=>s.test(v[k])));return Object.assign(x,{strict(){return x}})}
}
const enumDecl=name=>contracts.match(new RegExp('export const '+name+' = [^;]*?\\)\\n'))?.[0]??(()=>{throw Error(name)})()
const constants=['trafficSourceTypeSchema','trafficSourceStatusSchema','agentTrustSchema'].map(enumDecl).join('\n')
const aliases=['TrafficSourceTypes','TrafficSourceStatuses','AgentTrustLevels'].map(name=>contracts.match(new RegExp('^export const '+name+' = .*$','m'))[0]).join('\n')
const code=[constants,aliases,
 part(journey,'export const AGENT_JOURNEY_RETENTION_DAYS','export type AgentJourneysQuery'),
 part(journey,'export const agentJourneyAttributionSchema','export const agentJourneyEventSchema'),
 part(rules,'export const DEFAULT_AI_CRAWLER_RULES','\n]',true),
 part(errors,'export class AppError','export function notFound'),
 ...['notFound','validationError','authRequired','forbidden','formatValidationIssues'].map(n=>fn(errors,n)),
 fn(files['packages/contracts/src/text-order.ts'],'compareText'),
 fn(helpers,'resolveProject'),fn(measurement,'activeMeasurementPlan'),
 part(auth,'function assertPrincipalWhenAuthEnforced(', '\n}',true),
 auth.match(/export const ADMIN_ONLY_MESSAGE =\n  '[^']+'/)[0],fn(auth,'requireAdminSession'),
 route.slice(route.indexOf('const DAY_MS')),
 cli.slice(cli.indexOf('export type AgentJourneyCommandOptions')),
 fn(cliError,'isMachineFormat'),
 part(output,'let activeOutputFormat:', '\n\n/** Run a command'),
 fn(output,'printJson'),part(output,'let activeFieldSelection:', '\n\n/** Run'),part(output,'function selectDocument(', '\n}',true)
].join('\n').replace(/^export /gm,'')
const registered=new Map()
const app={db,get(path,cb){assert(!registered.has(path));registered.set(path,cb)}}
const routePath='/projects/:name/traffic/agent-journeys/:journeyId'
let printed=[]
const localConsole={log(v){assert.equal(typeof v,'string');printed.push(v)},error(){throw Error('unexpected CLI stderr')}}
const localProcess={stdout:{isTTY:false}}
const localClient=()=>({trafficAgentJourney(name,journeyId,params){return registered.get(routePath)({params:{name,journeyId},query:Object.fromEntries(Object.entries(params).map(([k,v])=>[k,String(v)])),authEnforced:true,principal:{kind:'user',role:'admin'}})}})
const unreachable=()=>{throw Error('outside explicitly selected synthetic simple-mode branch')}
const localDate=class extends Date{static now(){return Date.parse('2026-01-03T00:00:00.000Z')}} // pinned only local synthetic retention
const exports=Function(...Object.keys(tables),'app','db','z','crypto','sql','eq','gte','lte','asc','and','Date','UserRoles','resolveMeasurementTarget','parseStoredMeasurementPlanAnyVersion','createApiClient','usageError','emitJsonl','console','process',stripTypeScriptTypes(code,{mode:'transform'})+'\nreturn {agentJourneyRoutes,trafficAgentJourney,DEFAULT_AI_CRAWLER_RULES};')(...Object.values(tables),app,db,z,crypto,sql,eq,gte,lte,asc,and,localDate,{admin:'admin'},unreachable,unreachable,localClient,unreachable,unreachable,localConsole,localProcess)
assert.equal(exports.DEFAULT_AI_CRAWLER_RULES.find(r=>r.id===agentId).product,'ChatGPT-User')
await exports.agentJourneyRoutes(app,{journeyKeySecret:'synthetic-fixture-enables-recording'})
assert.equal(registered.size,2);assert(registered.has(routePath))
async function produce(id,limit=100,offset=0){printed=[];await exports.trafficAgentJourney(project,id,{since,until,sourceId,agentId,limit,offset,format:'json'});assert.equal(printed.length,1);return printed[0]+'\n'}
const variants={positive:['positive-a'],ordinary:['ordinary-a'],mixed:['mixed-a'],paginated:['positive-a',2,1],unlinked:['unlinked-a'],foreign:['foreign-host-a']}
const documents={}
for(const [name,args] of Object.entries(variants)){const bytes=await produce(...args);assert.equal(await produce(...args),bytes);documents[name]=bytes}
const exact=(obj,keys)=>{assert(obj&&typeof obj==='object'&&!Array.isArray(obj));assert.deepEqual(Object.keys(obj).sort(),keys.split(' ').sort())}
for(const [name,bytes] of Object.entries(documents)){
 const r=JSON.parse(bytes);exact(r,'scope windowStart windowEnd properties coverage journey totalEvents limit offset events')
 exact(r.scope,'project sourceId agentId trust targetKey mode planRevision attribution unavailableDimensions')
 assert.deepEqual(r.scope,{project,sourceId,agentId,trust:null,targetKey:null,mode:'simple',planRevision:null,attribution:'project',unavailableDimensions:['market','query','query-class','model','task']})
 assert.equal(r.windowStart,since);assert.equal(r.windowEnd,until);assert.deepEqual(r.properties,[])
 exact(r.coverage,'recordingEnabled retentionDays idleMinutes dailyEventLimit windowBounded cappedSourceDays likelyFakeRequests sources limitations')
 assert.equal(r.coverage.recordingEnabled,true);assert.equal(r.coverage.retentionDays,30);assert.equal(r.coverage.idleMinutes,30);assert.equal(r.coverage.dailyEventLimit,10000);assert.equal(r.coverage.windowBounded,true)
 assert.deepEqual(r.coverage.cappedSourceDays,[]);assert.equal(r.coverage.likelyFakeRequests,2)
 assert.equal(r.coverage.sources.length,2);for(const source of r.coverage.sources){exact(source,'sourceId sourceType label limitations');assert.equal(source.sourceType,'generic-log')}
 exact(r.journey,'id sourceId agentId operator product correlationBasis correlation startedAt endedAt firstHost firstPath lastPath requestCount errorCount trustLevels targetKeys')
 assert.equal(r.journey.sourceId,sourceId);assert.equal(r.journey.agentId,agentId);assert.equal(r.journey.operator,'OpenAI');assert.equal(r.journey.product,'ChatGPT-User');assert.deepEqual(r.journey.targetKeys,[])
 assert.equal(r.totalEvents,r.journey.requestCount)
 assert.equal(r.limit,name==='paginated'?2:100);assert.equal(r.offset,name==='paginated'?1:0)
 assert.equal(r.events.length,name==='paginated'?2:r.totalEvents)
 for(const event of r.events){exact(event,'id ts host path method status latencyMs verificationStatus verificationManifest trust trustReasons targetKey attribution');assert.equal(event.method,'GET');assert.equal(event.targetKey,null);assert.equal(event.attribution,'not-configured');assert.equal(event.latencyMs,null);assert(!event.id.includes('poison'));assert.match(event.path,/^\/synthetic-[a-z]+$/);if(event.verificationManifest){exact(event.verificationManifest,'id source version');assert.deepEqual(event.verificationManifest,manifest)}}
 if(name!=='paginated'){
  assert.equal(r.journey.id,r.events[0].id);assert.equal(r.journey.startedAt,r.events[0].ts);assert.equal(r.journey.endedAt,r.events.at(-1).ts);assert.equal(r.journey.firstHost,r.events[0].host);assert.equal(r.journey.firstPath,r.events[0].path);assert.equal(r.journey.lastPath,r.events.at(-1).path)
  assert.equal(r.journey.errorCount,r.events.filter(e=>e.status>=400&&e.status<=599).length)
  assert.deepEqual(r.journey.trustLevels,['verified','likely_real','unknown'].filter(t=>r.events.some(e=>e.trust===t)))
 }
}
const positive=JSON.parse(documents.positive),ordinary=JSON.parse(documents.ordinary),mixed=JSON.parse(documents.mixed),page=JSON.parse(documents.paginated),unlinked=JSON.parse(documents.unlinked),foreign=JSON.parse(documents.foreign)
assert.deepEqual(positive.events.map(e=>e.id),['positive-a','positive-b','positive-c','positive-d']);assert.deepEqual(positive.events.map(e=>e.status),[200,404,200,500]);assert.equal(positive.journey.errorCount,2);assert.equal(positive.journey.correlationBasis,'ip-ua');assert.equal(positive.journey.correlation,'inferred')
assert(positive.events.every(e=>e.verificationStatus==='verified'&&e.trust==='verified'&&JSON.stringify(e.trustReasons)===JSON.stringify(verified.trustReasons)&&e.verificationManifest));assert.equal(positive.events[0].path,positive.events[2].path)
assert.equal(ordinary.journey.errorCount,0);assert(ordinary.events.every(e=>e.status===200));assert.equal(mixed.journey.errorCount,2);assert.deepEqual(mixed.events.map(e=>e.trust),['verified','likely_real','unknown','verified']);assert.equal(mixed.events[1].verificationManifest,null);assert.equal(mixed.events[3].verificationManifest,null)
assert.equal(page.totalEvents,4);assert.deepEqual(page.events.map(e=>e.id),['positive-b','positive-c'])
assert.equal(unlinked.journey.correlation,'unlinked');assert.equal(unlinked.journey.correlationBasis,'unlinked');assert.equal(unlinked.totalEvents,1);assert.equal(foreign.events[1].host,'example.org')
const direct=(name,id,query={})=>registered.get(routePath)({params:{name,journeyId:id},query:{since,until,sourceId,agentId,...query},authEnforced:true,principal:{kind:'user',role:'admin'}})
for(const [name,id] of [[project,'poison-other-source'],[project,'poison-other-agent'],[project,'poison-before-window'],[project,'poison-after-window'],[project,'poison-other-project'],['synthetic-other','positive-a']])await assert.rejects(()=>direct(name,id),e=>e.statusCode===404)
await assert.rejects(()=>direct(project,'positive-a',{offset:-1}),e=>e.statusCode===400)
await assert.rejects(()=>registered.get(routePath)({params:{name:project,journeyId:'positive-a'},query:{since,until,sourceId,agentId},authEnforced:true,principal:{kind:'user',role:'viewer'}}),e=>e.statusCode===403)
const gap=await direct(project,'poison-gap');assert.equal(gap.events.length,1);assert.equal(gap.events[0].id,'poison-gap')
assert(queries.some(q=>q.includes('ORDER BY')&&q.includes('agent_journey_events')));assert(queries.some(q=>q.includes('COALESCE(SUM')))
backing.close()
const sha=s=>crypto.createHash('sha256').update(s).digest('hex')
if(process.argv.includes('--emit-synthetic-fixtures'))console.log(JSON.stringify(documents))
else {
 for(const [name,bytes] of Object.entries(documents)){
  const fixture=new URL('../adops-api/src/test/resources/canonry-v7.200.0/synthetic-agent-journey-'+name+'.json',import.meta.url)
  assert.equal(readFileSync(fixture,'utf8'),bytes)
  console.log(name+' '+Buffer.byteLength(bytes)+' bytes SHA256 '+sha(bytes))
 }
 console.log('Pinned Canonry agent journey GET detail + CLI JSON synthetic mock passed; real SQLite, no acquisition')
}
