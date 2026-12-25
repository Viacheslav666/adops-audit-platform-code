import type {Rule} from './model';
import {structureRuleIds,structureUrl,type StructureRuleId} from './liveStructurePolicy';
type TargetDraft={url:string;rows:string;numberA:string;numberB:string;flagA:boolean|null;flagB:boolean|null;flagC:boolean|null;emptyConfirmed:boolean};
export type StructurePolicyDraft={ruleId:StructureRuleId;targets:TargetDraft[]};
const fresh=():TargetDraft=>({url:'',rows:'',numberA:'',numberB:'',flagA:null,flagB:null,flagC:null,emptyConfirmed:false});
const tokens=(v:string)=>v.trim()?v.trim().split(/\s+/):[];
const lines=(v:string)=>v.trim()?v.trim().split(/\r?\n/).map(x=>tokens(x)):[];
const number=(v:string)=>/^\d+$/.test(v)?Number(v):null;
function mapping(rows:string[][],width:number,value:(r:string[])=>unknown){
 if(rows.some(r=>r.length!==width)||new Set(rows.map(r=>r[0])).size!==rows.length)return null;
 return Object.fromEntries(rows.map(r=>[r[0],value(r)]));
}
function signals(rows:string[][]){
 if(rows.some(r=>r.length!==3)||new Set(rows.map(r=>r[0]+':'+r[1])).size!==rows.length)return null;
 const result:Record<string,Record<string,string>>=Object.create(null);for(const r of rows){const [ua,category,signal]=r;if(!ua||!category||!signal)return null;if(!result[ua])result[ua]=Object.create(null);result[ua]![category]=signal}return result;
}
export function structureDraftInput(value:StructurePolicyDraft[]):unknown[]{return value.map(p=>({ruleId:p.ruleId,targets:p.targets.map(t=>{
 const rows=lines(t.rows),hashes=t.emptyConfirmed||t.rows.trim()?tokens(t.rows):null;
 switch(p.ruleId){
 case 'M-22':return {url:t.url,expectedRelativeHrefTargets:mapping(rows,2,r=>r[1])};
 case 'M-29':return {url:t.url,expectedSectionUrlHashes:tokens(t.rows)};
 case 'M-32':return {url:t.url,maxPathTokenOccurrences:number(t.numberA),maxPathChars:number(t.numberB),excludedTokenHashes:hashes};
 case 'M-39':return {url:t.url,genericAnchorTextHashes:hashes};
 case 'M-40':return {url:t.url,expectedItems:rows.map((r,i)=>r.length===2?{position:i+1,itemSha256:r[0],nameSha256:r[1]}:null)};
 case 'M-42':return {url:t.url,maxTokenOccurrences:number(t.numberA),maxCommaPhrases:number(t.numberB),excludedImageSrcHashes:hashes};
 case 'M-45':return {url:t.url,registeredExternalTargets:rows.some(r=>r.length<2||r.length>4)||new Set(rows.map(r=>r[0])).size!==rows.length?null:Object.fromEntries(rows.map(r=>[r[0],r.slice(1)]))};
 case 'M-49':return {url:t.url,expectedAlternates:mapping(rows,2,r=>r[1])};
 case 'M-67':return {url:t.url,requireIndexableDeclaration:t.flagA,requireSnippetAllowed:t.flagB,minSnippetChars:number(t.numberA),prohibitDataNosnippet:t.flagC};
 case 'M-71':return {url:t.url,expectedSignals:signals(rows)};
 default:return {url:t.url};
 }
})}))}
const rowLabels:Partial<Record<StructureRuleId,string>>={
 'M-22':'SHA-256 исходного относительного href и SHA-256 ожидаемого канонического URL (два хеша в строке)',
 'M-29':'SHA-256 ожидаемых URL разделов (1–100)',
 'M-32':'SHA-256 исключаемых токенов пути (0–100)',
 'M-39':'SHA-256 общих исходных текстов ссылок (0–100)',
 'M-40':'SHA-256 URL элемента и SHA-256 его имени (два хеша в строке; порядок 1–20)',
 'M-42':'SHA-256 исключаемых исходных image src (0–100)',
 'M-45':'SHA-256 зарегистрированного URL и обязательные rel (sponsored/nofollow/ugc через пробел)',
 'M-49':'Языковой код и SHA-256 одобренного канонического URL (например ru-RU <хеш>)',
 'M-71':'Три поля в строке: user-agent, категория search/ai-input/ai-train, YES/NO'
};
const optionallyEmpty=['M-32','M-39','M-42'];
export function LiveStructurePolicyEditor({selected,urls,rules,value,onChange}:{selected:string[];urls:string[];rules:Rule[];value:StructurePolicyDraft[];onChange:(v:StructurePolicyDraft[])=>void}){
 return <section aria-label="Статические политики структуры HTTP v5"><h5>Статические политики структуры HTTP v5</h5><p>Только первый ответ точно выбранного URL. Хеши ожидаемых значений не разрешают сетевые переходы. Не запрашиваются ссылки, изображения, hreflang, ресурсы и дополнительные URL; не выполняется рендер. Только локальное известное несовпадение M-22 может дать FAIL, остальные наблюдения неполные, ни одно из новых правил не даёт PASS.</p>{structureRuleIds.filter(id=>selected.includes(id)).map(id=>{const p=value.find(x=>x.ruleId===id);const replace=(next:StructurePolicyDraft)=>onChange(value.map(x=>x.ruleId===id?next:x));const update=(i:number,x:Partial<TargetDraft>)=>p&&replace({...p,targets:p.targets.map((t,j)=>i===j?{...t,...x}:t)});
 return <fieldset key={id}><legend>{id} · {rules.find(r=>r.id===id)?.title??''}</legend><label className="check"><input type="checkbox" checked={!!p} onChange={e=>onChange(e.target.checked?[...value,{ruleId:id,targets:[fresh()]}]:value.filter(x=>x.ruleId!==id))}/>Задать явную политику структуры {id}</label>{!p?<p>Политика не задана — NO_DATA.</p>:<>{p.targets.map((t,i)=><fieldset key={i}><legend>Точный URL {i+1}</legend><label htmlFor={'structure-'+id+'-'+i}>URL первого ответа {id} #{i+1}</label><select id={'structure-'+id+'-'+i} value={t.url} onChange={e=>update(i,{url:e.target.value})}><option value="">Не выбран</option>{urls.filter(u=>{try{return !!structureUrl(u)&&(id!=='M-71'||new URL(u).pathname==='/robots.txt')}catch{return false}}).map(u=><option key={u}>{u}</option>)}</select>
 {rowLabels[id]&&<><label>{rowLabels[id]}<textarea rows={4} maxLength={14000} value={t.rows} onChange={e=>update(i,{rows:e.target.value,emptyConfirmed:false})}/></label>{optionallyEmpty.includes(id)&&<label className="check"><input type="checkbox" checked={t.emptyConfirmed} onChange={e=>update(i,{emptyConfirmed:e.target.checked})}/>Явно подтверждаю пустой список исключений/ожиданий</label>}</>}
 {id==='M-32'&&<><label>Максимум повторений токена пути (1–100)<input type="number" min={1} max={100} value={t.numberA} onChange={e=>update(i,{numberA:e.target.value})}/></label><label>Максимальная длина пути (1–8192)<input type="number" min={1} max={8192} value={t.numberB} onChange={e=>update(i,{numberB:e.target.value})}/></label></>}
 {id==='M-42'&&<><label>Максимум повторений токена (1–100)<input type="number" min={1} max={100} value={t.numberA} onChange={e=>update(i,{numberA:e.target.value})}/></label><label>Максимум фраз через запятую (1–100)<input type="number" min={1} max={100} value={t.numberB} onChange={e=>update(i,{numberB:e.target.value})}/></label></>}
 {id==='M-43'&&<p>Только декларации исходного HTML; не вычисленные стили и не скрытие в браузере.</p>}
 {id==='M-67'&&<>{([['flagA','Требовать декларацию индексируемости'],['flagB','Требовать разрешение сниппета'],['flagC','Запретить data-nosnippet']] as const).map(([field,label])=><label key={field}>{label}<select value={t[field]===null?'':String(t[field])} onChange={e=>update(i,{[field]:e.target.value===''?null:e.target.value==='true'})}><option value="">Не выбрано</option><option value="true">Да</option><option value="false">Нет</option></select></label>)}<label>Минимум символов сниппета (0–1000000)<input type="number" min={0} max={1000000} value={t.numberA} onChange={e=>update(i,{numberA:e.target.value})}/></label><p>Только декларации для Googlebot; не фактическая индексируемость или показ сниппета.</p></>}
 {id==='M-71'&&<p>Только декларации Content-Signal в точном /robots.txt, не подтверждение соблюдения или блокировки доступа.</p>}
 <button type="button" className="secondary" disabled={p.targets.length<=1} onClick={()=>replace({...p,targets:p.targets.filter((_,j)=>j!==i)})}>Удалить URL {i+1}</button></fieldset>)}<button type="button" className="secondary" disabled={p.targets.length>=8} onClick={()=>replace({...p,targets:[...p.targets,fresh()]})}>Добавить точный URL {id}</button></>}</fieldset>})}</section>
}
