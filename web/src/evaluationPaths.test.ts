import {afterEach,describe,it,expect,vi} from 'vitest';
import {parseEvaluationPaths,getEvaluationPaths,pathBadge} from './evaluationPaths';
import {v5RuleIds} from './liveStructurePolicy';
import {supportedStoredRulesV5} from './storedImport';
import {catalogFixture} from './test-fixture';
const live=[...v5RuleIds].sort(),stored=[...supportedStoredRulesV5].sort(),union=[...live,...stored].sort();
const known=[...union,...Array.from({length:184-union.length},(_,i)=>'X-'+(1000+i))],catalog={...catalogFixture,rules:catalogFixture.rules.map((r,i)=>({...r,id:known[i]!}))};
const data={catalogVersionId:catalog.version,totalRules:184,supportedEvaluationPaths:union,supportedEvaluationPathCount:62,liveHttp:{revision:'live-http-audit-v5',ruleIds:live,requiresExplicitEnablement:true},storedImport:{revision:'stored-import-evaluator-v5',ruleIds:stored,requiresStoredEvidence:true},fullRuleCompletionAssumed:false};
afterEach(()=>vi.unstubAllGlobals());
describe('implemented paths are build capability, not audit readiness or authorization',()=>{
 it('exact 62 unique path IDs and catalog version; 35 live and 27 stored, no mutation or parent PASS',()=>{
  const parsed=parseEvaluationPaths(data,catalog);expect(parsed).toEqual(data);expect(parsed.liveHttp.ruleIds).toHaveLength(35);expect(parsed.storedImport.ruleIds).toHaveLength(27);expect(parsed.supportedEvaluationPathCount).toBe(62);expect(catalog.rules.every(r=>r.readiness==='UNIMPLEMENTED')).toBe(true);
  expect(pathBadge(parsed,live[0]!)).toBe('Путь оценки HTTP');expect(pathBadge(parsed,stored[0]!)).toBe('Путь оценки сохранённых импортов');expect(pathBadge(parsed,'X-1000')).toBe('Нет реализованного пути оценки');expect(pathBadge(null,live[0]!)).toBe('Сведения о пути оценки недоступны');
 });
 it('rejects unknown/missing/duplicate/unsorted IDs, false flags, count/revision and extra field, not default zero',()=>{
  for(const bad of [{...data,totalRules:183},{...data,catalogVersionId:'other'},{...data,supportedEvaluationPathCount:0},{...data,supportedEvaluationPaths:[...union].reverse()},{...data,supportedEvaluationPaths:[...union.slice(1),union[1]]},{...data,supportedEvaluationPaths:[...union.slice(1),'X-1000'].sort()},{...data,liveHttp:{...data.liveHttp,ruleIds:[...live.slice(1),stored[0]].sort()}},{...data,liveHttp:{...data.liveHttp,requiresExplicitEnablement:false}},{...data,storedImport:{...data.storedImport,requiresStoredEvidence:false}},{...data,fullRuleCompletionAssumed:true},{...data,revision:'fake'}])expect(()=>parseEvaluationPaths(bad,catalog)).toThrow();
  expect(()=>parseEvaluationPaths(data,{...catalog,rules:catalog.rules.map((r,i)=>i===0?{...r,id:'X-999'}:r)})).toThrow()
 });
 it('authenticated same-origin GET only, no workspace or POST, service unavailable remains error',async()=>{
  const f=vi.fn().mockResolvedValueOnce(new Response(JSON.stringify(data),{status:200,headers:{'content-type':'application/json'}})).mockResolvedValueOnce(new Response('',{status:503}));
  vi.stubGlobal('fetch',f);
  expect(await getEvaluationPaths(catalog,new AbortController().signal)).toEqual(data);
  await expect(getEvaluationPaths(catalog,new AbortController().signal)).rejects.toMatchObject({status:503});
  expect(f.mock.calls.every(args=>args[0]==='/api/v1/catalog/versions/current/evaluation-paths'&&(args[1].method??'GET')==='GET'&&args[1].credentials==='same-origin'&&!new Headers(args[1].headers).has('X-Workspace-Id'))).toBe(true)
 });
});
