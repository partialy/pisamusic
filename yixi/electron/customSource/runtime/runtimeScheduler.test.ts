import test from "node:test";
import assert from "node:assert/strict";
import {RuntimeScheduler} from "./runtimeScheduler.ts";
test("bounded queue and cancellation",async()=>{
 let active=0,peak=0;
 const scheduler=new RuntimeScheduler({run:async(_script,_req,signal)=>{
  active++;peak=Math.max(peak,active);
  try{await new Promise<void>((resolve,reject)=>{
   const timer=setTimeout(resolve,25);
   signal?.addEventListener("abort",()=>{clearTimeout(timer);reject(Error("CANCELLED"));},{once:true});
  });return {capabilities:[]};}finally{active--;}
 }},2);
 const cancel=new AbortController();
 const first=[scheduler.run("a","a"),scheduler.run("b","b"),scheduler.run("c","c")];
 const fourth=scheduler.run("d","d",undefined,cancel.signal);
 cancel.abort();await assert.rejects(fourth,/CANCELLED/);
 await Promise.all(first);assert.equal(peak,2);assert.equal(active,0);
});
test("three failures open per-version circuit",async()=>{
 let calls=0;
 const scheduler=new RuntimeScheduler({run:async()=>{calls++;throw Error("SCRIPT_RUNTIME_ERROR");}});
 for(let n=0;n<3;n++)await assert.rejects(scheduler.run("a:1","a"),/SCRIPT_RUNTIME_ERROR/);
 await assert.rejects(scheduler.run("a:1","a"),/CIRCUIT_OPEN/);assert.equal(calls,3);
 await assert.rejects(scheduler.run("a:2","a"),/SCRIPT_RUNTIME_ERROR/);assert.equal(calls,4);
});
