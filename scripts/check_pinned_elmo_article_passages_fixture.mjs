// Synthetic-only pinned Elmo report producer. Never run CLI main or make a request.
import assert from 'node:assert/strict';
import {readFileSync} from 'node:fs';
import {createHash} from 'node:crypto';
import {registerHooks,stripTypeScriptTypes} from 'node:module';
import path from 'node:path';
const pins={
  "LICENSE.md": "617b14af6ca92c7dc8c155c81bb5eba5287eb606",
  "packages/site-audit/package.json": "7a72d9a1381380c58d7431226228d2b23e3bb10c",
  "packages/site-audit/src/audit.ts": "9cd716160af2f61de30f6a0c65c836533bd231af",
  "packages/site-audit/src/types.ts": "04b9ec07f690814a9e9c8fc6eb8bcf60f8a848fb",
  "packages/site-audit/src/checks/reach.ts": "27b5423b23b580cc557b3000a933a74b2bd0aa41",
  "packages/site-audit/src/checks/read.ts": "50e1ea122d7b449da1972c7c49065005dddb998f",
  "packages/site-audit/src/checks/understand.ts": "9ca09950e5c6f4c832cfc9984a63af3ece306d14",
  "packages/site-audit/src/checks/result.ts": "289e6437f4c5cc4601687603437c2ccfba1bb8e9",
  "packages/site-audit/src/gather.ts": "52295764c7383c0d4a10223f1c72237680641fd6",
  "packages/site-audit/src/resolve.ts": "595bf97ed8140355a828d5b02696e00833c4c13c",
  "packages/site-audit/src/hosts.ts": "016fd25cc0fce0236e9b7a8950a828237a00875c",
  "packages/site-audit/src/fetcher.ts": "213af3e090db4486825a3ca2a2d4d14eee6b4d90",
  "apps/cli/src/commands/audit.ts": "5f46993c4a60bc1045d54dbcd4def9439a0f28c4",
  "packages/site-audit/src/bots.ts": "1de87d000573fd0df9d5dbc8f54595e6de02e5c8",
  "packages/site-audit/src/parse/markdown.ts": "5758a7d9eef5eb5528fe350b274c9b4a5b7ea533",
  "packages/site-audit/src/parse/robots.ts": "0b8bde8c8e5679162efd486e40168a660515bc6b",
  "packages/site-audit/src/parse/sitemap.ts": "9b553ce52561e1418bf4d5087ebdf13475df3e0e",
  "packages/site-audit/src/sample.ts": "c710780af5d2e69fa99258159db7cdbc6d1c3f32",
  "packages/site-audit/src/parse/html.ts": "3461e53f2ab04b6ff7d35aba4901cf739ea319ee"
};
const root='adops-api/src/test/resources/elmo-v0.8.2/';
const injection=globalThis.__ELMO_PASSAGES_FIXTURE_INPUTS; // in-memory test harness only
const local=(p)=>readFileSync(new URL('../'+root+p,import.meta.url),'utf8');
const read=(p)=>injection?.sources?.[p]??local('upstream/'+p);
const source={};for(const [p,sha] of Object.entries(pins)){const raw=read(p),b=Buffer.from(raw);assert.equal(createHash('sha1').update('blob '+b.length+'\0').update(b).digest('hex'),sha,p);source[p]=raw}
const origin='https://example.com',paths=['/','/synthetic-one','/synthetic-two','/synthetic-technical'];
const clock='2026-01-02T11:00:00.000Z';
const RealDate=Date;class FixtureDate extends Date{constructor(...a){super(...(a.length?a:[clock]))}static now(){return RealDate.parse(clock)}}
let variant='warn',unexpected=[],requests=[],domCalls=0,robotsCalls=0;
// The only authored inputs are bounded synthetic HTML elements and their words.
function markup(type,og,lengths){
 const meta=og?'<meta property="og:type" content="article">':'';
 const ld=type?'<script type="application/ld+json">'+JSON.stringify({'@type':type})+'</script>':'';
 return '<html lang="en"><head><title>Synthetic fixture</title>'+meta+ld+'</head><body><main><h1>Synthetic heading</h1>'+lengths.map((n,i)=>'<'+(i%2?'li':'p')+'>'+('synthetic '.repeat(n).trim())+'</'+(i%2?'li':'p')+'>').join('')+'</main></body></html>';
}
function html(page){
 const technical=page==='/synthetic-technical';
 const type=technical?'TechArticle':variant==='not_checked'?(page==='/'?'TechArticle':null):page==='/synthetic-one'?null:'Article';
 const og=technical||variant==='not_checked'&&page==='/'||variant!=='not_checked'&&page==='/synthetic-one';
 const lengths=technical||variant==='not_checked'?[40,100,200]:variant==='fail'?[39,201]:page==='/'||variant==='pass'&&page==='/synthetic-one'?[39,40,100,200,201]:page==='/synthetic-one'?[39,40,201]:[40,200];
 return markup(type,og,lengths);
}
function localHttp(req,allowPrivateNetwork){
 requests.push([req.url,req.method??'GET',req.headers?.['user-agent'],req.headers?.accept]);
 try{
  assert.notEqual(allowPrivateNetwork,true);const u=new URL(req.url);assert.equal(u.origin,origin);assert.ok(['GET','HEAD'].includes(req.method??'GET'));
  let status=200,type='text/plain',body='';
  if(paths.includes(u.pathname)&&u.search===''){
    if(req.headers?.accept?.startsWith('text/markdown')){type='text/markdown';body='# Synthetic fixture\n\nSynthetic content.'}
    else{type='text/html';body=html(u.pathname)}
  }else if(u.pathname==='/sitemap.xml'&&u.search===''){type='application/xml';body='<urlset>'+paths.map(x=>'<url><loc>'+origin+x+'</loc></url>').join('')+'</urlset>'}
  else if(u.pathname==='/robots.txt'||u.pathname==='/llms.txt'||u.pathname==='/llms-full.txt'||u.pathname==='/index.md'||u.pathname==='/synthetic-one.md'||u.pathname==='/synthetic-two.md'||u.pathname==='/synthetic-technical.md'||/^\/elmo-audit-[a-z0-9]+-not-a-page$/.test(u.pathname)){assert.equal(u.search,'');status=404;body='Synthetic missing resource';}
  else if(u.pathname==='/'&&u.search==='?mode=agent'){body='Synthetic agent mode';}
  else throw Error('Unexpected request');
  if(req.method==='HEAD')body='';
  const bytes=Buffer.from(body);assert.ok(bytes.length<=(req.maxBytes??2*1024*1024));
  return {url:req.url,status,headers:{'content-type':type},body,bytes}
 }catch(e){unexpected.push('HTTP: '+e.message);throw e}
}
function syntheticParseHTML(input){
 domCalls++;
 try{
  // Grammar-only DOM shim: parses authored tags/attributes/text, never supplies counts or flags.
  const grammar=/^<html lang="en"><head><title>Synthetic fixture<\/title>(<meta property="og:type" content="article">)?(?:<script type="application\/ld\+json">(\{"@type":"(?:Article|TechArticle)"\})<\/script>)?<\/head><body><main><h1>Synthetic heading<\/h1>((?:<(?:p|li)>(?:synthetic ?)+<\/(?:p|li)>)+)<\/main><\/body><\/html>$/;
  const m=grammar.exec(input);assert.ok(m,'unexpected synthetic markup');
  const blocks=[...m[3].matchAll(/<(p|li)>((?:synthetic ?)+)<\/\1>/g)];assert.equal(blocks.map(x=>x[0]).join(''),m[3]);
  const emptyAll=new Set(['label[for]','a[href], button, input:not([type="hidden"]), select, textarea, [role="button"], [role="link"]','div[onclick], span[onclick], div[role=button], span[role=button]','meta[name="robots" i], meta[name="googlebot" i]','a[href]','link[rel="alternate" i][type="text/markdown" i]','meta[property="article:modified_time" i], meta[property="article:published_time" i], meta[property="og:updated_time" i]']);
  const emptySingle=new Set(['meta[name="description" i]','link[rel="canonical" i]','meta[property="og:image" i]','meta[http-equiv="refresh" i]','meta[name="author" i]','a[rel~="author" i], link[rel~="author" i]']);
  function node(tagName,textContent,attrs={}){return {tagName,textContent,children:[],getAttribute:k=>attrs[k]??null,hasAttribute:k=>Object.hasOwn(attrs,k),parentElement:null}}
  const paras=blocks.map(x=>node(x[1].toUpperCase(),x[2])),h1=node('H1','Synthetic heading'),main=node('MAIN',[h1,...paras].map(x=>x.textContent).join(' '));
  main.children=[h1,...paras];for(const child of main.children)child.parentElement=main;main.querySelectorAll=q=>{assert.equal(q,'p, li');return paras};
  const body=node('BODY',main.textContent),htmlNode=node('HTML','',{lang:'en'});body.children=[main];main.parentElement=body;body.querySelectorAll=main.querySelectorAll;
  const meta=m[1]?node('META','',{content:'article'}):null;let script=m[2]?node('SCRIPT',m[2],{type:'application/ld+json'}):null;
  if(script)script.remove=()=>{script=null};
  const document={body,querySelector(q){if(q==='title')return node('TITLE','Synthetic fixture');if(q==='html')return htmlNode;if(q==='main, [role="main"]'||q==='main, [role=main], article')return main;if(q==='meta[property="og:type" i]')return meta;if(emptySingle.has(q))return null;throw Error('Unexpected selector '+q)},querySelectorAll(q){if(q==='h1, h2, h3, h4, h5, h6')return [h1];if(q==='body *')return [main,...main.children];if(['script[type="application/ld+json"]','script:not([src])','script, style, noscript, template, svg'].includes(q))return script?[script]:[];if(emptyAll.has(q))return[];throw Error('Unexpected selector '+q)}};
  return {document};
 }catch(e){unexpected.push('DOM: '+e.message);throw e}
}
globalThis.__ELMO_LOCAL_DEPS={localHttp,syntheticParseHTML,robots(){robotsCalls++;throw Error('Unexpected robots parser use')}};
const prefix='elmo-fixture:';
const shims={
 'packages/site-audit/src/http.ts':'export class BlockedHostError extends Error{};export const httpRequest=(...a)=>globalThis.__ELMO_LOCAL_DEPS.localHttp(...a);',
 'linkedom':'export const parseHTML=(...a)=>globalThis.__ELMO_LOCAL_DEPS.syntheticParseHTML(...a);',
 'robots-parser':'export default (...a)=>globalThis.__ELMO_LOCAL_DEPS.robots(...a);',
 '@clack/prompts':'export const spinner=()=>{throw Error("Interactive CLI disabled")};',
 'picocolors':'const c=x=>String(x);export default {green:c,yellow:c,red:c,blue:c,dim:c,bold:c,cyan:c,underline:c};'
};
const known=(p)=>Object.hasOwn(shims,p)||Object.hasOwn(source,p);
const hooks=registerHooks({resolve(spec,ctx,next){if(spec.startsWith(prefix))return {url:spec,shortCircuit:true};if(!ctx.parentURL?.startsWith(prefix))return next(spec,ctx);
 if(spec==='node:crypto'||spec==='node:zlib')return next(spec,ctx);
 let p=spec==='@workspace/site-audit'?'packages/site-audit/src/audit.ts':spec.startsWith('.')?path.posix.normalize(path.posix.join(path.posix.dirname(ctx.parentURL.slice(prefix.length)),spec))+'.ts':spec;
 assert.ok(known(p),'Unapproved import '+p);return{url:prefix+p,shortCircuit:true};
 },load(url,ctx,next){if(!url.startsWith(prefix))return next(url,ctx);const p=url.slice(prefix.length);assert.ok(known(p));const value=shims[p]??source[p];return {format:'module',source:shims[p]!==undefined?value:stripTypeScriptTypes(value,{mode:'transform'}),shortCircuit:true}}});
const expectedIds=[
 ['reach','robots-valid','robots-ai-search','robots-ai-user','robots-ai-training','content-signals','bot-reachability','noindex','snippet-directives','content-public','redirect-hygiene','not-found'],
 ['read','content-no-js','page-token-budget','markdown-accept','markdown-suffix','markdown-alternate','markdown-bot-ua','markdown-quality','llms-txt','llms-txt-links','llms-full-txt','llms-txt-sections','sitemap','sitemap-lastmod','link-headers','agent-view'],
 ['understand','json-ld-organization','json-ld-sameas','schema-breadth','metadata','content-freshness','citable-passages','authorship','trust-pages','pricing','document-structure','accessible-controls','hidden-instructions','schema-feeds']
].flatMap(([group,...ids])=>ids.map(id=>[id,group]));
const exact=(v,k)=>assert.deepEqual(Object.keys(v).sort(),[...k].sort());
const saved={};let realLog=console.log;const realFetch=globalThis.fetch;
try{globalThis.Date=FixtureDate;globalThis.fetch=()=>{throw Error('network prohibited')};
 const {runAudit}=await import(prefix+'apps/cli/src/commands/audit.ts');
 const {parsePage}=await import(prefix+'packages/site-audit/src/parse/html.ts');
 for(const [length,expected] of [[39,0],[40,1],[200,1],[201,0]])assert.equal(parsePage(origin+'/',markup('Article',false,[length])).citablePassages,expected,'actual word boundary '+length);
 assert.equal(parsePage(origin+'/',markup('Article',false,[39,40,200,201])).citablePassages,2);
 realLog('Actual parsePage word-boundary assertions 5/5 PASS');
 for(const name of ['warn','fail','pass','not_checked']){
  const produce=async()=>{variant=name;unexpected=[];requests=[];domCalls=0;robotsCalls=0;const logs=[];console.log=(...args)=>{assert.equal(args.length,1);assert.equal(typeof args[0],'string');logs.push(args[0])};
   try{await runAudit(origin,{format:'json',pages:'4',delay:'0',maxRequests:'75'})}finally{console.log=realLog}
   assert.equal(logs.length,1);assert.deepEqual(unexpected,[]);assert.ok(requests.length>3);assert.equal(robotsCalls,0);assert.equal(domCalls,4);
   const bytes=logs[0]+'\n',r=JSON.parse(bytes);exact(r,['schemaVersion','auditedAt','userAgent','hosts','sites','score','requests']);assert.equal(r.schemaVersion,1);assert.equal(r.auditedAt,clock);assert.equal(r.userAgent,'ElmoBot/1.0 (+https://www.elmohq.com/docs/user-guide/agent-readiness-audit#elmobot)');
   assert.deepEqual(r.hosts,[{host:'example.com',outcome:'site',finalOrigin:origin,hops:[]}]);assert.equal(r.sites.length,1);const s=r.sites[0];exact(s,['origin','aliases','pages','checks','summary','blockedAudit','score']);assert.equal(s.origin,origin);assert.deepEqual(s.aliases,[]);assert.equal(s.blockedAudit,false);assert.equal(s.pages[0],origin+'/');assert.deepEqual([...s.pages].sort(),paths.map(p=>origin+p).sort());
   assert.equal(s.checks.length,39);assert.deepEqual(s.checks.map(c=>[c.id,c.group]),expectedIds);for(const c of s.checks){assert.ok(['pass','warn','fail','info','not_checked'].includes(c.status));assert.equal(typeof c.title,'string');assert.equal(typeof c.evidence,'string')}
   const check=s.checks[31];assert.equal(check.id,'citable-passages');assert.equal(check.status,name);
   if(name==='warn'||name==='fail'){assert.equal(typeof check.fix,'string');assert.deepEqual(check.pages,s.pages.filter(p=>p!==origin+'/synthetic-technical'&&(name==='fail'||p!==origin+'/')))}else{assert.ok(!Object.hasOwn(check,'pages'));assert.ok(!Object.hasOwn(check,'fix'))}
   // Producer heuristic checks through real parser as independent per-page assertions (not parsed report prose).
   const actualCounts=paths.map(p=>parsePage(origin+p,html(p)).citablePassages);
   assert.deepEqual(actualCounts,({warn:[3,1,2,3],fail:[0,0,0,3],pass:[3,3,2,3],not_checked:[3,3,3,3]})[name]);
   exact(r.requests,['used','limit','budgetExhausted']);assert.equal(r.requests.used,requests.length);assert.equal(r.requests.limit,75);assert.equal(r.requests.budgetExhausted,false);
   return bytes;
  };
  const bytes=await produce();assert.equal(await produce(),bytes,'repeat deterministic');
  const file='synthetic-article-passages-'+name+'.json';
  if(injection?.generate!==true)assert.equal(injection?.fixtures?.[file]??local(file),bytes,'sealed fixture '+file);
  saved[file]=bytes;
  realLog(JSON.stringify({file,bytes:Buffer.byteLength(bytes),sha256:createHash('sha256').update(bytes).digest('hex'),checkStatus:name,affected:JSON.parse(bytes).sites[0].checks[31].pages??[]}));
 }
 if(injection?.generate===true)realLog('FIXTURES:'+JSON.stringify(saved));
 realLog('Pinned Elmo auditSites + actual 39 checks + runAudit JSON: four article passage variants, deterministic repeats PASS; no network');
}finally{console.log=realLog;globalThis.Date=RealDate;globalThis.fetch=realFetch;delete globalThis.__ELMO_LOCAL_DEPS;hooks.deregister()}
