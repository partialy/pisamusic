import { app, powerMonitor, net } from "electron";
import { createHash, randomUUID } from "node:crypto";
import {statSync} from "node:fs";
import {getAppDatabase} from "../database";
import {LEGACY_SCOPE,legacyNetworkEvent,sourceTraceEvents} from "./legacyBridge";
import { getDatabasePath, getAppDataPath } from "../core/appPaths";
import { CrashSpool } from "./crashSpool";
import { getAccountSession, getCachedBootstrapSync, getDesktopDeviceClientId, getStartupServiceState, refreshBootstrap, requestSystem, unwrapResponse } from "../system/systemClient";
import { currentAuthAttempt } from "../account/accountIdentity";
import { CLIENT_LOG_CATEGORIES, type ClientLogEvent,type ClientLogQuery,type ClientLogStats,type ClientLogUploadResult } from "../../src/types/clientLogs";
import { toPublicClientLogRow } from "../../src/utils/clientLogDisplay";
import { ClientLogRepository } from "./repository";
import { normalizeDiagnosticPolicy,canCapture } from "./policy";
import { setDiagnosticSink } from "./capture";
import { chooseLogBatch,acknowledgedIds } from "./batch";
import { flushAndCloseAppLogFile } from "./appLogFile";
let repo:ClientLogRepository|undefined,timer:ReturnType<typeof setInterval>|undefined,drainTimer:ReturnType<typeof setTimeout>|undefined;
let pending:{scope:string;event:ClientLogEvent}[]=[];
let lastPrune=0,lastRefresh=0,lastAuto=0,stopped=true;
let errorTimer:ReturnType<typeof setTimeout>|undefined;
let inFlight:Promise<ClientLogUploadResult>|undefined;
let uploadController:AbortController|undefined;
let logGeneration=0;
let policyCache:{raw:unknown;value:ReturnType<typeof normalizeDiagnosticPolicy>;at:number}|undefined;
function policy(force=false){
 const now=Date.now();
 if(force||!policyCache||now-policyCache.at>1000){const raw=getCachedBootstrapSync()?.loggingPolicy;policyCache={raw,value:normalizeDiagnosticPolicy(raw),at:now};}
 return policyCache.value;
}
function accountScope(){const s=getAccountSession();return s.loggedIn&&s.user?.id?"account:"+createHash("sha256").update(String(s.user.id)).digest("hex"):"guest";}
export function recordCrashSpool(kind:"main_error"|"renderer_error"){try{let scope="guest";try{scope=accountScope();}catch{}return new CrashSpool(getAppDataPath("crash-spool")).write(kind,scope);}catch{return false;}}
export function acknowledgeLegacyReport(networkIds:string[],traceIds:string[]){try{if(!repo)return;flush();repo.markUploaded(LEGACY_SCOPE,networkIds);for(const traceId of traceIds)repo.markTraceUploaded(LEGACY_SCOPE,traceId);}catch{}}
function selectedScope(legacy=false){return legacy===true?LEGACY_SCOPE:accountScope();}
function actualDiskBytes(){const file=getDatabasePath("client-diagnostics.db");return ["","-wal","-shm"].reduce((n,suffix)=>{try{return n+statSync(file+suffix).size;}catch{return n;}},0);}
function importLegacy(r: ClientLogRepository) {
 const key="legacy-device-v1";
 if(r.hasMigration(key))return;
 const db=getAppDatabase();
 const network=db.listLegacyNetworkSummaries();
 const traces=db.playbackTraces.listLegacyTraceSummaries();
 if(network.length===0&&traces.length===0)return;
 for(const row of network){
  if(r.hasLegacyNetwork(row.clientLogId)){
   if(row.uploaded)r.markUploaded(LEGACY_SCOPE,[row.clientLogId]);
   continue;
  }
  const event=legacyNetworkEvent(row);
  if(!event)continue;
  r.insert(LEGACY_SCOPE,[event]);
  if(row.uploaded)r.markUploaded(LEGACY_SCOPE,[event.eventId]);
 }
 for(const trace of traces){
  const existingScope=r.traceScope(trace.traceId);
  if(!existingScope&&r.hasTrace(trace.traceId))continue;
  const scope=existingScope??LEGACY_SCOPE;
  const events=sourceTraceEvents(trace);
  r.insert(scope,events);
  if(scope===LEGACY_SCOPE&&trace.isUploaded)r.markUploaded(scope,events.map(event=>event.eventId));
 }
 r.completeMigration(key);
}
function requireRepo(){if(!repo)throw new Error("诊断日志库暂不可用");return repo;}
function flush(){
 if(drainTimer){clearTimeout(drainTimer);drainTimer=undefined;}
 const rows=pending;pending=[];
 if(!repo||!rows.length)return;
 const groups=new Map<string,ClientLogEvent[]>();for(const row of rows){const list=groups.get(row.scope)||[];list.push(row.event);groups.set(row.scope,list);}
 try{for(const [scope,events] of groups)repo.insert(scope,events);if(Date.now()-lastPrune>60000){lastPrune=Date.now();repo.prune(policy());}}catch{/* 诊断故障不影响业务 */}
}
function installCaptureSink() {
 const generation=logGeneration;
 setDiagnosticSink({
  scope:accountScope,
  write(scope,event){
   if(generation!==logGeneration||stopped||!canCapture(policy(),event.category,event.level))return;
   if(pending.length>=1000)pending.shift();
   pending.push({scope,event});
   if(!drainTimer)drainTimer=setTimeout(flush,100);
   const p=policy();
   const mod=p.modules[event.category];
   if(
    (event.level==="ERROR"||event.level==="FATAL") &&
    p.enabled &&
    p.autoUploadEnabled &&
    p.expiresAt>Date.now() &&
    p.upload.mode!=="periodic" &&
    mod?.enabled &&
    mod.autoUploadEnabled &&
    mod.trigger!=="periodic" &&
    !errorTimer
   ){
    errorTimer=setTimeout(()=>{errorTimer=undefined;void tick(true).catch(()=>{});},30000);
   }
  },
 });
}
export function startClientLogs(){
 if(!stopped)return;stopped=false;
 try{
  repo=new ClientLogRepository(getDatabasePath("client-diagnostics.db"));
  try{new CrashSpool(getAppDataPath("crash-spool")).importPending((scope,events)=>repo!.insertDurable(scope,events));}catch{}
  try{importLegacy(repo);}catch{/* retry next launch */}
  repo.prune(policy());
  installCaptureSink();
  timer=setInterval(()=>void tick().catch(()=>{}),60000);timer.unref?.();
 }catch{repo=undefined;setDiagnosticSink(undefined);}
}
export function stopClientLogs(){stopped=true;if(timer)clearInterval(timer);if(errorTimer)clearTimeout(errorTimer);errorTimer=undefined;timer=undefined;setDiagnosticSink(undefined);flush();try{repo?.close();}catch{}repo=undefined;flushAndCloseAppLogFile();}
function scopeSnapshot(){const account=getAccountSession();return {account,scope:accountScope(),attempt:currentAuthAttempt(),logGeneration};}
function sameScope(s:ReturnType<typeof scopeSnapshot>){return !stopped&&s.logGeneration===logGeneration&&currentAuthAttempt()===s.attempt&&accountScope()===s.scope;}
export function getClientLogStats(legacy=false):ClientLogStats{
 flush();const r=requireRepo(),scope=selectedScope(legacy),p=policy(true),loggedIn=accountScope()!=="guest",valid=p.enabled&&p.expiresAt>Date.now();
 return {...r.stats(scope),diskBytes:actualDiskBytes(),eligible:loggedIn&&!legacy?r.eligible(scope,p,"manual").length:0,manualEnabled:!legacy&&loggedIn&&valid&&p.manualUploadEnabled,autoEnabled:!legacy&&loggedIn&&valid&&p.autoUploadEnabled,policyRevision:p.revision,loggedIn};
}
export function listClientLogs(query:ClientLogQuery={}){
 flush();const category=CLIENT_LOG_CATEGORIES.includes(query.category!)?query.category:undefined;const bounded=(n:unknown,def:number,lo:number,hi:number)=>typeof n==="number"&&Number.isFinite(n)?Math.max(lo,Math.min(hi,Math.floor(n))):def;
 const traceId=typeof query.traceId==="string"?query.traceId.trim().slice(0,128):undefined,keyword=typeof query.keyword==="string"?query.keyword.trim().slice(0,128):undefined;
 const page=requireRepo().list(selectedScope(query.legacy),category,bounded(query.offset,0,0,100000),bounded(query.limit,50,1,100),{level:query.level,traceId,keyword});
 return {...page,list:page.list.map(toPublicClientLogRow)};
}
export function collectClientLogExport(query:ClientLogQuery={}){const s=scopeSnapshot();const rows=[];for(let offset=0;offset<10000;offset+=100){const page=listClientLogs({...query,offset,limit:100});rows.push(...page.list);if(!page.hasMore)break;}return {rows,isCurrent:()=>sameScope(s)};}
export function getClientLogDetail(eventId:string,legacy=false){
 flush();
 if(typeof eventId!=="string"||eventId.length>128)throw new Error("无效事件标识");
 const row=requireRepo().detail(selectedScope(legacy),eventId);
 return row ? toPublicClientLogRow(row) : null;
}
export function clearClientLogs(){
 const r=requireRepo();
 logGeneration++;
 setDiagnosticSink(undefined);
 uploadController?.abort();
 if(drainTimer)clearTimeout(drainTimer);
 if(errorTimer)clearTimeout(errorTimer);
 drainTimer=undefined;
 errorTimer=undefined;
 pending=[];
 try {
  new CrashSpool(getAppDataPath("crash-spool")).clear();
  getAppDatabase().clearLegacyDiagnosticLogs();
  r.clearAll();
  return getClientLogStats();
 } finally {
  installCaptureSink();
 }
}
export function getClientLogTrace(traceId:string,legacy=false){
 flush();
 if(typeof traceId!=="string"||!traceId.trim()||traceId.length>128)throw new Error("无效链路标识");
 const page=requireRepo().list(selectedScope(legacy),undefined,0,3000,{traceId});
 return {...page,list:page.list.map(toPublicClientLogRow)};
}
export function uploadClientLogTrace(traceId:string){if(typeof traceId!=="string"||!traceId.trim()||traceId.length>128)throw new Error("无效链路标识");return uploadClientLogs("manual",false,false,traceId);}
function autoConditions(p:ReturnType<typeof policy>){
 if(getStartupServiceState().localMode||!getStartupServiceState().deviceId||!net.isOnline())return false;
 // Electron 不提供可信 Wi-Fi 检测，桌面端默认以在线状态视为满足网络条件，避免 wifi_only 一刀切阻断自动上报。
 if(p.upload.requireBatteryNotLow){try{if(powerMonitor.isOnBatteryPower())return false;}catch{return false;}}
 return true;
}
async function refreshPolicy(){if(getStartupServiceState().localMode||!getStartupServiceState().deviceId||!net.isOnline())return;lastRefresh=Date.now();await refreshBootstrap();policy(true);}
async function tick(errorTriggered=false){
 if(stopped||!repo)return;flush();
 if(Date.now()-lastRefresh>=15*60000)await refreshPolicy().catch(()=>{});
 if(stopped||!repo)return;
 const p=policy(true);
 repo.prune(p);
 if(accountScope()==="guest")return;
 if(!p.enabled||!p.autoUploadEnabled||p.expiresAt<=Date.now()||!autoConditions(p))return;
 if(!errorTriggered){
  if(p.upload.mode==="error_only")return;
  if(Date.now()-lastAuto<p.upload.intervalMinutes*60000)return;
  lastAuto=Date.now();
 }
 await uploadClientLogs("auto",false,errorTriggered);
}
export function uploadClientLogs(mode:"manual"|"auto"="manual",feedback=false,errorTriggered=false,traceId?:string):Promise<ClientLogUploadResult>{
 if(inFlight){if(mode==="auto")return inFlight;return Promise.reject(new Error("日志正在上报，请稍后重试"));}
 const controller = new AbortController();
 uploadController = controller;
 const job = doUpload(mode,feedback,errorTriggered,traceId,controller.signal).finally(()=>{
  if(inFlight===job){inFlight=undefined;uploadController=undefined;}
 });
 inFlight=job;
 return job;
}
async function doUpload(mode:"manual"|"auto",feedback:boolean,errorTriggered:boolean,traceId:string|undefined,signal:AbortSignal):Promise<ClientLogUploadResult>{
 const s=scopeSnapshot(),empty={batchId:null,acceptedCount:0,duplicateCount:0,rejectedCount:0,remainingCount:0};
 if(!s.account.loggedIn||!s.account.token)throw new Error("请登录后上报诊断日志");
 if(getStartupServiceState().localMode||!net.isOnline())throw new Error("当前离线，无法上报");
 if(mode==="manual")await refreshPolicy();
 if(!sameScope(s))throw new Error("账号状态已变化");
 const p=policy(true),r=requireRepo();flush();
 if(!p.enabled||p.expiresAt<=Date.now()||(mode==="manual"?!p.manualUploadEnabled:!p.autoUploadEnabled))throw new Error("服务端诊断上报策略未开启或已过期");
 if(mode==="auto"&&!autoConditions(p))return empty;
 let eligible=r.eligible(s.scope,p,mode,Date.now(),false,traceId).filter(event=>!errorTriggered||(p.modules[event.category].trigger!=="periodic"&&["ERROR","FATAL"].includes(event.level)));
 const result:ClientLogUploadResult={...empty};
 while(eligible.length){
  if(!sameScope(s))throw new Error("账号状态已变化");
  const current=policy(true);
  if(!current.enabled||current.revision!==p.revision||current.expiresAt<=Date.now()||(mode==="manual"?!current.manualUploadEnabled:!current.autoUploadEnabled)){if(result.batchId)break;throw new Error("上报策略已变化");}
  const day=new Date().toISOString().slice(0,10),usage=r.usage(s.scope,day)||{events:0,bytes:0};
  const maxEvents=Math.min(p.upload.batchMaxEvents,p.upload.dailyMaxEvents-usage.events),maxBytes=Math.min(p.upload.batchMaxBytes,p.upload.dailyMaxBytes-usage.bytes);
  if(maxEvents<1||maxBytes<1024){if(result.batchId)break;throw new Error("已达到当日日志上报限额");}
  const base={batchId:randomUUID(),platform:"desktop" as const,deviceId:getDesktopDeviceClientId(),appVersion:app.getVersion(),triggerMode:mode,policyRevision:p.revision,events:[] as ClientLogEvent[]};
  const batch=chooseLogBatch(base,eligible,Math.min(maxEvents,feedback?30:100),maxBytes);
  if(!batch.events.length){if(result.batchId)break;throw new Error("当前日志批次超过上报限额");}
  // 发送前计入预算；同次链路上报不重复提交被拒绝或未确认的事件。
  r.charge(s.scope,day,batch.events.length,Buffer.byteLength(JSON.stringify(batch),"utf8"));
  const data=unwrapResponse(await requestSystem<{batchId:string;acceptedIds:string[];duplicateIds:string[];rejectedIds:string[]}>("/api/client-logs/batches",{method:"POST",token:s.account.token,headers:{"x-pm-device-id":base.deviceId},body:batch,recordFailure:false,signal:AbortSignal.any([signal,AbortSignal.timeout(30000)])}));
  if(!sameScope(s))throw new Error("账号状态已变化");
  const ids=acknowledgedIds(batch.events,data);r.markUploaded(s.scope,[...ids.accepted,...ids.duplicate]);r.markRejected(s.scope,ids.rejected,p.revision);
  result.batchId??=data.batchId||batch.batchId;result.acceptedCount+=ids.accepted.length;result.duplicateCount+=ids.duplicate.length;result.rejectedCount+=ids.rejected.length;
  if(!traceId)break;
  const sent=new Set(batch.events.map(e=>e.eventId));eligible=eligible.filter(e=>!sent.has(e.eventId));
 }
 return {...result,remainingCount:r.stats(s.scope,traceId).pending};
}
