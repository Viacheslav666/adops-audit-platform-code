import {describe,it,expect} from 'vitest';
import {catalogFixture} from './test-fixture';
import {parseCatalog} from './model';
import {parseEvaluationPathsV2} from './evaluationPathsV2';
import {v6RuleIds} from './liveAiRobotsPolicy';
import {supportedStoredRulesV27} from './storedImport';
import {presetCommitment,type PresetCapability} from './storedPreset';
import {buildPlanningPreset,planningMembership,fixtureMembership,verifyPlanningApply,modeStrategy,type PlanningMode,type PlanningSelector} from './planningPreset';
const stored=[...supportedStoredRulesV27].sort(),live=[...v6RuleIds].sort(),union=[...live,...stored,'M-V1','N-49'].sort();
const known=[...union,...Array.from({length:184-union.length},(_,i)=>'X-'+(2000+i))];
const catalog=parseCatalog({...catalogFixture,rules:catalogFixture.rules.map((r,i)=>({...r,id:known[i]!,section:i%3===0?'ALL':i%3===1?'Synthetic alpha':'Synthetic beta',title:'Synthetic '+(i+1)}))});
const value=parseEvaluationPathsV2({catalogVersionId:catalog.version,totalRules:184,supportedEvaluationPaths:union,supportedEvaluationPathCount:union.length,
 liveHttp:{revision:'live-http-audit-v6',ruleIds:live,requiresExplicitEnablement:true},storedImport:{revision:'stored-import-evaluator-v27',ruleIds:stored,requiresStoredEvidence:true},fullRuleCompletionAssumed:false,contractRevision:'evaluation-paths-v2',
 storedGeoSample:{revision:'elmo-local-observed-sample-v2',ruleIds:['M-V1','N-49'],requiresStoredEvidence:true,authorizesMetricPass:false}},catalog);
const paths:PresetCapability={kind:'ready',value,catalog,generation:1},unknown:PresetCapability={kind:'unavailable'};
const plan:PlanningMode={mode:'PLAN_ONLY'},prep:PlanningMode={mode:'PREPARATION_ONLY'};
const manifest={id:'synthetic-fixture',revision:'synthetic-v1',sha256:'a'.repeat(64),label:'Synthetic only',supportedRuleIds:[known.at(-1)!,stored[0]!]};
const fixture:PlanningMode={mode:'FIXTURE_ONLY',fixtureId:manifest.id,manifest};
const all:PlanningSelector={section:{kind:'all'},mode:'ALL',strategy:'ALL_MATCHING'};
const strategy=(mode:PlanningMode)=>({...all,strategy:modeStrategy(mode.mode)});
describe('UI11 planning-only additive presets, separate execution contexts',()=>{
 it('PLAN_ONLY future union membership advisory preserves existing unsupported rules and exact catalog order',()=>{
  const existing=[known.at(-1)!,union[1]!,union[0]!],old=JSON.stringify(existing);
  const p=buildPlanningPreset(catalog,paths,plan,strategy(plan),existing);
  expect(planningMembership(catalog,paths,plan)).toEqual(union);expect(p.includedIds).toContain('N-49');
  expect(p.matchedIds).toEqual(known);expect(p.includedIds).toEqual(union);expect(p.excludedIds).toEqual(known.slice(union.length));
  expect(p.duplicateIds).toEqual(union.slice(0,2));expect(p.previousIds).toEqual(existing);expect(p.additionIds).toEqual(union.slice(2));expect(p.nextIds).toEqual([...existing,...union.slice(2)]);
  expect(JSON.stringify(existing)).toBe(old);expect(p.canApply).toBe(true);
  const none=buildPlanningPreset(catalog,paths,plan,strategy(plan),union);expect(none.canApply).toBe(false);expect(none.nextIds).toEqual(union)
 });
 it('PREPARATION_ONLY HTTP paths only, no GEO/stored union or permission inference',()=>{
  expect(planningMembership(catalog,paths,prep)).toEqual(live);
  const p=buildPlanningPreset(catalog,paths,prep,strategy(prep),['M-V1',stored[0]!]);
  expect(p.includedIds).toEqual(live);expect(p.excludedIds).toContain('M-V1');expect(p.excludedIds).toContain('N-49');expect(p.nextIds.slice(0,2)).toEqual(['M-V1',stored[0]!]);
  expect(p.nextIds).toEqual(['M-V1',stored[0]!,...live]);
  for(const mode of [plan,prep,fixture])for(const other of [plan,prep,fixture].filter(x=>x.mode!==mode.mode))expect(()=>buildPlanningPreset(catalog,paths,mode,strategy(other),[])).toThrow()
 });
 it('fixture uses exactly the explicitly chosen manifest independent of failed or malformed v2, no fallback',()=>{
  for(const cap of [paths,unknown,{kind:'loading'} as const]){
   expect(planningMembership(catalog,cap,fixture)).toEqual(manifest.supportedRuleIds);const existing=['M-V1',live[0]!];
   const p=buildPlanningPreset(catalog,cap,fixture,strategy(fixture),existing);
   expect(p.includedIds).toEqual(known.filter(id=>manifest.supportedRuleIds.includes(id)));expect(p.excludedIds).toContain(live[0]);expect(p.previousIds).toEqual(existing);expect(p.nextIds).toEqual([...existing,...p.includedIds]);
  }
  for(const bad of [null,{...manifest,id:'foreign'},{...manifest,revision:''},{...manifest,sha256:'bad'},{...manifest,supportedRuleIds:['X-999999']},{...manifest,supportedRuleIds:[stored[0]!,stored[0]!]},{...manifest,supportedRuleIds:new Array<string>(1)}]){
   const mode:PlanningMode={mode:'FIXTURE_ONLY',fixtureId:manifest.id,manifest:bad};
   expect(fixtureMembership(catalog,manifest.id,bad)).toBeNull();expect(planningMembership(catalog,paths,mode)).toBeNull();
   expect(()=>buildPlanningPreset(catalog,paths,mode,strategy(mode),[])).toThrow();
   const p=buildPlanningPreset(catalog,paths,mode,all,[]);expect(p.matchedSupportedIds).toBeNull();expect(p.matchedUnsupportedIds).toBeNull();expect(p.includedIds).toEqual(known)
  }
  const empty={...manifest,supportedRuleIds:[]};expect(fixtureMembership(catalog,manifest.id,empty)).toEqual([]);expect(buildPlanningPreset(catalog,unknown,{...fixture,manifest:empty},strategy(fixture),[]).canApply).toBe(false)
 });
 it('unknown capability remains null not empty, exact catalog identity and retry generation',()=>{
  for(const cap of [unknown,{kind:'loading'} as const,{...paths,catalog:structuredClone(catalog)},{...paths,generation:-1},{...paths,value:{...value,supportedEvaluationPathCount:0}}]){
   for(const mode of [plan,prep]){
    const p=buildPlanningPreset(catalog,cap,mode,all,[]);expect(p.matchedSupportedIds).toBeNull();expect(p.matchedUnsupportedIds).toBeNull();expect(p.includedIds).toEqual(known);expect(()=>buildPlanningPreset(catalog,cap,mode,strategy(mode),[])).toThrow()
   }
  }
 });
 it('tagged literal ALL distinct from all-sections, mode filter and strict malformed inputs',()=>{
  const selector:PlanningSelector={...all,section:{kind:'section',value:'ALL'},mode:'AUTO'},matched=catalog.rules.filter(r=>r.section==='ALL'&&r.mode==='AUTO').map(r=>r.id);
  expect(buildPlanningPreset(catalog,paths,plan,selector,[]).matchedIds).toEqual(matched);expect(buildPlanningPreset(catalog,paths,plan,all,[]).matchedIds).toEqual(known);
  for(const bad of [{...all,section:{kind:'section',value:'not-present'}},{...all,section:{kind:'all',value:'ALL'}},{...all,mode:'all'},{...all,strategy:'STORED_PATH_ONLY'}])expect(()=>buildPlanningPreset(catalog,paths,plan,bad as PlanningSelector,[])).toThrow();
  for(const old of [['X-999999'],[known[0]!,known[0]!],new Array<string>(1)])expect(()=>buildPlanningPreset(catalog,paths,plan,all,old)).toThrow();
  for(const bad of [{...catalog,version:'unknown'},{...catalog,rules:catalog.rules.slice(1)},{...catalog,rules:[...catalog.rules.slice(0,-1),catalog.rules[0]!]}])expect(()=>buildPlanningPreset(bad,paths,plan,all,[])).toThrow()
 });
 it('apply requires exact fresh context, no-op/changed selector/foreign membership/blocked flags fail closed',()=>{
  const existing=[known.at(-1)!],selector=strategy(fixture),p=buildPlanningPreset(catalog,paths,fixture,selector,existing);
  const base={workspace:'synthetic',project:'project',config:'cfg',actor:'fixture-owner',role:'OWNER',catalog:catalog.version,mode:fixture,selected:existing,plan:{id:'plan'},ack:true,pending:null,recovered:true,locked:false,busy:false,storageFault:false,setupDisabled:false,ambiguous:false,scope:'scope',claim:'PENDING',generation:1};
  const context=presetCommitment(base);
  expect(verifyPlanningApply(catalog,paths,fixture,selector,existing,context,context,p.nextIds,false)).toEqual(p.nextIds);
  for(const patch of [{role:'VIEWER'},{actor:'other'},{config:'changed'},{scope:'changed'},{claim:'REVOKED'},{pending:{id:'pending'}},{recovered:false},{locked:true},{busy:true},{storageFault:true},{setupDisabled:true},{ambiguous:true},{ack:false},{generation:2},{mode:{...fixture,manifest:{...manifest,sha256:'b'.repeat(64)}}}]){
   expect(verifyPlanningApply(catalog,paths,fixture,selector,existing,presetCommitment({...base,...patch}),context,p.nextIds,false)).toBeNull()
  }
  expect(verifyPlanningApply(catalog,paths,fixture,selector,existing,context,context,p.nextIds,true)).toBeNull();
  expect(verifyPlanningApply(catalog,paths,fixture,selector,existing,null,context,p.nextIds,false)).toBeNull();
  expect(verifyPlanningApply(catalog,paths,fixture,selector,existing,context,context,[...p.nextIds].reverse(),false)).toBeNull();
  expect(verifyPlanningApply(catalog,paths,fixture,selector,p.nextIds,context,context,p.nextIds,false)).toBeNull();
  expect(verifyPlanningApply(catalog,paths,fixture,strategy(prep),existing,context,context,p.nextIds,false)).toBeNull()
 })
});
