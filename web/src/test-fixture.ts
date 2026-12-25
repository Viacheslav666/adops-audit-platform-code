import {expectedVersion,expectedRuleCount,type Catalog,type Rule} from './model';
export const rule:Rule={id:'M-05',section:'Техника',title:'Редиректы',level:'базовый',cadence:'✔',source:'OpenSEO',mode:'AUTO',readiness:'UNIMPLEMENTED',why:'',method:'',api:'',apiDoc:'',checkDoc:'',example:'Шаблон'};
export const catalogFixture:Catalog={version:expectedVersion,rules:Array.from({length:expectedRuleCount},(_,i)=>({...rule,id:'M-'+(i+1),mode:i<55?'AUTO':i<167?'PARTIAL':i<168?'MANUAL':'UNCLASSIFIED'}))};
