import {parseImport,type ImportRun,type Receipt,type Issue} from './canonry';
import type {SourceSnapshot} from './storedImport';
export const canonryFindingRules=['M-76','F-12','N-43'] as const;
export type CanonryFindingRule=typeof canonryFindingRules[number];
export const isCanonryFindingRule=(id:string):id is CanonryFindingRule=>canonryFindingRules.some(r=>r===id);
export const canonryFindingPositive:Record<CanonryFindingRule,string>={'M-76':'CANONRY_RETAINED_AGENT_EXPOSURE_STRUCTURAL_FINDING','F-12':'CANONRY_RETAINED_AUTHORSHIP_TRUST_MARKUP_FINDING','N-43':'CANONRY_RETAINED_DIRECT_ANSWER_HEURISTIC_FINDING'};
export const canonryFindingUnavailable='CANONRY_SOURCE_MISSING_STALE_OR_UNSUPPORTED',canonryFindingNoWitness='NO_ELIGIBLE_RETAINED_CANONRY_PAGE_FINDING';
const missing:Record<CanonryFindingRule,string[]>={'M-76':['OWNER_APPROVED_ACTION_REGISTRY','PAGE_LEVEL_DECLARATION_REVIEW','VERIFIED_INTERFACE_BEHAVIOR','VERIFIED_INTERFACE_DESTINATION'],'F-12':['BUSINESS_PRIMARY_DOCUMENTS','EDITORIAL_APPLICABILITY_REVIEW','VERIFIED_AUTHOR_IDENTITY_CREDENTIALS','VERIFIED_MEDIA_FACTS','VERIFIED_TRUST_PAGE_CONTENT'],'N-43':['EDITORIAL_REVIEW','EXACT_CONTENT_FRAGMENT_CONTEXT','SEMANTIC_ANSWER_VALIDATION','VERIFIED_QUERY_INTENT']};
export const canonryFindingMissing=(id:CanonryFindingRule,reason:string)=>[...missing[id],...(reason===canonryFindingUnavailable?['FRESH_COMPATIBLE_CANONRY_FINDINGS']:reason===canonryFindingNoWitness?['RETAINED_SCOPED_PAGE_FINDING']:[])].sort();
type Tuple={rule:CanonryFindingRule;factorId:string;findingType:'INFO'|'MISSING';disposition:'INFORMATIONAL'|'ACTIONABLE'};
const tuple=(rule:CanonryFindingRule,factorId:string,findingType:Tuple['findingType']):Tuple=>({rule,factorId,findingType,disposition:findingType==='INFO'?'INFORMATIONAL':'ACTIONABLE'});
const tuples=new Map<string,Tuple>([
 ['agent-skill-exposure.schema-action.partial',tuple('M-76','agent-skill-exposure','INFO')],
 ['agent-skill-exposure.forms.partial',tuple('M-76','agent-skill-exposure','INFO')],
 ['agent-skill-exposure.forms.weak',tuple('M-76','agent-skill-exposure','MISSING')],
 ['eeat-signals.author.missing',tuple('F-12','eeat-signals','MISSING')],
 ['eeat-signals.author.no-credentials',tuple('F-12','eeat-signals','INFO')],
 ['eeat-signals.author-meta.missing',tuple('F-12','eeat-signals','MISSING')],
 ['eeat-signals.trust-links.missing',tuple('F-12','eeat-signals','MISSING')],
 ['content-extractability.direct-answer.none',tuple('N-43','content-extractability','INFO')]
]);
type Candidate={kind:'CANONRY_RETAINED_PAGE_FINDING';issueOrdinal:number;exampleOrdinal:number;pageOrdinal:number;factorId:string;code:string;findingType:Tuple['findingType'];disposition:Tuple['disposition'];observedAt:string};
export type CanonryFindingWitness=Candidate&{issueEvidenceId:string;pageEvidenceId:string};
const invalid=()=>new Error('Ответ сохранённых находок Canonry не соответствует контракту');
const EMPTY='e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855';
function sha(v:unknown){if(typeof v!=='string'||!/^[a-f0-9]{64}$/.test(v)||v===EMPTY)throw invalid();return v}
function uuid(v:unknown){if(typeof v!=='string'||!/^[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}$/.test(v))throw invalid();return v}
function int(v:unknown,max:number){if(typeof v!=='number'||!Number.isSafeInteger(v)||v<1||v>max)throw invalid();return v}
export function instantNanos(v:unknown){if(typeof v!=='string')throw invalid();const m=/^(\d{4}-\d{2}-\d{2}T(?:[01]\d|2[0-3]):[0-5]\d:[0-5]\d)(?:\.(\d{3}|\d{6}|\d{9}))?Z$/.exec(v);if(!m||Number(v.slice(0,4))<1970||!Number.isFinite(Date.parse(v))||new Date(v).toISOString().slice(0,19)!==m[1]||m[2]?.endsWith('000'))throw invalid();return BigInt(Date.parse(m[1]+'Z'))*1000000n+BigInt((m[2]??'').padEnd(9,'0'))}
const abs=(n:bigint)=>n<0n?-n:n;
const DAY=86400000000000n;
const engine=(r:Receipt)=>r.crawl.schemaVersion==='2.0'&&r.crawl.engineVersion==='8.2.0';
async function digest(s:string){return [...new Uint8Array(await crypto.subtle.digest('SHA-256',new TextEncoder().encode(s)))].map(x=>x.toString(16).padStart(2,'0')).join('')}
export async function canonicalFindingId(factorId:string,code:string,findingType:string){return digest('page-issue:'+await digest(JSON.stringify(['page-finding-v1',factorId,code,findingType.toLowerCase()])))}
function known(issue:Issue){return issue.source==='PAGE_FINDING'?tuples.get(issue.code):undefined}
const verified=new WeakSet<ImportRun>();
export async function verifyCanonryFindingImport(input:ImportRun,projectId:string,expectedDomain?:string):Promise<ImportRun>{
 const i=parseImport(input,projectId),r=i.result;if(i.status!=='COMPLETED'||!r||!i.startedAt||!i.finishedAt||expectedDomain!==undefined&&i.expectedDomain!==expectedDomain)throw invalid();
 const created=instantNanos(i.createdAt),started=instantNanos(i.startedAt),finished=instantNanos(i.finishedAt),fetched=instantNanos(r.fetchedAt);if(created>started||started>finished||fetched<started-500n||fetched>finished+500n)throw invalid();
 let prev:bigint|undefined;for(const e of r.sources){const at=instantNanos(e.fetchedAt);if(at>fetched||prev!==undefined&&at<prev)throw invalid();prev=at}
 const score=r.score.auditedAt===null?null:instantNanos(r.score.auditedAt),observed=r.issueCoverage?.observedAt===null||r.issueCoverage?.observedAt===undefined?null:instantNanos(r.issueCoverage.observedAt),first=r.sources.find(e=>e.endpoint==='ISSUES');if(score!==null&&score>fetched||observed!==null&&(!first||observed>instantNanos(first.fetchedAt)||observed>fetched))throw invalid();
 for(const p of r.pages){sha(p.urlSha256);sha(p.nodeKeySha256)}
 for(const x of r.issues){sha(x.idSha256);x.exampleUrlSha256.forEach(sha);const t=engine(r)?known(x):undefined;if(t&&(x.factorId!==t.factorId||x.findingType!==t.findingType||x.disposition!==t.disposition||x.severity!==null||!x.stableIdentity||x.examplesTruncated!==(x.exampleUrlSha256.length<x.affectedPages)||x.idSha256!==await canonicalFindingId(t.factorId,x.code,t.findingType)))throw invalid()}
 // Return an independently parsed and checked local projection; never reconstruct the DB digest.
 const freeze=(v:unknown)=>{if(v&&typeof v==='object'&&!Object.isFrozen(v)){for(const child of Object.values(v))freeze(child);Object.freeze(v)}};freeze(i);verified.add(i);return i
}
export function pinnedCanonryFinding(source:SourceSnapshot|undefined,i:ImportRun|undefined,projectId:string,config:string,created:string,maxAge:number):Receipt|undefined{
 if(!source){if(i)throw invalid();return undefined}if(source.source!=='CANONRY'||!i||!verified.has(i)||i.status!=='COMPLETED'||!i.result||!i.finishedAt||i.projectId!==projectId||i.configVersionId!==config||source.configVersionId!==config||i.importId!==source.importId||i.sourceVersion!==source.sourceVersion||i.bindingRevision!==source.bindingRevision||i.result.normalizerRevision!==source.normalizerRevision)throw invalid();
 const imported=instantNanos(source.importedAt),finish=instantNanos(i.finishedAt),plan=instantNanos(created);if(imported!==finish||finish>plan)throw invalid();
 const r=i.result,a=r.score.historicalDomainVerified&&r.score.auditedAt!==null?instantNanos(r.score.auditedAt):null,b=r.issueCoverage?.observedAt?instantNanos(r.issueCoverage.observedAt):null,candidates=[a,b].filter((x):x is bigint=>x!==null),earliest=candidates.length?candidates.reduce((x,y)=>x<y?x:y):null;
 if(source.ageBasis==='UNKNOWN'){if(source.observationAt!==null||source.freshness!=='UNKNOWN'||earliest!==null&&earliest<finish+500n)throw invalid()}
 else {if(source.observationAt===null||source.ageBasis!=='CANONRY_SCORE'&&source.ageBasis!=='CANONRY_ISSUE_EVIDENCE')throw invalid();const projected=instantNanos(source.observationAt),selected=source.ageBasis==='CANONRY_SCORE'?a:b;if(selected===null||abs(selected-projected)>500n||projected>finish||earliest===null||source.ageBasis==='CANONRY_ISSUE_EVIDENCE'&&a!==null&&(a<projected-500n||abs(a-projected)<500n)||source.ageBasis==='CANONRY_SCORE'&&b!==null&&b<projected-500n||source.freshness!==(projected>=plan-BigInt(maxAge)*DAY?'FRESH':'STALE'))throw invalid()}
 return r
}
export function deriveCanonryFindings(id:CanonryFindingRule,source:SourceSnapshot|undefined,r:Receipt|undefined,created:string,maxAge:number){
 const coverage=r?.issueCoverage,ready=!!source&&source.freshness==='FRESH'&&!!r&&r.score.historicalDomainVerified&&r.crawl.hasCrawlData&&r.crawl.detailsAvailable&&engine(r)&&!!coverage&&['AVAILABLE','PARTIAL'].includes(coverage.state)&&['AVAILABLE','PARTIAL'].includes(coverage.pageFindings)&&!!coverage.attemptIdSha256&&coverage.attemptIdSha256!==EMPTY&&!!coverage.observedAt&&coverage.auditedPages>=1&&coverage.pagesWithFindingEvidence>=1&&['COMPLETE_RETAINED','PARTIAL_LIMIT'].includes(r.issueListCoverage.state)&&instantNanos(coverage.observedAt)>=instantNanos(created)-BigInt(Math.min(30,maxAge))*DAY;
 const groups:Candidate[]=[];if(ready&&r&&coverage?.observedAt)r.issues.forEach((issue,j)=>{const t=known(issue);if(!t||t.rule!==id)return;issue.exampleUrlSha256.forEach((hash,k)=>{if(issue.exampleUrlSha256.filter(x=>x===hash).length!==1)return;const matches=r.pages.map((p,n)=>({p,n})).filter(x=>x.p.urlSha256===hash);if(matches.length!==1)return;const {p,n}=matches[0]!;if(!p.sameDomain||p.fetchState!=='html'||p.httpStatus!==200||p.auditState!=='success')return;groups.push({kind:'CANONRY_RETAINED_PAGE_FINDING',issueOrdinal:j+1,exampleOrdinal:k+1,pageOrdinal:n+1,factorId:t.factorId,code:issue.code,findingType:t.findingType,disposition:t.disposition,observedAt:coverage.observedAt!})})});
 const refs=[...new Set(groups.flatMap(g=>['ISSUE:'+g.issueOrdinal,'PAGE:'+g.pageOrdinal]))].sort((a,b)=>a.split(':')[0]===b.split(':')[0]?Number(a.split(':')[1])-Number(b.split(':')[1]):a<b?-1:1);
 const reason=groups.length?canonryFindingPositive[id]:ready?canonryFindingNoWitness:canonryFindingUnavailable;
 return {verdict:groups.length?'PARTIAL' as const:'NO_DATA' as const,reasonCodes:[reason],missingSources:canonryFindingMissing(id,reason),groups,refs,matchedEvidenceCount:refs.length,omittedEvidenceCount:0}
}
export const canonryFindingGroupCap=(id:CanonryFindingRule)=>id==='M-76'?9:id==='F-12'?12:3;
export const canonryFindingRefCap=(id:CanonryFindingRule)=>id==='M-76'?12:id==='F-12'?16:4;
export function parseCanonryFindingGroups(v:unknown,id:CanonryFindingRule):CanonryFindingWitness[]{
 if(!Array.isArray(v)||v.length>canonryFindingGroupCap(id))throw invalid();
 return v.map(x=>{if(!x||typeof x!=='object'||Array.isArray(x))throw invalid();const o=x as Record<string,unknown>,keys=['kind','issueOrdinal','exampleOrdinal','pageOrdinal','issueEvidenceId','pageEvidenceId','factorId','code','findingType','disposition','observedAt'];if(Object.keys(o).length!==keys.length||keys.some(k=>!Object.prototype.hasOwnProperty.call(o,k))||o.kind!=='CANONRY_RETAINED_PAGE_FINDING'||typeof o.code!=='string'||typeof o.observedAt!=='string')throw invalid();const t=tuples.get(o.code),issueEvidenceId=uuid(o.issueEvidenceId),pageEvidenceId=uuid(o.pageEvidenceId);if(!t||t.rule!==id||o.factorId!==t.factorId||o.findingType!==t.findingType||o.disposition!==t.disposition||issueEvidenceId===pageEvidenceId)throw invalid();instantNanos(o.observedAt);return {kind:'CANONRY_RETAINED_PAGE_FINDING',issueOrdinal:int(o.issueOrdinal,125),exampleOrdinal:int(o.exampleOrdinal,3),pageOrdinal:int(o.pageOrdinal,500),issueEvidenceId,pageEvidenceId,factorId:t.factorId,code:o.code,findingType:t.findingType,disposition:t.disposition,observedAt:o.observedAt}})
}
export function resolveCanonryFindingGroups(groups:Candidate[],refs:ReadonlyMap<string,string>):CanonryFindingWitness[]{return groups.map(g=>{const issueEvidenceId=refs.get('ISSUE:'+g.issueOrdinal),pageEvidenceId=refs.get('PAGE:'+g.pageOrdinal);if(!issueEvidenceId||!pageEvidenceId||issueEvidenceId===pageEvidenceId)throw invalid();return {kind:g.kind,issueOrdinal:g.issueOrdinal,exampleOrdinal:g.exampleOrdinal,pageOrdinal:g.pageOrdinal,issueEvidenceId,pageEvidenceId,factorId:g.factorId,code:g.code,findingType:g.findingType,disposition:g.disposition,observedAt:g.observedAt}})}
