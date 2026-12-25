import {parseCatalog,parseSession} from './model';
type ApiRequest={method:'GET'|'POST';path:string};
/** Opt-in response checks for new strict owner-import endpoints. Legacy calls keep their existing contract. */
export type JsonResponsePolicy={expectedStatus:number;problem:(input:unknown,status:number)=>boolean};
function noStore(response:Response){return response.headers.get('cache-control')?.split(',').some(v=>v.trim().toLowerCase()==='no-store')===true&&!response.headers.has('etag')}
export class ApiError extends Error{constructor(public readonly status:number,public readonly problemCode?:string,public readonly request?:ApiRequest,public readonly problemStatusMatches=false,public readonly problemRow?:number|null,public readonly problemGroup?:number|null,public readonly problemProfile?:number|null){super('HTTP '+status)}}
const unauthorizedListeners=new Set<()=>void>();
export function onSessionUnauthorized(listener:()=>void){unauthorizedListeners.add(listener);return()=>{unauthorizedListeners.delete(listener)}}
function reportUnauthorized(){for(const listener of unauthorizedListeners){try{listener()}catch{/* A UI listener cannot replace the HTTP status */}}}
function isRecord(value:unknown):value is Record<string,unknown>{return typeof value==='object'&&value!==null&&!Array.isArray(value)}
async function decode(response:Response,request:ApiRequest,policy?:JsonResponsePolicy):Promise<unknown>{
 if(!response.ok){
  if(response.status===401)reportUnauthorized();
  let problemCode:string|undefined,problemRow:number|null|undefined,problemGroup:number|null|undefined,problemProfile:number|null|undefined,problemStatusMatches=false;
  if(response.headers.get('content-type')?.includes('json')){
   try{const p:unknown=await response.json();if(isRecord(p)&&typeof p.code==='string'){problemStatusMatches=policy?noStore(response)&&response.headers.get('content-type')?.split(';')[0]?.trim().toLowerCase()==='application/problem+json'&&policy.problem(p,response.status):p.status===response.status;if(!policy||problemStatusMatches)problemCode=p.code;if(policy&&problemStatusMatches&&(p.row===null||typeof p.row==='number'))problemRow=p.row;if(policy&&problemStatusMatches){if(p.groupOrdinal===null||typeof p.groupOrdinal==='number')problemGroup=p.groupOrdinal;if(p.profileOrdinal===null||typeof p.profileOrdinal==='number')problemProfile=p.profileOrdinal;}}}catch{/* HTTP status remains authoritative */}
  }
  throw new ApiError(response.status,problemCode,request,problemStatusMatches,problemRow,problemGroup,problemProfile);
 }
 if(policy&&(response.status!==policy.expectedStatus||!noStore(response)||response.headers.get('content-type')?.split(';')[0]?.trim().toLowerCase()!=='application/json'))throw Error('Сервис вернул непроверяемый ответ');
 if(!response.headers.get('content-type')?.includes('application/json'))throw Error('Сервис вернул не JSON');
 return response.json() as Promise<unknown>;
}
function workspaceHeaders(workspaceId?:string):Record<string,string>{if(workspaceId===undefined)return {};if(!/^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i.test(workspaceId))throw Error('Некорректная рабочая область');return {'X-Workspace-Id':workspaceId}}
function ensureApiPath(path:string){if(!path.startsWith('/api/v1/')||path.startsWith('//')||path.includes('\\'))throw Error('Некорректный адрес API')}
export async function fetchJson(path:string,signal:AbortSignal,workspaceId?:string,policy?:JsonResponsePolicy):Promise<unknown>{
 ensureApiPath(path);return decode(await fetch(path,{credentials:'same-origin',headers:{Accept:'application/json',...workspaceHeaders(workspaceId)},cache:'no-store',redirect:'error',signal}),{method:'GET',path},policy);
}
export async function getSession(signal:AbortSignal){return parseSession(await fetchJson('/api/v1/me',signal))}
export async function getLogoutCsrf(signal:AbortSignal){const csrf=await fetchJson('/api/v1/csrf',signal);if(!isRecord(csrf)||csrf.parameterName!=='_csrf'||typeof csrf.token!=='string'||!csrf.token||csrf.token.length>4096)throw Error('Некорректный CSRF ответ');return {name:'_csrf',value:csrf.token}}
export async function postJson(path:string,body:unknown,signal:AbortSignal,idempotencyKey?:string,workspaceId?:string,policy?:JsonResponsePolicy):Promise<unknown>{
 ensureApiPath(path);
 const csrf=await fetchJson('/api/v1/csrf',signal);
 if(!isRecord(csrf)||typeof csrf.headerName!=='string'||!['x-csrf-token','x-xsrf-token'].includes(csrf.headerName.toLowerCase())||typeof csrf.token!=='string'||!csrf.token||typeof csrf.parameterName!=='string')throw Error('Некорректный CSRF ответ');
 if(idempotencyKey!==undefined&&!/^[A-Za-z0-9._:-]{16,128}$/.test(idempotencyKey))throw Error('Некорректный ключ идемпотентности');
 const headers=new Headers({Accept:'application/json','Content-Type':'application/json',...workspaceHeaders(workspaceId),[csrf.headerName]:csrf.token});
 if(idempotencyKey)headers.set('Idempotency-Key',idempotencyKey);
 return decode(await fetch(path,{method:'POST',headers,body:JSON.stringify(body),credentials:'same-origin',cache:'no-store',redirect:'error',signal}),{method:'POST',path},policy);
}
export async function loadData(signal:AbortSignal){const session=await getSession(signal);const catalog=parseCatalog(await fetchJson('/api/v1/catalog/versions/current/rules',signal));return{session,catalog}}
export function errorMessage(e:unknown){if(e instanceof ApiError){if(e.status===401)return 'Войдите в систему, чтобы продолжить.';if(e.status===403)return 'Недостаточно прав для этого действия или сессия изменилась.';if(e.status===404)return 'Объект не найден или недоступен в выбранной рабочей области.';if(e.status===409)return 'Данные изменились или действие конфликтует с предыдущим. Проверьте актуальные данные.';if(e.status===422||e.status===400)return 'Проверьте параметры: сервер отклонил запрос.';if(e.status===503)return 'Сервис временно недоступен. Повторите запрос позже.';return 'Не удалось получить данные (HTTP '+e.status+').'}return 'Не удалось получить или проверить данные сервера. Повторите запрос.'}


