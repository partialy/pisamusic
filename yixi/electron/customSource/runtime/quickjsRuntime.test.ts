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
