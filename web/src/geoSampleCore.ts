// Closed local GEO sample contract. All provider values are masked or registry labels.
export const bad=():never=>{throw Error('Несовместимые данные локальной GEO-выборки')};
type Obj=Record<string,unknown>;
export function record(v:unknown,keys:readonly string[]):Obj{if(v===null||typeof v!=='object'||Array.isArray(v))return bad();const o=v as Obj;if(Object.keys(o).length!==keys.length||keys.some(k=>!Object.prototype.hasOwnProperty.call(o,k)))return bad();return o}
export function one<const T extends readonly string[]>(v:unknown,values:T):T[number]{if(typeof v!=='string'||!values.includes(v))return bad();return v as T[number]}
export function bool(v:unknown){if(typeof v!=='boolean')return bad();return v}
export function integer(v:unknown,min:number,max:number){if(typeof v!=='number'||!Number.isSafeInteger(v)||v<min||v>max)return bad();return v}
export function list<T>(v:unknown,max:number,parse:(v:unknown)=>T):T[]{if(!Array.isArray(v)||v.length>max)return bad();return v.map(parse)}
export function nullable<T>(v:unknown,parse:(v:unknown)=>T):T|null{return v===null?null:parse(v)}
export const uuid=(v:unknown):string=>{if(typeof v!=='string'||!/^[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}$/.test(v))return bad();return v};
export const sha=(v:unknown):string=>{if(typeof v!=='string'||!/^[0-9a-f]{64}$/.test(v))return bad();return v};
export function utc(v:unknown):string{if(typeof v!=='string'||!/^[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}(?:\.[0-9]{1,9})?Z$/.test(v))return bad();const d=new Date(v);if(!Number.isFinite(d.getTime())||d.toISOString().slice(0,19)!==v.slice(0,19))return bad();return v}
export function ticks(v:string):bigint{const whole=Date.parse(v.slice(0,19)+'Z');return BigInt(whole)*1000000n+BigInt((v.slice(19,-1).replace(/^\./,'')+'000000000').slice(0,9))}
export function distinct<T>(a:readonly T[]){if(new Set(a).size!==a.length)bad()}
export const models=['chatgpt','claude','google-ai-mode','google-ai-overview','gemini','copilot','bing-ai-mode','perplexity','grok','mistral','deepseek','kimi','qwen','glm','meta'] as const;
export const providers=['searchapi','olostep','brightdata','oxylabs','cloro','openai-api','anthropic-api','mistral-api','gemini-api','zai-api','dataforseo','openrouter'] as const;
export const countries='AD AE AF AG AI AL AM AO AQ AR AS AT AU AW AX AZ BA BB BD BE BF BG BH BI BJ BL BM BN BO BQ BR BS BT BV BW BY BZ CA CC CD CF CG CH CI CK CL CM CN CO CR CU CV CW CX CY CZ DE DJ DK DM DO DZ EC EE EG EH ER ES ET FI FJ FK FM FO FR GA GB GD GE GF GG GH GI GL GM GN GP GQ GR GS GT GU GW GY HK HM HN HR HT HU ID IE IL IM IN IO IQ IR IS IT JE JM JO JP KE KG KH KI KM KN KP KR KW KY KZ LA LB LC LI LK LR LS LT LU LV LY MA MC MD ME MF MG MH MK ML MM MN MO MP MQ MR MS MT MU MV MW MX MY MZ NA NC NE NF NG NI NL NO NP NR NU NZ OM PA PE PF PG PH PK PL PM PN PR PS PT PW PY QA RE RO RS RU RW SA SB SC SD SE SG SH SI SJ SK SL SM SN SO SR SS ST SV SX SY SZ TC TD TF TG TH TJ TK TL TM TN TO TR TT TV TW TZ UA UG UM US UY UZ VA VC VE VG VI VN VU WF WS YE YT ZA ZM ZW'.split(' ');
export const languages='aa ab ae af ak am an ar as av ay az ba be bg bh bi bm bn bo br bs ca ce ch co cr cs cu cv cy da de dv dz ee el en eo es et eu fa ff fi fj fo fr fy ga gd gl gn gu gv ha he hi ho hr ht hu hy hz ia id ie ig ii ik in io is it iu iw ja ji jv ka kg ki kj kk kl km kn ko kr ks ku kv kw ky la lb lg li ln lo lt lu lv mg mh mi mk ml mn mo mr ms mt my na nb nd ne ng nl nn no nr nv ny oc oj om or os pa pi pl ps pt qu rm rn ro ru rw sa sc sd se sg si sk sl sm sn so sq sr ss st su sv sw ta te tg th ti tk tl tn to tr ts tt tw ty ug uk ur uz ve vi vo wa wo xh yi yo za zh zu'.split(' ');
export const declarationTrust='OWNER_DECLARED_HISTORICAL_METADATA_UNVERIFIED' as const;
export const sampleTrust='STORED_GEO_SAMPLE_ONLY' as const;
export const revision='elmo-local-observed-sample-v1' as const;
export type CellKey={model:typeof models[number];provider:typeof providers[number];country:string|null;webSearchEnabled:boolean};
export function key(v:unknown):CellKey{const o=record(v,['model','provider','country','webSearchEnabled']);return {model:one(o.model,models),provider:one(o.provider,providers),country:nullable(o.country,x=>one(x,countries)),webSearchEnabled:bool(o.webSearchEnabled)}}
export function keyId(k:CellKey){return JSON.stringify([k.model,k.provider,k.country,k.webSearchEnabled])}
export type Declarations={expectedPromptId:string;declaredPromptTextSha256:string|null;declaredLanguage:string|null;declaredBrandDictionarySha256:string|null};
export function declarations(v:unknown):Declarations{const o=record(v,['expectedPromptId','declaredPromptTextSha256','declaredLanguage','declaredBrandDictionarySha256']);return {expectedPromptId:uuid(o.expectedPromptId),declaredPromptTextSha256:nullable(o.declaredPromptTextSha256,sha),declaredLanguage:nullable(o.declaredLanguage,x=>one(x,languages)),declaredBrandDictionarySha256:nullable(o.declaredBrandDictionarySha256,sha)}}
export type CellPlan={key:CellKey;expectedCount:number;selectedImportIds:string[]};
export function cellPlan(v:unknown):CellPlan{const o=record(v,['key','expectedCount','selectedImportIds']);const c={key:key(o.key),expectedCount:integer(o.expectedCount,1,60),selectedImportIds:list(o.selectedImportIds,60,uuid)};distinct(c.selectedImportIds);if(c.selectedImportIds.length>c.expectedCount)return bad();return c}
export function validateCells(cells:CellPlan[]){if(cells.length<1||cells.length>8)return bad();distinct(cells.map(c=>keyId(c.key)));const ids=cells.flatMap(c=>c.selectedImportIds);distinct(ids);if(ids.length<1||cells.reduce((n,c)=>n+c.expectedCount,0)>120)return bad();return cells}
export function validateWindow(start:string,end:string,planned:string){if(ticks(end)<=ticks(start)||ticks(end)>ticks(planned)||ticks(end)-ticks(start)>90n*86400000000000n)return bad()}
export type Ratio={numerator:number;denominator:number};
export function ratio(v:unknown):Ratio{const o=record(v,['numerator','denominator']);const r={numerator:integer(o.numerator,0,120),denominator:integer(o.denominator,1,120)};if(r.numerator>r.denominator)return bad();return r}
export function ratioMatches(r:Ratio|null,n:number,d:number,enabled=true){if(enabled&&d>0){if(!r||r.numerator!==n||r.denominator!==d)bad()}else if(r!==null)bad()}
export function formatRatio(r:Ratio|null){return r===null?'Нет данных':r.numerator+'/'+r.denominator+' ('+(100*r.numerator/r.denominator).toFixed(1)+'%)'}
export function authorized(owner:boolean,actor:string){return owner&&actor.length>0&&actor.length<=256&&actor.trim()===actor&&!/[\x00-\x1f\x7f]/.test(actor)}
