import type {Session} from './model';
/** Fixed local auth routes; no IdP URL, client token, login/password form or redirect target in browser state. */
export function loginDenied(search:string):boolean{return new URLSearchParams(search).get('login')==='denied'}
export function sameSession(previous:Session,current:Session):boolean{
 if(previous.username!==current.username||previous.roles.length!==current.roles.length)return false;
 const a=[...previous.roles].sort(),b=[...current.roles].sort();return a.every((r,i)=>r===b[i])
}

