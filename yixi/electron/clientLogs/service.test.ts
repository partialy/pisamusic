import {afterEach,beforeEach,describe,expect,it,vi} from "vitest";
import {mkdtemp,rm} from "node:fs/promises";
import {DatabaseSync} from "node:sqlite";
import path from "node:path";
const r=vi.hoisted(()=>({root:"",user:"",attempt:0,legacyCleared:false,uploadNetwork:"any" as "wifi_only"|"any",request:vi.fn()}));
vi.mock("electron",()=>({app:{getVersion:()=>"test"},net:{isOnline:()=>true},powerMonitor:{isOnBatteryPower:()=>false}}));
vi.mock("../core/appPaths",()=>({getDatabasePath:(name:string)=>path.join(r.root,name),getAppDataPath:(name:string)=>path.join(r.root,name)}));
vi.mock("../account/accountIdentity",()=>({currentAuthAttempt:()=>r.attempt}));
const historicalId="10000000-0000-4000-8000-000000000001";
vi.mock("../database",()=>({getAppDatabase:()=>({clearLegacyDiagnosticLogs:()=>{r.legacyCleared=true;},listLegacyNetworkSummaries:()=>r.legacyCleared?[]:[{clientLogId:"10000000-0000-4000-8000-000000000001",requestScope:"gateway",httpStatus:502,occurredAt:Date.now(),uploaded:false}],playbackTraces:{listLegacyTraceSummaries:()=>[]}})}));
vi.mock("../system/systemClient",()=>({
 getAccountSession:()=>({loggedIn:!!r.user,user:{id:r.user},token:r.user?"token-"+r.user:""}),
 getCachedBootstrapSync:()=>({loggingPolicy:{schemaVersion:1,revision:1,expiresAt:Date.now()+60000,enabled:true,manualUploadEnabled:true,autoUploadEnabled:true,upload:{mode:"error_and_periodic",intervalMinutes:60,network:r.uploadNetwork,requireBatteryNotLow:false,batchMaxEvents:2,batchMaxBytes:524288,dailyMaxEvents:100,dailyMaxBytes:2097152},modules:{network:{enabled:true,manualUploadEnabled:true,autoUploadEnabled:true,trigger:"error_and_periodic"},playback:{enabled:true,manualUploadEnabled:true,autoUploadEnabled:true,trigger:"error_and_periodic"}}}}),
 getDesktopDeviceClientId:()=>"test-device",getStartupServiceState:()=>({localMode:false,deviceId:"test-device"}),refreshBootstrap:async()=>{},requestSystem:r.request,unwrapResponse:(response:any)=>response
}));
import {startClientLogs,stopClientLogs,getClientLogStats,listClientLogs,getClientLogDetail,getClientLogTrace,clearClientLogs,uploadClientLogTrace,uploadClientLogs,acknowledgeLegacyReport,collectClientLogExport} from "./service";
import {withDiagnosticTrace,beginDiagnostic,currentDiagnosticTraceId} from "./capture";
function login(user:string){r.user=user;r.attempt++;}
function produce(n:number){return withDiagnosticTrace(()=>{const id=currentDiagnosticTraceId()!;for(let i=0;i<n;i++)beginDiagnostic("network_gateway")("failed",{status:502});return id;});}
beforeEach(async()=>{r.root=await mkdtemp(path.join(process.cwd(),".yixi-log-it-"));r.user="";r.attempt=0;r.legacyCleared=false;r.uploadNetwork="any";r.request.mockReset();r.request.mockImplementation(async(_url:string,options:any)=>({batchId:options.body.batchId,acceptedIds:options.body.events.map((e:any)=>e.eventId),duplicateIds:[],rejectedIds:[]}));startClientLogs();});
afterEach(async()=>{stopClientLogs();await rm(r.root,{recursive:true,force:true,maxRetries:5,retryDelay:100});});
describe("diagnostic service integration",()=>{
 it("limits client queries and exports while retaining network details for upload",async()=>{
  login("a");
  const host="gateway.example.test",path="/api/favorite";
  withDiagnosticTrace(()=>{
   beginDiagnostic("network_gateway")("failed",{status:400,httpFailure:{url:"https://"+host+path,method:"GET"}});
  });
  const row=listClientLogs().list[0];
  const views=[row,getClientLogDetail(row.eventId),getClientLogTrace(row.traceId!).list[0],collectClientLogExport().rows[0]];
  for(const view of views){
   expect(view).toMatchObject({errorCode:"HTTP_400",payloadJson:"{}",message:""});
   expect(JSON.stringify(view)).not.toContain(host);
   expect(JSON.stringify(view)).not.toContain(path);
  }
  await uploadClientLogTrace(row.traceId!);
  const uploaded=r.request.mock.calls[0][1].body.events[0];
  expect(JSON.parse(uploaded.payloadJson)).toMatchObject({host,path,status:400});
 });
 it("isolates history and guest, uploads one trace over multiple batches without touching other traces",async()=>{
  expect(getClientLogStats(true)).toMatchObject({total:1,manualEnabled:false,autoEnabled:false});
  expect(getClientLogStats(true).diskBytes).toBeGreaterThan(0);
  expect(getClientLogDetail(historicalId)).toBeNull();
  expect(getClientLogDetail(historicalId,true)?.traceId).toBe(historicalId);
  const guest=produce(1);await expect(uploadClientLogTrace(guest)).rejects.toThrow();await expect(uploadClientLogs("auto")).rejects.toThrow();expect(r.request).not.toHaveBeenCalled();
  login("a");const chosen=produce(5),other=produce(1);
  expect(getClientLogTrace(guest).total).toBe(0);
  const result=await uploadClientLogTrace(chosen);
  expect(result).toMatchObject({acceptedCount:5,remainingCount:0});expect(r.request).toHaveBeenCalledTimes(3);
  for(const call of r.request.mock.calls)expect(call[1].body.events.every((e:any)=>e.traceId===chosen)).toBe(true);
  expect(getClientLogTrace(other).list[0].uploaded).toBe(false);
  expect(listClientLogs({legacy:true}).list[0].uploaded).toBe(false);
  acknowledgeLegacyReport([historicalId],[]);expect(getClientLogDetail(historicalId,true)?.uploaded).toBe(true);
  clearClientLogs();stopClientLogs();startClientLogs();expect(getClientLogStats(true).total).toBe(0);
 });
 it("clears all accounts, budgets, migration rows, queued writes and stale request callbacks",async()=>{
  produce(2);
  login("a");produce(3);
  const stale=beginDiagnostic("network_gateway");
  const db=new DatabaseSync(path.join(r.root,"client-diagnostics.db"));
  try {
   db.exec("INSERT INTO budget VALUES ('guest', '2026-12-22', 1, 100)");
   expect(clearClientLogs()).toMatchObject({total:0,pending:0});
   stale("failed",{status:400});
   expect(getClientLogStats().total).toBe(0);
   for(const table of ["events","budget","diagnostic_meta"]) {
    expect(db.prepare(`SELECT COUNT(*) AS count FROM ${table}`).get()?.count).toBe(0);
   }
   stopClientLogs();startClientLogs();
   expect(getClientLogStats(true).total).toBe(0);
   expect(db.prepare("SELECT COUNT(*) AS count FROM diagnostic_meta").get()?.count).toBe(0);
  } finally {db.close();}
 });
 it("cancels an in-flight upload and prevents its completion from repopulating diagnostics",async()=>{
  login("a");const trace=produce(5);
  let requestStarted!:()=>void;
  const started=new Promise<void>(resolve=>{requestStarted=resolve;});
  let signal:AbortSignal|undefined;
  r.request.mockImplementationOnce(async(_url:string,options:any)=>{
   signal=options.signal;
   requestStarted();
   await new Promise<void>(resolve=>signal!.addEventListener("abort",()=>resolve(),{once:true}));
   return {batchId:options.body.batchId,acceptedIds:options.body.events.map((e:any)=>e.eventId),duplicateIds:[],rejectedIds:[]};
  });
  const pending=uploadClientLogTrace(trace);
  const rejected=expect(pending).rejects.toThrow();
  await started;
  clearClientLogs();
  await rejected;
  expect(signal?.aborted).toBe(true);
  expect(r.request).toHaveBeenCalledTimes(1);
  expect(getClientLogStats()).toMatchObject({total:0,pending:0});
 });
 it("stops trace batches if the account changes during upload",async()=>{
  login("a");const chosen=produce(5);
  r.request.mockImplementationOnce(async(_url:string,options:any)=>{login("b");return {batchId:options.body.batchId,acceptedIds:options.body.events.map((e:any)=>e.eventId),duplicateIds:[],rejectedIds:[]};});
  await expect(uploadClientLogTrace(chosen)).rejects.toThrow("账号状态已变化");expect(r.request).toHaveBeenCalledTimes(1);expect(getClientLogTrace(chosen).total).toBe(0);
 });
 it("allows desktop auto-upload under default wifi_only policy and triggers on ERROR events",async()=>{
  r.uploadNetwork="wifi_only";
  login("a");
  produce(1);
  const res=await uploadClientLogs("auto",false,true);
  expect(res).toMatchObject({acceptedCount:1,remainingCount:0});
  expect(r.request).toHaveBeenCalledTimes(1);
 });
});
