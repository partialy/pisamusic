import test from "node:test";
import assert from "node:assert/strict";
import fs from "node:fs";
import {CustomSourceWorkerManager} from "./workerManager.ts";
const preload=fs.readFileSync(new URL("../../../../shared/custom-source/protocol/lx-preload.js",import.meta.url),"utf8");
const script=fs.readFileSync(new URL("../../../../shared/custom-source/fixtures/valid-source.js",import.meta.url),"utf8");
test("child process isolation and cancellation",async()=>{
 const worker=new CustomSourceWorkerManager(preload);
 const result=await worker.run(script,{source:"wy",action:"musicUrl",info:{type:"128k",musicInfo:{songmid:"1"}}});
 assert.equal(result.url,"https://example.com/test-audio.mp3");
 const cancel=new AbortController();
 const pending=worker.run("/**\n * @name dead\n */\nwhile(true){}",undefined,cancel.signal);
 cancel.abort();
 await assert.rejects(pending,/CANCELLED/);
 await assert.rejects(worker.run("/**\n * @name dead\n */\nwhile(true){}",undefined,undefined,250),/SCRIPT_TIMEOUT/);
 assert.equal((await worker.run(script)).capabilities.length,1);
});
