export const modes=['AUTO','PARTIAL','MANUAL','UNCLASSIFIED'] as const;
export type Mode=typeof modes[number];
export const modeLabels:Record<Mode,string>={AUTO:'Автоматический',PARTIAL:'Частично автоматический',MANUAL:'Ручной',UNCLASSIFIED:'Не классифицирован'};
export const expectedVersion='2026-12-23-v1';
export const expectedRuleCount=184;
export interface Rule{id:string;section:string;title:string;level:string;cadence:string;source:string;mode:Mode;readiness:'UNIMPLEMENTED';why:string;method:string;api:string;apiDoc:string;checkDoc:string;example:string}
export interface Catalog{version:string;rules:Rule[]}
export interface Session{username:string;roles:string[]}
const textFields=['id','section','title','level','cadence','source','why','method','api','apiDoc','checkDoc','example'] as const;
function record(value:unknown):value is Record<string,unknown>{return typeof value==='object'&&value!==null&&!Array.isArray(value)}
export function parseCatalog(value:unknown):Catalog{
 if(!record(value)||value.version!==expectedVersion||Object.keys(value).length!==2||!Array.isArray(value.rules)||value.rules.length!==expectedRuleCount)throw Error('Несовместимая версия или неполный каталог');
 const ids=new Set<string>(); const rules:Rule[]=[];
 for(const row of value.rules){
  if(!record(row)||Object.keys(row).length!==14||!textFields.every(f=>typeof row[f]==='string')||!modes.includes(row.mode as Mode)||row.readiness!=='UNIMPLEMENTED')throw Error('Некорректное описание правила');
  const r=row as unknown as Rule;
  if(!/^[MFSNAX]-[A-Z]?[0-9]+[a-z]?$/.test(r.id)||!r.title.trim()||!r.section.trim()||!r.source.trim()||!r.example.trim()||ids.has(r.id))throw Error('Пустой или повторный идентификатор правила');
  ids.add(r.id);rules.push(r);
 }
 const tally=counts(rules);if(tally.AUTO!==55||tally.PARTIAL!==112||tally.MANUAL!==1||tally.UNCLASSIFIED!==16)throw Error('Несовместимый состав режимов');
 return {version:expectedVersion,rules};
}
export function parseSession(value:unknown):Session{
 if(!record(value)||Object.keys(value).length!==2||typeof value.username!=='string'||!value.username||!Array.isArray(value.roles)||!value.roles.every(r=>typeof r==='string')||new Set(value.roles).size!==value.roles.length)throw Error('Некорректный ответ сессии');
 return{username:value.username,roles:value.roles as string[]};
}
export type Filters={search:string;mode:'ALL'|Mode;section:string};
export const initialFilters:Filters={search:'',mode:'ALL',section:''};
export function filterRules(rules:Rule[],f:Filters):Rule[]{const q=f.search.trim().toLocaleLowerCase('ru');return rules.filter(r=>(f.mode==='ALL'||r.mode===f.mode)&&(!f.section||r.section===f.section)&&(!q||[r.id,r.title,r.section,r.source].some(t=>t.toLocaleLowerCase('ru').includes(q))))}
export function counts(rules:Rule[]){const result:Record<Mode,number>={AUTO:0,PARTIAL:0,MANUAL:0,UNCLASSIFIED:0};rules.forEach(r=>result[r.mode]++);return result}
export function safeDocLink(value:string):string|null{try{const u=new URL(value);return u.protocol==='https:'&&!u.username&&!u.password?u.href:null}catch{return null}}
