import {parseCatalog,expectedRuleCount,expectedVersion,modes,type Catalog,type Mode} from './model';
import {currentStoredPaths,presetCommitment,type PresetCapability,type PresetSection} from './storedPreset';
import type {FixtureManifest} from './s1';

export type PlanningMode={mode:'PLAN_ONLY'}|{mode:'PREPARATION_ONLY'}|{mode:'FIXTURE_ONLY';fixtureId:string;manifest:FixtureManifest|null};
export type PlanningStrategy='ALL_MATCHING'|'FUTURE_DECLARED_PATH_ONLY'|'FIXTURE_SUPPORTED_ONLY'|'HTTP_DECLARED_PATH_ONLY';
export type PlanningSelector={section:PresetSection;mode:'ALL'|Mode;strategy:PlanningStrategy};
export type PlanningPreview={matchedIds:string[];includedIds:string[];excludedIds:string[];duplicateIds:string[];additionIds:string[];previousIds:string[];nextIds:string[];matchedSupportedIds:string[]|null;matchedUnsupportedIds:string[]|null;canApply:boolean};
const invalid=()=>new Error('Несовместимые параметры подбора правил');
const exactKeys=(v:unknown,keys:readonly string[])=>v!==null&&typeof v==='object'&&!Array.isArray(v)&&Object.keys(v).length===keys.length&&keys.every(k=>Object.prototype.hasOwnProperty.call(v,k));
function validatedCatalog(catalog:Catalog){const parsed=parseCatalog(catalog);if(parsed.version!==expectedVersion||parsed.rules.length!==expectedRuleCount)throw invalid();return parsed}
export function modeStrategy(mode:PlanningMode['mode']):PlanningStrategy{
 switch(mode){case 'PLAN_ONLY':return 'FUTURE_DECLARED_PATH_ONLY';case 'FIXTURE_ONLY':return 'FIXTURE_SUPPORTED_ONLY';case 'PREPARATION_ONLY':return 'HTTP_DECLARED_PATH_ONLY';default:throw invalid()}
}
export function fixtureMembership(catalog:Catalog,fixtureId:string,manifest:FixtureManifest|null):string[]|null{
 if(!manifest||!exactKeys(manifest,['id','revision','sha256','label','supportedRuleIds'])||typeof fixtureId!=='string'||!fixtureId||manifest.id!==fixtureId||
 typeof manifest.revision!=='string'||!manifest.revision||typeof manifest.label!=='string'||!manifest.label||
 typeof manifest.sha256!=='string'||!/^[a-f0-9]{64}$/.test(manifest.sha256)||!Array.isArray(manifest.supportedRuleIds)||
 new Set(manifest.supportedRuleIds).size!==manifest.supportedRuleIds.length)return null;
 try{const known=new Set(validatedCatalog(catalog).rules.map(r=>r.id));return [...manifest.supportedRuleIds].every(id=>known.has(id))?[...manifest.supportedRuleIds]:null}catch{return null}
}
/** Membership only: for PLAN_ONLY/PREPARATION_ONLY it is declared future capability, never execution support. */
export function planningMembership(catalog:Catalog,paths:PresetCapability,context:PlanningMode):string[]|null{
 if(context.mode==='FIXTURE_ONLY'){
  if(!exactKeys(context,['mode','fixtureId','manifest'])||typeof context.fixtureId!=='string'||!context.fixtureId)throw invalid();
  return fixtureMembership(catalog,context.fixtureId,context.manifest)
 }
 if(!exactKeys(context,['mode'])||context.mode!=='PLAN_ONLY'&&context.mode!=='PREPARATION_ONLY')throw invalid();
 const current=currentStoredPaths(catalog,paths);return current?(context.mode==='PLAN_ONLY'?[...current.supportedEvaluationPaths]:[...current.liveHttp.ruleIds]):null
}
export function buildPlanningPreset(catalog:Catalog,paths:PresetCapability,context:PlanningMode,selector:PlanningSelector,selected:readonly string[]):PlanningPreview{
 const parsed=validatedCatalog(catalog),known=new Set(parsed.rules.map(r=>r.id)),sections=new Set(parsed.rules.map(r=>r.section));
 if(!Array.isArray(selected)||selected.length>expectedRuleCount||new Set(selected).size!==selected.length||[...selected].some(id=>!known.has(id)))throw invalid();
 if(!exactKeys(selector,['section','mode','strategy'])||(selector.mode!=='ALL'&&!modes.includes(selector.mode))||
 selector.strategy!=='ALL_MATCHING'&&selector.strategy!==modeStrategy(context.mode))throw invalid();
 const section=selector.section;
 if(section?.kind==='all'){if(!exactKeys(section,['kind']))throw invalid()}
 else if(section?.kind==='section'){if(!exactKeys(section,['kind','value'])||typeof section.value!=='string'||!sections.has(section.value))throw invalid()}
 else throw invalid();
 const membership=planningMembership(catalog,paths,context),members=membership===null?null:new Set(membership);
 if(selector.strategy!=='ALL_MATCHING'&&members===null)throw invalid();
 const matchedIds=parsed.rules.filter(r=>(section.kind==='all'||r.section===section.value)&&(selector.mode==='ALL'||r.mode===selector.mode)).map(r=>r.id);
 const matchedSupportedIds=members?matchedIds.filter(id=>members.has(id)):null,matchedUnsupportedIds=members?matchedIds.filter(id=>!members.has(id)):null;
 const includedIds=selector.strategy==='ALL_MATCHING'?[...matchedIds]:[...matchedSupportedIds!],excludedIds=selector.strategy==='ALL_MATCHING'?[]:[...matchedUnsupportedIds!];
 const existing=new Set(selected),duplicateIds=includedIds.filter(id=>existing.has(id)),additionIds=includedIds.filter(id=>!existing.has(id)),previousIds=[...selected],nextIds=[...previousIds,...additionIds];
 return {matchedIds,includedIds,excludedIds,duplicateIds,additionIds,previousIds,nextIds,matchedSupportedIds,matchedUnsupportedIds,canApply:additionIds.length>0}
}
/** Local apply gate; recompute rather than trust any old saved preview. */
export function verifyPlanningApply(catalog:Catalog,paths:PresetCapability,mode:PlanningMode,selector:PlanningSelector,selected:readonly string[],context:string|null,expectedContext:string,expectedNextIds:string[],blocked:boolean):string[]|null{
 if(blocked||context===null||context!==expectedContext)return null;
 try{const result=buildPlanningPreset(catalog,paths,mode,selector,selected);return result.canApply&&presetCommitment(result.nextIds)===presetCommitment(expectedNextIds)?result.nextIds:null}catch{return null}
}
