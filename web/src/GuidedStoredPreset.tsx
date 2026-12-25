import {useEffect,useLayoutEffect,useRef,useState} from 'react';
import {modeLabels,modes,type Catalog,type Mode} from './model';
import {buildStoredPreset,currentStoredPaths,presetAdvisory,presetCommitment,presetSections,F17_BLOCKER,CANONRY_BLOCKER,type PresetCapability,type PresetSection,type PresetSelector} from './storedPreset';

type Preview=ReturnType<typeof buildStoredPreset>;
type Transitions=Parameters<typeof buildStoredPreset>[4];
type Advisory=ReturnType<typeof presetAdvisory>&{messages:string[]};
type Props={catalog:Catalog;paths:PresetCapability;selected:string[];transitions:Transitions;context:string|null;disabled:boolean;hasPlan:boolean;advisory:(nextIds:string[])=>Advisory;onApply:(selector:PresetSelector,expectedContext:string,expectedNextIds:string[])=>boolean};
type Saved={signature:string;selector:PresetSelector;preview:Preview;advisory:Advisory};

function IdList({label,ids,explanation}:{label:string;ids:readonly string[];explanation?:string}){
 return <details><summary>{label}: {ids.length}</summary>{explanation&&<p>{explanation}</p>}{ids.length===0?<p>Нет правил в этой группе.</p>:<ul aria-label={label} className="run-rules">{ids.map(id=><li key={id}>{id}</li>)}</ul>}</details>
}
const blockerText:Record<string,string>={[F17_BLOCKER]:'Сначала вручную активируйте F-17; текущий выбор Elmo и хеши лидеров будут очищены существующим переходом',[CANONRY_BLOCKER]:'Сначала вручную активируйте правила находок Canonry; текущий выбор Canonry будет очищен существующим переходом'};
export function GuidedStoredPreset(props:Props){
 const {catalog,paths,selected,transitions,context,disabled,hasPlan}=props;
 const [section,setSection]=useState<PresetSection|null>(null),[mode,setMode]=useState<'ALL'|Mode>('ALL'),[strategy,setStrategy]=useState<PresetSelector['strategy']|''>(''),[saved,setSaved]=useState<Saved|null>(null),[error,setError]=useState(false);
 const consumed=useRef(false);
 let sections:string[]=[],scopeValid=false,available=false;
 try{sections=presetSections(catalog);scopeValid=true;available=currentStoredPaths(catalog,paths)!==null}catch{/* manual form remains usable */}
 const sectionIndex=section?.kind==='section'?sections.indexOf(section.value):-1,sectionOption=section?.kind==='all'?'all':sectionIndex>=0?'section:'+sectionIndex:'';
 const selector:PresetSelector|null=section&&sectionOption&&strategy?{section,mode,strategy}:null;
 const signature=!disabled&&scopeValid&&context!==null&&selector?reserveSignature(context,selector):null;
 const latest=useRef({props,selector,signature,available});
 useLayoutEffect(()=>{latest.current={props,selector,signature,available}});
 useEffect(()=>{setSaved(v=>v&&v.signature!==signature?null:v);setError(false);consumed.current=false},[signature]);
 const visible=saved&&signature===saved.signature?saved:null;
 const unavailable=disabled||context===null||!scopeValid;
 const canPreview=!unavailable&&selector!==null&&(strategy!=='STORED_PATH_ONLY'||available);
 function preview(){
  const cur=latest.current;if(cur.props.disabled||!cur.selector||cur.signature===null||cur.props.context===null||cur.selector.strategy==='STORED_PATH_ONLY'&&!cur.available)return;
  consumed.current=false;setSaved(null);setError(false);
  try{const result=buildStoredPreset(cur.props.catalog,cur.props.paths,cur.selector,cur.props.selected,cur.props.transitions);const advice=cur.props.advisory(result.nextIds);setSaved({signature:cur.signature,selector:cur.selector,preview:result,advisory:advice})}catch{setError(true)}
 }
 function apply(){
  const cur=latest.current;
  if(consumed.current||!visible||cur.props.disabled||cur.props.context===null||cur.signature!==visible.signature||!cur.selector||cur.selector.strategy==='STORED_PATH_ONLY'&&!cur.available)return;
  try{
   const next=buildStoredPreset(cur.props.catalog,cur.props.paths,cur.selector,cur.props.selected,cur.props.transitions);
   if(!next.canApply||next.additionIds.length===0||presetCommitment(next)!==presetCommitment(visible.preview))return;
   consumed.current=true;setSaved(null);setError(false);
   if(!cur.props.onApply(cur.selector,cur.props.context,next.nextIds))setError(true)
  }catch{setSaved(null);setError(true)}
 }
 return <section className="s1-panel" aria-label="Набор правил по каталогу"><h5>Набор правил по каталогу</h5><p>Выберите правила по разделу и классификации каталога. Это только добавление к текущему набору для локальной оценки, не автоматический план или запуск.</p>
 <div className="s1-grid">
 <div><label htmlFor="stored-preset-section">Раздел каталога для набора</label><select id="stored-preset-section" style={{width:'100%'}} disabled={unavailable} value={sectionOption} onChange={e=>{const v=e.target.value;setSection(v==='all'?{kind:'all'}:v.startsWith('section:')&&sections[Number(v.slice(8))]!==undefined?{kind:'section',value:sections[Number(v.slice(8))]!}:null);setSaved(null);setError(false)}}>
 <option value="">Выберите раздел</option><option value="all">Все разделы</option>{sections.map((s,i)=><option key={s} value={'section:'+i}>Раздел: {s}</option>)}</select></div>
 <div><label htmlFor="stored-preset-mode">Классификация режима каталога</label><select id="stored-preset-mode" style={{width:'100%'}} disabled={unavailable} value={mode} onChange={e=>{setMode(e.target.value as 'ALL'|Mode);setSaved(null);setError(false)}}><option value="ALL">Все классификации</option>{modes.map(m=><option key={m} value={m}>{modeLabels[m]} ({m})</option>)}</select></div>
 <div><label htmlFor="stored-preset-strategy">Стратегия набора правил</label><select id="stored-preset-strategy" style={{width:'100%'}} disabled={unavailable} value={strategy} onChange={e=>{setStrategy(e.target.value as PresetSelector['strategy']|'');setSaved(null);setError(false)}}><option value="">Выберите стратегию</option><option value="ALL_MATCHING">Все совпадающие правила, включая неподдерживаемые</option><option value="STORED_PATH_ONLY" disabled={!available}>Только объявленные пути оценки сохранённых импортов</option></select></div>
 </div>
 {!available&&<p role="status">Сведения о путях оценки недоступны. Число совпадающих правил с объявленным путём неизвестно, не ноль; стратегия «только пути» недоступна.</p>}
 <button type="button" className="secondary" disabled={!canPreview} onClick={preview}>Показать предпросмотр набора</button>
 {error&&<p role="alert">Не удалось проверить актуальный предпросмотр. Сформируйте его заново; ручной выбор правил не изменён.</p>}
 {visible&&<section aria-label="Предпросмотр набора правил"><h5>Предпросмотр набора правил</h5>
 <p aria-live="polite">Совпало: {visible.preview.matchedIds.length}; включено: {visible.preview.includedIds.length}; исключено: {visible.preview.excludedIds.length}; уже выбрано: {visible.preview.duplicateIds.length}; будет добавлено: {visible.preview.additionIds.length}; итоговый набор: {visible.preview.nextIds.length}.</p>
 <IdList label="Совпало" ids={visible.preview.matchedIds}/><IdList label="Включено" ids={visible.preview.includedIds}/><IdList label="Исключено" ids={visible.preview.excludedIds} explanation="Совпавшие правила без объявленного пути оценки сохранённых импортов не добавляются при выборе стратегии «только пути». Ранее выбранные правила не удаляются."/><IdList label="Уже выбрано" ids={visible.preview.duplicateIds}/><IdList label="Будет добавлено" ids={visible.preview.additionIds}/><IdList label="Ранее выбрано" ids={visible.preview.previousIds}/><IdList label="Итоговый набор" ids={visible.preview.nextIds}/>
 {visible.preview.matchedSupportedIds===null||visible.preview.matchedUnsupportedIds===null?<p>Сведения о путях оценки недоступны; поддерживаемые и неподдерживаемые среди совпавших неизвестны.</p>:<><IdList label="Есть путь оценки сохранённых импортов" ids={visible.preview.matchedSupportedIds}/><IdList label="Нет объявленного пути оценки сохранённых импортов" ids={visible.preview.matchedUnsupportedIds}/></>}
 <p>Объявленный путь оценки не означает допустимость конкретного плана, полноту или фактический охват. Неподдерживаемые правила могут быть пропущены (NO_DATA), а сочетание источников и правил требует отдельной проверки.</p>
 <section aria-label="Предварительная совместимость набора"><h5>Предварительная совместимость набора</h5><p>Предварительная конфигурация, не серверная проверка источников, политик, свежести или готовности.</p>
 <p>Предполагаемая ревизия оценщика: {visible.advisory.revision??'Не определена'}</p>{visible.advisory.admittedIds!==null&&visible.advisory.notAdmittedIds!==null?<><IdList label="Поддерживает предполагаемая ревизия" ids={visible.advisory.admittedIds}/><IdList label="Не поддерживает предполагаемая ревизия" ids={visible.advisory.notAdmittedIds}/></>:<p>Применимость правил по ревизии неизвестна.</p>}
 <p>{visible.advisory.requestFormed?'Формальную структуру запроса можно построить. Это не подтверждённый или готовый план.':'Требуется выбор или исправление источников/политик/параметров.'}</p>{visible.advisory.messages.length>0&&<ul className="run-rules">{visible.advisory.messages.map((m,i)=><li key={i}>{m}</li>)}</ul>}
 <p>Остальные зависимости проверяются при формировании плана. Допустимое отсутствие данных не является подтверждением результата; выбор правил можно завершить отдельно от исправления параметров.</p></section>
 {visible.preview.blockers.map(code=><p role="alert" key={code}>{blockerText[code]??'Требуется ручная активация существующего правила.'}</p>)}
 {visible.preview.matchedIds.length===0?<p>По выбранным условиям нет совпавших правил.</p>:visible.preview.additionIds.length===0?<p>Нет новых правил для добавления; текущий план не изменяется.</p>:null}
 {hasPlan&&visible.preview.additionIds.length>0&&<p className="notice">После добавления новых правил текущий неизменяемый план и подтверждение будут сброшены; новый план не создаётся автоматически.</p>}
 <button type="button" disabled={unavailable||!visible.preview.canApply||visible.preview.additionIds.length===0} onClick={apply}>Добавить {visible.preview.additionIds.length} правил</button>
 </section>}</section>
}
function reserveSignature(context:string,selector:PresetSelector):string|null{try{return presetCommitment({context,selector})}catch{return null}}
