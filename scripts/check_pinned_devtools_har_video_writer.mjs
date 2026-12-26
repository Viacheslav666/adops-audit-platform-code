// Reproducible, offline synthetic mock Writer fixture; no browser, network, or user HAR acquisition.
// Run: node --experimental-vm-modules scripts/check_pinned_devtools_har_video_writer.mjs
// Exact upstream source files and license are retained alongside the fixture.
import * as vm from 'node:vm';
import {stripTypeScriptTypes} from 'node:module';
import {createHash} from 'node:crypto';
import assert from 'node:assert/strict';
import {readFileSync} from 'node:fs';
const injection=globalThis.__DEVTOOLS_VIDEO_FIXTURE_INPUTS; // in-memory only, same exact validation
const fixtureRoot=injection?null:new URL('../adops-api/src/test/resources/har/devtools-ea72e560/',import.meta.url);
const read=name=>Buffer.from(injection?.files?.[name]??readFileSync(new URL(name,fixtureRoot)));
const pins={Writer:'00e3d3e32c0afd5ebb3ce293ffb421d989c24bf4',Log:'939b5af18070e2a477e53436fa4f6eaca0dc0ac1',ResourceType:'90883e7291531255da802cd19342186d578bfffa',PageLoad:'76b8fd66aa4fe120d185f528d25c1cafa65c0b1e'};
const gitBlobHash=bytes=>createHash('sha1').update(`blob ${bytes.length}\0`).update(bytes).digest('hex');
const sources={};
for(const [name,sha] of Object.entries(pins)){
 const bytes=read('upstream/'+name+'.ts');assert.equal(gitBlobHash(bytes),sha,'pinned source exact: '+name);sources[name]=bytes.toString('utf8');
}
assert.equal(gitBlobHash(read('upstream/LICENSE')),'513e8a6a0a1d9a42818b02fd46b31fe88c653400');
const sha256=bytes=>createHash('sha256').update(bytes).digest('hex');
// The four upstream modules are transpiled verbatim and isolated. Only these
// transitive interfaces are mocked: localization, progress, ParsedURL.split
// (same one-line string.split behavior), HostRuntime UA, empty content adapter,
// SDK namespace exposing actual upstream PageLoad; NetworkRequest inputs below
// are deliberately synthetic objects. No fetch, browser, DNS or filesystem
// capability is exposed to the evaluated upstream source modules.
const ctx=vm.createContext({TextEncoder});
const compile=(name)=>new vm.SourceTextModule(stripTypeScriptTypes(sources[name],{mode:'transform'}),{context:ctx,identifier:name});
const synth=(identifier,exports)=>new vm.SyntheticModule(Object.keys(exports),function(){for(const [k,v] of Object.entries(exports))this.setExport(k,v)},{context:ctx,identifier});
const i18n=synth("mock-i18n",{i18n:{registerUIStrings:(_p,x)=>x,getLocalizedString:(_s,x)=>x,getLazilyComputedLocalizedString:(_s,x)=>()=>x,lockedLazyString:x=>()=>x}});
const split={split:(s,sep,lim)=>s.split(sep,lim)};
const parsed=synth("mock-ParsedURL",{ParsedURL:split});
const page=compile("PageLoad"),rt=compile("ResourceType");
await (async()=>{
 await page.link(()=>{throw Error("unexpected import PageLoad")}); await page.evaluate();
 await rt.link(spec=>{if(spec.endsWith("i18n.js"))return i18n;if(spec.endsWith("ParsedURL.js"))return parsed;throw Error("unexpected ResourceType import "+spec)});await rt.evaluate();
 const types=rt.namespace.resourceTypes;assert.equal(types.Image.name(),"image");assert.equal(types.Document.name(),"document");assert.equal(types.Media.name(),"media");
 const sdk=synth("mock-sdk",{PageLoad:page.namespace});
 const platform=synth("mock-platform",{HostRuntime:{HOST_RUNTIME:{getUserAgent:()=>"Mozilla/5.0 AppleWebKit/537.36 SyntheticFixture"}},StringUtilities:{toBase64:s=>Buffer.from(s).toString("base64")}});
 const common=synth("mock-common",{ResourceType:rt.namespace,ParsedURL:{ParsedURL:split},Progress:{CompositeProgress:class{createSubProgress(){return {worked:0,canceled:false}}}}});
 const text=synth("mock-text",{ContentData:{ContentData:{asDeferredContent:x=>x}}});
 const log=compile("Log"),writer=compile("Writer");
 const link=spec=>{if(spec.endsWith("common.js"))return common;if(spec.endsWith("i18n.js"))return i18n;if(spec.endsWith("platform.js"))return platform;if(spec.endsWith("sdk.js"))return sdk;if(spec.endsWith("text_utils.js"))return text;if(spec==="./Log.js")return log;throw Error("unexpected import "+spec)};
 await writer.link(link);await writer.evaluate();
 const base=Date.parse("2026-01-01T00:00:00.000Z")/1000;
 function request(path,type,status,ms,flags={}){
  const u=(flags.origin??"https://example.com")+path,issue=base+ms/1000,start=issue+0.001;
  return {url:()=>u,requestMethod:flags.method||"GET",issueTime:()=>issue,startTime:start,pseudoWallTime:t=>t,remoteAddress:()=>"",timing:null,responseReceivedTime:start+.02,endTime:start+.03,initiator:()=>null,priority:()=>null,resourceType:()=>type,
   requestHeadersText:()=>"",requestHttpVersion:()=>"HTTP/2",requestHeaders:()=>[],queryParameters:[],includedRequestCookies:()=>[],requestFormData:async()=>null,
   responseHeadersText:"",statusCode:status,statusText:status===404?"Not Found":status===410?"Gone":status===200?"OK":"",responseHttpVersion:()=>"HTTP/2",responseHeaders:[],responseCookies:[],responseHeaderValue:k=>flags.location||"",resourceSize:0,mimeType:flags.mime??(type===types.Document?"text/html":type===types.Media?"video/mp4":"image/png"),transferSize:0,localizedFailDescription:flags.error??null,fetchedViaServiceWorker:flags.sw??false,getResponseCacheStorageCacheName:()=>undefined,serviceWorkerResponseSource:()=>undefined,cached:()=>flags.cached??false,cachedInMemory:()=>flags.cached??false,connectionId:"0",eventSourceMessages:()=>[],requestContentData:async()=>({content:null,isEncoded:false})};
 }

 // Explicit synthetic owner declaration; raw canonical manifest is a separate local input.
 const origin="https://example.com",targetPaths=[
  ["/fixture-video-404.mp4","video/mp4"],["/fixture-video-410.webm","video/webm"],
  ["/fixture-video-html.mp4","video/mp4"],["/fixture-video-json.ogg","video/ogg"],
  ["/fixture-video-ok.mp4","video/mp4"],["/fixture-video-image.mp4","video/mp4"],
  ["/fixture-video-status-zero.mp4","video/mp4"],["/fixture-video-cache.mp4","video/mp4"],
  ["/fixture-video-sw.mp4","video/mp4"],["/fixture-video-error.mp4","video/mp4"],
  ["/fixture-video-query.mp4","video/mp4"],["/fixture-video-redirect.mp4","video/mp4"],
  ["/fixture-video-403.mp4","video/mp4"],["/fixture-video-429.mp4","video/mp4"],
  ["/fixture-video-octet.mp4","video/mp4"],["/fixture-video-other-mime.mp4","video/mp4"],
  ["/fixture-video-type-unknown.mp4","video/mp4"],["/fixture-video-unknown-mime.mp4","video/mp4"],
  ["/fixture-video-method.mp4","video/mp4"],["/fixture-video-unassociated.mp4","video/mp4"],
  ["/fixture-video-not-recorded.mp4","video/mp4"]
 ];
 const inventory={schema:"har-video-targets-v1",items:targetPaths.map(([path,expectedMime])=>({url:origin+path,expectedMime})).sort((a,b)=>a.url<b.url?-1:a.url>b.url?1:0)};
 const manifest=Buffer.from(JSON.stringify(inventory)), manifestFilename="synthetic-video-targets.json";
 const unknownType=new rt.namespace.ResourceType("synthetic-unknown",()=>"Synthetic unknown",rt.namespace.resourceCategories.Other,false);
 // Unknown ResourceType below is a synthetic model input (not a known browser-emitted type).
 const doc=request("/fixture",types.Document,200,0);
 const inputs=[
  request("/fixture-video-unassociated.mp4",types.Media,404,-10),
  doc,
  request("/fixture-video-404.mp4",types.Media,404,10,{mime:"video/mp4"}),
  request("/fixture-video-410.webm",types.Media,410,20,{mime:""}),
  request("/fixture-video-html.mp4",types.Media,200,30,{mime:"text/html"}),
  request("/fixture-video-json.ogg",types.Media,200,40,{mime:"application/json"}),
  request("/fixture-video-ok.mp4",types.Media,200,50,{mime:"video/mp4"}),
  request("/fixture-video-image.mp4",types.Image,404,60,{mime:"image/png"}),
  request("/fixture-video-unselected.mp4",types.Media,404,70),
  request("/fixture-video-status-zero.mp4",types.Media,0,80),
  request("/fixture-video-cache.mp4",types.Media,404,90,{cached:true}),
  request("/fixture-video-sw.mp4",types.Media,404,100,{sw:true}),
  request("/fixture-video-error.mp4",types.Media,404,110,{error:"synthetic-failure"}),
  request("/fixture-video-query.mp4?synthetic=1",types.Media,404,120),
  request("/fixture-video-redirect.mp4",types.Media,302,130,{location:"/fixture-video-ok.mp4"}),
  request("/fixture-video-403.mp4",types.Media,403,140),
  request("/fixture-video-429.mp4",types.Media,429,150),
  request("/fixture-video-octet.mp4",types.Media,200,160,{mime:"application/octet-stream"}),
  request("/fixture-video-other-mime.mp4",types.Media,200,170,{mime:"video/webm"}),
  request("/fixture-video-type-unknown.mp4",unknownType,404,180),
  request("/fixture-video-unknown-mime.mp4",types.Media,200,190,{mime:"application/x-synthetic"}),
  request("/fixture-video-third-party.mp4",types.Media,404,200,{origin:"https://example.org"}),
  request("/fixture-video-method.mp4",types.Media,404,210,{method:"POST"})
 ];
 const pageLoad=new page.namespace.PageLoad(doc);pageLoad.loadTime=doc.startTime+0.5;pageLoad.contentLoadTime=doc.startTime+0.4;
 for(const req of inputs.slice(1))pageLoad.bindRequest(req);
 const progress=()=>new common.namespace.Progress.CompositeProgress();
 const produce=async(requests)=>Buffer.from(await writer.namespace.Writer.harStringForRequests(requests.slice().reverse(),{sanitize:true},progress()));
 const output=await produce(inputs);assert.deepEqual(await produce(inputs),output,"repeat exact native writer");
 const ordinary=await produce([doc,inputs[6]]);assert.deepEqual(await produce([doc,inputs[6]]),ordinary,"repeat exact ordinary writer");
 // Native wrong group test is a separate explicitly unsupported two-page export.
 const secondDoc=request("/fixture-second-page",types.Document,200,220),foreign=request("/fixture-video-404.mp4",types.Media,404,230);
 const secondPage=new page.namespace.PageLoad(secondDoc);secondPage.loadTime=secondDoc.startTime+0.5;secondPage.contentLoadTime=secondDoc.startTime+0.4;
 secondPage.bindRequest(secondDoc);secondPage.bindRequest(foreign);
 const wrongGroup=await produce([doc,secondDoc,foreign]);assert.deepEqual(await produce([doc,secondDoc,foreign]),wrongGroup,"repeat exact wrong-group writer");
 const parse=b=>{const parsed=JSON.parse(b).log;assert.equal(parsed.version,"1.2");assert.deepEqual(parsed.creator,{name:"WebInspector",version:"537.36"});
  for(const x of parsed.entries){assert.ok(/^https:\/\/example\.(?:com|org)\/fixture/.test(x.request.url));assert.equal(x.request.headers.length,0);assert.equal(x.request.cookies.length,0);assert.equal(x.response.headers.length,0);assert.equal(x.response.cookies.length,0);assert.equal(x.serverIPAddress,"");assert.equal(x.request.bodySize,0);assert.equal(Object.hasOwn(x.request,"postData"),false);assert.equal(Object.hasOwn(x.response.content,"text"),false)}
  return parsed;
 };
 const parsedOut=parse(output),e=parsedOut.entries;
 assert.equal(parsedOut.pages.length,1);assert.equal(parsedOut.pages[0].title,origin+"/fixture");assert.ok(parsedOut.pages[0].startedDateTime>e[1].startedDateTime);
 assert.equal(e.length,23);assert.equal(e[1]._resourceType,"document");assert.equal(e[1].response.status,200);assert.equal(e[1].request.url,parsedOut.pages[0].title);assert.equal(e[1].pageref,parsedOut.pages[0].id);
 // Assert native status and MIME are actual Log buildResponse/buildContent projections.
 for(const [idx,status,mime] of [[2,404,"video/mp4"],[3,410,"x-unknown"],[4,200,"text/html"],[5,200,"application/json"]]){
   const x=e[idx];assert.equal(x._resourceType,"media");assert.equal(x.pageref,parsedOut.pages[0].id);assert.equal(x.request.method,"GET");assert.equal(x.response.status,status);assert.equal(x.response.content.mimeType,mime);assert.equal(x.response.redirectURL,"");assert.equal(x.response._error,null);assert.equal(x.response._fetchedViaServiceWorker,false);assert.equal(Object.hasOwn(x,"_fromCache"),false);assert.ok(inventory.items.some(q=>q.url===x.request.url));
 }
 assert.equal(Object.hasOwn(e[0],"pageref"),false);assert.equal(e[6].response.content.mimeType,"video/mp4");assert.equal(e[7]._resourceType,"image");assert.equal(inventory.items.some(q=>q.url===e[8].request.url),false);
 assert.equal(e[9].response.status,0);assert.equal(e[10]._fromCache,"memory");assert.equal(e[11].response._fetchedViaServiceWorker,true);assert.equal(e[12].response._error,"synthetic-failure");assert.ok(e[13].request.url.endsWith("?synthetic=1"));assert.equal(e[14].response.redirectURL,"/fixture-video-ok.mp4");assert.equal(e[15].response.status,403);assert.equal(e[16].response.status,429);assert.equal(e[17].response.content.mimeType,"application/octet-stream");assert.equal(e[18].response.content.mimeType,"video/webm");assert.equal(e[19]._resourceType,"synthetic-unknown");assert.equal(e[20].response.content.mimeType,"application/x-synthetic");assert.ok(e[21].request.url.startsWith("https://example.org/"));assert.equal(e[22].request.method,"POST");
 const clean=parse(ordinary);assert.equal(clean.pages.length,1);assert.equal(clean.entries.length,2);assert.equal(clean.entries[1]._resourceType,"media");assert.equal(clean.entries[1].response.status,200);assert.equal(clean.entries[1].response.content.mimeType,"video/mp4");assert.equal(clean.entries[1].pageref,clean.pages[0].id);
 const two=parse(wrongGroup);assert.equal(two.pages.length,2);assert.equal(two.entries[2].pageref,two.pages[1].id);assert.notEqual(two.entries[2].pageref,two.pages[0].id);
 const fixtures={"synthetic-video-writer-output.har.json":output,"synthetic-video-ordinary-writer-output.har.json":ordinary,"synthetic-video-wrong-group-writer-output.har.json":wrongGroup,[manifestFilename]:manifest};
 for(const [name,bytes] of Object.entries(fixtures)){
  if(injection?.generate!==true)assert.deepEqual(bytes,read(name),"exact sealed fixture "+name);
  console.log(JSON.stringify({name,bytes:bytes.length,sha256:sha256(bytes)}));
 }
 if(injection?.generate===true)console.log("FIXTURES:"+JSON.stringify(Object.fromEntries(Object.entries(fixtures).map(([name,b])=>[name,b.toString("utf8")]))));
 console.log("Pinned Writer: native candidates original ordinals 3,4,5,6; single anchor ordinal 2, 23 entries; separate ordinary and rejected two-group exports; deterministic repeat PASS; no network.");
})().catch(err=>{console.error(err);process.exitCode=1})
