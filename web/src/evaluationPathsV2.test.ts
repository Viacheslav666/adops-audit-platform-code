import {afterEach,describe,it,expect,vi} from 'vitest';
import {parseEvaluationPaths,getEvaluationPaths,pathBadge} from './evaluationPaths';
import {parseEvaluationPathsV2,getEvaluationPathsV2,pathBadgeV2} from './evaluationPathsV2';
import {v6RuleIds} from './liveAiRobotsPolicy';
import {v5RuleIds} from './liveStructurePolicy';
import {supportedStoredRulesV5,supportedStoredRulesV10} from './storedImport';
import {catalogFixture} from './test-fixture';
const live=[...v5RuleIds].sort(),stored=[...supportedStoredRulesV5].sort(),legacy=[...live,...stored].sort(),v6=[...v6RuleIds].sort(),storedV10=[...supportedStoredRulesV10].sort(),union=[...v6,...storedV10,'M-V1'].sort();
const known=[...union,...Array.from({length:184-union.length},(_,i)=>'X-'+(1000+i))],catalog={...catalogFixture,rules:catalogFixture.rules.map((r,i)=>({...r,id:known[i]!}))};
const v1={catalogVersionId:catalog.version,totalRules:184,supportedEvaluationPaths:legacy,supportedEvaluationPathCount:62,liveHttp:{revision:'live-http-audit-v5',ruleIds:live,requiresExplicitEnablement:true},storedImport:{revision:'stored-import-evaluator-v5',ruleIds:stored,requiresStoredEvidence:true},fullRuleCompletionAssumed:false};
const data={...v1,contractRevision:'evaluation-paths-v2',supportedEvaluationPaths:union,supportedEvaluationPathCount:76,liveHttp:{revision:'live-http-audit-v6',ruleIds:v6,requiresExplicitEnablement:true},storedImport:{revision:'stored-import-evaluator-v10',ruleIds:storedV10,requiresStoredEvidence:true},storedGeoSample:{revision:'elmo-local-observed-sample-v1',ruleIds:['M-V1'],requiresStoredEvidence:true,authorizesMetricPass:false}};
afterEach(()=>vi.unstubAllGlobals());
describe('evaluation capability v2: separate local GEO path, no new PASS/readiness claim',()=>{
 it('exact 76/184 union; old 62/184 shape remains independently readable and M-V1 is not stored evaluator v5',()=>{
  const parsed=parseEvaluationPathsV2(data,catalog);expect(parsed).toEqual(data);expect(parsed.liveHttp.ruleIds).toHaveLength(38);expect(parsed.storedImport.ruleIds).toHaveLength(37);expect(parsed.storedGeoSample.ruleIds).toEqual(['M-V1']);expect(parsed.storedGeoSample.authorizesMetricPass).toBe(false);expect(catalog.rules.every(r=>r.readiness==='UNIMPLEMENTED')).toBe(true);
  expect(pathBadgeV2(parsed,'M-61')).toBe('Путь оценки HTTP');expect(pathBadgeV2(parsed,'M-62')).toBe('Путь оценки HTTP');expect(pathBadgeV2(parsed,'F-01')).toBe('Путь оценки HTTP');expect(pathBadgeV2(parsed,'N-17')).toBe('Путь оценки сохранённых импортов');expect(pathBadgeV2(parsed,'F-07')).toBe('Путь оценки сохранённых импортов');expect(pathBadgeV2(parsed,'N-05')).toBe('Путь оценки сохранённых импортов');expect(pathBadgeV2(parsed,'F-08')).toBe('Путь оценки сохранённых импортов');expect(pathBadgeV2(parsed,'M-13')).toBe('Путь оценки сохранённых импортов');expect(pathBadgeV2(parsed,'M-14')).toBe('Путь оценки сохранённых импортов');expect(pathBadgeV2(parsed,'M-17')).toBe('Путь оценки сохранённых импортов');expect(pathBadgeV2(parsed,'M-V7')).toBe('Путь оценки сохранённых импортов');expect(pathBadgeV2(parsed,'F-17')).toBe('Путь оценки сохранённых импортов');expect(pathBadgeV2(parsed,'S-04')).toBe('Путь оценки сохранённых импортов');expect(pathBadgeV2(parsed,'M-V1')).toBe('Путь оценки локальной GEO-выборки');expect(pathBadgeV2(parsed,live[0]!)).toBe('Путь оценки HTTP');expect(pathBadgeV2(parsed,stored[0]!)).toBe('Путь оценки сохранённых импортов');expect(pathBadgeV2(parsed,'X-1000')).toBe('Нет реализованного пути оценки');expect(pathBadgeV2(null,'M-V1')).toBe('Сведения о пути оценки недоступны');
  const old=parseEvaluationPaths(v1,catalog);expect(old).toEqual(v1);expect(pathBadge(old,'M-V1')).toBe('Нет реализованного пути оценки');expect(()=>parseEvaluationPaths(data,catalog)).toThrow();expect(()=>parseEvaluationPathsV2(v1,catalog)).toThrow()
 });
 it('rejects malformed or forged GEO union, flag, revision or legacy path drift',()=>{
  const geo=data.storedGeoSample;
  for(const bad of [{...data,contractRevision:'evaluation-paths-v1'},{...data,totalRules:183},{...data,supportedEvaluationPathCount:68},{...data,supportedEvaluationPaths:legacy},{...data,supportedEvaluationPaths:[...union,'M-V1'].sort()},{...data,supportedEvaluationPaths:[...union].reverse()},{...data,supportedEvaluationPaths:[...union.filter(x=>x!=='M-V1'),'X-1000'].sort()},{...data,storedGeoSample:{...geo,ruleIds:['X-1000']}},{...data,storedGeoSample:{...geo,ruleIds:['M-V1','M-V1']}},{...data,storedGeoSample:{...geo,revision:'bad'}},{...data,storedGeoSample:{...geo,requiresStoredEvidence:false}},{...data,storedGeoSample:{...geo,authorizesMetricPass:true}},{...data,storedGeoSample:{...geo,extra:'raw'}},{...data,storedImport:{...data.storedImport,ruleIds:[...stored.slice(1),'M-V1'].sort()}},{...data,fullRuleCompletionAssumed:true},{...data,liveHttp:v1.liveHttp},{...data,liveHttp:{...data.liveHttp,ruleIds:[...v6.filter(id=>id!=='F-01'),'X-1000'].sort()}},{...data,storedImport:v1.storedImport},{...data,storedImport:{...data.storedImport,ruleIds:[...storedV10.filter(id=>id!=='F-07'),'X-1000'].sort()}},{...data,extra:'raw'}])expect(()=>parseEvaluationPathsV2(bad,catalog)).toThrow();
  for(const id of ['M-V1','M-61','M-62','F-01','N-17','F-07','N-05','F-08','M-13','M-14','M-17','S-04','M-V7','F-17'])expect(()=>parseEvaluationPathsV2(data,{...catalog,rules:catalog.rules.map(r=>r.id===id?{...r,id:'X-999'}:r)})).toThrow()
 });
 it('GET v2 separately, no fallback on unavailable v2; v1 endpoint still supported for historical readers',async()=>{
  const f=vi.fn().mockResolvedValueOnce(Response.json(data)).mockResolvedValueOnce(new Response('',{status:503})).mockResolvedValueOnce(Response.json(v1));vi.stubGlobal('fetch',f);
  expect(await getEvaluationPathsV2(catalog,new AbortController().signal)).toEqual(data);
  await expect(getEvaluationPathsV2(catalog,new AbortController().signal)).rejects.toMatchObject({status:503});
  expect(await getEvaluationPaths(catalog,new AbortController().signal)).toEqual(v1);
  expect(f.mock.calls.map(args=>args[0])).toEqual(['/api/v1/catalog/versions/current/evaluation-paths/v2','/api/v1/catalog/versions/current/evaluation-paths/v2','/api/v1/catalog/versions/current/evaluation-paths']);
  expect(f.mock.calls.every(args=>(args[1].method??'GET')==='GET'&&args[1].credentials==='same-origin'&&!new Headers(args[1].headers).has('X-Workspace-Id'))).toBe(true)
 });
});
