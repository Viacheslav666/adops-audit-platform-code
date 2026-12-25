import {useEffect,useLayoutEffect,useRef,useState} from 'react';
import {modeLabels,modes,type Catalog,type Mode} from './model';
import {presetSections,presetCommitment,type PresetCapability,type PresetSection} from './storedPreset';
import {buildPlanningPreset,planningMembership,modeStrategy,type PlanningMode,type PlanningSelector,type PlanningStrategy,type PlanningPreview} from './planningPreset';

type Props={catalog:Catalog;paths:PresetCapability;modeContext:PlanningMode;selected:string[];context:string|null;disabled:boolean;hasPlan:boolean;onApply:(selector:PlanningSelector,expectedContext:string,expectedNextIds:string[])=>boolean};
type Saved={signature:string;catalog:Catalog;paths:PresetCapability|null;manifest:unknown;preview:PlanningPreview};
const labels={
 PLAN_ONLY:{strategy:'Только заявленные пути будущей оценки',in:'Есть заявленный путь будущей оценки',out:'Нет заявленного пути будущей оценки',explain:'Подготовительный план не запускает оценщик: фактически проверяется 0 правил. Объявленные пути HTTP, локальных импортов и GEO — только будущие возможности.'},
 FIXTURE_ONLY:{strategy:'Только правила выбранного синтетического набора',in:'В наборе',out:'Вне набора',explain:'Только явно выбранный синтетический тестовый набор. Правила вне набора — нет данных. Это не проверка сайта.'},
 PREPARATION_ONLY:{strategy:'Только заявленные пути HTTP',in:'Есть заявленный путь HTTP',out:'Нет заявленного пути HTTP',explain:'Черновик — не согласие на реальный аудит. Фактически проверяется 0 правил; объявленный путь HTTP не подтверждает владение, разрешение или доступность.'}
};
function IdList({label,ids,explanation}:{label:string;ids:readonly string[];explanation?:string}){
 return <details><summary>{label}: {ids.length}</summary>{explanation&&<p>{explanation}</p>}{ids.length===0?<p>Нет правил в этой группе.</p>:<ul aria-label={label} className="run-rules">{ids.map(id=><li key={id}>{id}</li>)}</ul>}</details>
}
export function GuidedPlanningPreset(props:Props){
 const {catalog,paths,modeContext,context,disabled,hasPlan}=props;
 const [section,setSection]=useState<PresetSection|null>(null),[classification,setClassification]=useState<'ALL'|Mode>('ALL'),[strategyChoice,setStrategyChoice]=useState<{mode:PlanningMode['mode'];value:PlanningStrategy|''}|null>(null),[saved,setSaved]=useState<Saved|null>(null),[error,setError]=useState(false);
 const consumed=useRef(false),mode=modeContext.mode,prefix=mode==='PREPARATION_ONLY'?'preparation-preset':'plan-preset',copy=labels[mode];
 const relevantPaths=mode==='FIXTURE_ONLY'?null:paths,manifest=modeContext.mode==='FIXTURE_ONLY'?modeContext.manifest:null;
 let sections:string[]=[],scopeValid=false,available=false;
 try{sections=presetSections(catalog);available=planningMembership(catalog,paths,modeContext)!==null;scopeValid=true}catch{/* manual form remains usable */}
 const sectionIndex=section?.kind==='section'?sections.indexOf(section.value):-1,sectionOption=section?.kind==='all'?'all':sectionIndex>=0?'section:'+sectionIndex:'';
 const strategy=strategyChoice?.mode===mode?strategyChoice.value:'';
 const effectiveStrategy= strategy==='ALL_MATCHING'||strategy===modeStrategy(mode)?strategy:'';
 const selector:PlanningSelector|null=section&&sectionOption&&effectiveStrategy?{section,mode:classification,strategy:effectiveStrategy}:null;
 const signature=!disabled&&scopeValid&&context!==null&&selector?signatureFor(context,modeContext,selector):null;
 const latest=useRef({props,selector,signature,available,relevantPaths,manifest});
 useLayoutEffect(()=>{latest.current={props,selector,signature,available,relevantPaths,manifest}});
 useEffect(()=>{setSaved(v=>v&&(v.signature!==signature||v.catalog!==catalog||v.paths!==relevantPaths||v.manifest!==manifest)?null:v);setError(false);consumed.current=false},[signature,catalog,relevantPaths,manifest]);
 // A mode change requires a new explicit strategy, never translates the previous strategy.
 useEffect(()=>{setStrategyChoice(null);setSaved(null)},[mode]);
 const visible=saved&&signature===saved.signature&&saved.catalog===catalog&&saved.paths===relevantPaths&&saved.manifest===manifest?saved:null;
 const unavailable=disabled||context===null||!scopeValid;
 const canPreview=!unavailable&&selector!==null&&(selector.strategy==='ALL_MATCHING'||available);
 function preview(){
  const cur=latest.current;if(cur.props.disabled||!cur.selector||cur.signature===null||cur.props.context===null||cur.selector.strategy!=='ALL_MATCHING'&&!cur.available)return;
  consumed.current=false;setSaved(null);setError(false);
  try{const result=buildPlanningPreset(cur.props.catalog,cur.props.paths,cur.props.modeContext,cur.selector,cur.props.selected);
   setSaved({signature:cur.signature,catalog:cur.props.catalog,paths:cur.relevantPaths,manifest:cur.manifest,preview:result})}catch{setError(true)}
 }
 function apply(){
  const cur=latest.current;
  if(consumed.current||!visible||cur.props.disabled||cur.props.context===null||cur.signature!==visible.signature||cur.props.catalog!==visible.catalog||cur.relevantPaths!==visible.paths||cur.manifest!==visible.manifest||!cur.selector||cur.selector.strategy!=='ALL_MATCHING'&&!cur.available)return;
  try{const next=buildPlanningPreset(cur.props.catalog,cur.props.paths,cur.props.modeContext,cur.selector,cur.props.selected);
   if(!next.canApply||presetCommitment(next)!==presetCommitment(visible.preview))return;
   consumed.current=true;setSaved(null);setError(false);if(!cur.props.onApply(cur.selector,cur.props.context,next.nextIds))setError(true)
  }catch{setSaved(null);setError(true)}
 }
 return <section className="s1-panel" aria-label="Подбор правил для планирования"><h5>Подбор правил для планирования</h5><p>Режим: {mode}</p><p>{copy.explain}</p>
 <div className="s1-grid">
 <div><label htmlFor={prefix+'-section'}>Раздел каталога для планирования</label><select id={prefix+'-section'} style={{width:'100%'}} disabled={unavailable} value={sectionOption} onChange={e=>{const v=e.target.value;setSection(v==='all'?{kind:'all'}:v.startsWith('section:')&&sections[Number(v.slice(8))]!==undefined?{kind:'section',value:sections[Number(v.slice(8))]!}:null);setSaved(null);setError(false)}}>
 <option value="">Выберите раздел</option><option value="all">Все разделы</option>{sections.map((s,i)=><option key={s} value={'section:'+i}>Раздел: {s}</option>)}</select></div>
 <div><label htmlFor={prefix+'-mode'}>Классификация режима каталога</label><select id={prefix+'-mode'} style={{width:'100%'}} disabled={unavailable} value={classification} onChange={e=>{setClassification(e.target.value as 'ALL'|Mode);setSaved(null);setError(false)}}><option value="ALL">Все классификации</option>{modes.map(m=><option key={m} value={m}>{modeLabels[m]} ({m})</option>)}</select></div>
 <div><label htmlFor={prefix+'-strategy'}>Стратегия планового набора</label><select id={prefix+'-strategy'} style={{width:'100%'}} disabled={unavailable} value={effectiveStrategy} onChange={e=>{setStrategyChoice({mode,value:e.target.value as PlanningStrategy|''});setSaved(null);setError(false)}}><option value="">Выберите стратегию</option><option value="ALL_MATCHING">Все совпадающие правила, включая неподдерживаемые</option><option value={modeStrategy(mode)} disabled={!available}>{copy.strategy}</option></select></div>
 </div>
 {!available&&<p role="status">{mode==='FIXTURE_ONLY'?'Сведения о выбранном наборе недоступны.':'Сведения о заявленных путях оценки недоступны.'} Количество совпавших с доступным набором или путями неизвестно, не ноль; ограниченная стратегия недоступна.</p>}
 <button type="button" className="secondary" disabled={!canPreview} onClick={preview}>Показать предпросмотр планового набора</button>
 {error&&<p role="alert">Не удалось проверить актуальный предпросмотр. Сформируйте его заново; ручной выбор правил не изменён.</p>}
 {visible&&<section aria-label="Предпросмотр планового набора правил"><h5>Предпросмотр планового набора правил</h5>
 <p aria-live="polite">Совпало: {visible.preview.matchedIds.length}; включено: {visible.preview.includedIds.length}; исключено: {visible.preview.excludedIds.length}; уже выбрано: {visible.preview.duplicateIds.length}; будет добавлено: {visible.preview.additionIds.length}; итоговый набор: {visible.preview.nextIds.length}.</p>
 <IdList label="Совпало" ids={visible.preview.matchedIds}/><IdList label="Включено" ids={visible.preview.includedIds}/><IdList label="Исключено" ids={visible.preview.excludedIds} explanation={copy.out+'; ограниченная стратегия не добавляет эти правила. Ранее выбранные правила не удаляются.'}/><IdList label="Уже выбрано" ids={visible.preview.duplicateIds}/><IdList label="Будет добавлено" ids={visible.preview.additionIds}/><IdList label="Ранее выбрано" ids={visible.preview.previousIds}/><IdList label="Итоговый набор" ids={visible.preview.nextIds}/>
 {visible.preview.matchedSupportedIds===null||visible.preview.matchedUnsupportedIds===null?<p>Принадлежность совпавших правил заявленным путям или выбранному набору неизвестна.</p>:<><IdList label={copy.in} ids={visible.preview.matchedSupportedIds}/><IdList label={copy.out} ids={visible.preview.matchedUnsupportedIds}/></>}
 <p>{copy.explain} Предпросмотр не создаёт план, черновик или запуск, не является проверкой полноты и не оценивает охват.</p>
 {visible.preview.matchedIds.length===0?<p>По выбранным условиям нет совпавших правил.</p>:visible.preview.additionIds.length===0?<p>Нет новых правил для добавления; текущий выбор не изменяется.</p>:null}
 {hasPlan&&visible.preview.additionIds.length>0&&<p className="notice">После добавления новых правил текущий план и подтверждение будут сброшены; новый план не создаётся автоматически.</p>}
 <button type="button" disabled={unavailable||!visible.preview.canApply} onClick={apply}>Добавить {visible.preview.additionIds.length} правил</button>
 </section>}</section>
}
function signatureFor(context:string,mode:PlanningMode,selector:PlanningSelector):string|null{try{return presetCommitment({context,mode,selector})}catch{return null}}
