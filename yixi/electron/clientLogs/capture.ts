import { randomUUID } from "node:crypto";
import { AsyncLocalStorage } from "node:async_hooks";
import type { ClientLogCategory, ClientLogEvent, ClientLogLevel } from "../../src/types/clientLogs";
const eventDefs={
 playback_resolve:{category:"playback",message:"播放取链"},playback_state:{category:"playback",message:"播放状态变化"},
 media_cache_request:{category:"playback",message:"媒体缓存读取"},media_cache_fill:{category:"playback",message:"媒体后台缓存"},media_cache_recover:{category:"playback",message:"音频断流自愈"},download_transfer:{category:"download",message:"下载传输"},download_assets:{category:"download",message:"下载后处理"},
 source_match:{category:"source_match",message:"跨音源匹配"},search_songs:{category:"search",message:"搜索歌曲"},
 search_playlists:{category:"search",message:"搜索歌单"},search_suggest:{category:"search",message:"搜索联想"},
 download_task:{category:"download",message:"下载任务"},network_system:{category:"network",message:"系统请求"},
 network_gateway:{category:"network",message:"网关请求"},renderer_error:{category:"crash",message:"渲染进程异常"},
 main_error:{category:"crash",message:"主进程异常"},main_start:{category:"system",message:"主进程启动"},
} as const;
type EventName=keyof typeof eventDefs;
type Outcome="ok"|"failed"|"paused"|"cancelled"|"queued"|"playing"|"stopped"|"unavailable";
type Details={source?:unknown;status?:unknown;count?:unknown;switched?:unknown;legacyLogId?:unknown};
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
const SOURCES=new Set(["kg","wy","kw","qq","local","cloud","mg","soda","bilibili","apple","5sing","qianqian","jamendo","joox","spotify","kuwo","netease","kugou","fivesing","migu"]);
function safeNumber(v:unknown){return typeof v==="number"&&Number.isFinite(v)&&v>=0?Math.min(2147483647,Math.round(v)):null;}
export function createDiagnosticEvent(name:EventName,outcome:Outcome,details:Details={},durationMs:number|null=null,traceId:string=randomUUID()):ClientLogEvent {
 const def=eventDefs[name];
 const level:ClientLogLevel=outcome==="failed"?"ERROR":outcome==="unavailable"?"WARN":"INFO";
 const source=typeof details.source==="string"&&SOURCES.has(details.source.toLowerCase())?details.source.toLowerCase():null;
 const status=safeNumber(details.status),count=safeNumber(details.count);
 return {eventId:randomUUID(),traceId,spanId:randomUUID(),parentSpanId:null,sessionId,occurredAt:Date.now(),elapsedMs:Date.now()-started,category:def.category as ClientLogCategory,level,eventName:name,outcome,source,durationMs:safeNumber(durationMs),errorCode:status===null?null:"HTTP_"+status,message:def.message,payloadJson:JSON.stringify({...status!==null?{status}:{},...count!==null?{count}:{},...typeof details.switched==="boolean"?{switched:details.switched}:{},...typeof details.legacyLogId==="string"&&/^[0-9a-f-]{36}$/i.test(details.legacyLogId)?{legacyLogId:details.legacyLogId}:{}}),schemaVersion:1};
}
/** 捕获身份与操作起始时间，结束时不读取新登录账号。仅接受固定事件、枚举及数值。 */
export function beginDiagnostic(name:EventName,details:Details={}) {
 const target=sink;let scope="";try{scope=target?.scope()||"";}catch{}
 const context=traces.getStore();if(context)scope=context.scope;
 const time=Date.now(),traceId=context?.traceId??randomUUID();let finished=false;
 return (outcome:Outcome,extra:Details={})=>{if(finished)return;finished=true;try{if(scope&&target===sink)target?.write(scope,createDiagnosticEvent(name,outcome,{...details,...extra},Date.now()-time,traceId));}catch{/* 诊断不影响业务 */}};
}
export function recordDiagnosticEvents(events:ClientLogEvent[]){const target=sink;try{const scope=traces.getStore()?.scope??target?.scope();if(scope)for(const event of events)target?.write(scope,event);}catch{}}
export function recordDiagnostic(name:EventName,outcome:Outcome,details:Details={}){beginDiagnostic(name,details)(outcome);}
export async function withDiagnostic<T>(name:EventName,details:Details,run:()=>Promise<T>|T):Promise<T>{
 const finish=beginDiagnostic(name,details);try{const result=await run();finish("ok");return result;}catch(error){finish("failed");throw error;}
}