import {safeCustomSourceFields} from "../customSource/diagnosticFields";
import { randomUUID } from "node:crypto";
import { AsyncLocalStorage } from "node:async_hooks";
import { boundedResponseBody, type HttpFailureInput } from "./httpFailure";
import type { ClientLogCategory, ClientLogEvent, ClientLogLevel } from "../../src/types/clientLogs";
import { diagnosticErrorDetails, safeSearchDetails, type SearchHttpDetails } from "./searchDetails";
const eventDefs={
 playback_error:{category:"playback",message:"播放错误"},playback_resolve:{category:"playback",message:"播放取链"},playback_state:{category:"playback",message:"播放状态变化"},
 media_cache_hit:{category:"playback",message:"完整物理缓存命中"},media_cache_miss:{category:"playback",message:"原源完整物理缓存未命中"},media_cache_range_hit:{category:"playback",message:"本地缓存分片命中"},
 media_cache_request:{category:"playback",message:"媒体缓存读取"},media_cache_fill:{category:"playback",message:"媒体后台缓存"},media_cache_recover:{category:"playback",message:"音频断流自愈"},download_transfer:{category:"download",message:"下载传输"},download_assets:{category:"download",message:"下载后处理"},
 source_match:{category:"source_match",message:"跨音源匹配"},search_songs:{category:"search",message:"搜索歌曲"},
 search_playlists:{category:"search",message:"搜索歌单"},search_suggest:{category:"search",message:"搜索联想"},music_api_route:{category:"search",message:"音乐接口路由"},
 download_task:{category:"download",message:"下载任务"},network_system:{category:"network",message:"系统请求"},
 network_gateway:{category:"network",message:"网关请求"},comment_replies:{category:"network",message:"歌曲楼中楼加载"},renderer_error:{category:"crash",message:"渲染进程异常"},
 main_error:{category:"crash",message:"主进程异常"},main_start:{category:"system",message:"主进程启动"},custom_source_operation:{category:"system",message:"自定义音源"},
} as const;
type EventName=keyof typeof eventDefs;
type Outcome="ok"|"failed"|"paused"|"cancelled"|"queued"|"playing"|"stopped"|"unavailable";
type Details=SearchHttpDetails & {errorType?:string;stackFrames?:string[];customAction?:unknown;customVersion?:unknown;customCode?:unknown;source?:unknown;count?:unknown;switched?:unknown;legacyLogId?:unknown;httpFailure?:HttpFailureInput;responseBody?:string;responseBodyTruncated?:boolean;cacheKey?:unknown;qualityKey?:unknown;routeMode?:unknown;apiRoute?:unknown;routeOperation?:unknown;protocolSource?:unknown;routeReason?:unknown};
type Sink={scope:()=>string;write:(scope:string,event:ClientLogEvent)=>void};
let sink:Sink|undefined;
export type DiagnosticTraceContext=Readonly<{traceId:string;scope:string}>;
const traces=new AsyncLocalStorage<DiagnosticTraceContext>();
export function captureDiagnosticContext(){return traces.getStore();}
export function withCapturedDiagnosticContext<T>(context:DiagnosticTraceContext|undefined,run:()=>T):T{return context?traces.run(context,run):withDiagnosticTrace(run);}
export function currentDiagnosticTraceId(){return traces.getStore()?.traceId;}
export function withDiagnosticTrace<T>(run:()=>T):T {
 if(traces.getStore())return run();
 let scope="";try{scope=sink?.scope()||"";}catch{}
 return traces.run({traceId:randomUUID(),scope},run);
}
const sessionId=randomUUID(), started=Date.now();
export function setDiagnosticSink(value:Sink|undefined){sink=value;}
const SOURCES=new Set(["kg","kg-lite","wy","kw","qq","local","cloud","mg","soda","bilibili","apple","5sing","qianqian","jamendo","joox","spotify","kuwo","netease","kugou","fivesing","migu"]);
function safeNumber(v:unknown){return typeof v==="number"&&Number.isFinite(v)&&v>=0?Math.min(2147483647,Math.round(v)):null;}
export function createDiagnosticEvent(name:EventName,outcome:Outcome,details:Details={},durationMs:number|null=null,traceId:string=randomUUID()):ClientLogEvent {
 const def=eventDefs[name];
 const httpStatus = safeNumber(details.status);
 const extra=safeSearchDetails(details);
 const hasFailedBusinessCode = outcome === "failed" && extra.businessCode !== undefined && ![0, 200].includes(extra.businessCode);
 const level: ClientLogLevel = def.category === "network"
  ? (httpStatus !== null && httpStatus >= 400) || hasFailedBusinessCode ? "ERROR" : "INFO"
  : outcome === "failed" ? "ERROR" : outcome === "unavailable" ? "WARN" : "INFO";
 const source=typeof details.source==="string"&&SOURCES.has(details.source.toLowerCase())?details.source.toLowerCase():null;
 if(name==="custom_source_operation"){
  const safe=safeCustomSourceFields(outcome,details);
  return {eventId:randomUUID(),traceId,spanId:randomUUID(),parentSpanId:null,sessionId,occurredAt:Date.now(),elapsedMs:Date.now()-started,category:"system",level,eventName:name,outcome,source,durationMs:safeNumber(durationMs),...safe,message:def.message,schemaVersion:1};
 }
 const status=safeNumber(details.status),count=safeNumber(details.count);
 const routeFields=name==="music_api_route"?{
  routeMode:details.routeMode==="direct"||details.routeMode==="proxy"?details.routeMode:undefined,
  apiRoute:typeof details.apiRoute==="string"&&["direct","proxy","direct-with-search-fallback","legacy","server"].includes(details.apiRoute)?details.apiRoute:undefined,
  routeOperation:typeof details.routeOperation==="string"&&["songSearch","suggest","hotSearch","comments","lyrics","qualityInfo","metadata","metadataAux","playlist","playlistSearch","playlistCategories","playlistDetail","playlistTracks","playlistList","hotRank","artist","album","home"].includes(details.routeOperation)?details.routeOperation:undefined,
  protocolSource:typeof details.protocolSource==="string"&&SOURCES.has(details.protocolSource)?details.protocolSource:undefined,
  routeReason:details.routeReason==="search-fallback"?details.routeReason:undefined,
 }:{};

 const request = details.httpFailure;
 let networkFields: Record<string, string> = {};
 if (def.category === "network" && request) {
  try {
   const url = new URL(request.url);
   networkFields = { method: request.method, host: url.host, path: url.pathname };
   if (outcome === "failed" && details.responseBody) {
    networkFields.response_body = boundedResponseBody(details.responseBody, details.responseBodyTruncated === true);
   }
  } catch { /* 地址解析失败仍保留耗时和状态。 */ }
 }
 const failure = def.category === "crash" ? {
  errorType: details.errorType?.match(/^[a-zA-Z][a-zA-Z0-9_]{0,63}$/)?.[0],
  stackFrames: details.stackFrames?.filter(frame=>/^[a-zA-Z0-9_$.<>]{1,96}$/.test(frame)).slice(0,8),
 } : networkFields;
 const cacheFields=name.startsWith("media_cache_")?{cacheKey:typeof details.cacheKey==="string"&&/^[a-f0-9]{64}$/.test(details.cacheKey)?details.cacheKey.slice(0,16):undefined,qualityKey:typeof details.qualityKey==="string"&&/^[a-z0-9:_-]{1,48}$/i.test(details.qualityKey)?details.qualityKey:undefined}:{};
 const errorCode=outcome==="failed"?(status!==null&&status>=400?"HTTP_"+status:extra.businessCode!==undefined&&![0,200].includes(extra.businessCode)?"BUSINESS_"+extra.businessCode:extra.errorMessage?"OPERATION_FAILED":null):null;
 return {eventId:randomUUID(),traceId,spanId:randomUUID(),parentSpanId:null,sessionId,occurredAt:Date.now(),elapsedMs:Date.now()-started,category:def.category as ClientLogCategory,level,eventName:def.category==="network"?"http_request":name,outcome,source,durationMs:safeNumber(durationMs),errorCode,message:def.message,payloadJson:JSON.stringify({...status!==null?{status}:{},...count!==null?{count}:{},...typeof details.switched==="boolean"?{switched:details.switched}:{},...typeof details.legacyLogId==="string"&&/^[0-9a-f-]{36}$/i.test(details.legacyLogId)?{legacyLogId:details.legacyLogId}:{},...extra,...routeFields,...cacheFields,...failure}),schemaVersion:1};
}
/** 捕获身份与操作起始时间，结束时不读取新登录账号。仅接受固定事件、枚举及数值。 */
export function beginDiagnostic(name:EventName,details:Details={}) {
 const category = eventDefs[name].category;
 const enabledEvent = name === "network_system" || name === "network_gateway" || name === "playback_resolve" ||
  name === "playback_error" || name === "download_task" || category === "crash";
 if (!enabledEvent) return (_outcome: Outcome, _extra: Details = {}) => {};
 const target=sink;let scope="";try{scope=target?.scope()||"";}catch{}
 const context=traces.getStore();if(context)scope=context.scope;
 const time=Date.now(),traceId=context?.traceId??randomUUID();let finished=false;
 return (outcome:Outcome,extra:Details={})=>{
  if(finished)return;finished=true;
  if (category !== "network" && outcome !== "failed") return;
  try{
   if(scope&&target===sink)target?.write(scope,createDiagnosticEvent(name,outcome,{...details,...extra},Date.now()-time,traceId));
  }catch{/* 诊断不影响业务 */}
 };
}
export function recordDiagnostic(name:EventName,outcome:Outcome,details:Details={}) {
 beginDiagnostic(name,details)(outcome);
}

export async function withDiagnostic<T>(name:EventName,details:Details,run:()=>Promise<T>|T):Promise<T>{
 return withDiagnosticTrace(async()=>{
  const finish=beginDiagnostic(name,details);
  try {
   const result=await run();
   finish("ok");
   return result;
  } catch(error) {
   finish("failed",diagnosticErrorDetails(error));
   throw error;
  }
 });
}
