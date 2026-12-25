import type {AiRobotsPolicy,Cell,SeparationPair,Purpose,Decision} from './liveAiRobotsPolicy';
import {purposes,decisions} from './liveAiRobotsPolicy';
export type AiCellDraft=Omit<Cell,'purpose'|'expectedDecision'>&{purpose:Purpose|'';expectedDecision:Decision|''};
export type AiRobotsDraft=Omit<AiRobotsPolicy,'confirmOwnerPolicy'|'cells'>&{confirmOwnerPolicy:boolean;cells:AiCellDraft[]};
export const emptyAiRobotsDraft:AiRobotsDraft={ownerDecisionVersion:'',ownerDeclaredAt:'',confirmOwnerPolicy:false,cells:[],separationPairs:[]};
const emptyCell:AiCellDraft={robotsUrl:'',targetUrl:'',purpose:'',agent:'',expectedDecision:''};
const emptyPair:SeparationPair={robotsUrl:'',targetUrl:'',searchAgent:'',trainingAgent:''};
export function aiRobotsDraftInput(value:AiRobotsDraft):unknown{return value}
const normalizeAgent=(s:string)=>s.toLowerCase();
function sameOrigin(a:string,b:string){try{return new URL(a).origin===new URL(b).origin}catch{return false}}
export function LiveAiRobotsPolicyEditor({selected,urls,robotsRoots,value,onChange}:{selected:string[];urls:string[];robotsRoots:string[];value:AiRobotsDraft;onChange:(v:AiRobotsDraft)=>void}){
 const canSearch=selected.includes('M-61')||selected.includes('F-01'),canTrain=selected.includes('M-62')||selected.includes('F-01'),canPairs=selected.includes('F-01');
 function update(next:Partial<AiRobotsDraft>){onChange({...value,...next,confirmOwnerPolicy:false})}
 function editCell(i:number,next:Partial<AiCellDraft>){update({cells:value.cells.map((c,n)=>n===i?{...c,...next}:c)})}
 function editPair(i:number,next:Partial<SeparationPair>){update({separationPairs:value.separationPairs.map((p,n)=>n===i?{...p,...next}:p)})}
 function targetOptions(root:string){return urls.filter(u=>sameOrigin(root,u))}
 function eligible(p:SeparationPair,purpose:Purpose){return value.cells.filter(c=>c.robotsUrl===p.robotsUrl&&c.targetUrl===p.targetUrl&&c.purpose===purpose&&/^[A-Za-z_-][A-Za-z0-9_-]{0,63}$/.test(c.agent)&&c.expectedDecision!=='')}
 if(!canSearch&&!canTrain)return <p>Для новой политики выберите M-61, M-62 или F-01 в черновике. Без этого v6 недоступна.</p>;
 return <fieldset aria-label="Явная политика AI robots"><legend>Декларация владельца: AI robots · v6</legend>
 <p className="notice">Оцениваются только декларации первого прямого ответа robots.txt по явно выбранным продуктовым токенам. Это не фактический доступ или трафик ботов, не индексирование, не разрешение на обучение или соблюдение закона, не WAF/защита. Токены не используются как User-Agent запроса. Пути сравнения не запрашиваются и не добавляют корни, GET, DNS или разрешённые переадресации.</p>
 <p>Google: настройка Search generative AI control в Search Console управляет использованием контента в AI Overviews/AI Mode и Discover отдельно от токена Google-Extended в robots.txt, который ограничивает обучение и grounding определённых продуктов вне поиска. Google-Extended не управляет включением или ранжированием в Google Search. Эта локальная проверка не читает настройки Search Console и не подтверждает использование контента. <a href="https://developers.google.com/search/docs/fundamentals/gen-ai-controls" target="_blank" rel="noreferrer">Документация Google</a>.</p>
 <p>Выберите существующие корни из точных политик M-26/M-71; сравниваемый URL берётся только из текущей разрешённой области с тем же origin. Цель SEARCH или TRAINING и ожидаемое решение задаёт исключительно владелец, без автоматической классификации. Запрет обучения не является ошибкой.</p>
 {robotsRoots.length===0&&<p role="status">Нет разрешённого корня /robots.txt из заполненной политики M-26/M-71. Сначала заполните базовую политику.</p>}
 <label>Метка версии декларации<input maxLength={64} value={value.ownerDecisionVersion} onChange={e=>update({ownerDecisionVersion:e.target.value})} placeholder="1–64 символа A-Z a-z 0-9 . _ : -"/></label>
 <label>Дата декларации владельца UTC<input value={value.ownerDeclaredAt} maxLength={30} onChange={e=>update({ownerDeclaredAt:e.target.value})} placeholder="YYYY-MM-DDTHH:mm:ssZ"/></label>
 <p>До 64 ячеек (32 на корень) и до 16 явно выбранных пар (8 на корень). Никаких предустановленных ожиданий.</p>
 <ul className="run-rules">{value.cells.map((c,i)=><li key={i}><strong>Ячейка {i+1}</strong>
 <label>Корень robots.txt · ячейка {i+1}<select aria-label={'Корень robots.txt · ячейка '+(i+1)} value={c.robotsUrl} onChange={e=>editCell(i,{robotsUrl:e.target.value,targetUrl:''})}><option value="">Не выбран</option>{robotsRoots.map(u=><option key={u}>{u}</option>)}</select></label>
 <label>URL сравнения (не запрашивается) · ячейка {i+1}<select aria-label={'URL сравнения (не запрашивается) · ячейка '+(i+1)} value={c.targetUrl} onChange={e=>editCell(i,{targetUrl:e.target.value})}><option value="">Не выбран</option>{targetOptions(c.robotsUrl).map(u=><option key={u}>{u}</option>)}</select></label>
 <label>Назначение · ячейка {i+1}<select aria-label={'Назначение · ячейка '+(i+1)} value={c.purpose} onChange={e=>editCell(i,{purpose:e.target.value as AiCellDraft['purpose']})}><option value="">Не выбрано</option>{purposes.filter(p=>p==='SEARCH'?canSearch:canTrain).map(p=><option key={p}>{p}</option>)}</select></label>
 <label>Точный продуктовый токен · ячейка {i+1}<input maxLength={64} value={c.agent} onChange={e=>editCell(i,{agent:normalizeAgent(e.target.value)})} placeholder="Без wildcard и полной строки User-Agent"/></label>
 <label>Ожидание владельца · ячейка {i+1}<select aria-label={'Ожидание владельца · ячейка '+(i+1)} value={c.expectedDecision} onChange={e=>editCell(i,{expectedDecision:e.target.value as AiCellDraft['expectedDecision']})}><option value="">Не выбрано</option>{decisions.map(d=><option key={d}>{d}</option>)}</select></label>
 <button type="button" className="secondary" onClick={()=>update({cells:value.cells.filter((_,n)=>n!==i)})}>Удалить ячейку {i+1}</button></li>)}</ul>
 <button type="button" className="secondary" disabled={value.cells.length>=64||robotsRoots.length===0} onClick={()=>update({cells:[...value.cells,{...emptyCell}]})}>Добавить явную ячейку AI robots</button>
 {canPairs&&<section aria-label="Явные пары F-01"><h5>F-01: противоположные ожидания поиска и обучения</h5><p>Пара состоит из двух разных токенов на том же корне и URL; ожидания должны различаться. Нет автоматического объединения M-61 и M-62.</p>
 <ul className="run-rules">{value.separationPairs.map((p,i)=>{
 const search=eligible(p,'SEARCH'),training=eligible(p,'TRAINING'),s=search.find(c=>normalizeAgent(c.agent)===p.searchAgent);
 return <li key={i}><strong>Пара {i+1}</strong><label>Корень robots.txt · пара {i+1}<select aria-label={'Корень robots.txt · пара '+(i+1)} value={p.robotsUrl} onChange={e=>editPair(i,{robotsUrl:e.target.value,targetUrl:'',searchAgent:'',trainingAgent:''})}><option value="">Не выбран</option>{robotsRoots.map(u=><option key={u}>{u}</option>)}</select></label>
 <label>URL сравнения · пара {i+1}<select aria-label={'URL сравнения · пара '+(i+1)} value={p.targetUrl} onChange={e=>editPair(i,{targetUrl:e.target.value,searchAgent:'',trainingAgent:''})}><option value="">Не выбран</option>{[...new Set(value.cells.filter(c=>c.robotsUrl===p.robotsUrl&&c.targetUrl&&targetOptions(p.robotsUrl).includes(c.targetUrl)).map(c=>c.targetUrl))].sort().map(u=><option key={u}>{u}</option>)}</select></label>
 <label>Токен SEARCH · пара {i+1}<select aria-label={'Токен SEARCH · пара '+(i+1)} value={p.searchAgent} onChange={e=>editPair(i,{searchAgent:e.target.value,trainingAgent:''})}><option value="">Не выбран</option>{[...new Set(search.map(c=>normalizeAgent(c.agent)))].sort().map(a=><option key={a}>{a}</option>)}</select></label>
 <label>Токен TRAINING · пара {i+1}<select aria-label={'Токен TRAINING · пара '+(i+1)} value={p.trainingAgent} onChange={e=>editPair(i,{trainingAgent:e.target.value})}><option value="">Не выбран</option>{[...new Set(training.filter(c=>s&&s.expectedDecision!==c.expectedDecision&&normalizeAgent(c.agent)!==normalizeAgent(s.agent)).map(c=>normalizeAgent(c.agent)))].sort().map(a=><option key={a}>{a}</option>)}</select></label>
 <button type="button" className="secondary" onClick={()=>update({separationPairs:value.separationPairs.filter((_,n)=>n!==i)})}>Удалить пару {i+1}</button></li>})}</ul>
 <button type="button" className="secondary" disabled={value.separationPairs.length>=16||robotsRoots.length===0} onClick={()=>update({separationPairs:[...value.separationPairs,{...emptyPair}]})}>Добавить явную пару F-01</button></section>}
 <label className="check"><input type="checkbox" checked={value.confirmOwnerPolicy} onChange={e=>onChange({...value,confirmOwnerPolicy:e.target.checked})}/>Подтверждаю собственную декларацию целей и ожидаемых решений. Это не независимо проверенная политика и не согласие на HTTP-запуск.</label>
 </fieldset>
}
