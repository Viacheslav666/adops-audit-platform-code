
import type {Rule} from './model';
import {staticRuleIds,type StaticRuleId} from './liveStaticPolicy';
type TargetDraft={url:string;minHstsSeconds:string;requireIncludeSubdomains:boolean|null;maxCommentBytes:string;maxCommentBasisPoints:string;prohibitKeywordLists:boolean;expectedTypes:('Organization'|'BreadcrumbList')[]};
export type StaticPolicyDraft={ruleId:StaticRuleId;targets:TargetDraft[]};
const fresh=():TargetDraft=>({url:'',minHstsSeconds:'',requireIncludeSubdomains:null,maxCommentBytes:'',maxCommentBasisPoints:'',prohibitKeywordLists:false,expectedTypes:[]});
function numeric(v:string){return /^[0-9]+$/.test(v)&&Number.isSafeInteger(Number(v))?Number(v):null}
/** Convert only explicit per-rule fields; invalid/incomplete draft fails strict local compiler. */
export function staticDraftInput(value:StaticPolicyDraft[]):unknown[]{return value.map(p=>({ruleId:p.ruleId,targets:p.targets.map(t=>{
 switch(p.ruleId){
 case 'X-01':return {url:t.url,minHstsSeconds:numeric(t.minHstsSeconds),requireIncludeSubdomains:t.requireIncludeSubdomains};
 case 'M-15':return {url:t.url,maxCommentBytes:numeric(t.maxCommentBytes),maxCommentBasisPoints:numeric(t.maxCommentBasisPoints)};
 case 'M-37':return {url:t.url,prohibitKeywordLists:t.prohibitKeywordLists};
 case 'M-48a':return {url:t.url,expectedTypes:t.expectedTypes};
 default:return {url:t.url};
 }
})}))}
export function LiveStaticPolicyEditor({selected,urls,rules,value,onChange}:{selected:string[];urls:string[];rules:Rule[];value:StaticPolicyDraft[];onChange:(v:StaticPolicyDraft[])=>void}){
 return <section aria-label="Статические политики HTTP v3"><h5>Статические политики HTTP v3</h5><p>Только точные URL сохранённой области и первый ответ. Нет автоматического перехода по ссылкам, скачивания иконок, JavaScript/CSS, рендера или внешней проверки схемы. Все шесть правил дают только неполные FAIL/PARTIAL/NO_DATA; не PASS.</p>{staticRuleIds.filter(id=>selected.includes(id)).map(id=>{const p=value.find(x=>x.ruleId===id);const replace=(next:StaticPolicyDraft)=>onChange(value.map(x=>x.ruleId===id?next:x));const update=(i:number,x:Partial<TargetDraft>)=>p&&replace({...p,targets:p.targets.map((t,j)=>i===j?{...t,...x}:t)});
 return <fieldset key={id}><legend>{id} · {rules.find(r=>r.id===id)?.title??''}</legend><label className="check"><input type="checkbox" checked={!!p} onChange={e=>onChange(e.target.checked?[...value,{ruleId:id,targets:[fresh()]}]:value.filter(x=>x.ruleId!==id))}/>Задать явную статическую политику {id}</label>{!p?<p>Политика не задана — NO_DATA.</p>:<>{p.targets.map((t,i)=><fieldset key={i}><legend>Точный URL {i+1}</legend><label htmlFor={'static-'+id+'-'+i}>URL первого ответа {id} #{i+1}</label><select id={'static-'+id+'-'+i} value={t.url} onChange={e=>update(i,{url:e.target.value})}><option value="">Не выбран</option>{urls.filter(u=>id!=='X-01'||u.startsWith('https://')).map(u=><option key={u}>{u}</option>)}</select>
 {id==='X-01'&&<><label>Минимальный HSTS max-age (секунды)<input type="number" min={1} max={315360000} value={t.minHstsSeconds} onChange={e=>update(i,{minHstsSeconds:e.target.value})}/></label><label htmlFor={'hsts-sub-'+i}>Требуются includeSubDomains</label><select id={'hsts-sub-'+i} value={t.requireIncludeSubdomains===null?'':String(t.requireIncludeSubdomains)} onChange={e=>update(i,{requireIncludeSubdomains:e.target.value===''?null:e.target.value==='true'})}><option value="">Не выбрано</option><option value="true">Да</option><option value="false">Нет</option></select></>}
 {id==='M-X1'&&<p>Предел HTML 200000 байт; только декларации иконок, не их доступность.</p>}
 {id==='M-15'&&<><label>Максимум байт комментариев<input type="number" min={0} max={1048576} value={t.maxCommentBytes} onChange={e=>update(i,{maxCommentBytes:e.target.value})}/></label><label>Максимум доли комментариев (базисные пункты, 100 = 1%)<input type="number" min={0} max={10000} value={t.maxCommentBasisPoints} onChange={e=>update(i,{maxCommentBasisPoints:e.target.value})}/></label></>}
 {id==='M-21'&&<p>Только строгий UTF-8 и объявления charset; не внешний HTML-валидатор.</p>}
 {id==='M-37'&&<label className="check"><input type="checkbox" checked={t.prohibitKeywordLists} onChange={e=>update(i,{prohibitKeywordLists:e.target.checked})}/>Явно запрещаю списки meta keywords (не оценка спама)</label>}
 {id==='M-48a'&&<fieldset><legend>Ожидаемые типы JSON-LD в этом шаблоне</legend>{(['Organization','BreadcrumbList'] as const).map(x=><label className="check" key={x}><input type="checkbox" checked={t.expectedTypes.includes(x)} onChange={e=>update(i,{expectedTypes:e.target.checked?[...t.expectedTypes,x]:t.expectedTypes.filter(y=>y!==x)})}/>{x}</label>)}</fieldset>}
 <button type="button" className="secondary" disabled={p.targets.length<=1} onClick={()=>replace({...p,targets:p.targets.filter((_,j)=>j!==i)})}>Удалить URL {i+1}</button></fieldset>)}<button type="button" className="secondary" disabled={p.targets.length>=8} onClick={()=>replace({...p,targets:[...p.targets,fresh()]})}>Добавить точный URL {id}</button></>}</fieldset>})}</section>
}
