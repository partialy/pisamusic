import test from "node:test";
import assert from "node:assert/strict";
import {ResourceProviderRouter} from "./resourceProviderRouter.ts";
import {initialRegistry} from "./types.ts";
import type {Registry,ScriptRecord} from "./types.ts";
const row=(id:string,priority:number):ScriptRecord=>({id,sha256:id,name:id,description:"",author:"",homepage:"",version:"1",enabled:true,priority,capabilities:[{source:"wy",qualities:["128k"]}],importedAt:0,updatedAt:0});
const input={source:"wy",quality:"128k",musicInfo:{songmid:"1"}} as const;
test("serial provider fallback, terminal errors and no unauthorized invocation",async()=>{
 let registry:Registry={...initialRegistry(),enabled:true,scripts:[row("a",0),row("b",1)]};
 const calls:string[]=[];let allow=true,deny=false;
 const router=new ResourceProviderRouter({snapshot:()=>registry,authorizeExternal:()=>allow,builtin:async()=>{calls.push("builtin");return "builtin-url"},custom:async(c)=>{calls.push(c.id);if(deny)throw Error("QUOTA_EXHAUSTED");if(c.id==="a")throw Error("NO_RESOURCE");return "https://example.com/audio"}});
 assert.equal((await router.resolve(input)).provider.kind,"custom");assert.deepEqual(calls,["a","b"]);
 calls.length=0;deny=true;await assert.rejects(router.resolve(input),/QUOTA_EXHAUSTED/);assert.deepEqual(calls,["a"]);
 calls.length=0;allow=false;assert.equal((await router.resolve(input)).provider.kind,"builtin");assert.deepEqual(calls,["builtin"]);
 registry={...registry,playbackMode:"custom_only"};await assert.rejects(router.resolve(input),/AUTHORIZATION_REQUIRED/);
});
test("stale provider response rejected, cancellation stops fallback",async()=>{
 let registry:Registry={...initialRegistry(),enabled:true,scripts:[row("a",0),row("b",1)]};
 const controller=new AbortController();let cancel=false,builtinCalls=0;
 const router=new ResourceProviderRouter({snapshot:()=>registry,authorizeExternal:()=>true,builtin:async()=>{builtinCalls++;return "builtin-url"},custom:async(c)=>{if(cancel){controller.abort();return "https://example.com/audio"}if(c.id==="a")registry={...registry,scripts:registry.scripts.map(s=>s.id==="a"?{...s,enabled:false}:s)};return "https://example.com/audio"}});
 const result=await router.resolve(input);assert.deepEqual(result.provider,{kind:"custom",id:"b",sha256:"b"});
 cancel=true;await assert.rejects(router.resolve(input,controller.signal),/CANCELLED/);assert.equal(builtinCalls,0);
});

test("local custom resource is quota exempt; explicit proxy quota error alone permits local fallback",async()=>{
 let registry:Registry={...initialRegistry(),enabled:true,playbackMode:"builtin_first",scripts:[row("a",0)]};
 let proxyCalls=0,localCalls=0,proxyError="SERVER_PROXY_QUOTA_EXHAUSTED",allowed=true;
 const router=new ResourceProviderRouter({snapshot:()=>registry,authorizeExternal:()=>allowed,builtin:async()=>{proxyCalls++;throw Error(proxyError)},custom:async()=>{localCalls++;return "https://example.com/audio"}});
 assert.equal((await router.resolve(input)).quotaAccounting,"local_exempt");
 assert.deepEqual([proxyCalls,localCalls],[1,1]);
 registry={...registry,playbackMode:"custom_first"};
 assert.equal((await router.resolve(input)).quotaAccounting,"local_exempt");
 assert.deepEqual([proxyCalls,localCalls],[1,2]);
 registry={...registry,playbackMode:"builtin_first"};proxyError="ACCESS_DENIED";
 await assert.rejects(router.resolve(input),/ACCESS_DENIED/);assert.equal(localCalls,2);
 proxyError="SERVER_PROXY_QUOTA_EXHAUSTED";allowed=false;
 await assert.rejects(router.resolve(input),/SERVER_PROXY_QUOTA_EXHAUSTED/);assert.equal(localCalls,2);
});

test("download policy independent from playback; local result never charges proxy",async()=>{
 let registry:Registry={...initialRegistry(),enabled:true,playbackMode:"custom_only",scripts:[row("a",0)]};
 let proxyCalls=0;
 const router=new ResourceProviderRouter({snapshot:()=>registry,authorizeExternal:()=>true,builtin:async()=>{proxyCalls++;return "builtin"},custom:async()=>"https://example.com/audio"});
 assert.equal((await router.resolve(input)).quotaAccounting,"local_exempt");
 assert.equal((await router.resolve({...input,purpose:"download"})).quotaAccounting,"builtin_managed");
 registry={...registry,downloadMode:"custom_only"};
 assert.equal((await router.resolve({...input,purpose:"download"})).quotaAccounting,"local_exempt");
 assert.equal(proxyCalls,1);
});
