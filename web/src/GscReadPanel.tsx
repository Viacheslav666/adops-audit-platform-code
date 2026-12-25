import {useEffect,useRef,useState} from 'react';
import {errorMessage} from './api';
import {authorized,canPlan,planCurrent,isActive,getReadCapability,getReadHistory,getReadDetail,previewRead,registerRead,cancelRead,settleRegistrationFailure,readPending,savePending,clearPending,type Capability,type Selection,type Plan,type History,type Job,type JobDetail,type Pending} from './gscRead';
import type {InspectionRow,SitemapRow} from './gscReadReceipt';
import {getApprovedLabels,type ApprovedLabel} from './gscReadLabels';
import type {Project,Workspace} from './s1';
const noData='Нет данных';
const show=(x:string|number|boolean|null|undefined)=>typeof x==='boolean'?(x?'Да':'Нет'):x??noData;
const mark=(x:{known:string|null;unknownSha256:string|null}|null)=>x?.known??(x?.unknownSha256?'Неизвестная метка SHA-256 '+x.unknownSha256:noData);
function Inspection({row}:{row:InspectionRow}){
 return <li><strong>Инспекция {row.ordinal} · источник {row.sourceOrdinal}</strong><dl className="s1-dl">
 <dt>SHA-256 цели</dt><dd style={{overflowWrap:'anywhere'}}>{row.inspectionUrlSha256}</dd><dt>Индексное состояние присутствует</dt><dd>{show(row.indexStatusPresent)}</dd>
 <dt>Метка тестового ответа (не результат аудита)</dt><dd>{mark(row.providerVerdict)}</dd><dt>Покрытие SHA-256</dt><dd style={{overflowWrap:'anywhere'}}>{show(row.coverageStateSha256)}</dd><dt>Robots.txt (тестовая метка)</dt><dd>{mark(row.robotsTxtState)}</dd><dt>Индексация (тестовая метка)</dt><dd>{mark(row.indexingState)}</dd><dt>Получение страницы (тестовая метка)</dt><dd>{mark(row.pageFetchState)}</dd><dt>Дата обхода UTC (тестовая)</dt><dd>{show(row.lastCrawlTime)}</dd><dt>Тип робота (тестовая метка)</dt><dd>{mark(row.crawledAs)}</dd>
 <dt>Canonical Google / пользователя SHA-256</dt><dd style={{overflowWrap:'anywhere'}}>{show(row.googleCanonical?.urlSha256)} / {show(row.userCanonical?.urlSha256)}</dd>
 <dt>Canonical Google: домен / в области / та же цель</dt><dd>{show(row.googleCanonical?.sameDomain)} / {show(row.googleCanonical?.sameApprovedUrl)} / {show(row.googleCanonical?.equalInspectedUrl)}</dd>
 <dt>Canonical пользователя: домен / в области / та же цель</dt><dd>{show(row.userCanonical?.sameDomain)} / {show(row.userCanonical?.sameApprovedUrl)} / {show(row.userCanonical?.equalInspectedUrl)}</dd>
 <dt>Тестовая метка rich results (не проверка)</dt><dd>{mark(row.richResultsProviderVerdict)}</dd></dl>
 {([['Sitemaps',row.sitemaps],['Ссылающиеся URL',row.referrers]] as const).map(([label,list])=><details key={label}><summary>{label}: сообщено {show(list?.reportedCount)} · сохранено {list?.present?list.retained.length:noData} · пропущено {show(list?.omittedCount)} (не полный перечень)</summary>{list?.retained.map((link,i)=><div key={i} style={{overflowWrap:'anywhere'}}>{link.urlSha256} · тот же домен {show(link.sameDomain)}</div>)}</details>)}
 </li>
}
function Sitemap({row}:{row:SitemapRow}){
 return <li><strong>Sitemap {row.ordinal} · источник {row.sourceOrdinal}</strong><dl className="s1-dl"><dt>SHA-256 цели</dt><dd style={{overflowWrap:'anywhere'}}>{row.pathSha256}</dd><dt>Отправлен / загружен UTC (тестовые даты)</dt><dd>{show(row.lastSubmitted)} / {show(row.lastDownloaded)}</dd><dt>Ожидание / индекс sitemap</dt><dd>{show(row.isPending)} / {show(row.isSitemapsIndex)}</dd><dt>Тип (тестовая метка)</dt><dd>{mark(row.type)}</dd><dt>Ошибки / предупреждения (строковые счётчики)</dt><dd>{show(row.errors)} / {show(row.warnings)}</dd><dt>Содержимое присутствует</dt><dd>{show(row.contentsPresent)}</dd></dl>
 {row.contentsPresent&&<ul>{row.contents.map((c,i)=><li key={i}>{mark(c.type)} · сообщено {show(c.submitted)}</li>)}</ul>}<p className="subtitle">Содержимое XML и фактическая индексация не проверяются.</p></li>
}
function Detail({data}:{data:JobDetail}){
 const {job,result,attempts}=data;
 return <section aria-label="Детали тестового чтения GSC"><h4>Задание {job.jobId}</h4>
 <dl className="s1-dl"><dt>Статус / причина</dt><dd>{job.status} / {show(job.reason)}</dd><dt>План SHA-256</dt><dd style={{overflowWrap:'anywhere'}}>{job.planSha256}</dd><dt>Зарегистрировано / начато / завершено UTC</dt><dd>{job.createdAt} / {show(job.startedAt)} / {show(job.finishedAt)}</dd><dt>План чтений / обновлений</dt><dd>{job.expectedReadCount} / 1</dd><dt>Чтения: резерв / возможная отправка / завершение / неопределённые</dt><dd>{job.readReservedCount} / {job.readDispatchCount} / {job.readCompletionCount} / {job.readUnknownCount}</dd><dt>Обновление: резерв / возможная отправка / завершение / неопределённые</dt><dd>{job.refreshReservedCount} / {job.refreshDispatchCount} / {job.refreshCompletionCount} / {job.refreshUnknownCount}</dd></dl>
 <p className="subtitle">Маркер возможной отправки не доказывает физический запрос. Квота 100 резервов в сутки относится только к локальному тесту, не к Google. Общий остаток квоты других областей не показывается.</p>
 {job.status==='UNKNOWN_OUTCOME'&&<p role="status">Исход неизвестен; автоматический повтор отсутствует. Проверьте текущее локальное разрешение перед новым решением.</p>}
 {job.reason==='GRANT_REAUTH_REQUIRED'&&<p role="status">Нужно отдельное явное локальное согласие в разделе тестового разрешения GSC. Автоматического переподключения нет.</p>}
 <details><summary>Маскированные записи попыток ({attempts.length})</summary><ul className="run-rules">{attempts.map(a=><li key={a.position}><strong>{a.position} · {a.endpoint}</strong><dl className="s1-dl"><dt>Резерв / маркер / завершение UTC</dt><dd>{a.reservedAt} / {show(a.dispatchedAt)} / {show(a.completedAt)}</dd><dt>Статус ответа / причина</dt><dd>{show(a.status)} / {show(a.reason)}</dd><dt>Размер ответа</dt><dd>{show(a.rawResponseBytes)}</dd>{a.endpoint!=='REFRESH'&&<><dt>SHA-256 запроса / ответа</dt><dd style={{overflowWrap:'anywhere'}}>{a.requestSha256} / {show(a.rawResponseSha256)}</dd></>}</dl></li>)}</ul></details>
 {result?<section aria-label="Нормализованный тестовый ответ GSC"><h4>Нормализованный тестовый ответ · FIXTURE_ONLY</h4><p>Это тестовые сведения, не фактическая индексация или аудит сайта. Рабочее использование и PASS правил не разрешены.</p>
 <dl className="s1-dl"><dt>Результат SHA-256</dt><dd style={{overflowWrap:'anywhere'}}>{result.resultSha256}</dd><dt>Ответ SHA-256</dt><dd style={{overflowWrap:'anywhere'}}>{result.receiptSha256}</dd><dt>Область / конфигурация</dt><dd>{result.scopeVersionId} / {result.configVersionId}</dd><dt>Тестовый ресурс SHA-256</dt><dd style={{overflowWrap:'anywhere'}}>{result.propertySha256}</dd><dt>Метка разрешения</dt><dd>{result.permissionLevel}</dd><dt>Начало / конец UTC</dt><dd>{result.receipt.startedAt} / {result.receipt.finishedAt}</dd></dl>
 <details><summary>Наблюдения инспекции ({result.receipt.inspectionRows.length})</summary><ul className="run-rules">{result.receipt.inspectionRows.map(row=><Inspection key={row.ordinal} row={row}/>)}</ul></details>
 {result.receipt.sitemapList===null?<p>Список sitemap не запрашивался.</p>:<details><summary>Список sitemap: сообщено {show(result.receipt.sitemapList.reportedCount)} · сохранено {show(result.receipt.sitemapList.retainedCount)}</summary><p>Отсутствующие данные не считаются нулём. Неизвестно покрытие содержимого sitemap. Пропущено неразрешённых: {show(result.receipt.sitemapList.omittedUnapprovedCount)}; локальный лимит: {show(result.receipt.sitemapList.omittedLocalCapCount)}.</p><ul className="run-rules">{result.receipt.sitemapList.rows.map(row=><Sitemap key={row.ordinal} row={row}/>)}</ul></details>}
 <details><summary>Выбранные детали sitemap ({result.receipt.sitemapDetails.length})</summary><ul className="run-rules">{result.receipt.sitemapDetails.map(row=><Sitemap key={row.ordinal} row={row}/>)}</ul></details>
 </section>:<p>Завершённого нормализованного тестового ответа нет. Частичные попытки не подменяют завершённый ответ.</p>}</section>;
}
const emptySelection:Selection={inspectionTargetOrdinals:[],includeSitemapList:false,sitemapDetailTargetOrdinals:[]};
export function GscReadPanel({workspace,project,actor,locked,onBusy}:{workspace:Workspace;project:Project;actor:string;locked:boolean;onBusy:(busy:boolean)=>void}){
 const owner=workspace.role==='OWNER',editable=authorized(owner,actor);
 const [cap,setCap]=useState<Capability|null>(null),[labels,setLabels]=useState<ApprovedLabel[]|null>(null),[selection,setSelection]=useState<Selection>(emptySelection),[plan,setPlan]=useState<Plan|null>(null),[confirmed,setConfirmed]=useState(false),[history,setHistory]=useState<History|null>(null),[detail,setDetail]=useState<JobDetail|null>(null),[currentId,setCurrentId]=useState<string|null>(null),[cancelConfirmed,setCancelConfirmed]=useState(false),[retryConfirmed,setRetryConfirmed]=useState(false),[busy,setBusy]=useState(false),[error,setError]=useState<unknown>(),[notice,setNotice]=useState(''),[pending,setPending]=useState<Pending|null>(null),[storageFault,setStorageFault]=useState(false),[storageReady,setStorageReady]=useState(false),[clock,setClock]=useState(Date.now());
 const request=useRef<AbortController|null>(null);
 useEffect(()=>()=>request.current?.abort(),[]);
 useEffect(()=>{setClock(Date.now());if(editable){try{setPending(readPending(sessionStorage,workspace.id,project.id,actor));}catch{setStorageFault(true)}}setStorageReady(true)},[editable,workspace.id,project.id,actor]);
 useEffect(()=>{if(!plan&&!cap)return;const t=window.setInterval(()=>setClock(Date.now()),1000);return ()=>window.clearInterval(t)},[plan,cap]);
 function invalidate(next:Selection){setSelection(next);setPlan(null);setConfirmed(false)}
 async function run(task:(signal:AbortSignal)=>Promise<void>){
  if(locked||request.current)return;const ctrl=new AbortController();request.current=ctrl;setBusy(true);onBusy(true);setError(undefined);setNotice('');
  try{await task(ctrl.signal)}catch(e){if(!ctrl.signal.aborted)setError(e)}
  finally{if(!ctrl.signal.aborted){request.current=null;setBusy(false);onBusy(false)}}
 }
 async function refreshCapability(signal:AbortSignal){
  setCap(null);setLabels(null);invalidate(emptySelection);const c=await getReadCapability(workspace.id,project.id,signal);if(!signal.aborted){setCap(c);setClock(Date.now())}
  if(c.available&&editable&&!signal.aborted){try{const matched=await getApprovedLabels(workspace.id,project.id,c,signal);if(!signal.aborted)setLabels(matched)}catch(e){if(!signal.aborted)setNotice('Не подтверждено совпадение текущей разрешённой области и маскированных целей. Обновите возможность чтения; выбор и регистрация заблокированы.');throw e;}}
 }
 function reconcile(h:History,p:Pending|null){
  if(!p||!editable)return;
  const found=h.items.find(x=>x.planId===p.planId&&x.planSha256===p.planSha256);
  if(found){try{clearPending(sessionStorage,workspace.id,project.id,actor,p);setPending(null);setRetryConfirmed(false);setCap(null);setLabels(null);invalidate(emptySelection);setDetail(null);setCancelConfirmed(false);setNotice('Найдена точная зарегистрированная попытка. Новый запрос не выполнялся.');setCurrentId(found.jobId)}catch{setStorageFault(true)}}
 }
 async function refreshHistory(signal:AbortSignal,p:Pending|null=pending){
  setHistory(null);const h=await getReadHistory(workspace.id,project.id,signal);if(!signal.aborted){setHistory(h);reconcile(h,p)}
 }
 async function readDetail(id:string,signal:AbortSignal){
  setDetail(null);setCurrentId(id);setCancelConfirmed(false);const d=await getReadDetail(workspace.id,project.id,id,signal);if(!signal.aborted)setDetail(d)
 }
 async function doPreview(signal:AbortSignal){
  if(!cap||labels===null||labels.length!==cap.approvedTargets.length||pending||storageFault||!storageReady)return;setPlan(null);setConfirmed(false);
  const a=await previewRead(workspace.id,project.id,cap,owner,actor,project.configVersionId,selection,signal);
  if(!signal.aborted){setClock(Date.now());setPlan(a);setNotice('План сформирован; запросы к тестовому выдавателю и чтение не выполнялись.')}
 }
 async function launch(saved:Pending,signal:AbortSignal){
  let j:Job;
  try{j=await registerRead(workspace.id,project.id,owner,actor,saved,true,signal)}
  catch(e){if(!signal.aborted){
   const outcome=settleRegistrationFailure(()=>sessionStorage,workspace.id,project.id,actor,saved,e);
   if(outcome!=='AMBIGUOUS'){
    // Exact registration POST returned a proven pre-insert rejection. Clear
    // only this saved key/plan; a new action requires a fresh scope and plan.
    if(outcome==='REJECTED_CLEARED'){setPending(null);setNotice('Сервер отклонил регистрацию до создания задания для этого ключа. Обновите возможность чтения и при необходимости сформируйте новый план.')}
    else{setStorageFault(true);setNotice('Регистрация для этого ключа отклонена, но запись попытки не удалось очистить. Новая регистрация заблокирована.')}
    setCap(null);setLabels(null);invalidate(emptySelection);setConfirmed(false);setRetryConfirmed(false);setCancelConfirmed(false);setHistory(null);setCurrentId(null);setDetail(null);
   }else{setNotice('Регистрация не подтверждена. Сначала проверьте историю. Повтор с новым ключом или автоматический повтор запрещён.');setHistory(null);setRetryConfirmed(false)}
  }throw e;}
  if(signal.aborted)return;
  try{clearPending(sessionStorage,workspace.id,project.id,actor,saved);setPending(null)}catch{setStorageFault(true)}
  setConfirmed(false);setRetryConfirmed(false);setCap(null);setLabels(null);invalidate(emptySelection);setCurrentId(j.jobId);setDetail(null);
  setNotice('Получен точный ответ регистрации. Задание не является фактическим аудитом. Проверьте статус в истории.');
  await refreshHistory(signal,null);
 }
 async function doLaunch(signal:AbortSignal){
  if(!cap||labels===null||!plan||!confirmed||pending||!storageReady||storageFault||!planCurrent(plan,cap,owner,actor,project.configVersionId,Date.now()))return;
  let p:Pending;try{p=savePending(sessionStorage,workspace.id,project.id,actor,plan,crypto.randomUUID());setPending(p)}catch(e){setStorageFault(true);throw e}
  setConfirmed(false);await launch(p,signal)
 }
 async function retry(signal:AbortSignal){
  if(!pending||!retryConfirmed||!editable||!history||storageFault)return;setRetryConfirmed(false);await launch(pending,signal)
 }
 async function cancel(signal:AbortSignal){
  if(!detail||!cancelConfirmed||!editable||!isActive(detail.job))return;
  const id=detail.job.jobId;setCancelConfirmed(false);
  try{await cancelRead(workspace.id,project.id,owner,actor,detail.job,true,signal)}catch(e){if(!signal.aborted){setDetail(null);setNotice('Отмена не подтверждена. Сначала прочитайте актуальный статус. Повтор автоматически не выполняется.')}throw e;}
  if(!signal.aborted){setCap(null);setLabels(null);invalidate(emptySelection);setNotice('Локальная отмена подтверждена. Уже допущенный вызов нельзя отменить задним числом; неопределённое обновление может потребовать нового локального согласия.');await readDetail(id,signal);await refreshHistory(signal)}
 }
 const blocked=busy||locked,canChoose=!!cap&&labels!==null&&labels.length===cap.approvedTargets.length&&canPlan(cap,owner,actor,project.configVersionId,clock)&&!pending&&!storageFault&&storageReady;
 const selectedCount=selection.inspectionTargetOrdinals.length+selection.sitemapDetailTargetOrdinals.length+(selection.includeSitemapList?1:0);
 function toggle(field:'inspectionTargetOrdinals'|'sitemapDetailTargetOrdinals',ordinal:number,value:boolean){const a=selection[field];invalidate({...selection,[field]:value?[...a,ordinal]:a.filter(x=>x!==ordinal)})}
 return <section className="s1-panel" aria-label="Тестовое чтение Search Console"><h3>Тестовое чтение Search Console</h3>
 <div className="notice"><strong>FIXTURE_ONLY · изолированное чтение</strong><p>Отключено по умолчанию. Не подключается к реальному Google, не индексирует сайт и не проверяет фактическую индексацию. Не добавляет оценок правил и не даёт разрешения на рабочий аудит. Только явная регистрация задания OWNER с локальным тестовым разрешением; история доступна участникам.</p></div>
 <div className="s1-actions"><button type="button" className="secondary" disabled={blocked} onClick={()=>void run(refreshCapability)}>Прочитать возможность тестового чтения</button><button type="button" className="secondary" disabled={blocked} onClick={()=>void run(refreshHistory)}>Обновить историю тестового чтения</button></div>
 {busy&&<p role="status">Ожидаем ответ сервера…</p>}{error!==undefined&&<p role="alert">{errorMessage(error)}</p>}{notice&&<p role="status">{notice}</p>}
 {storageFault&&<p role="alert">Хранилище сессии недоступно или повреждено. Новая регистрация заблокирована для защиты от дублей.</p>}
 {cap&&<><dl className="s1-dl"><dt>Изолированное тестовое чтение</dt><dd>{cap.available?'Доступно для регистрации теста':'Недоступно'}</dd><dt>Локальное разрешение / поколение</dt><dd>{cap.grantStatus} / {show(cap.grantGeneration)}</dd><dt>Метка разрешения</dt><dd>{show(cap.grantPermissionLevel)}</dd><dt>Проверено / эффективный срок UTC</dt><dd>{show(cap.grantVerifiedAt)} / {show(cap.grantEffectiveExpiresAt)}</dd><dt>Ресурс / SHA-256</dt><dd style={{overflowWrap:'anywhere'}}>{show(cap.propertyType)} / {show(cap.propertySha256)}</dd><dt>Область / SHA-256</dt><dd style={{overflowWrap:'anywhere'}}>{show(cap.scopeVersionId)} / {show(cap.scopeSha256)}</dd><dt>Блокирующие условия</dt><dd>{cap.blockers.join(', ')||'Нет для регистрации локального теста'}</dd></dl>
 {cap.grantStatus==='REAUTH_REQUIRED'&&<p role="status">Необходимо новое отдельное явное согласие в разделе тестового разрешения. Автоматического перехода нет.</p>}
 {cap.available&&editable&&labels===null&&!busy&&<p role="alert">Маскированные цели не сверены с текущей локальной разрешённой областью. Обновите возможность чтения.</p>}
 {canChoose&&labels&&<fieldset disabled={blocked}><legend>Выбор маскированных целей (без произвольного URL)</legend><p className="subtitle">Названия целей взяты только из уже разрешённой локальной области, сверены по SHA-256. URL не отправляются для регистрации.</p><p>Обновление разрешения: 1; целевые инспекции: не более 20; детали sitemap: не более 5. Одно локальное задание допускает не более 28 логических чтений.</p>
 <label className="check"><input type="checkbox" checked={selection.includeSitemapList} onChange={e=>invalidate({...selection,includeSitemapList:e.target.checked})}/>Включить тестовое чтение списка sitemap</label>
 <div className="rule-picker" aria-label="Разрешённые порядковые номера">{labels.map(t=><div key={t.scopeOrdinal}><p style={{overflowWrap:'anywhere'}}>№ {t.scopeOrdinal} · локальная разрешённая цель: {t.label}</p><p style={{overflowWrap:'anywhere'}}>SHA-256 {t.urlSha256}</p>
 <label className="check"><input type="checkbox" aria-label={'Инспекция № '+t.scopeOrdinal} checked={selection.inspectionTargetOrdinals.includes(t.scopeOrdinal)} disabled={!selection.inspectionTargetOrdinals.includes(t.scopeOrdinal)&&selection.inspectionTargetOrdinals.length>=20} onChange={e=>toggle('inspectionTargetOrdinals',t.scopeOrdinal,e.target.checked)}/>Инспекция № {t.scopeOrdinal}</label>
 <label className="check"><input type="checkbox" aria-label={'Детали sitemap № '+t.scopeOrdinal} checked={selection.sitemapDetailTargetOrdinals.includes(t.scopeOrdinal)} disabled={!selection.sitemapDetailTargetOrdinals.includes(t.scopeOrdinal)&&selection.sitemapDetailTargetOrdinals.length>=5} onChange={e=>toggle('sitemapDetailTargetOrdinals',t.scopeOrdinal,e.target.checked)}/>Детали sitemap № {t.scopeOrdinal}</label></div>)}</div>
 <p>Инспекции: {selection.inspectionTargetOrdinals.length}; детали sitemap: {selection.sitemapDetailTargetOrdinals.length}; список: {selection.includeSitemapList?'да':'нет'}.</p><button type="button" disabled={selectedCount===0} onClick={()=>void run(doPreview)}>Сформировать точный тестовый план чтения</button></fieldset>}
 </>}
 {plan&&cap&&<div className="s1-plan" aria-label="Неизменяемый тестовый план GSC"><h4>План {plan.planId}</h4><dl className="s1-dl"><dt>План SHA-256</dt><dd style={{overflowWrap:'anywhere'}}>{plan.planSha256}</dd><dt>Выбор SHA-256</dt><dd style={{overflowWrap:'anywhere'}}>{plan.selectionSha256}</dd><dt>Разрешение / поколение</dt><dd>{plan.grantId} / {plan.generation}</dd><dt>Действует до UTC</dt><dd>{plan.expiresAt}</dd><dt>Чтения / обновление / максимум физически</dt><dd>{plan.expectedReadCount} / {plan.expectedRefreshCount} / {plan.expectedMaxPhysicalCalls}</dd><dt>Список sitemap</dt><dd>{plan.includeSitemapList?'Запрошен':'Не запрошен'}</dd></dl>
 <ul>{plan.inspectionTargets.map(t=><li key={'i'+t.scopeOrdinal} style={{overflowWrap:'anywhere'}}>Инспекция № {t.scopeOrdinal} · {labels?.find(x=>x.scopeOrdinal===t.scopeOrdinal&&x.urlSha256===t.urlSha256)?.label??noData} · SHA-256 {t.urlSha256}</li>)}{plan.sitemapDetailTargets.map(t=><li key={'s'+t.scopeOrdinal} style={{overflowWrap:'anywhere'}}>Детали sitemap № {t.scopeOrdinal} · {labels?.find(x=>x.scopeOrdinal===t.scopeOrdinal&&x.urlSha256===t.urlSha256)?.label??noData} · SHA-256 {t.urlSha256}</li>)}</ul>
 {!planCurrent(plan,cap,owner,actor,project.configVersionId,clock)?<p role="status">План или локальное разрешение устарели. Зарегистрировать этот план нельзя.</p>:<fieldset disabled={blocked||!!pending||storageFault||!storageReady}><legend>Явное согласие на регистрацию</legend><label className="check"><input type="checkbox" checked={confirmed} onChange={e=>setConfirmed(e.target.checked)}/>Подтверждаю только этот неизменяемый план локального тестового чтения. Один запрос обновления разрешения и максимум {plan.expectedReadCount} чтений; не Google, не рабочий аудит.</label><button type="button" disabled={!confirmed} onClick={()=>void run(doLaunch)}>Зарегистрировать тестовое чтение</button></fieldset>}</div>}
 {pending&&<div className="notice"><strong>Регистрация не проверена</strong><p style={{overflowWrap:'anywhere'}}>План {pending.planId} · {pending.planSha256}. Сначала обновите историю. Новый ключ не генерируется.</p>{editable&&history&&<fieldset disabled={blocked||storageFault}><legend>Проверить ту же регистрацию</legend><label className="check"><input type="checkbox" checked={retryConfirmed} onChange={e=>setRetryConfirmed(e.target.checked)}/>Явно подтверждаю только тот же план и ключ. Если запрос не был зарегистрирован и план ещё действителен, допускаю одну регистрацию.</label><button type="button" disabled={!retryConfirmed} onClick={()=>void run(retry)}>Проверить / повторить тот же запрос регистрации</button></fieldset>}</div>}
 {history&&<section aria-label="История тестового чтения GSC"><h4>История тестового чтения</h4><p>Показано {history.items.length} из {history.total}. Старые записи остаются в истории; новые чтения при открытии истории не выполняются.</p><ul className="run-rules">{history.items.map(j=><li key={j.jobId}><button type="button" className="secondary" disabled={blocked} onClick={()=>void run(signal=>readDetail(j.jobId,signal))}>{j.status} · {j.createdAt} · {j.jobId}</button></li>)}</ul></section>}
 {currentId&&<button type="button" className="secondary" disabled={blocked} onClick={()=>void run(signal=>readDetail(currentId,signal))}>Обновить статус выбранного задания GSC</button>}
 {detail&&<><Detail data={detail}/>{editable&&isActive(detail.job)&&<fieldset disabled={blocked}><legend>Отмена локального задания</legend><label className="check"><input type="checkbox" checked={cancelConfirmed} onChange={e=>setCancelConfirmed(e.target.checked)}/>Подтверждаю отмену только этого задания. Уже допущенный вызов нельзя отозвать; неопределённое обновление может потребовать новое локальное разрешение. Это не отзыв Google.</label><button type="button" disabled={!cancelConfirmed} onClick={()=>void run(cancel)}>Отменить тестовое чтение</button></fieldset>}</>}
 </section>
}
