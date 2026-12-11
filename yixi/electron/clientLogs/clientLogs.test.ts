import {describe,it,expect} from "vitest";
import {createDiagnosticEvent,beginDiagnostic,setDiagnosticSink,withDiagnosticTrace,withDiagnostic,captureSearchHttp} from "./capture";
import {normalizeDiagnosticPolicy,canUpload,canCapture} from "./policy";
import {ClientLogRepository} from "./repository";
import {chooseLogBatch,acknowledgedIds} from "./batch";
import {createDiagnosticZip} from "./exportZip";
import {inflateRawSync} from "node:zlib";
const now=Date.now();
const raw={schemaVersion:1,revision:2,expiresAt:now+60000,enabled:true,manualUploadEnabled:true,autoUploadEnabled:true,upload:{network:"any",batchMaxEvents:999,batchMaxBytes:9999999,intervalMinutes:1},modules:{network:{enabled:true,manualUploadEnabled:true,autoUploadEnabled:true,autoUploadMinLevel:"ERROR"},search:{enabled:false}}};
describe("diagnostics",()=>{
 it("links search and gateway failure, preserving HTTP and business response",async()=>{
  const events:ReturnType<typeof createDiagnosticEvent>[]=[];
  setDiagnosticSink({scope:()=>"a",write:(_scope,event)=>events.push(event)});
  try{
   await expect(withDiagnostic("search_songs",{source:"qq"},async()=>{
    const finish=beginDiagnostic("network_gateway");
    const error=Object.assign(new Error("No valid account seed"),{code:422});
    finish("failed",captureSearchHttp("GET","/qq/search/search_by_type",200,{code:422,success:false,msg:"No valid account seed",data:{cookie:"private"}},error));
    throw error;
   })).rejects.toThrow("No valid account seed");
   expect(events).toHaveLength(2);
   expect(events[0].traceId).toBe(events[1].traceId);
   expect(events[1].errorCode).toBe("BUSINESS_422");
   expect(JSON.parse(events[1].payloadJson)).toMatchObject({status:200,businessCode:422,method:"GET",requestPath:"/qq/search/search_by_type",responseMessage:"No valid account seed",errorMessage:"No valid account seed"});
   expect(JSON.stringify(events)).not.toContain("private");
  }finally{setDiagnosticSink(undefined);}
 });
 it("captures HTTP failure even with non-JSON response and redacts unsafe error text",async()=>{
  const events:ReturnType<typeof createDiagnosticEvent>[]=[];
  setDiagnosticSink({scope:()=>"a",write:(_scope,event)=>events.push(event)});
  try{
   await expect(withDiagnostic("search_songs",{source:"kg-lite"},async()=>{
    const error=Object.assign(new Error("token=private"),{status:502});
    beginDiagnostic("network_gateway")("failed",captureSearchHttp("GET","/api/v1/lib/song/search",502,"<html>private</html>",error));
    throw error;
   })).rejects.toThrow();
   expect(events[1].source).toBe("kg-lite");
   expect(events[1].errorCode).toBe("HTTP_502");
   expect(JSON.parse(events[1].payloadJson)).toMatchObject({status:502,responseFormat:"invalid",errorMessage:"[REDACTED]"});
   expect(JSON.stringify(events)).not.toContain("private");
  }finally{setDiagnosticSink(undefined);}
 });
 it("shares trace across async playback/network spans without switching identity",async()=>{const events:ReturnType<typeof createDiagnosticEvent>[]=[];let scope="a";setDiagnosticSink({scope:()=>scope,write:(s,e)=>{expect(s).toBe("a");events.push(e);}});try{await withDiagnosticTrace(async()=>{const finish=beginDiagnostic("playback_resolve");await Promise.resolve();scope="b";beginDiagnostic("network_system")("failed");finish("ok");});expect(events).toHaveLength(2);expect(events[0].traceId).toBe(events[1].traceId);expect(events[0].spanId).not.toBe(events[1].spanId);}finally{setDiagnosticSink(undefined);}});
 it("filters trace, level and keyword and limits upload acknowledgement to selected trace",()=>{const repo=new ClientLogRepository(":memory:");try{const p=normalizeDiagnosticPolicy(raw),a=createDiagnosticEvent("network_system","failed",{},null,"trace-a"),b=createDiagnosticEvent("network_gateway","failed",{},null,"trace-b"),c=createDiagnosticEvent("network_system","ok",{},null,"trace-a");repo.insert("a",[a,b,c]);repo.insert("b",[createDiagnosticEvent("network_system","failed",{},null,"trace-a")]);expect(repo.list("a","network",0,20,{traceId:"trace-a",level:"ERROR",keyword:"network_system"}).list.map(e=>e.eventId)).toEqual([a.eventId]);expect(repo.detail("b",a.eventId)).toBeNull();const batch=chooseLogBatch({events:[] as ReturnType<typeof createDiagnosticEvent>[]},repo.eligible("a",p,"manual",now,false,"trace-a"),100,524288);expect(batch.events.every(e=>e.traceId==="trace-a")).toBe(true);expect(batch.events.length).toBeGreaterThan(0);repo.markUploaded("a",acknowledgedIds(batch.events,{acceptedIds:[a.eventId,b.eventId]}).accepted);expect(repo.detail("a",b.eventId)?.uploaded).toBe(false);repo.clear("a","network");expect(repo.stats("a").total).toBe(0);expect(repo.stats("b").total).toBe(1);}finally{repo.close();}});
 it("creates a readable ZIP with only the diagnostic JSON entry",()=>{const json=JSON.stringify([{message:"诊断"}]),zip=createDiagnosticZip(json);const size=zip.readUInt32LE(18),offset=30+zip.readUInt16LE(26);expect(zip.readUInt32LE(0)).toBe(0x04034b50);expect(inflateRawSync(zip.subarray(offset,offset+size)).toString()).toBe(json);expect(zip.readUInt32LE(zip.length-22)).toBe(0x06054b50);});
 it("drops all unrecognized data",()=>{const e=createDiagnosticEvent("search_songs","failed",{source:"https://secret",status:502,keyword:"secret",cookie:"secret"} as any);expect(JSON.stringify(e)).not.toContain("secret");expect(e.source).toBeNull();expect(JSON.parse(e.payloadJson)).toEqual({status:502});});
 it("captures operation identity before asynchronous finish",()=>{let scope="a";const received:string[]=[];setDiagnosticSink({scope:()=>scope,write:s=>received.push(s)});try{const end=beginDiagnostic("network_system");scope="b";end("ok");end("failed");expect(received).toEqual(["a"]);}finally{setDiagnosticSink(undefined);}});
 it("clamps policy and refuses absent or expired upload policies",()=>{const p=normalizeDiagnosticPolicy(raw);expect(p.upload.batchMaxEvents).toBe(100);expect(p.upload.batchMaxBytes).toBe(524288);expect(p.upload.intervalMinutes).toBe(15);expect(canCapture(p,"search","ERROR")).toBe(false);expect(canUpload(p,"network","INFO","auto")).toBe(false);expect(canUpload(p,"network","ERROR","auto",now)).toBe(true);expect(canUpload(p,"network","ERROR","auto",now+120000)).toBe(false);expect(canUpload(normalizeDiagnosticPolicy(null),"network","ERROR","manual")).toBe(false);});
 it("isolates accounts and preserves rejected events",()=>{const repo=new ClientLogRepository(":memory:");try{const p=normalizeDiagnosticPolicy(raw),a=createDiagnosticEvent("network_system","failed"),b=createDiagnosticEvent("network_system","failed");repo.insert("a",[a]);repo.insert("b",[b]);expect(repo.list("a",undefined,0,20).list.map(e=>e.eventId)).toEqual([a.eventId]);repo.markUploaded("b",[a.eventId]);expect(repo.stats("a").pending).toBe(1);repo.markRejected("a",[a.eventId],p.revision);expect(repo.eligible("a",p,"auto")).toHaveLength(0);expect(repo.eligible("a",p,"manual")).toHaveLength(1);repo.markUploaded("a",[a.eventId]);expect(repo.stats("a").pending).toBe(0);expect(repo.stats("b").pending).toBe(1);}finally{repo.close();}});
 it("charges daily usage and enforces batch acknowledgement boundaries",()=>{const repo=new ClientLogRepository(":memory:");try{repo.charge("a","2026-12-08",2,100);repo.charge("a","2026-12-08",3,200);expect(repo.usage("a","2026-12-08")).toEqual({events:5,bytes:300});const a=createDiagnosticEvent("network_system","failed"),b=createDiagnosticEvent("network_system","failed");const result=chooseLogBatch({events:[]},[a,b],1,2048);expect(result.events).toHaveLength(1);expect(acknowledgedIds(result.events,{acceptedIds:[a.eventId,b.eventId],duplicateIds:[a.eventId],rejectedIds:[b.eventId]})).toEqual({accepted:[a.eventId],duplicate:[],rejected:[]});}finally{repo.close();}});
});