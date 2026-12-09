import {afterEach,beforeEach,describe,expect,it,vi} from "vitest";
import {mkdtemp,rm} from "node:fs/promises";
import os from "node:os";
import path from "node:path";
const r=vi.hoisted(()=>({root:"",user:"",attempt:0,request:vi.fn()}));
vi.mock("electron",()=>({app:{getVersion:()=>"test"},net:{isOnline:()=>true},powerMonitor:{isOnBatteryPower:()=>false}}));
vi.mock("../core/appPaths",()=>({getDatabasePath:(name:string)=>path.join(r.root,name),getAppDataPath:(name:string)=>path.join(r.root,name)}));
vi.mock("../account/accountIdentity",()=>({currentAuthAttempt:()=>r.attempt}));
const historicalId="10000000-0000-4000-8000-000000000001";
vi.mock("../database",()=>({getAppDatabase:()=>({listLegacyNetworkSummaries:()=>[{clientLogId:"10000000-0000-4000-8000-000000000001",requestScope:"gateway",httpStatus:502,occurredAt:Date.now(),uploaded:false}],playbackTraces:{listLegacyTraceSummaries:()=>[]}})}));
vi.mock("../system/systemClient",()=>({
 getAccountSession:()=>({loggedIn:!!r.user,user:{id:r.user},token:r.user?"token-"+r.user:""}),
 getCachedBootstrapSync:()=>({loggingPolicy:{schemaVersion:1,revision:1,expiresAt:Date.now()+60000,enabled:true,manualUploadEnabled:true,autoUploadEnabled:true,upload:{network:"any",requireBatteryNotLow:false,batchMaxEvents:2,batchMaxBytes:524288,dailyMaxEvents:100,dailyMaxBytes:2097152},modules:{network:{enabled:true,manualUploadEnabled:true,autoUploadEnabled:true},playback:{enabled:true,manualUploadEnabled:true,autoUploadEnabled:true}}}}),
 getDesktopDeviceClientId:()=>"test-device",getStartupServiceState:()=>({localMode:false,deviceId:"test-device"}),refreshBootstrap:async()=>{},requestSystem:r.request,unwrapResponse:(response:any)=>response
}));
import {startClientLogs,stopClientLogs,getClientLogStats,listClientLogs,getClientLogDetail,getClientLogTrace,clearClientLogs,uploadClientLogTrace,uploadClientLogs,acknowledgeLegacyReport} from "./service";
import {withDiagnosticTrace,beginDiagnostic,currentDiagnosticTraceId} from "./capture";
function login(user:string){r.user=user;r.attempt++;}
function produce(n:number){return withDiagnosticTrace(()=>{const id=currentDiagnosticTraceId()!;for(let i=0;i<n;i++)beginDiagnostic("network_gateway")("failed",{status:502});return id;});}
beforeEach(async()=>{r.root=await mkdtemp(path.join(os.tmpdir(),"yixi-log-it-"));r.user="";r.attempt=0;r.request.mockReset();r.request.mockImplementation(async(_url:string,options:any)=>({batchId:options.body.batchId,acceptedIds:options.body.events.map((e:any)=>e.eventId),duplicateIds:[],rejectedIds:[]}));startClientLogs();});
afterEach(async()=>{stopClientLogs();await rm(r.root,{recursive:true,force:true,maxRetries:5,retryDelay:100});});
describe("diagnostic service integration",()=>{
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
  clearClientLogs("network",true);stopClientLogs();startClientLogs();expect(getClientLogStats(true).total).toBe(0);
 });
 it("stops trace batches if the account changes during upload",async()=>{
  login("a");const chosen=produce(5);
  r.request.mockImplementationOnce(async(_url:string,options:any)=>{login("b");return {batchId:options.body.batchId,acceptedIds:options.body.events.map((e:any)=>e.eventId),duplicateIds:[],rejectedIds:[]};});
  await expect(uploadClientLogTrace(chosen)).rejects.toThrow("账号状态已变化");expect(r.request).toHaveBeenCalledTimes(1);expect(getClientLogTrace(chosen).total).toBe(0);
 });
});
