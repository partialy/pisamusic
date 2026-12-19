import test from "node:test";
import assert from "node:assert/strict";
import {executeProviderOrder} from "./routeExecution.ts";
test("10 tracks with 6 local links request only 4 server links",async()=>{
 let local=0,server=0;
 for(let i=0;i<10;i++){
  const result=await executeProviderOrder("custom_first",async()=>{local++;return i<6?"local":undefined;},async()=>{server++;return "server";},()=>false);
  assert.equal(result.kind,i<6?"custom":"builtin");
 }
 assert.equal(local,10);assert.equal(server,4);
});
test("server first is serial; ambiguous failure never starts a second provider",async()=>{
 const calls:string[]=[];
 const local=async()=>{calls.push("local");return "local";};
 const server=async()=>{calls.push("server");throw Error("QUOTA");};
 assert.equal((await executeProviderOrder("builtin_first",local,server,e=>e instanceof Error&&e.message==="QUOTA")).kind,"custom");
 assert.deepEqual(calls,["server","local"]);
 calls.length=0;await assert.rejects(executeProviderOrder("builtin_first",local,server,()=>false),/QUOTA/);assert.deepEqual(calls,["server"]);
 calls.length=0;await assert.rejects(executeProviderOrder("custom_only",async()=>undefined,server,()=>true),/NO_RESOURCE/);assert.deepEqual(calls,[]);
});
