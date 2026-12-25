// Reproducible, offline synthetic mock Writer fixture; no browser, network, or user HAR acquisition.
// Run: node --experimental-vm-modules scripts/check_pinned_devtools_har_writer.mjs
// Exact upstream source files and license are retained alongside the fixture.
import * as vm from 'node:vm';
import {stripTypeScriptTypes} from 'node:module';
import {createHash} from 'node:crypto';
import assert from 'node:assert/strict';
import {readFileSync} from 'node:fs';
const fixtureRoot=new URL('../adops-api/src/test/resources/har/devtools-ea72e560/',import.meta.url);
const pins={Writer:'00e3d3e32c0afd5ebb3ce293ffb421d989c24bf4',Log:'939b5af18070e2a477e53436fa4f6eaca0dc0ac1',ResourceType:'90883e7291531255da802cd19342186d578bfffa',PageLoad:'76b8fd66aa4fe120d185f528d25c1cafa65c0b1e'};
const gitBlobHash=bytes=>createHash('sha1').update(`blob ${bytes.length}\0`).update(bytes).digest('hex');
const sources={};
for(const [name,sha] of Object.entries(pins)){
 const bytes=readFileSync(new URL('upstream/'+name+'.ts',fixtureRoot));
 assert.equal(gitBlobHash(bytes),sha,'pinned source exact: '+name);
 sources[name]=bytes.toString('utf8');
}
const license=readFileSync(new URL('upstream/LICENSE',fixtureRoot));
assert.equal(gitBlobHash(license),'513e8a6a0a1d9a42818b02fd46b31fe88c653400');
const expected=readFileSync(new URL('synthetic-writer-output.har.json',fixtureRoot));
assert.equal(createHash('sha256').update(expected).digest('hex'),'84da9d48e4871cf634fa72b19dad7715b043985944a4bd67aadf074ba7caa0a9');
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
(async()=>{
 await page.link(()=>{throw Error("unexpected import PageLoad")}); await page.evaluate();
 await rt.link(spec=>{if(spec.endsWith("i18n.js"))return i18n;if(spec.endsWith("ParsedURL.js"))return parsed;throw Error("unexpected ResourceType import "+spec)});await rt.evaluate();
 const types=rt.namespace.resourceTypes;assert.equal(types.Image.name(),"image");assert.equal(types.Document.name(),"document");
 const sdk=synth("mock-sdk",{PageLoad:page.namespace});
 const platform=synth("mock-platform",{HostRuntime:{HOST_RUNTIME:{getUserAgent:()=>"Mozilla/5.0 AppleWebKit/537.36 SyntheticFixture"}},StringUtilities:{toBase64:s=>Buffer.from(s).toString("base64")}});
 const common=synth("mock-common",{ResourceType:rt.namespace,ParsedURL:{ParsedURL:split},Progress:{CompositeProgress:class{createSubProgress(){return {worked:0,canceled:false}}}}});
 const text=synth("mock-text",{ContentData:{ContentData:{asDeferredContent:x=>x}}});
 const log=compile("Log"),writer=compile("Writer");
 const link=spec=>{if(spec.endsWith("common.js"))return common;if(spec.endsWith("i18n.js"))return i18n;if(spec.endsWith("platform.js"))return platform;if(spec.endsWith("sdk.js"))return sdk;if(spec.endsWith("text_utils.js"))return text;if(spec==="./Log.js")return log;throw Error("unexpected import "+spec)};
 await writer.link(link);await writer.evaluate();
 const base=Date.parse("2026-01-01T00:00:00.000Z")/1000;
 function request(path,type,status,ms,flags={}){
  const u="https://example.com"+path,issue=base+ms/1000,start=issue+0.001;
  return {url:()=>u,requestMethod:flags.method||"GET",issueTime:()=>issue,startTime:start,pseudoWallTime:t=>t,remoteAddress:()=>"",timing:null,responseReceivedTime:start+.02,endTime:start+.03,initiator:()=>null,priority:()=>null,resourceType:()=>type,
   requestHeadersText:()=>"",requestHttpVersion:()=>"HTTP/2",requestHeaders:()=>[],queryParameters:[],includedRequestCookies:()=>[],requestFormData:async()=>null,
   responseHeadersText:"",statusCode:status,statusText:status===404?"Not Found":status===410?"Gone":status===200?"OK":"",responseHttpVersion:()=>"HTTP/2",responseHeaders:[],responseCookies:[],responseHeaderValue:k=>flags.location||"",resourceSize:0,mimeType:type===types.Document?"text/html":"image/png",transferSize:0,localizedFailDescription:flags.error??null,fetchedViaServiceWorker:flags.sw??false,getResponseCacheStorageCacheName:()=>undefined,serviceWorkerResponseSource:()=>undefined,cached:()=>flags.cached??false,cachedInMemory:()=>flags.cached??false,connectionId:"0",eventSourceMessages:()=>[],requestContentData:async()=>({content:null,isEncoded:false})};
 }
 const doc=request("/fixture",types.Document,200,0),image404=request("/fixture-a.png",types.Image,404,10),image410=request("/fixture-b.png",types.Image,410,20);
 const unknown=request("/fixture-c.png",types.Image,0,30),cached=request("/fixture-d.png",types.Image,404,40,{cached:true}),sw=request("/fixture-e.png",types.Image,404,50,{sw:true}),error=request("/fixture-f.png",types.Image,404,60,{error:"synthetic-failure"}),query=request("/fixture-g.png?synthetic=1",types.Image,404,70),other=request("/fixture-h.png",types.Image,403,80),redirect=request("/fixture-i.png",types.Image,302,90,{location:"/fixture-j.png"}),xhr=request("/fixture-x",types.XHR,404,100),unassociated=request("/fixture-k.png",types.Image,404,110);
 const pageLoad=new page.namespace.PageLoad(doc);pageLoad.loadTime=doc.startTime+0.5;pageLoad.contentLoadTime=doc.startTime+0.4;
 const associated=[doc,image404,image410,unknown,cached,sw,error,query,other,redirect,xhr];for(const req of associated)pageLoad.bindRequest(req);
 const progress=new common.namespace.Progress.CompositeProgress();
 const output=await writer.namespace.Writer.harStringForRequests([unassociated,...associated.slice().reverse()],{sanitize:true},progress);
 const parsedOut=JSON.parse(output).log;
 assert.equal(parsedOut.version,"1.2");assert.deepEqual(parsedOut.creator,{name:"WebInspector",version:"537.36"});
 assert.equal(parsedOut.pages.length,1);assert.equal(parsedOut.pages[0].title,"https://example.com/fixture");assert.ok(parsedOut.pages[0].startedDateTime>parsedOut.entries[0].startedDateTime);
 assert.equal(parsedOut.entries.length,12);
 const e=parsedOut.entries;assert.equal(e[0]._resourceType,"document");assert.equal(e[0].response.status,200);
 for(const [idx,status] of [[1,404],[2,410]]){const x=e[idx];assert.equal(x._resourceType,"image");assert.equal(x.pageref,parsedOut.pages[0].id);assert.equal(x.request.method,"GET");assert.equal(x.response.status,status);assert.equal(x.response.redirectURL,"");assert.equal(x.response._error,null);assert.equal(x.response._fetchedViaServiceWorker,false);assert.equal(Object.hasOwn(x,"_fromCache"),false)}
 assert.equal(e[4]._fromCache,"memory");assert.equal(e[5].response._fetchedViaServiceWorker,true);assert.equal(e[6].response._error,"synthetic-failure");assert.equal(e[9].response.redirectURL,"/fixture-j.png");assert.equal(Object.hasOwn(e[11],"pageref"),false);
 // Synthetic URL namespace only, no headers/cookies/IP/body/content payloads in the fixture.
 assert.ok(e.every(x=>x.request.url.startsWith("https://example.com/fixture")&&x.request.headers.length===0&&x.request.cookies.length===0&&x.response.headers.length===0&&x.response.cookies.length===0&&x.serverIPAddress===""&&x.request.bodySize===0&&!Object.hasOwn(x.request,"postData")&&!Object.hasOwn(x.response.content,"text")));
 const bytes=Buffer.from(output),digest=createHash("sha256").update(bytes).digest("hex");
 assert.deepEqual(bytes,expected,"actual pinned Writer output equals the unmodified synthetic fixture");
 console.log("Pinned Writer fixture verified: "+bytes.length+" bytes SHA256="+digest+"; 2 positive, 9 negative/unassociated image-or-other entries, 1 document anchor; offline synthetic mock only.");
})().catch(err=>{console.error(err);process.exitCode=1})