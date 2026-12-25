import {countries,devices,metrics,digest,parseImport,type Device,type Metric,type ImportRun,type Receipt,type Row} from './gscJoint';
import {canonicalScopeUrl} from './setup';
export const jointSource='GSC_QUERY_PAGE_DAY_CSV' as const;
export const jointRuleIds=['N-05','F-08'] as const;
export type JointRuleId=typeof jointRuleIds[number];
export const isJointRule=(id:string):id is JointRuleId=>jointRuleIds.some(r=>r===id);
export type Mapping={querySha256:string;country:string;device:Device;expectedUrlSha256:string;allowedAlternativeUrlSha256:string[]};
export type Pair={querySha256:string;country:string;device:Device;urlASha256:string;urlBSha256:string};
export type JointPolicy={ruleId:'N-05';mappings:Mapping[]}|{ruleId:'F-08';pairs:Pair[]};
export type JointRef={kind:'QUERY_PAGE_DAY';ordinal:number};
export type MismatchGroup=Mapping&{actualUrlSha256:string;refs:[JointRef]};
export type RecurrenceGroup=Pair&{weeks:{weekIndex:number;refs:[JointRef,JointRef]}[]};
export type JointWitness=MismatchGroup|RecurrenceGroup;
export const jointMissing:Record<JointRuleId,string[]>={'N-05':['FULL_QUERY_PAGE_COVERAGE','INTENT_REVIEW','SEMANTIC_CLUSTER_MAP_VALIDATION'],'F-08':['FULL_QUERY_PAGE_COVERAGE','LANGUAGE_REVIEW','SITE_MIGRATION_HISTORY','TOPIC_INTENT_MAP']};
export const jointPositive:Record<JointRuleId,string>={'N-05':'RETAINED_QUERY_PAGE_PLAN_MISMATCH_CANDIDATE','F-08':'RETAINED_QUERY_MULTI_PAGE_REPEATED_VISIBILITY_CANDIDATE'};
export type JointOutcome={verdict:'PARTIAL'|'NO_DATA';reasonCodes:string[];missingSources:string[];refs:JointRef[];jointWitnessGroups:JointWitness[];authorizesMetricPass:false};
const bad=()=>new Error('Некорректная политика или доказательство совместного сохранённого GSC');
function object(v:unknown,keys:readonly string[]){if(!v||typeof v!=='object'||Array.isArray(v))throw bad();const o=v as Record<string,unknown>;if(Object.keys(o).length!==keys.length||keys.some(k=>!Object.prototype.hasOwnProperty.call(o,k)))throw bad();return o}
function sha(v:unknown){if(typeof v!=='string'||!/^[a-f0-9]{64}$/.test(v))throw bad();return v}
function uuid(v:unknown){if(typeof v!=='string'||!/^[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}$/.test(v))throw bad();return v}
function arr<T>(v:unknown,parse:(x:unknown)=>T,min:number,max:number){if(!Array.isArray(v)||v.length<min||v.length>max)throw bad();return v.map(parse)}
const cmp=(a:string,b:string)=>a<b?-1:a>b?1:0;
const unique=(v:string[])=>{if(new Set(v).size!==v.length)throw bad();return v};
function one<T extends string>(v:unknown,allowed:readonly T[]):T{if(typeof v!=='string'||!allowed.includes(v as T))throw bad();return v as T}
function country(v:unknown){if(typeof v!=='string'||!countries.has(v))throw bad();return v}
const market=(o:Record<string,unknown>)=>({querySha256:sha(o.querySha256),country:country(o.country),device:one(o.device,devices)});
const marketFields=['querySha256','country','device'] as const;
const marketKey=(v:{querySha256:string;country:string;device:Device})=>v.querySha256+':'+v.country+':'+v.device;
const pairKey=(v:Pair)=>marketKey(v)+':'+v.urlASha256+':'+v.urlBSha256;
function mapping(o:Record<string,unknown>):Mapping{const expectedUrlSha256=sha(o.expectedUrlSha256),allowedAlternativeUrlSha256=unique(arr(o.allowedAlternativeUrlSha256,sha,0,4)).sort(cmp);if(allowedAlternativeUrlSha256.includes(expectedUrlSha256))throw bad();return {...market(o),expectedUrlSha256,allowedAlternativeUrlSha256}}
function pair(o:Record<string,unknown>,canonicalize:boolean):Pair{let a=sha(o.urlASha256),b=sha(o.urlBSha256);if(a===b||!canonicalize&&a>b)throw bad();if(a>b)[a,b]=[b,a];return {...market(o),urlASha256:a,urlBSha256:b}}
export function normalizeJointPolicies(v:unknown,selected:string[]):JointPolicy[]{
 const list=arr<JointPolicy>(v,x=>{if(!x||typeof x!=='object'||Array.isArray(x))throw bad();const id=(x as Record<string,unknown>).ruleId;if(typeof id!=='string'||!isJointRule(id)||!selected.includes(id))throw bad();
 if(id==='N-05'){const o=object(x,['ruleId','mappings']),mappings=arr(o.mappings,x=>mapping(object(x,[...marketFields,'expectedUrlSha256','allowedAlternativeUrlSha256'])),1,20).sort((a,b)=>cmp(marketKey(a),marketKey(b)));unique(mappings.map(marketKey));return {ruleId:id,mappings}}
 const o=object(x,['ruleId','pairs']),pairs=arr(o.pairs,x=>pair(object(x,[...marketFields,'urlASha256','urlBSha256']),true),1,10).sort((a,b)=>cmp(pairKey(a),pairKey(b)));unique(pairs.map(pairKey));return {ruleId:id,pairs}
 },0,2).sort((a,b)=>cmp(a.ruleId,b.ruleId));unique(list.map(x=>x.ruleId));return list
}
export function checkPolicyMarket(policies:JointPolicy[],source:{country:string;device:Device}|undefined){if(source&&policies.some(p=>(p.ruleId==='N-05'?p.mappings:p.pairs).some(x=>x.country!==source.country||x.device!==source.device)))throw bad()}
function integer(v:unknown,min:number,max:number){if(typeof v!=='number'||!Number.isSafeInteger(v)||v<min||v>max)throw bad();return v}
function ref(v:unknown):JointRef{const o=object(v,['kind','ordinal']);if(o.kind!=='QUERY_PAGE_DAY')throw bad();return {kind:'QUERY_PAGE_DAY',ordinal:integer(o.ordinal,1,1000)}}
export function parseJointWitnessGroups(v:unknown,id:JointRuleId):JointWitness[]{
 const groups=arr<JointWitness>(v,x=>{
 if(id==='N-05'){const o=object(x,[...marketFields,'expectedUrlSha256','allowedAlternativeUrlSha256','actualUrlSha256','refs']),m=mapping(o),actualUrlSha256=sha(o.actualUrlSha256),refs=arr(o.refs,ref,1,1);if(actualUrlSha256===m.expectedUrlSha256||m.allowedAlternativeUrlSha256.includes(actualUrlSha256)||JSON.stringify(o.allowedAlternativeUrlSha256)!==JSON.stringify(m.allowedAlternativeUrlSha256))throw bad();return {...m,actualUrlSha256,refs:[refs[0]!] as [JointRef]}}
 const o=object(x,[...marketFields,'urlASha256','urlBSha256','weeks']),p=pair(o,false),weeks=arr(o.weeks,v=>{const a=object(v,['weekIndex','refs']),refs=arr(a.refs,ref,2,2);return {weekIndex:integer(a.weekIndex,0,7),refs:[refs[0]!,refs[1]!] as [JointRef,JointRef]}},3,3);
 if(weeks.some((w,i)=>i>0&&w.weekIndex<=weeks[i-1]!.weekIndex)||new Set(weeks.flatMap(w=>w.refs.map(r=>r.ordinal))).size!==6)throw bad();return {...p,weeks}
 },0,id==='N-05'?20:10);const keys=groups.map(g=>'actualUrlSha256' in g?marketKey(g):pairKey(g));if(keys.some((k,i)=>i>0&&keys[i-1]!>=k))throw bad();return groups
}
export function jointWitnessRefs(groups:JointWitness[]):JointRef[]{return [...new Set(groups.flatMap(g=>'actualUrlSha256' in g?g.refs.map(r=>r.ordinal):g.weeks.flatMap(w=>w.refs.map(r=>r.ordinal))))].sort((a,b)=>a-b).map<JointRef>(ordinal=>({kind:'QUERY_PAGE_DAY',ordinal}))}
const noData=(id:JointRuleId,reason:string):JointOutcome=>({verdict:'NO_DATA',reasonCodes:[reason],missingSources:[...jointMissing[id],...(reason==='FRESH_COMPATIBLE_JOINT_REQUIRED'?['FRESH_COMPATIBLE_IMPORT']:[])].sort(cmp),refs:[],jointWitnessGroups:[],authorizesMetricPass:false});
const rowRef=(row:Row):JointRef=>({kind:'QUERY_PAGE_DAY',ordinal:row.ordinal});
const rowMarket=(r:Row,m:{querySha256:string;country:string;device:Device})=>r.querySha256===m.querySha256&&r.country===m.country&&r.device===m.device;
export function deriveJointWitnesses(id:JointRuleId,policy:JointPolicy|undefined,receipt:Receipt|null):JointOutcome{
 if(!policy)return noData(id,'JOINT_POLICY_REQUIRED');if(policy.ruleId!==id)throw bad();if(!receipt)return noData(id,'FRESH_COMPATIBLE_JOINT_REQUIRED');
 checkPolicyMarket([policy],receipt);if(receipt.rows.length>1000||receipt.rows.some((r,i)=>r.ordinal!==i+1))throw bad();
 const inventory=new Set(receipt.rows.map(r=>r.urlSha256)),positive=receipt.rows.filter(r=>r.impressions!==null&&r.impressions>0),groups:JointWitness[]=[];let available=0;
 if(policy.ruleId==='N-05'){for(const m of policy.mappings){if(![m.expectedUrlSha256,...m.allowedAlternativeUrlSha256].every(u=>inventory.has(u)))continue;available++;
 const r=positive.filter(r=>rowMarket(r,m)&&r.urlSha256!==m.expectedUrlSha256&&!m.allowedAlternativeUrlSha256.includes(r.urlSha256)).sort((a,b)=>cmp(a.date,b.date)||cmp(a.urlSha256,b.urlSha256)||a.ordinal-b.ordinal)[0];if(r)groups.push({...m,actualUrlSha256:r.urlSha256,refs:[rowRef(r)]})}}
 else{const start=Date.parse(receipt.dateStart);for(const p of policy.pairs){if(!inventory.has(p.urlASha256)||!inventory.has(p.urlBSha256))continue;available++;const weeks:RecurrenceGroup['weeks']=[],rows=positive.filter(r=>rowMarket(r,p));
 for(let k=0;k<8&&weeks.length<3;k++){const bucket=rows.filter(r=>Math.floor((Date.parse(r.date)-start)/604800000)===k).sort((a,b)=>cmp(a.date,b.date)||a.ordinal-b.ordinal),a=bucket.find(r=>r.urlSha256===p.urlASha256),b=bucket.find(r=>r.urlSha256===p.urlBSha256);if(a&&b)weeks.push({weekIndex:k,refs:[rowRef(a),rowRef(b)]})}
 if(weeks.length===3)groups.push({...p,weeks})}}
 if(!available)return noData(id,'JOINT_POLICY_INVENTORY_UNAVAILABLE');if(!groups.length)return noData(id,'NO_RETAINED_JOINT_WITNESS');
 return {verdict:'PARTIAL',reasonCodes:[jointPositive[id]],missingSources:[...jointMissing[id]],refs:jointWitnessRefs(groups),jointWitnessGroups:groups,authorizesMetricPass:false}
}
function day(v:unknown){if(typeof v!=='string'||!/^([0-9]{4})-[0-9]{2}-[0-9]{2}$/.test(v)||v.startsWith('0000')||!Number.isFinite(Date.parse(v+'T00:00:00Z'))||new Date(v+'T00:00:00Z').toISOString().slice(0,10)!==v)throw bad();return v}
function instant(v:unknown){if(typeof v!=='string'||!/^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(?:\.\d{1,9})?Z$/.test(v)||!Number.isFinite(Date.parse(v))||new Date(v).toISOString().slice(0,19)!==v.slice(0,19))throw bad();return v}
function nanos(s:string){const exact=instant(s),fraction=exact.match(/\.(\d+)Z$/)?.[1]??'';return BigInt(Date.parse(exact.slice(0,19)+'Z'))*1000000n+BigInt(fraction.padEnd(9,'0'))}
function count(v:unknown){return v===null?null:integer(v,1,Number.MAX_SAFE_INTEGER)}
function decimal(v:unknown,min:number,max:number){if(v===null)return null;if(typeof v!=='number'||!Number.isFinite(v)||v<min||v>max||Number(v.toFixed(8))!==v)throw bad();return v}
export function parseJointRow(v:unknown,ordinal:number):Row{
 const o=object(v,['ordinal','date','querySha256','urlSha256','country','device','clicks','impressions','ctr','position','zeroEncoded']),clicks=count(o.clicks),impressions=count(o.impressions),ctr=decimal(o.ctr,0.00000001,1),position=decimal(o.position,1,1000000),zeroEncoded=arr<Metric>(o.zeroEncoded,x=>one(x,metrics),0,4),values={CLICKS:clicks,IMPRESSIONS:impressions,CTR:ctr,POSITION:position},c=zeroEncoded.includes('CLICKS')?0:clicks,i=zeroEncoded.includes('IMPRESSIONS')?0:impressions;
 if(o.ordinal!==ordinal||ordinal<1||ordinal>1000||zeroEncoded.some((k,j)=>values[k]!==null||j>0&&metrics.indexOf(zeroEncoded[j-1]!)>=metrics.indexOf(k))||c!==null&&i!==null&&c>i||ctr!==null&&(c===0||i===0))throw bad();
 return {ordinal,date:day(o.date),querySha256:sha(o.querySha256),urlSha256:sha(o.urlSha256),country:country(o.country),device:one(o.device,devices),clicks,impressions,ctr,position,zeroEncoded}
}
export type JointSourceSnapshot={source:typeof jointSource;importId:string;configVersionId:string;sourceVersion:'owner-upload-v1';normalizerRevision:'gsc-query-page-day-csv-v1';bindingRevision:string;normalizedSha256:string;importedAt:string;observationAt:string;ageBasis:'OWNER_DECLARED_REPORT_END';freshness:'FRESH'|'STALE';sourceTrust:'OWNER_UPLOADED_UNVERIFIED';propertySha256:string;expectedDomain:string;propertyKind:'DOMAIN'|'URL_PREFIX';searchType:'WEB';scope:'OVERALL';startDate:string;endDate:string;country:string;device:Device;ownerDeclaredFinal:true;sourceTimeZone:'America/Los_Angeles';grain:'QUERY_PAGE_DAY_COUNTRY_DEVICE';dataStateDeclared:'FINAL';confirmOnlyDeclaredFilters:true;csvFormatRevision:'gsc-query-page-day-fixed-nine-v1';reportedCtrConsistencyVerified:false;populationCoverageKnown:false;authorizesMetricPass:false};
const sourceKeys=['source','importId','configVersionId','sourceVersion','normalizerRevision','bindingRevision','normalizedSha256','importedAt','observationAt','ageBasis','freshness','sourceTrust','propertySha256','expectedDomain','propertyKind','searchType','scope','startDate','endDate','country','device','ownerDeclaredFinal','sourceTimeZone','grain','dataStateDeclared','confirmOnlyDeclaredFilters','csvFormatRevision','reportedCtrConsistencyVerified','populationCoverageKnown','authorizesMetricPass'] as const;
export function parseJointSource(v:unknown,config:string,created:string,maxAge:number):JointSourceSnapshot{
 const o=object(v,sourceKeys),startDate=day(o.startDate),endDate=day(o.endDate),importedAt=instant(o.importedAt),observationAt=instant(o.observationAt),elapsed=nanos(created)-nanos(observationAt),expectedDomain=typeof o.expectedDomain==='string'?o.expectedDomain:'',freshness=one(o.freshness,['FRESH','STALE'] as const);
 const next=new Date(Date.parse(endDate)+86400000).toISOString().slice(0,10),fmt=new Intl.DateTimeFormat('en-US',{timeZone:'America/Los_Angeles',year:'numeric',month:'2-digit',day:'2-digit',hour:'2-digit',minute:'2-digit',second:'2-digit',hourCycle:'h23'}).formatToParts(new Date(observationAt)),part=(k:string)=>fmt.find(p=>p.type===k)?.value,pt=part('year')+'-'+part('month')+'-'+part('day');
 if(o.source!==jointSource||o.configVersionId!==config||o.sourceVersion!=='owner-upload-v1'||o.normalizerRevision!=='gsc-query-page-day-csv-v1'||o.ageBasis!=='OWNER_DECLARED_REPORT_END'||o.sourceTrust!=='OWNER_UPLOADED_UNVERIFIED'||o.searchType!=='WEB'||o.scope!=='OVERALL'||o.ownerDeclaredFinal!==true||o.sourceTimeZone!=='America/Los_Angeles'||o.grain!=='QUERY_PAGE_DAY_COUNTRY_DEVICE'||o.dataStateDeclared!=='FINAL'||o.confirmOnlyDeclaredFilters!==true||o.csvFormatRevision!=='gsc-query-page-day-fixed-nine-v1'||o.reportedCtrConsistencyVerified!==false||o.populationCoverageKnown!==false||o.authorizesMetricPass!==false||canonicalScopeUrl('https://'+expectedDomain+'/').host!==expectedDomain||Date.parse(endDate)-Date.parse(startDate)!==55*86400000||pt!==next||part('hour')!=='00'||part('minute')!=='00'||part('second')!=='00'||nanos(observationAt)%1000000000n!==0n||elapsed<0n||nanos(importedAt)>nanos(created)||nanos(observationAt)>nanos(importedAt)||maxAge<1||maxAge>90||freshness!==(elapsed<=BigInt(maxAge)*86400000000000n?'FRESH':'STALE'))throw bad();
 return {source:jointSource,importId:uuid(o.importId),configVersionId:uuid(config),sourceVersion:'owner-upload-v1',normalizerRevision:'gsc-query-page-day-csv-v1',bindingRevision:sha(o.bindingRevision),normalizedSha256:sha(o.normalizedSha256),importedAt,observationAt,ageBasis:'OWNER_DECLARED_REPORT_END',freshness,sourceTrust:'OWNER_UPLOADED_UNVERIFIED',propertySha256:sha(o.propertySha256),expectedDomain,propertyKind:one(o.propertyKind,['DOMAIN','URL_PREFIX'] as const),searchType:'WEB',scope:'OVERALL',startDate,endDate,country:country(o.country),device:one(o.device,devices),ownerDeclaredFinal:true,sourceTimeZone:'America/Los_Angeles',grain:'QUERY_PAGE_DAY_COUNTRY_DEVICE',dataStateDeclared:'FINAL',confirmOnlyDeclaredFilters:true,csvFormatRevision:'gsc-query-page-day-fixed-nine-v1',reportedCtrConsistencyVerified:false,populationCoverageKnown:false,authorizesMetricPass:false}
}
export async function declarationDigest(r:Receipt):Promise<string>{
 const fields=['gsc-joint-owner-declaration-v1',r.workspaceId,r.projectId,r.configVersionId,r.catalogVersionId,r.expectedDomain,r.propertyKind,r.sitePropertySha256,r.dateStart,r.dateEnd,r.sourceTimeZone,r.searchType,r.scope,r.dataStateDeclared,r.country,r.device,r.grain,r.confirmOnlyDeclaredFilters,r.csvFormatRevision,r.reportedCtrConsistencyVerified],encoder=new TextEncoder(),chunks=fields.map(v=>encoder.encode(String(v))),buf=new Uint8Array(chunks.reduce((n,b)=>n+4+b.length,0)),view=new DataView(buf.buffer);let offset=0;for(const b of chunks){view.setInt32(offset,b.length,false);buf.set(b,offset+4);offset+=4+b.length}return digest(buf)
}
export type VerifiedJoint={imported:ImportRun;declarationSha256:string};
export async function verifyJointImport(imported:ImportRun,expectedWorkspace:string,expectedProject:string):Promise<VerifiedJoint>{const exact=await parseImport(imported,expectedWorkspace,expectedProject);return {imported:exact,declarationSha256:await declarationDigest(exact.receipt)}}
/** Only the exact pinned local receipt, after revalidating all snapshot metadata, can supply witnesses. */
export function pinnedJointReceipt(source:JointSourceSnapshot|undefined,verified:VerifiedJoint|undefined,projectId:string,configVersionId:string,catalogVersionId:string):Receipt|null{
 if(!source){if(verified)throw bad();return null}if(!verified)throw bad();const i=verified.imported,r=i.receipt;
 if(i.status!=='COMMITTED'||i.importId!==source.importId||i.projectId!==projectId||r.projectId!==projectId||r.configVersionId!==configVersionId||i.configVersionId!==configVersionId||source.configVersionId!==configVersionId||r.catalogVersionId!==catalogVersionId||i.previewHash!==r.normalizedSha256||r.normalizedSha256!==source.normalizedSha256||verified.declarationSha256!==source.bindingRevision||nanos(i.createdAt)!==nanos(source.importedAt)||r.sourceVersion!==source.sourceVersion||r.revision!==source.normalizerRevision||r.sourceTrust!==source.sourceTrust||r.expectedDomain!==source.expectedDomain||r.propertyKind!==source.propertyKind||r.sitePropertySha256!==source.propertySha256||r.dateStart!==source.startDate||r.dateEnd!==source.endDate||r.sourceTimeZone!==source.sourceTimeZone||r.searchType!==source.searchType||r.scope!==source.scope||r.dataStateDeclared!==source.dataStateDeclared||source.ownerDeclaredFinal!==true||r.country!==source.country||r.device!==source.device||r.grain!==source.grain||r.confirmOnlyDeclaredFilters!==source.confirmOnlyDeclaredFilters||r.csvFormatRevision!==source.csvFormatRevision||r.reportedCtrConsistencyVerified!==source.reportedCtrConsistencyVerified||r.populationCoverageKnown!==source.populationCoverageKnown||r.authorizesMetricPass!==source.authorizesMetricPass)throw bad();
 return source.freshness==='FRESH'?r:null
}
