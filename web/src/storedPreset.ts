import {expectedVersion,expectedRuleCount,modes,parseCatalog,type Catalog,type Mode} from './model';
import {parseEvaluationPathsV2,type EvaluationPathsV2} from './evaluationPathsV2';
import {evaluatorForPlan,supportedForPlan,isElmoLeaderRule,storedSources,type SourceSelection,type EvaluatorRevision,type PlanRequest} from './storedImport';
import {isCanonryFindingRule} from './storedCanonryFindings';

/** Current capability state is carried from the authenticated catalog loader. The caller
 * additionally checks current session/retry provenance synchronously before passing ready. */
export type PresetCapability={kind:'loading'|'unavailable'}|{kind:'ready';value:EvaluationPathsV2;catalog:Catalog;generation:number};
export type PresetSection={kind:'all'}|{kind:'section';value:string};
export type PresetSelector={section:PresetSection;mode:'ALL'|Mode;strategy:'ALL_MATCHING'|'STORED_PATH_ONLY'};
export type PresetTransitions={elmoChoice:string;elmoManual:string;leaderHashes:string;canonryChoice:string;canonryManual:string};
export const F17_BLOCKER='F17_RESET_REQUIRED' as const;
export const CANONRY_BLOCKER='CANONRY_RESET_REQUIRED' as const;
export type PresetBlocker=typeof F17_BLOCKER|typeof CANONRY_BLOCKER;
export type StoredPresetPreview={matchedIds:string[];includedIds:string[];excludedIds:string[];duplicateIds:string[];additionIds:string[];previousIds:string[];nextIds:string[];matchedSupportedIds:string[]|null;matchedUnsupportedIds:string[]|null;blockers:PresetBlocker[];canApply:boolean};
const invalid=()=>new Error('Несовместимые параметры подбора правил');
const exactKeys=(value:unknown,keys:readonly string[])=>value!==null&&typeof value==='object'&&!Array.isArray(value)&&Object.keys(value).length===keys.length&&keys.every(k=>Object.prototype.hasOwnProperty.call(value,k));
function validatedCatalog(catalog:Catalog):Catalog{
 // Local validation only; the original server-parsed catalog object remains the provenance identity.
 const parsed=parseCatalog(catalog);
 if(parsed.version!==expectedVersion||parsed.rules.length!==expectedRuleCount)throw invalid();
 return parsed;
}
export function presetSections(catalog:Catalog):string[]{return [...new Set(validatedCatalog(catalog).rules.map(r=>r.section))]}
/** Fail closed as unknown, never use an older revision or a hard-coded capability fallback. */
export function currentStoredPaths(catalog:Catalog,paths:PresetCapability):EvaluationPathsV2|null{
 if(paths?.kind!=='ready'||paths.catalog!==catalog||!Number.isSafeInteger(paths.generation)||paths.generation<0)return null;
 try{return parseEvaluationPathsV2(paths.value,validatedCatalog(catalog))}catch{return null}
}
function validSelector(selector:PresetSelector,sections:string[]){
 if(!exactKeys(selector,['section','mode','strategy'])||(selector.mode!=='ALL'&&!modes.includes(selector.mode))||
    !['ALL_MATCHING','STORED_PATH_ONLY'].includes(selector.strategy))throw invalid();
 const section=selector.section;
 if(section?.kind==='all'){if(!exactKeys(section,['kind']))throw invalid()}
 else if(section?.kind==='section'){if(!exactKeys(section,['kind','value'])||typeof section.value!=='string'||!sections.includes(section.value))throw invalid()}
 else throw invalid();
}
const transitionKeys=['elmoChoice','elmoManual','leaderHashes','canonryChoice','canonryManual'] as const;
export function buildStoredPreset(catalog:Catalog,paths:PresetCapability,selector:PresetSelector,selected:readonly string[],transitions:PresetTransitions):StoredPresetPreview{
 const parsed=validatedCatalog(catalog),known=new Set(parsed.rules.map(r=>r.id));
 if(!Array.isArray(selected)||selected.length>expectedRuleCount||new Set(selected).size!==selected.length||selected.some(id=>!known.has(id))||
    !exactKeys(transitions,transitionKeys)||transitionKeys.some(k=>typeof transitions[k]!=='string'))throw invalid();
 validSelector(selector,[...new Set(parsed.rules.map(r=>r.section))]);
 const current=currentStoredPaths(catalog,paths),supported=current?new Set(current.storedImport.ruleIds):null;
 if(selector.strategy==='STORED_PATH_ONLY'&&supported===null)throw invalid();
 const matchedIds=parsed.rules.filter(r=>(selector.section.kind==='all'||r.section===selector.section.value)&&(selector.mode==='ALL'||r.mode===selector.mode)).map(r=>r.id);
 const matchedSupportedIds=supported?matchedIds.filter(id=>supported.has(id)):null;
 const matchedUnsupportedIds=supported?matchedIds.filter(id=>!supported.has(id)):null;
 const includedIds=selector.strategy==='ALL_MATCHING'?[...matchedIds]:[...matchedSupportedIds!];
 const excludedIds=selector.strategy==='STORED_PATH_ONLY'?[...matchedUnsupportedIds!]:[];
 const existing=new Set(selected),duplicateIds=includedIds.filter(id=>existing.has(id)),additionIds=includedIds.filter(id=>!existing.has(id));
 const previousIds=[...selected],nextIds=[...previousIds,...additionIds],blockers:PresetBlocker[]=[];
 if(!selected.some(isElmoLeaderRule)&&additionIds.some(isElmoLeaderRule)&&[transitions.elmoChoice,transitions.elmoManual,transitions.leaderHashes].some(v=>v.length>0))blockers.push(F17_BLOCKER);
 if(!selected.some(isCanonryFindingRule)&&additionIds.some(isCanonryFindingRule)&&[transitions.canonryChoice,transitions.canonryManual].some(v=>v.length>0))blockers.push(CANONRY_BLOCKER);
 return {matchedIds,includedIds,excludedIds,duplicateIds,additionIds,previousIds,nextIds,matchedSupportedIds,matchedUnsupportedIds,blockers,canApply:additionIds.length>0&&blockers.length===0}
}
export type PresetAdvisory={revision:EvaluatorRevision|null;admittedIds:string[]|null;notAdmittedIds:string[]|null;requestFormed:boolean};
const exactUuid=(id:string)=>typeof id==='string'&&id.length===36&&/^[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}$/.test(id);
/** Revision membership is advisory, never receipt availability/freshness or backend validation.
 * The callback reuses the actual form request builder with prospective IDs; do not retain its payload. */
export function presetAdvisory(sources:readonly SourceSelection[],nextIds:readonly string[],requestBuilder:(ids:string[])=>PlanRequest|null):PresetAdvisory{
 const unknown:PresetAdvisory={revision:null,admittedIds:null,notAdmittedIds:null,requestFormed:false};
 if(!Array.isArray(sources)||sources.length>storedSources.length||sources.some(s=>!exactKeys(s,['source','importId'])||!storedSources.includes(s.source)||!exactUuid(s.importId))||
    new Set(sources.map(s=>s.source)).size!==sources.length||!Array.isArray(nextIds)||nextIds.length>expectedRuleCount||new Set(nextIds).size!==nextIds.length||nextIds.some(id=>typeof id!=='string'||!/^[MFSNAX]-[A-Z]?[0-9]+[a-z]?$/.test(id)))return unknown;
 try{
  const revision=evaluatorForPlan([...sources],[...nextIds]),supported=new Set(supportedForPlan([...sources],[...nextIds],revision));
  let requestFormed=false;
  try{const request=requestBuilder([...nextIds]);requestFormed=request!==null&&JSON.stringify(request.ruleIds)===JSON.stringify(nextIds)&&JSON.stringify(request.sourceImports)===JSON.stringify(sources)}catch{/* pure invalid form */}
  return {revision,admittedIds:nextIds.filter(id=>supported.has(id)),notAdmittedIds:nextIds.filter(id=>!supported.has(id)),requestFormed}
 }catch{return unknown}
}
/** Stable in-memory comparison of exact current form state, not a persisted or transmitted digest.
 * Preserve ordering in arrays, type tags and undefined versus missing; only plain structured data. */
export function presetCommitment(value:unknown):string{
 const seen=new Set<object>();
 function canonical(v:unknown):unknown{
  if(v===undefined)return ['undefined'];
  if(v===null)return ['null'];
  if(typeof v==='string'||typeof v==='boolean')return [typeof v,v];
  if(typeof v==='number'&&Number.isFinite(v))return ['number',Object.is(v,-0)?'-0':v];
  if(typeof v!=='object'||seen.has(v))throw invalid();
  seen.add(v);
  try{
   if(Array.isArray(v)){if(Array.from({length:v.length},(_,i)=>i).some(i=>!Object.prototype.hasOwnProperty.call(v,i)))throw invalid();return ['array',v.map(canonical)]}
   if(Object.getPrototypeOf(v)!==Object.prototype&&Object.getPrototypeOf(v)!==null)throw invalid();
   const record=v as Record<string,unknown>;
   return ['object',Object.keys(record).sort().map(k=>[k,canonical(record[k])])]
  }finally{seen.delete(v)}
 }
 return JSON.stringify(canonical(value))
}
