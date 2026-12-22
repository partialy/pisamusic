import {describe,it,expect} from "vitest";
import {createDiagnosticEvent,beginDiagnostic,setDiagnosticSink,withDiagnosticTrace,withDiagnostic} from "./capture";
import {normalizeDiagnosticPolicy,canUpload,canCapture} from "./policy";
import {ClientLogRepository} from "./repository";
import {chooseLogBatch,acknowledgedIds} from "./batch";
import {createDiagnosticZip} from "./exportZip";
import {inflateRawSync} from "node:zlib";
const now=Date.now();
const raw={schemaVersion:1,revision:2,expiresAt:now+60000,enabled:true,manualUploadEnabled:true,autoUploadEnabled:true,upload:{network:"any",batchMaxEvents:999,batchMaxBytes:9999999,intervalMinutes:1},modules:{network:{enabled:true,manualUploadEnabled:true,autoUploadEnabled:true,autoUploadMinLevel:"ERROR"},search:{enabled:false}}};
describe("diagnostics",()=>{
 it("keeps one business request event and marks exactly HTTP 400 and above as errors",async()=>{
  const events:ReturnType<typeof createDiagnosticEvent>[]=[];
  setDiagnosticSink({scope:()=>"a",write:(_scope,event)=>events.push(event)});
  try {
   await withDiagnostic("search_songs", {source:"qq"}, async()=>{
    const endpoint={url:"https://example.test/api/search?credential=secret",method:"GET"};
    beginDiagnostic("network_gateway")("failed",{status:200,httpFailure:endpoint});
    beginDiagnostic("network_gateway")("failed",{status:400,httpFailure:endpoint});
    beginDiagnostic("network_gateway")("failed",{httpFailure:endpoint});
   });
   expect(events.map(({category,eventName,level})=>[category,eventName,level])).toEqual([
    ["network","http_request","INFO"],["network","http_request","ERROR"],["network","http_request","INFO"],
   ]);
   expect(JSON.parse(events[1].payloadJson)).toMatchObject({status:400,method:"GET",host:"example.test",path:"/api/search"});
   expect(events[1].errorCode).toBe("HTTP_400");
   expect(JSON.stringify(events)).not.toContain("secret");
   const p=normalizeDiagnosticPolicy(raw);
   expect(events.filter(event=>canCapture(p,event.category,event.level))).toEqual([events[1]]);
   p.modules.network.captureMinLevel="INFO";
   p.modules.network.sampleRate=0;
   expect(events.filter(event=>canCapture(p,event.category,event.level))).toHaveLength(3);
  } finally {setDiagnosticSink(undefined);}
 });
 it("shares trace across playback failures and network requests without switching identity",async()=>{
  const events:ReturnType<typeof createDiagnosticEvent>[]=[];
  let scope="a";
  setDiagnosticSink({scope:()=>scope,write:(s,e)=>{expect(s).toBe("a");events.push(e);}});
  try {
   await withDiagnosticTrace(async()=>{
    const finish=beginDiagnostic("playback_resolve");
    await Promise.resolve();
    scope="b";
    beginDiagnostic("network_system")("failed",{status:500});
    finish("failed");
   });
   expect(events).toHaveLength(2);
   expect(events[0].traceId).toBe(events[1].traceId);
   expect(events[0].spanId).not.toBe(events[1].spanId);
  } finally {setDiagnosticSink(undefined);}
 });
 it("filters by trace and clears records from every account and the upload budget",()=>{
  const repo=new ClientLogRepository(":memory:");
  try {
   const a=createDiagnosticEvent("network_system","failed",{status:403},null,"trace-a");
   const b=createDiagnosticEvent("network_gateway","failed",{status:500},null,"trace-b");
   repo.insert("a",[a,b]);
   repo.insert("b",[createDiagnosticEvent("network_system","failed",{status:400})]);
   repo.charge("b","2026-12-08",1,100);
   repo.completeMigration("legacy");
   expect(repo.list("a","network",0,20,{traceId:"trace-a",level:"ERROR",keyword:"http_request"}).list.map(e=>e.eventId)).toEqual([a.eventId]);
   repo.clearAll();
   expect(repo.stats("a").total).toBe(0);
   expect(repo.stats("b").total).toBe(0);
   expect(repo.usage("b","2026-12-08")).toBeUndefined();
   expect(repo.hasMigration("legacy")).toBe(false);
  } finally {repo.close();}
 });
 it("creates a readable ZIP with only the diagnostic JSON entry",()=>{const json=JSON.stringify([{message:"诊断"}]),zip=createDiagnosticZip(json);const size=zip.readUInt32LE(18),offset=30+zip.readUInt16LE(26);expect(zip.readUInt32LE(0)).toBe(0x04034b50);expect(inflateRawSync(zip.subarray(offset,offset+size)).toString()).toBe(json);expect(zip.readUInt32LE(zip.length-22)).toBe(0x06054b50);});
 it("drops all unrecognized data",()=>{const e=createDiagnosticEvent("search_songs","failed",{source:"https://secret",status:502,keyword:"secret",cookie:"secret"} as any);expect(JSON.stringify(e)).not.toContain("secret");expect(e.source).toBeNull();expect(JSON.parse(e.payloadJson)).toEqual({status:502});});
 it("captures operation identity before asynchronous finish",()=>{let scope="a";const received:string[]=[];setDiagnosticSink({scope:()=>scope,write:s=>received.push(s)});try{const end=beginDiagnostic("network_system");scope="b";end("ok");end("failed");expect(received).toEqual(["a"]);}finally{setDiagnosticSink(undefined);}});
 it("clamps policy and refuses absent or expired upload policies",()=>{const p=normalizeDiagnosticPolicy(raw);expect(p.upload.batchMaxEvents).toBe(100);expect(p.upload.batchMaxBytes).toBe(524288);expect(p.upload.intervalMinutes).toBe(15);expect(canCapture(p,"search","ERROR")).toBe(false);expect(canUpload(p,"network","INFO","auto")).toBe(false);expect(canUpload(p,"network","ERROR","auto",now)).toBe(true);expect(canUpload(p,"network","ERROR","auto",now+120000)).toBe(false);expect(canUpload(normalizeDiagnosticPolicy(null),"network","ERROR","manual")).toBe(false);});
 it("isolates accounts and preserves rejected events",()=>{const repo=new ClientLogRepository(":memory:");try{const p=normalizeDiagnosticPolicy(raw),a=createDiagnosticEvent("network_system","failed"),b=createDiagnosticEvent("network_system","failed");repo.insert("a",[a]);repo.insert("b",[b]);expect(repo.list("a",undefined,0,20).list.map(e=>e.eventId)).toEqual([a.eventId]);repo.markUploaded("b",[a.eventId]);expect(repo.stats("a").pending).toBe(1);repo.markRejected("a",[a.eventId],p.revision);expect(repo.eligible("a",p,"auto")).toHaveLength(0);expect(repo.eligible("a",p,"manual")).toHaveLength(1);repo.markUploaded("a",[a.eventId]);expect(repo.stats("a").pending).toBe(0);expect(repo.stats("b").pending).toBe(1);}finally{repo.close();}});
 it("charges daily usage and enforces batch acknowledgement boundaries",()=>{const repo=new ClientLogRepository(":memory:");try{repo.charge("a","2026-12-08",2,100);repo.charge("a","2026-12-08",3,200);expect(repo.usage("a","2026-12-08")).toEqual({events:5,bytes:300});const a=createDiagnosticEvent("network_system","failed"),b=createDiagnosticEvent("network_system","failed");const result=chooseLogBatch({events:[]},[a,b],1,2048);expect(result.events).toHaveLength(1);expect(acknowledgedIds(result.events,{acceptedIds:[a.eventId,b.eventId],duplicateIds:[a.eventId],rejectedIds:[b.eventId]})).toEqual({accepted:[a.eventId],duplicate:[],rejected:[]});}finally{repo.close();}});
});