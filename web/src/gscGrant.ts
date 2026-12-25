import {fetchJson,getLogoutCsrf,postJson} from './api';
export type GrantStatus='NOT_CONNECTED'|'ACTIVE'|'EXPIRED'|'BLOCKED_STALE'|'REAUTH_REQUIRED'|'REVOKED';
export type GscConnection={available:boolean;configVersionId:string|null;scopeVersionId:string|null;propertyType:'DOMAIN'|'URL_PREFIX'|null;propertySha256:string|null;bindingRevision:string|null;grantId:string|null;grantStatus:GrantStatus;permissionLevel:'SITE_OWNER'|'SITE_FULL_USER'|'SITE_RESTRICTED_USER'|null;verifiedAt:string|null;expiresAt:string|null;blockers:string[];sourceTrust:'FIXTURE_ONLY';productionEligible:false};
const bad=()=>new Error('Несовместимые сведения о тестовом разрешении GSC');
const uuid=/^[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}$/;
const sha=/^[0-9a-f]{64}$/;
const date=(v:unknown)=>typeof v==='string'&&/^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(?:\.\d{1,9})?Z$/.test(v)&&Number.isFinite(Date.parse(v));
const nullable=(v:unknown,re:RegExp)=>v===null||typeof v==='string'&&re.test(v);
const keys=['available','configVersionId','scopeVersionId','propertyType','propertySha256','bindingRevision','grantId','grantStatus','permissionLevel','verifiedAt','expiresAt','blockers','sourceTrust','productionEligible'];
export function parseConnection(v:unknown):GscConnection{
 if(!v||typeof v!=='object'||Array.isArray(v))throw bad();const o=v as Record<string,unknown>;
 if(Object.keys(o).length!==keys.length||keys.some(k=>!Object.prototype.hasOwnProperty.call(o,k))||typeof o.available!=='boolean'||o.sourceTrust!=='FIXTURE_ONLY'||o.productionEligible!==false||!nullable(o.configVersionId,uuid)||!nullable(o.scopeVersionId,uuid)||!nullable(o.propertySha256,sha)||!nullable(o.bindingRevision,sha)||!nullable(o.grantId,uuid)||![null,'DOMAIN','URL_PREFIX'].includes(o.propertyType as never)||!['NOT_CONNECTED','ACTIVE','EXPIRED','BLOCKED_STALE','REAUTH_REQUIRED','REVOKED'].includes(o.grantStatus as string)||![null,'SITE_OWNER','SITE_FULL_USER','SITE_RESTRICTED_USER'].includes(o.permissionLevel as never)||!(o.verifiedAt===null||date(o.verifiedAt))||!(o.expiresAt===null||date(o.expiresAt))||!Array.isArray(o.blockers)||o.blockers.length>16||o.blockers.some(x=>typeof x!=='string'||!/^GSC_OAUTH_[A-Z0-9_]{1,80}$/.test(x))||new Set(o.blockers).size!==o.blockers.length)throw bad();
 const c=o as GscConnection;
 const count=[c.configVersionId,c.scopeVersionId,c.propertyType,c.propertySha256].filter(x=>x!==null).length;
 if(count!==0&&count!==4||c.available!==Boolean(c.bindingRevision)||c.available&&(count!==4||c.blockers.length!==0)||!c.available&&c.blockers.length===0)throw bad();
 const grantCount=[c.grantId,c.permissionLevel,c.verifiedAt,c.expiresAt].filter(x=>x!==null).length;
 if(c.grantStatus==='NOT_CONNECTED'?grantCount!==0:grantCount!==4||Date.parse(c.expiresAt!)<=Date.parse(c.verifiedAt!))throw bad();
 if(c.grantStatus==='ACTIVE'&&!c.available)throw bad();
 return c
}
const base=(p:string)=>{if(!uuid.test(p))throw bad();return '/api/v1/projects/'+p};
export async function getConnection(w:string,p:string,signal:AbortSignal){return parseConnection(await fetchJson(base(p)+'/gsc-connection',signal,w))}
export const canAuthorize=(c:GscConnection,owner:boolean,actor:string,config:string)=>owner&&/^oidc:[0-9a-f]{64}$/.test(actor)&&c.available&&c.configVersionId===config&&c.grantStatus!=='ACTIVE';
export const canDisconnect=(c:GscConnection,owner:boolean,actor:string)=>owner&&/^oidc:[0-9a-f]{64}$/.test(actor)&&c.grantId!==null&&['ACTIVE','EXPIRED','BLOCKED_STALE','REAUTH_REQUIRED','REVOKED'].includes(c.grantStatus);
export function authorizationFields(w:string,p:string,c:GscConnection,owner:boolean,actor:string,config:string,confirmed:boolean,csrf:string){
 if(!uuid.test(w)||!confirmed||!canAuthorize(c,owner,actor,config)||!csrf||csrf.length>4096||/[\x00-\x1f\x7f]/.test(csrf))throw bad();
 return {action:base(p)+'/gsc-grants/authorize',fields:{workspaceId:w,configVersionId:c.configVersionId!,scopeVersionId:c.scopeVersionId!,propertySha256:c.propertySha256!,bindingRevision:c.bindingRevision!,confirmReadOnlyGrant:'true',_csrf:csrf}};
}
export async function prepareAuthorization(w:string,p:string,c:GscConnection,owner:boolean,actor:string,config:string,confirmed:boolean,signal:AbortSignal){
 if(!confirmed||!canAuthorize(c,owner,actor,config))throw bad();const csrf=await getLogoutCsrf(signal);
 return authorizationFields(w,p,c,owner,actor,config,confirmed,csrf.value)
}
export async function disconnect(w:string,p:string,c:GscConnection,owner:boolean,actor:string,confirmed:boolean,signal:AbortSignal){
 if(!confirmed||!canDisconnect(c,owner,actor)||!c.grantId)throw bad();
 const result=parseConnection(await postJson(base(p)+'/gsc-grants/'+c.grantId+'/disconnect',{confirmLocalDisconnect:true},signal,undefined,w));
 return result
}
export function callbackNotice(search:string){const q=new URLSearchParams(search);if(q.size!==1||q.getAll('gsc').length!==1)return null;switch(q.get('gsc')){case 'connected':return 'Тестовый callback завершился. Проверьте маскированное состояние разрешения в выбранном проекте.';case 'denied':return 'Тестовое разрешение не выдано. Проверьте состояние в проекте.';case 'failed':return 'Тестовый callback не завершён. Проверьте состояние в проекте.';default:return null}}
