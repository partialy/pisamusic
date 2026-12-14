import test from "node:test";
import assert from "node:assert/strict";
import fs from "node:fs";
import {runIsolatedLx} from "./quickjsRuntime.ts";
const preload=fs.readFileSync(new URL("../../../../shared/custom-source/protocol/lx-preload.js",import.meta.url),"utf8");
const script=fs.readFileSync(new URL("../../../../shared/custom-source/fixtures/valid-source.js",import.meta.url),"utf8");
test("QuickJS WASM 初始化与 Promise 取链",async()=>{
 const result=await runIsolatedLx(preload,script,{source:"wy",action:"musicUrl",info:{type:"128k",musicInfo:{songmid:"1"}}});
 assert.equal(result.url,"https://example.com/test-audio.mp3");
 assert.deepEqual(result.capabilities,[{source:"wy",qualities:["128k"]}]);
});
test("QuickJS 中断死循环",async()=>{
 await assert.rejects(runIsolatedLx(preload,"/**\n * @name dead\n */\nwhile(true){}",undefined,50),/SCRIPT_TIMEOUT/);
});

test("LX request callback, body and abort function",async()=>{
 const networkScript=`/**
 * @name HTTP fixture
 */
 const {on,send,request,EVENT_NAMES}=lx;
 on(EVENT_NAMES.request,()=>new Promise((resolve,reject)=>{
  const cancel=request("https://example.com/api",{method:"GET"},(error,response,body)=>{
    if(error)reject(error);else if(response.statusCode===200&&body===response.body)resolve(body.url);else reject(Error("bad response"));
  });
  if(typeof cancel!=="function")reject(Error("bad cancel"));
 }));
 send(EVENT_NAMES.inited,{sources:{wy:{type:"music",actions:["musicUrl"],qualitys:["128k"]}}});`;
 let calls=0;
 const result=await runIsolatedLx(preload,networkScript,{source:"wy",action:"musicUrl",info:{type:"128k",musicInfo:{songmid:"1"}}},2000,async(url,opts)=>{
  calls++;assert.equal(url,"https://example.com/api");assert.equal(opts.method,"GET");
  return {statusCode:200,headers:{},body:{url:"https://example.com/fixture.mp3"}};
 });
 assert.equal(calls,1);assert.equal(result.url,"https://example.com/fixture.mp3");
 await assert.rejects(runIsolatedLx(preload,networkScript,{source:"wy",action:"musicUrl",info:{type:"128k",musicInfo:{songmid:"1"}}}),/SCRIPT_RUNTIME_ERROR|BRIDGE_UNAVAILABLE/);
});
test("media URL local target blocked",async()=>{
 await assert.rejects(runIsolatedLx(preload,script.replace("https://example.com/test-audio.mp3","http://127.0.0.1/audio"),{source:"wy",action:"musicUrl",info:{type:"128k",musicInfo:{songmid:"1"}}}),/SECURITY_VIOLATION/);
});

test("LX tool bridge and timer execute inside WASM",async()=>{
 const fixture=`/**
 * @name tools
 */
 console.log("isolated fixture");
 const {on,send,EVENT_NAMES,utils}=lx;
 on(EVENT_NAMES.request,async()=>{
  if(utils.crypto.md5("abc")!=="900150983cd24fb0d6963f7d28e17f72")throw Error("md5");
  const compressed=await utils.zlib.deflate(utils.buffer.from("music"));
  if(utils.buffer.bufToString(await utils.zlib.inflate(compressed))!=="music")throw Error("zlib");
  await new Promise(resolve=>setTimeout(resolve,10));
  return "https://example.com/audio.mp3";
 });
 send(EVENT_NAMES.inited,{sources:{wy:{type:"music",actions:["musicUrl"],qualitys:["128k"]}}});`;
 assert.equal((await runIsolatedLx(preload,fixture,{source:"wy",action:"musicUrl",info:{type:"128k",musicInfo:{}}})).url,"https://example.com/audio.mp3");
});
