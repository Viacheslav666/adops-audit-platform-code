import {useState} from 'react';
import {ownGraphRuleIds,type OwnGraphRuleId,type OwnGraphWitness} from './storedOwnGraph';
import type {GraphPage} from './storedGraph';
import type {StoredEvidence} from './storedImport';
export type OwnGraphDrafts=Partial<Record<OwnGraphRuleId,string>>;
export function ownGraphPolicyInput(drafts:OwnGraphDrafts,selected:string[]){
 return ownGraphRuleIds.filter(id=>selected.includes(id)&&drafts[id]!==undefined).map(ruleId=>{
 const raw=drafts[ruleId]!.trim();if(ruleId==='N-17')return {ruleId,ownTargetUrlSha256:raw?raw.split(/\s+/):[]};
 const lines=raw?raw.split(/\r?\n/).map(x=>x.trim().split(/\s+/)):[];if(lines.some(x=>x.length!==2))throw Error('Введите по два точных SHA-256 в строке.');return {ruleId,pairs:lines.map(([hubUrlSha256,childUrlSha256])=>({hubUrlSha256,childUrlSha256}))}
 });
}
const labels:Record<OwnGraphRuleId,string>={'N-17':'SHA-256 целевых страниц своего сайта (1–5 хешей через пробел или перевод строки)','F-07':'SHA-256 главной и дочерней страниц (hub, child — два хеша в строке, до 20)'};
export function OwnGraphPolicyEditor({selected,drafts,onChange,pages,rootSha}:{selected:string[];drafts:OwnGraphDrafts;onChange:(v:OwnGraphDrafts)=>void;pages:GraphPage[];rootSha:string|null}){
 const [target,setTarget]=useState(''),[hub,setHub]=useState(''),[child,setChild]=useState('');
 const unique=pages.filter(p=>pages.filter(x=>x.urlSha256===p.urlSha256).length===1),available=(v:string)=>unique.some(p=>p.urlSha256===v);
 if(!selected.some(id=>ownGraphRuleIds.some(r=>r===id)))return null;
 function append(id:OwnGraphRuleId,line:string){const raw=drafts[id]??'';onChange({...drafts,[id]:raw.trim()?raw.trim()+'\n'+line:line})}
 const nCount=(drafts['N-17']??'').trim().split(/\s+/).filter(Boolean).length,fCount=(drafts['F-07']??'').trim().split(/\r?\n/).filter(Boolean).length;
 return <section aria-label="Явные политики собственного графа v6"><h4>Явные политики собственного графа v6</h4>
 <p>Укажите SHA-256 вручную или выберите точные сохранённые хеши ниже. Сравнение использует один явно выбранный импорт Canonry Graph. Корень берётся только из закреплённого источника, не задаётся владельцем. Не выполняет новых HTTP или иных запросов к провайдеру. Не заданная политика, неполная или неоднозначная выборка могут дать NO_DATA.</p>
 <p>N-17: только наблюдаемый путь от корня своего сайта, до 8 переходов; без вывода о конкурентах, доступности или полноте сайта. F-07: только обе сохранённые followable ANCHOR-ссылки между явно заданными ролями hub и child; не доказательство тематического кластера, содержания или свежести фактов.</p>
 {unique.length>0&&<p>В явно выбранном импорте: {unique.length} уникальных сохранённых SHA-256 страниц. {rootSha&&<>Корень (SHA-256): <span style={{overflowWrap:'anywhere'}}>{rootSha}</span>.</>} Не полный перечень сайта.</p>}
 {ownGraphRuleIds.filter(id=>selected.includes(id)).map(id=><fieldset key={id}><legend>{id}</legend><label className="check"><input type="checkbox" checked={drafts[id]!==undefined} onChange={e=>{const next={...drafts};if(e.target.checked)next[id]='';else delete next[id];onChange(next)}}/>Задать явную политику графа {id}</label>{drafts[id]!==undefined&&<>
 <label>{labels[id]}<textarea aria-label={labels[id]} rows={3} maxLength={id==='N-17'?325:2660} value={drafts[id]} onChange={e=>onChange({...drafts,[id]:e.target.value})}/></label>
 {unique.length>0&&(id==='N-17'?<><label>Выбрать точную сохранённую цель N-17<select aria-label="Выбрать точную сохранённую цель N-17" value={target} onChange={e=>setTarget(e.target.value)}><option value="">Не выбрана</option>{unique.filter(p=>p.urlSha256!==rootSha).map(p=><option key={p.ordinal} value={p.urlSha256}>PAGE №{p.ordinal} · {p.urlSha256}</option>)}</select></label><button type="button" className="secondary" disabled={!target||!available(target)||target===rootSha||nCount>=5||(drafts[id]??'').split(/\s+/).includes(target)} onClick={()=>{append(id,target);setTarget('')}}>Добавить цель N-17</button></>:<>
 <label>Выбрать сохранённый hub F-07<select aria-label="Выбрать сохранённый hub F-07" value={hub} onChange={e=>setHub(e.target.value)}><option value="">Не выбран</option>{unique.map(p=><option key={p.ordinal} value={p.urlSha256}>PAGE №{p.ordinal} · {p.urlSha256}</option>)}</select></label>
 <label>Выбрать сохранённый child F-07<select aria-label="Выбрать сохранённый child F-07" value={child} onChange={e=>setChild(e.target.value)}><option value="">Не выбран</option>{unique.map(p=><option key={p.ordinal} value={p.urlSha256}>PAGE №{p.ordinal} · {p.urlSha256}</option>)}</select></label><button type="button" className="secondary" disabled={!hub||!child||hub===child||!available(hub)||!available(child)||fCount>=20||(drafts[id]??'').trim().split(/\r?\n/).some(x=>x.trim().split(/\s+/).join(' ')===hub+' '+child)} onClick={()=>{append(id,hub+' '+child);setHub('');setChild('')}}>Добавить явную пару F-07</button></>)}</>}</fieldset>)}</section>
}
export function OwnGraphWitnessView({groups,evidence,ruleId}:{groups:OwnGraphWitness[];evidence:StoredEvidence[];ruleId:string}){
 const nav=ruleId==='N-17';if(!groups.length)return <p>Нет подтверждённого наблюдения в выбранном источнике. Это не доказательство отсутствия пути или обратной ссылки.</p>;
 return <details><summary>{nav?'Наблюдаемый путь по сохранённому графу своего сайта':'Две сохранённые ссылки в заданной паре'} ({groups.length})</summary><p>Только целые положительные группы исходных узлов и рёбер; общие ссылки на доказательства не считаются повторно. Неполное наблюдение, не PASS и не сравнение с конкурентами или редакционная оценка.</p><ol>{groups.map((g,i)=><li key={i}>{'targetUrlSha256' in g?<><strong>Наблюдаемые переходы: {(g.refs.length-1)/2}</strong><p style={{overflowWrap:'anywhere'}}>SHA-256 цели {g.targetUrlSha256}</p></>:<><strong>Явные роли: hub → child и child → hub</strong><p style={{overflowWrap:'anywhere'}}>SHA-256 hub {g.hubUrlSha256}<br/>SHA-256 child {g.childUrlSha256}</p></>}<ol>{g.refs.map((ref,j)=>{const e=evidence.find(e=>e.source==='CANONRY_GRAPH'&&e.kind===ref.kind&&e.ordinal===ref.ordinal);const label=nav?(j===0?'Корень: ':j===g.refs.length-1?'Цель: ':''):['Hub: ','Hub → child: ','Child: ','Child → hub: '][j];return <li key={j}>{label}{e?<a href={'#stored-evidence-'+e.evidenceId}>{ref.kind} №{ref.ordinal}</a>:null}</li>})}</ol></li>)}</ol></details>
}
