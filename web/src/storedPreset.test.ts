import {describe,it,expect} from 'vitest';
import {catalogFixture} from './test-fixture';
import {parseCatalog,type Catalog} from './model';
import {parseEvaluationPathsV2} from './evaluationPathsV2';
import {v6RuleIds} from './liveAiRobotsPolicy';
import {supportedStoredRulesV28,planRequest,evaluatorForPlan,supportedForPlan,type SourceSelection} from './storedImport';
import {buildStoredPreset,currentStoredPaths,presetSections,presetAdvisory,presetCommitment,F17_BLOCKER,CANONRY_BLOCKER,type PresetCapability,type PresetSelector,type PresetTransitions} from './storedPreset';
const stored:string[]=[...supportedStoredRulesV28].sort(),live=[...v6RuleIds].sort(),union=[...live,...stored,'M-V1','N-49'].sort();
const known=[...union,...Array.from({length:184-union.length},(_,i)=>'X-'+(1000+i))];
// All test sections/titles synthetic, not a catalog export. Literal ALL is a distinct section.
const catalog=parseCatalog({...catalogFixture,rules:catalogFixture.rules.map((r,i)=>({...r,id:known[i]!,section:i%3===0?'ALL':i%3===1?'Synthetic alpha':'Synthetic beta',title:'Synthetic '+(i+1)}))});
const value=parseEvaluationPathsV2({catalogVersionId:catalog.version,totalRules:184,supportedEvaluationPaths:union,supportedEvaluationPathCount:union.length,
 liveHttp:{revision:'live-http-audit-v6',ruleIds:live,requiresExplicitEnablement:true},storedImport:{revision:'stored-import-evaluator-v28',ruleIds:stored,requiresStoredEvidence:true},fullRuleCompletionAssumed:false,contractRevision:'evaluation-paths-v2',
 storedGeoSample:{revision:'elmo-local-observed-sample-v2',ruleIds:['M-V1','N-49'],requiresStoredEvidence:true,authorizesMetricPass:false}},catalog);
const paths:PresetCapability={kind:'ready',value,catalog,generation:1};
const empty:PresetTransitions={elmoChoice:'',elmoManual:'',leaderHashes:'',canonryChoice:'',canonryManual:''};
const all:PresetSelector={section:{kind:'all'},mode:'ALL',strategy:'ALL_MATCHING'};
const unavailable:PresetCapability={kind:'unavailable'};
const uuid='00000000-0000-0000-0000-000000000001',cfg='00000000-0000-0000-0000-000000000002';
const sources:SourceSelection[]=[{source:'CANONRY',importId:uuid}];
describe('UI10 exact catalog-driven additive preset, advisory only',()=>{
 it('tagged literal ALL and explicit all-sections, exact catalog order and catalog mode filter',()=>{
  expect(presetSections(catalog)).toEqual(['ALL','Synthetic alpha','Synthetic beta']);
  const sel:PresetSelector={section:{kind:'section',value:'ALL'},mode:'AUTO',strategy:'ALL_MATCHING'};
  const matched=catalog.rules.filter(r=>r.section==='ALL'&&r.mode==='AUTO').map(r=>r.id);
  const old=[known.at(-1)!,matched[1]!,matched[0]!],before=JSON.stringify(old);
  const p=buildStoredPreset(catalog,paths,sel,old,empty);
  expect(p.matchedIds).toEqual(matched);expect(p.includedIds).toEqual(matched);expect(p.duplicateIds).toEqual(matched.slice(0,2));expect(p.previousIds).toEqual(old);
  expect(p.additionIds).toEqual(matched.slice(2));expect(p.nextIds).toEqual([...old,...matched.slice(2)]);expect(p.excludedIds).toEqual([]);expect(JSON.stringify(old)).toBe(before);
  expect(buildStoredPreset(catalog,paths,all,[],empty).matchedIds).toEqual(known);
  const exact=buildStoredPreset(catalog,paths,{...all,section:{kind:'section',value:'ALL'}},[],empty);
  expect(exact.matchedIds).toEqual(catalog.rules.filter(r=>r.section==='ALL').map(r=>r.id))
 });
 it('path-only excludes exact stored-path unsupported, never removes previous unsupported/live/GEO',()=>{
  const existing=['M-V1',live[0]!,known.at(-1)!],p=buildStoredPreset(catalog,paths,{...all,strategy:'STORED_PATH_ONLY'},existing,empty);
  const included=known.filter(id=>stored.includes(id)),excluded=known.filter(id=>!stored.includes(id));
  expect(p.matchedSupportedIds).toEqual(included);expect(p.matchedUnsupportedIds).toEqual(excluded);
  expect(p.includedIds).toEqual(included);expect(p.excludedIds).toEqual(excluded);expect(p.nextIds).toEqual([...existing,...included]);expect(p.canApply).toBe(true);
  expect(p.excludedIds).toContain('M-V1');expect(p.excludedIds).toContain('N-49');expect(p.nextIds).toContain('M-V1');
  const noOp=buildStoredPreset(catalog,paths,{...all,strategy:'STORED_PATH_ONLY'},included,empty);
  expect(noOp.additionIds).toEqual([]);expect(noOp.nextIds).toEqual(included);expect(noOp.canApply).toBe(false)
 });
 it('loading, unavailable, stale provenance or malformed ready always unknown; no fallback or fake zero',()=>{
  const badStates:PresetCapability[]=[{kind:'loading'},unavailable,{...paths,catalog:structuredClone(catalog)},{...paths,generation:-1},
   {...paths,value:{...value,storedImport:{...value.storedImport,ruleIds:[...stored.slice(1),'M-V1'].sort()}}}];
  for(const state of badStates){
   expect(currentStoredPaths(catalog,state)).toBeNull();
   const p=buildStoredPreset(catalog,state,all,[],empty);expect(p.matchedSupportedIds).toBeNull();expect(p.matchedUnsupportedIds).toBeNull();expect(p.includedIds).toEqual(known);
   expect(()=>buildStoredPreset(catalog,state,{...all,strategy:'STORED_PATH_ONLY'},[],empty)).toThrow()
  }
  expect(currentStoredPaths(catalog,paths)).toEqual(value)
 });
 it('invalid catalog/selector/duplicate/unknown selection fails closed; valid empty match cannot apply',()=>{
  for(const invalidCatalog of [{...catalog,version:'unknown'},{...catalog,rules:catalog.rules.slice(1)},{...catalog,rules:[...catalog.rules.slice(0,-1),catalog.rules[0]!]}])expect(()=>buildStoredPreset(invalidCatalog,paths,all,[],empty)).toThrow();
  for(const selector of [{...all,section:{kind:'section',value:'missing'}},{...all,section:{kind:'all',value:'ALL'}},{...all,mode:'all'},{...all,strategy:'unknown'}])expect(()=>buildStoredPreset(catalog,paths,selector as PresetSelector,[],empty)).toThrow();
  for(const old of [['X-999999'],[known[0]!,known[0]!]])expect(()=>buildStoredPreset(catalog,paths,all,old,empty)).toThrow();
  expect(()=>buildStoredPreset(catalog,paths,all,[],{...empty,leaderHashes:null} as unknown as PresetTransitions)).toThrow();
  const manualSection=catalog.rules.find(r=>r.mode==='MANUAL')!.section,other=presetSections(catalog).find(s=>s!==manualSection)!;
  const noMatch=buildStoredPreset(catalog,paths,{section:{kind:'section',value:other},mode:'MANUAL',strategy:'ALL_MATCHING'},[known[0]!],empty);
  expect(noMatch.matchedIds).toEqual([]);expect(noMatch.canApply).toBe(false);expect(noMatch.nextIds).toEqual([known[0]!])
 });
 it('F17 and Canonry newly activated transitions block entire apply including whitespace, never clear or drop; already active preserved',()=>{
  const transitionCases:[PresetTransitions,readonly string[]][]=[
   [{...empty,elmoChoice:uuid},[F17_BLOCKER]],[{...empty,elmoManual:' '},[F17_BLOCKER]],[{...empty,leaderHashes:' '},[F17_BLOCKER]],
   [{...empty,canonryChoice:uuid},[CANONRY_BLOCKER]],[{...empty,canonryManual:' '},[CANONRY_BLOCKER]],
   [{...empty,elmoChoice:uuid,canonryChoice:uuid},[F17_BLOCKER,CANONRY_BLOCKER]]];
  for(const [input,blockers] of transitionCases){const before=JSON.stringify(input),p=buildStoredPreset(catalog,paths,all,[],input);expect(p.blockers).toEqual(blockers);expect(p.canApply).toBe(false);expect(p.additionIds).toEqual(known);expect(p.nextIds).toContain('F-17');expect(p.nextIds).toContain('M-76');expect(JSON.stringify(input)).toBe(before)}
  expect(buildStoredPreset(catalog,paths,all,[],empty).canApply).toBe(true);
  const active=buildStoredPreset(catalog,paths,all,['F-17','M-76'],{...empty,elmoChoice:uuid,leaderHashes:'a'.repeat(64),canonryChoice:uuid,canonryManual:uuid});
  expect(active.blockers).toEqual([]);expect(active.canApply).toBe(true);expect(active.nextIds.slice(0,2)).toEqual(['F-17','M-76'])
 });
 it('prospective actual evaluator revision membership and real planRequest advisory with preserved mixed NO_DATA semantics',()=>{
  const ids=['M-07','M-05','X-1000'];let calls=0;
  const advisory=presetAdvisory(sources,ids,selected=>{calls++;return planRequest(cfg,selected,sources,30,[],known)});
  const rev=evaluatorForPlan(sources,ids),set=new Set(supportedForPlan(sources,ids,rev));
  expect(advisory.revision).toBe(rev);expect(advisory.admittedIds).toEqual(ids.filter(id=>set.has(id)));expect(advisory.notAdmittedIds).toEqual(ids.filter(id=>!set.has(id)));expect(advisory.requestFormed).toBe(true);expect(calls).toBe(1);
  // M-07 only with no compatible HAR is invalid request, but rule selection itself remains allowed.
  expect(presetAdvisory(sources,['M-07'],selected=>planRequest(cfg,selected,sources,30,[],known)).requestFormed).toBe(false);
  expect(presetAdvisory(sources,['F-17'],selected=>planRequest(cfg,selected,sources,30,[],known)).requestFormed).toBe(false);
  expect(presetAdvisory(sources,ids,()=>null).requestFormed).toBe(false);
  expect(presetAdvisory(sources,ids,()=>{throw Error('private input')}).requestFormed).toBe(false);
  expect(presetAdvisory(sources,ids,()=>planRequest(cfg,['M-05'],sources,30,[],known)).requestFormed).toBe(false);
  expect(presetAdvisory([{source:'CANONRY',importId:'bad'}],ids,()=>{throw Error('not called')})).toEqual({revision:null,admittedIds:null,notAdmittedIds:null,requestFormed:false});
  expect(presetAdvisory([],ids,selected=>planRequest(cfg,selected,[],30,[],known)).requestFormed).toBe(false);
  expect(buildStoredPreset(catalog,unavailable,all,[],empty).canApply).toBe(true)
 });
 it('stable structured commitment preserves arrays/order, exact transitions, scope/generation/verified/draft/pending flags and undefined',()=>{
  const state={scope:{workspaceId:uuid,projectId:cfg,config:cfg,actor:'synthetic-owner',role:'OWNER',catalogVersion:catalog.version},generation:1,selected:['M-05','M-07'],sources,verified:{har:null},hashes:'',leaderHashes:'',policyDrafts:[],maxAge:'30',pending:null,busy:false,confirmed:false};
  const fixed=presetCommitment(state);expect(presetCommitment({...state,scope:{...state.scope}})).toBe(fixed);
  for(const changed of [{...state,scope:{...state.scope,actor:'other'}},{...state,scope:{...state.scope,role:'VIEWER'}},{...state,generation:2},{...state,selected:[...state.selected].reverse()},{...state,verified:{har:{id:uuid}}},{...state,hashes:' '},{...state,maxAge:'31'},{...state,busy:true},{...state,pending:{id:uuid}},{...state,confirmed:true}])expect(presetCommitment(changed)).not.toBe(fixed);
  expect(presetCommitment({a:1,b:2})).toBe(presetCommitment({b:2,a:1}));expect(presetCommitment({a:undefined})).not.toBe(presetCommitment({}));expect(presetCommitment({a:null})).not.toBe(presetCommitment({a:undefined}));
  const circular:Record<string,unknown>={};circular.self=circular;expect(()=>presetCommitment(circular)).toThrow();expect(()=>presetCommitment(new Date())).toThrow()
 })
 it('V18 capability adds only the rule, never the source; advisory remains unformed until explicit compatible source, detail generation changes commitment',()=>{
  const existing=['M-07'],trafficSelector:PresetSelector={section:{kind:'section',value:catalog.rules.find(r=>r.id==='M-65')!.section},mode:'ALL',strategy:'STORED_PATH_ONLY'},preview=buildStoredPreset(catalog,paths,trafficSelector,existing,empty);
  expect(preview.includedIds).toContain('M-65');expect(preview.previousIds).toEqual(existing);
  const none:SourceSelection[]=[],traffic:SourceSelection={source:'CANONRY_TRAFFIC_EVENTS_OWNER',importId:uuid};
  const missing=presetAdvisory(none,['M-65'],ids=>planRequest(cfg,ids,none,30,[],known));expect(missing.revision).toBe('stored-import-evaluator-v18');expect(missing.requestFormed).toBe(false);
  const chosen=presetAdvisory([traffic],['M-65'],ids=>planRequest(cfg,ids,[traffic],30,[],known));expect(chosen.requestFormed).toBe(true);
  const state={choice:uuid,detailGeneration:'generation:1',verified:{source:'CANONRY_TRAFFIC_EVENTS_OWNER',importId:uuid}};expect(presetCommitment(state)).not.toBe(presetCommitment({...state,detailGeneration:'generation:2'}));expect(presetCommitment(state)).not.toBe(presetCommitment({...state,verified:null}))
 });
 it('V20 capability adds only the rule, never the source; advisory remains unformed until explicit compatible source, detail generation changes commitment',()=>{
  const existing=['M-07'],passagesSelector:PresetSelector={section:{kind:'section',value:catalog.rules.find(r=>r.id==='F-06')!.section},mode:'ALL',strategy:'STORED_PATH_ONLY'},preview=buildStoredPreset(catalog,paths,passagesSelector,existing,empty);
  expect(preview.includedIds).toContain('F-06');expect(preview.previousIds).toEqual(existing);
  const none:SourceSelection[]=[],passages:SourceSelection={source:'ELMO_ARTICLE_PASSAGES_OWNER',importId:uuid};
  const missing=presetAdvisory(none,['F-06'],ids=>planRequest(cfg,ids,none,30,[],known));expect(missing.revision).toBe('stored-import-evaluator-v20');expect(missing.requestFormed).toBe(false);
  const chosen=presetAdvisory([passages],['F-06'],ids=>planRequest(cfg,ids,[passages],30,[],known));expect(chosen.requestFormed).toBe(true);
  const state={choice:uuid,detailGeneration:'generation:1',verified:{source:'ELMO_ARTICLE_PASSAGES_OWNER',importId:uuid}};expect(presetCommitment(state)).not.toBe(presetCommitment({...state,detailGeneration:'generation:2'}));expect(presetCommitment(state)).not.toBe(presetCommitment({...state,verified:null}))
 });
 it('V21 capability adds only the rule, never the source; advisory remains unformed until explicit compatible source, detail generation changes commitment',()=>{
  const existing=['M-07'],videoSelector:PresetSelector={section:{kind:'section',value:catalog.rules.find(r=>r.id==='M-68')!.section},mode:'ALL',strategy:'STORED_PATH_ONLY'},preview=buildStoredPreset(catalog,paths,videoSelector,existing,empty);
  expect(preview.includedIds).toContain('M-68');expect(preview.previousIds).toEqual(existing);
  const none:SourceSelection[]=[],video:SourceSelection={source:'HAR_VIDEO_RESPONSE_OWNER',importId:uuid};
  const missing=presetAdvisory(none,['M-68'],ids=>planRequest(cfg,ids,none,30,[],known));expect(missing.revision).toBe('stored-import-evaluator-v21');expect(missing.requestFormed).toBe(false);
  const chosen=presetAdvisory([video],['M-68'],ids=>planRequest(cfg,ids,[video],30,[],known));expect(chosen.requestFormed).toBe(true);
  const state={choice:uuid,detailGeneration:'generation:1',verified:{source:'HAR_VIDEO_RESPONSE_OWNER',importId:uuid}};expect(presetCommitment(state)).not.toBe(presetCommitment({...state,detailGeneration:'generation:2'}));expect(presetCommitment(state)).not.toBe(presetCommitment({...state,verified:null}))
 })
 it('V22 capability adds only the rule, never the source; advisory remains unformed until explicit compatible source, detail generation changes commitment',()=>{
  const existing=['M-07'],manifestSelector:PresetSelector={section:{kind:'section',value:catalog.rules.find(r=>r.id==='S-01')!.section},mode:'ALL',strategy:'STORED_PATH_ONLY'},preview=buildStoredPreset(catalog,paths,manifestSelector,existing,empty);
  expect(preview.includedIds).toContain('S-01');expect(preview.previousIds).toEqual(existing);
  const none:SourceSelection[]=[],manifest:SourceSelection={source:'ELMO_AUDIT_MANIFEST_OWNER',importId:uuid};
  const missing=presetAdvisory(none,['S-01'],ids=>planRequest(cfg,ids,none,30,[],known));expect(missing.revision).toBe('stored-import-evaluator-v22');expect(missing.requestFormed).toBe(false);
  const chosen=presetAdvisory([manifest],['S-01'],ids=>planRequest(cfg,ids,[manifest],30,[],known));expect(chosen.requestFormed).toBe(true);
  const state={choice:uuid,detailGeneration:'generation:1',verified:{source:'ELMO_AUDIT_MANIFEST_OWNER',importId:uuid}};expect(presetCommitment(state)).not.toBe(presetCommitment({...state,detailGeneration:'generation:2'}));expect(presetCommitment(state)).not.toBe(presetCommitment({...state,verified:null}))
 });
 it('V25 N10 requires explicit source for narrow plan, no inherited source or implicit launch',()=>{
  const manifest:SourceSelection={source:'ELMO_AUDIT_MANIFEST_OWNER',importId:uuid};
  const preview=buildStoredPreset(catalog,paths,all,[],empty);expect(preview.includedIds).toContain('N-10');
  const absent=presetAdvisory([],['N-10'],ids=>planRequest(cfg,ids,[],30,[],known));expect(absent.revision).toBe('stored-import-evaluator-v25');expect(absent.requestFormed).toBe(false);
  expect(presetAdvisory([manifest],['N-10','M-70','S-01'],ids=>planRequest(cfg,ids,[manifest],30,[],known)).requestFormed).toBe(true);
  expect(evaluatorForPlan([manifest],['M-70','S-01'])).toBe('stored-import-evaluator-v24');expect(evaluatorForPlan([manifest],['N-10','M-70','S-01'])).toBe('stored-import-evaluator-v25')
 });
 it('V26 M56 requires explicit source for narrow plan, no inherited source or implicit launch',()=>{
  const manifest:SourceSelection={source:'ELMO_AUDIT_MANIFEST_OWNER',importId:uuid};
  const preview=buildStoredPreset(catalog,paths,all,[],empty);expect(preview.includedIds).toContain('M-56');
  const absent=presetAdvisory([],['M-56'],ids=>planRequest(cfg,ids,[],30,[],known));expect(absent.revision).toBe('stored-import-evaluator-v26');expect(absent.requestFormed).toBe(false);
  expect(presetAdvisory([manifest],['M-56','N-10','M-70','S-01'],ids=>planRequest(cfg,ids,[manifest],30,[],known)).requestFormed).toBe(true);
  expect(evaluatorForPlan([manifest],['N-10','M-70','S-01'])).toBe('stored-import-evaluator-v25');expect(evaluatorForPlan([manifest],['M-56','M-70','S-01'])).toBe('stored-import-evaluator-v26')
 });
 it('V27 M63 requires explicit source for narrow plan, no inherited source or implicit launch',()=>{
  const manifest:SourceSelection={source:'ELMO_AUDIT_MANIFEST_OWNER',importId:uuid};
  const preview=buildStoredPreset(catalog,paths,all,[],empty);expect(preview.includedIds).toContain('M-63');
  const absent=presetAdvisory([],['M-63'],ids=>planRequest(cfg,ids,[],30,[],known));expect(absent.revision).toBe('stored-import-evaluator-v27');expect(absent.requestFormed).toBe(false);
  expect(presetAdvisory([manifest],['M-63','M-56','N-10','M-70','S-01'],ids=>planRequest(cfg,ids,[manifest],30,[],known)).requestFormed).toBe(true);
  expect(evaluatorForPlan([manifest],['N-10','M-70','S-01'])).toBe('stored-import-evaluator-v25');expect(evaluatorForPlan([manifest],['M-56','M-70','S-01'])).toBe('stored-import-evaluator-v26');expect(evaluatorForPlan([manifest],['M-63','M-56','N-10','M-70','S-01'])).toBe('stored-import-evaluator-v27')
 });
 it('V28 N26 requires explicit source for narrow plan, no inherited source or implicit launch',()=>{
  const manifest:SourceSelection={source:'ELMO_AUDIT_MANIFEST_OWNER',importId:uuid};
  const preview=buildStoredPreset(catalog,paths,all,[],empty);expect(preview.includedIds).toContain('N-26');
  const absent=presetAdvisory([],['N-26'],ids=>planRequest(cfg,ids,[],30,[],known));expect(absent.revision).toBe('stored-import-evaluator-v28');expect(absent.requestFormed).toBe(false);
  expect(presetAdvisory([manifest],['N-26','M-63','M-56','N-10','M-70','S-01'],ids=>planRequest(cfg,ids,[manifest],30,[],known)).requestFormed).toBe(true);
  expect(evaluatorForPlan([manifest],['N-10','M-70','S-01'])).toBe('stored-import-evaluator-v25');expect(evaluatorForPlan([manifest],['M-56','M-70','S-01'])).toBe('stored-import-evaluator-v26');expect(evaluatorForPlan([manifest],['M-63','M-56'])).toBe('stored-import-evaluator-v27');expect(evaluatorForPlan([manifest],['N-26','M-63','M-56','N-10','M-70','S-01'])).toBe('stored-import-evaluator-v28')
 });
});
