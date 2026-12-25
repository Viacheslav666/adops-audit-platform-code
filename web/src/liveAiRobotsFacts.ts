import {exact,one,list,token,purposes,decisions,aiRobotsRuleIds,ownerUtc,aiRobotsRevision,type Purpose,type Decision,type AiRobotsRuleId} from './liveAiRobotsPolicy';
const invalid=()=>new Error('Несовместимые маскированные факты декларации AI robots');
export const bodyStates=['READY_200_UTF8_TEXT','NON_SUCCESS','BODY_INCOMPLETE','UNSUPPORTED_MEDIA','NON_IDENTITY','INVALID_ENCODING','PARSER_LIMIT','UNSUPPORTED_SYNTAX'] as const;
export type BodyState=typeof bodyStates[number];
const sources=['MATCHED_RULE','DEFAULT_NO_MATCH_ALLOW'] as const,groups=['EXACT','WILDCARD','NO_MATCH'] as const,comparisons=['MATCH','CONFLICT'] as const,separations=['SEPARATION_MATCH','SEPARATION_CONFLICT'] as const;
const nullable=<T>(v:unknown,parse:(x:unknown)=>T):T|null=>v===null?null:parse(v);
const sha=(v:unknown):string=>{if(typeof v!=='string'||!/^[a-f0-9]{64}$/.test(v))throw invalid();return v};
const integer=(v:unknown,min:number,max:number):number=>{if(typeof v!=='number'||!Number.isSafeInteger(v)||v<min||v>max)throw invalid();return v};
export type AiCellFact={cellOrdinal:number;targetUrlSha256:string;purpose:Purpose;agent:string;expectedDecision:Decision;observedDecision:Decision|null;decisionSource:typeof sources[number]|null;group:typeof groups[number]|null;winningLineOrdinal:number|null;winningSpecificity:number|null;winningRuleSha256:string|null;comparison:typeof comparisons[number]|null};
function cell(v:unknown,bodyState:BodyState):AiCellFact{
 const o=exact(v,['cellOrdinal','targetUrlSha256','purpose','agent','expectedDecision','observedDecision','decisionSource','group','winningLineOrdinal','winningSpecificity','winningRuleSha256','comparison']);
 const c:AiCellFact={cellOrdinal:integer(o.cellOrdinal,1,32),targetUrlSha256:sha(o.targetUrlSha256),purpose:one(o.purpose,purposes),agent:token(o.agent),expectedDecision:one(o.expectedDecision,decisions),observedDecision:nullable(o.observedDecision,x=>one(x,decisions)),decisionSource:nullable(o.decisionSource,x=>one(x,sources)),group:nullable(o.group,x=>one(x,groups)),winningLineOrdinal:nullable(o.winningLineOrdinal,x=>integer(x,1,20000)),winningSpecificity:nullable(o.winningSpecificity,x=>integer(x,1,1024)),winningRuleSha256:nullable(o.winningRuleSha256,sha),comparison:nullable(o.comparison,x=>one(x,comparisons))};
 const values=[c.observedDecision,c.decisionSource,c.group,c.winningLineOrdinal,c.winningSpecificity,c.winningRuleSha256,c.comparison],winner=[c.winningLineOrdinal,c.winningSpecificity,c.winningRuleSha256];
 if(c.agent!==o.agent)throw invalid();
 if(bodyState!=='READY_200_UTF8_TEXT'){if(values.some(x=>x!==null))throw invalid();return c}
 if(c.observedDecision===null||c.comparison!==(c.observedDecision===c.expectedDecision?'MATCH':'CONFLICT'))throw invalid();
 if(c.decisionSource==='DEFAULT_NO_MATCH_ALLOW'){if(c.observedDecision!=='ALLOW'||c.group!=='NO_MATCH'||winner.some(x=>x!==null))throw invalid()}
 else if(c.decisionSource==='MATCHED_RULE'){if((c.group!=='EXACT'&&c.group!=='WILDCARD')||winner.some(x=>x===null))throw invalid()}
 else throw invalid();
 return c
}
export type AiPairFact={searchCellOrdinal:number;trainingCellOrdinal:number;comparison:typeof separations[number]|null};
function pair(v:unknown,cells:AiCellFact[]):AiPairFact{
 const o=exact(v,['searchCellOrdinal','trainingCellOrdinal','comparison']),p={searchCellOrdinal:integer(o.searchCellOrdinal,1,32),trainingCellOrdinal:integer(o.trainingCellOrdinal,1,32),comparison:nullable(o.comparison,x=>one(x,separations))};
 const s=cells[p.searchCellOrdinal-1],t=cells[p.trainingCellOrdinal-1];
 if(!s||!t||s.purpose!=='SEARCH'||t.purpose!=='TRAINING'||s.targetUrlSha256!==t.targetUrlSha256||s.agent===t.agent||s.expectedDecision===t.expectedDecision)throw invalid();
 const expected=s.comparison===null||t.comparison===null?null:s.comparison==='MATCH'&&t.comparison==='MATCH'?'SEPARATION_MATCH':'SEPARATION_CONFLICT';
 if(p.comparison!==expected)throw invalid();return p
}
export type AiRobotsFacts={bodyState:BodyState;cells:AiCellFact[];pairs:AiPairFact[]};
export function parseAiRobotsFacts(v:unknown):AiRobotsFacts{
 const o=exact(v,['bodyState','cells','pairs']),bodyState=one(o.bodyState,bodyStates),cells=list(o.cells,1,32,x=>cell(x,bodyState)),pairs=list(o.pairs,0,8,x=>pair(x,cells));
 if(cells.some((c,i)=>c.cellOrdinal!==i+1)||new Set(cells.map(c=>JSON.stringify([c.targetUrlSha256,c.agent]))).size!==cells.length||pairs.some((p,i)=>{const prev=pairs[i-1];return !!prev&&(prev.searchCellOrdinal>p.searchCellOrdinal||prev.searchCellOrdinal===p.searchCellOrdinal&&prev.trainingCellOrdinal>=p.trainingCellOrdinal)}))throw invalid();
 return {bodyState,cells,pairs};
}
export function localAiRobotsAssessment(facts:AiRobotsFacts,ruleId:AiRobotsRuleId){
 const comparisons=ruleId==='F-01'?facts.pairs.map(p=>p.comparison):facts.cells.filter(c=>c.purpose===(ruleId==='M-61'?'SEARCH':'TRAINING')).map(c=>c.comparison),prefix=ruleId==='F-01'?'AI_SEARCH_TRAINING_SEPARATION':ruleId==='M-61'?'AI_SEARCH_DECLARATION':'AI_TRAINING_DECLARATION';
 const reasons:string[]=[];if(comparisons.some(c=>c==='CONFLICT'||c==='SEPARATION_CONFLICT'))reasons.push(prefix+'_CONFLICT_CANDIDATE');if(comparisons.some(c=>c==='MATCH'||c==='SEPARATION_MATCH'))reasons.push(prefix+'_MATCH');
 return {verdict:reasons.length?'PARTIAL' as const:'NO_DATA' as const,complete:false as const,reasons:reasons.length?reasons:[facts.bodyState==='READY_200_UTF8_TEXT'?'SOURCE_UNAVAILABLE':facts.bodyState]}
}
export function validateAiRobotsRuleIds(facts:AiRobotsFacts,ids:string[]){if(new Set(ids).size!==ids.length||ids.some(id=>!aiRobotsRuleIds.some(r=>r===id)||localAiRobotsAssessment(facts,id as AiRobotsRuleId).verdict!=='PARTIAL'))throw invalid()}

const uuid=(v:unknown):string=>{if(typeof v!=='string'||!/^[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}$/.test(v))throw invalid();return v};
const bool=(v:unknown):boolean=>{if(typeof v!=='boolean')throw invalid();return v};
function utc(v:unknown){if(typeof v!=='string'||!/^[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}(?:\.[0-9]{1,9})?Z$/.test(v))throw invalid();const d=new Date(v);if(!Number.isFinite(d.getTime())||d.toISOString().slice(0,19)!==v.slice(0,19))throw invalid();return v}
const ticks=(v:string)=>BigInt(Date.parse(v.slice(0,19)+'Z'))*1000000n+BigInt((v.slice(19,-1).replace(/^\./,'')+'000000000').slice(0,9));
export type AiRobotsEvidence={id:string;walkId:string;dialIntentId:string;rootOrdinal:number;hopIndex:0;targetSha256:string;bodySha256:string;bodyBytes:number;status:number;tlsVerified:boolean;bodyComplete:boolean;artifactSha256:string;artifactBytes:number;observedAt:string;recordedAt:string;normalizerRevision:typeof aiRobotsRevision;policySha256:string;ownerDecisionVersion:string;ownerDeclaredAt:string;ownerPolicyTrust:'OWNER_DECLARED_POLICY';authorizesMetricPass:false;facts:AiRobotsFacts};
export function parseAiRobotsEvidence(v:unknown):AiRobotsEvidence{
 const o=exact(v,['id','walkId','dialIntentId','rootOrdinal','hopIndex','targetSha256','bodySha256','bodyBytes','status','tlsVerified','bodyComplete','artifactSha256','artifactBytes','observedAt','recordedAt','normalizerRevision','policySha256','ownerDecisionVersion','ownerDeclaredAt','ownerPolicyTrust','authorizesMetricPass','facts']);
 if(o.hopIndex!==0||o.normalizerRevision!==aiRobotsRevision||o.ownerPolicyTrust!=='OWNER_DECLARED_POLICY'||o.authorizesMetricPass!==false||typeof o.ownerDecisionVersion!=='string'||!/^[A-Za-z0-9._:-]{1,64}$/.test(o.ownerDecisionVersion))throw invalid();
 const e:AiRobotsEvidence={id:uuid(o.id),walkId:uuid(o.walkId),dialIntentId:uuid(o.dialIntentId),rootOrdinal:integer(o.rootOrdinal,1,8),hopIndex:0,targetSha256:sha(o.targetSha256),bodySha256:sha(o.bodySha256),bodyBytes:integer(o.bodyBytes,0,1048576),status:integer(o.status,100,599),tlsVerified:bool(o.tlsVerified),bodyComplete:bool(o.bodyComplete),artifactSha256:sha(o.artifactSha256),artifactBytes:integer(o.artifactBytes,1,65536),observedAt:utc(o.observedAt),recordedAt:utc(o.recordedAt),normalizerRevision:aiRobotsRevision,policySha256:sha(o.policySha256),ownerDecisionVersion:o.ownerDecisionVersion,ownerDeclaredAt:ownerUtc(o.ownerDeclaredAt),ownerPolicyTrust:'OWNER_DECLARED_POLICY',authorizesMetricPass:false,facts:parseAiRobotsFacts(o.facts)};
 if(ticks(e.ownerDeclaredAt)>ticks(e.observedAt)||ticks(e.observedAt)>ticks(e.recordedAt)||(e.status!==200)!==(e.facts.bodyState==='NON_SUCCESS')||!e.bodyComplete&&e.status===200&&e.facts.bodyState!=='BODY_INCOMPLETE'||e.facts.bodyState==='READY_200_UTF8_TEXT'&&(!e.bodyComplete||e.bodyBytes>512000))throw invalid();return e
}

// Existing LiveEvidence common metadata stays in the outer wrapper. New nested
// facts contain only the masked first-hop binding and owner declaration.
export type AiRobotsWireFacts=Omit<AiRobotsEvidence,'id'|'artifactSha256'|'artifactBytes'|'observedAt'|'recordedAt'|'normalizerRevision'>;
export function parseAiRobotsWireFacts(v:unknown,common:{id:string;artifactSha256:string;artifactBytes:number;observedAt:string;recordedAt:string;normalizerRevision:string}):AiRobotsWireFacts{
 const o=exact(v,['walkId','dialIntentId','rootOrdinal','hopIndex','targetSha256','bodySha256','bodyBytes','status','tlsVerified','bodyComplete','policySha256','ownerDecisionVersion','ownerDeclaredAt','ownerPolicyTrust','authorizesMetricPass','facts']);
 const {id:_id,artifactSha256:_artifactSha256,artifactBytes:_artifactBytes,observedAt:_observedAt,recordedAt:_recordedAt,normalizerRevision:_normalizerRevision,...facts}=parseAiRobotsEvidence({...o,...common});return facts
}
