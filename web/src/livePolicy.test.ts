import {describe,expect,it} from 'vitest';
import {compilePolicies,parsePolicy,validateCompiledPolicy,type PolicyInput} from './livePolicy';
const canonical='https://example.com/a',mirrors=['http://example.com/a','http://www.example.com/a','https://www.example.com/a'],missing='https://example.com/missing',slash='https://example.com/a/',tls='https://example.com/',robots='https://example.com/robots.txt',sitemap='https://example.com/sitemap.xml',legacy='https://example.com/a/index.php';
const all=[canonical,...mirrors,missing,slash,tls,robots,sitemap,legacy];
describe('S2e exact explicit rule policy compilation (no I/O)',()=>{
 it('compiles four-origin M01 and shared M02 root without duplicating acquired roots',()=>{
  const input:PolicyInput[]=[{ruleId:'M-02',pairs:[{from:mirrors[0]!,to:canonical}]},{ruleId:'M-01',canonicalUrl:canonical,mirrorUrls:[...mirrors].reverse()}];
  const c=compilePolicies(['M-08','M-03','M-01','M-02','M-99'],all,input);
  expect(c.supportedRuleIds).toEqual(['M-01','M-02']);expect(c.unsupportedRuleIds).toEqual(['M-03','M-08','M-99']);expect(c.acquisitionRoots).toHaveLength(4);
  expect(c.expectedMaxRequests).toBe(13);expect(c.expectedMaxDnsQueries).toBe(26);
  expect(c.rulePolicy.find(r=>r.ruleId==='M-03')).toEqual({ruleId:'M-03',targetUrls:[],evaluatorRevision:'acquired-audit-v1',requiredSources:['CANONICAL_HTML','HTTP','SITEMAP'],policy:null});
  expect(c.rulePolicy.find(r=>r.ruleId==='M-99')?.evaluatorRevision).toBe('UNIMPLEMENTED');
  expect(c.acquisitionRoots.map(r=>r.ordinal)).toEqual([1,2,3,4]);expect(c.acquisitionRoots.find(r=>r.rootUrl===canonical)?.maxRedirects).toBe(0);
  expect(c.acquisitionRoots.find(r=>r.rootUrl===mirrors[0])?.allowedUrls).toEqual([mirrors[0],canonical].sort())
 });
 it('validates M03 slash, M04 exact alias or explicit N/A, M08 assertion, M10 exact HTTPS root',()=>{
  const rows:PolicyInput[]=[{ruleId:'M-03',pairs:[{from:canonical,to:slash}]},{ruleId:'M-04',pairs:[{from:legacy,to:slash}]},{ruleId:'M-08',missingUrl:missing,confirmKnownMissing:true},{ruleId:'M-10',tlsUrl:tls}];
  expect(compilePolicies(rows.map(r=>r.ruleId),all,rows).acquisitionRoots).toHaveLength(4);
  const c=compilePolicies(['M-04','M-08'],all,[{ruleId:'M-04',pairs:[]},{ruleId:'M-08',missingUrl:missing,confirmKnownMissing:true}]);expect(c.rulePolicy[0]?.requiredSources).toEqual([]);expect(c.supportedRuleIds).toEqual(['M-04','M-08']);expect(c.expectedMaxRequests).toBe(1);
  expect(()=>compilePolicies(['M-04'],all,[{ruleId:'M-04',pairs:[]}])).toThrow();
  expect(()=>compilePolicies(['M-02'],all,[{ruleId:'M-02',pairs:[{from:mirrors[1]!,to:canonical}]}])).toThrow();
  expect(()=>compilePolicies(['M-03'],all,[{ruleId:'M-03',pairs:[{from:canonical,to:missing}]}])).toThrow();
  expect(()=>compilePolicies(['M-10'],all,[{ruleId:'M-10',tlsUrl:canonical}])).toThrow();
  expect(()=>parsePolicy({ruleId:'M-08',missingUrl:missing,confirmKnownMissing:false})).toThrow()
 });
 it('compiles explicit robots/sitemap/meta policies, scopes all URLs and de-duplicates acquisition not evidence rows',()=>{
  const input:PolicyInput[]=[{ruleId:'M-26',robotsPaths:[{robotsUrl:robots,targetUrl:canonical,agent:'Googlebot',shouldAllow:true,fileRequired:true}]},{ruleId:'M-27',sitemap:{rootUrls:[sitemap],documentUrls:[sitemap],pageUrls:[canonical],requiredPageUrls:[canonical]}},{ruleId:'M-28',metaPages:[{url:canonical,agents:['Yandex','Googlebot']}] }];
  const c=compilePolicies(input.map(r=>r.ruleId),all,input);expect(c.acquisitionRoots).toHaveLength(3);expect(c.expectedMaxRequests).toBe(3);
  expect(c.rulePolicy[0]?.requiredSources).toEqual(['CRAWLSEO','GSC_INSPECTIONS','HTTP']);
  expect(c.rulePolicy[2]?.policy).toEqual({ruleId:'M-28',metaPages:[{url:canonical,agents:['Googlebot','Yandex']}]});
  expect(()=>compilePolicies(['M-26'],all,[{ruleId:'M-26',robotsPaths:[{robotsUrl:robots,targetUrl:mirrors[0]!,agent:'Googlebot',shouldAllow:true,fileRequired:true}]}])).toThrow();
  expect(()=>compilePolicies(['M-27'],all,[{ruleId:'M-27',sitemap:{rootUrls:[sitemap],documentUrls:[robots],pageUrls:[canonical],requiredPageUrls:[]}}])).toThrow();
  expect(()=>compilePolicies(['M-28'],all,[{ruleId:'M-28',metaPages:[{url:canonical,agents:['Googlebot','googlebot']}]}])).toThrow();
  expect(()=>parsePolicy({ruleId:'M-26',robotsPaths:[{robotsUrl:robots,targetUrl:canonical,agent:'*',shouldAllow:true,fileRequired:true}]})).toThrow()
 });
 it('rejects unknown/wrong variant, unselected policy, arbitrary URL, conflicting acquisition and >8 roots',()=>{
  expect(()=>parsePolicy({ruleId:'M-08',missingUrl:missing,confirmKnownMissing:true,pairs:[]})).toThrow();
  expect(()=>compilePolicies(['M-03'],all,[{ruleId:'M-08',missingUrl:missing,confirmKnownMissing:true}])).toThrow();
  expect(()=>compilePolicies(['M-08'],all,[{ruleId:'M-08',missingUrl:'https://outside.example.com/',confirmKnownMissing:true}])).toThrow();
  expect(()=>compilePolicies(['M-02','M-08'],all,[{ruleId:'M-02',pairs:[{from:mirrors[0]!,to:canonical}]},{ruleId:'M-08',missingUrl:mirrors[0]!,confirmKnownMissing:true}])).toThrow();expect(()=>compilePolicies(['M-02','M-08'],all,[{ruleId:'M-02',pairs:[{from:mirrors[0]!,to:canonical}]},{ruleId:'M-08',missingUrl:canonical,confirmKnownMissing:true}])).toThrow();
  const extra=Array.from({length:8},(_,i)=>'https://example.com/p'+i);
  expect(()=>compilePolicies(['M-28','M-08'],[...all,...extra],[{ruleId:'M-28',metaPages:extra.map(url=>({url,agents:['Googlebot']}))},{ruleId:'M-08',missingUrl:missing,confirmKnownMissing:true}])).toThrow()
 });
 it('compares server normalized rows and roots, permitting only null unused wire fields',()=>{
  const c=compilePolicies(['M-08','M-04'],all,[{ruleId:'M-08',missingUrl:missing,confirmKnownMissing:true},{ruleId:'M-04',pairs:[]}]);
  const wire=c.rulePolicy.map(r=>({...r,policy:r.policy?{canonicalUrl:null,mirrorUrls:null,pairs:null,missingUrl:null,confirmKnownMissing:null,tlsUrl:null,robotsPaths:null,sitemap:null,metaPages:null,...r.policy}:null}));
  expect(()=>validateCompiledPolicy(wire,c.acquisitionRoots,c)).not.toThrow();
  expect(()=>validateCompiledPolicy(wire,[{...c.acquisitionRoots[0],allowedUrls:[missing,canonical]}],c)).toThrow();
  expect(()=>validateCompiledPolicy([{...wire[0],requiredSources:['HTTP']},wire[1]],c.acquisitionRoots,c)).toThrow()
 })
});

