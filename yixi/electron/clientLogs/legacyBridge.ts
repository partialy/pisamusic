import { createHash } from "node:crypto";
import { createDiagnosticEvent } from "./capture";
import type {ClientLogEvent} from "../../src/types/clientLogs";
import type {PlaybackSourceTraceRecord} from "../database/playbackSourceTraceRepository";
export const LEGACY_SCOPE="legacy-device";
export type LegacyNetworkSummary={clientLogId:string;requestScope:string;httpStatus:number|null;occurredAt:number;uploaded:boolean};
const validId=(id:string)=>/^[a-f0-9-]{36}$/i.test(id);
const time=(value:number)=>Number.isSafeInteger(value)&&value>0?value:0;
export function legacyNetworkEvent(row:LegacyNetworkSummary):ClientLogEvent|null{
 if(!validId(row.clientLogId)||!time(row.occurredAt))return null;
 return {...createDiagnosticEvent(row.requestScope==="gateway"?"network_gateway":"network_system","failed",{status:row.httpStatus,legacyLogId:row.clientLogId},null,row.clientLogId),eventId:row.clientLogId,occurredAt:row.occurredAt,sessionId:null,spanId:null,elapsedMs:0};
}
const stages=new Set(["physical_cache","match_cache","search","match","resolve_url","metadata","capability","origin","fallback","search_metadata","metadata_resolve","quality_select","total_budget"]);
const outcomes=new Set(["ok","success","error","failed","invalid_url","timeout","skipped","hit","miss","no_match","unavailable","cancelled","rejected","matched","empty","disabled","cache_hit"]);
function stableId(traceId:string,index:number){return createHash("sha256").update(traceId+":"+index).digest("hex").slice(0,32);}
export function sourceTraceEvents(record:Pick<PlaybackSourceTraceRecord,"traceId"|"occurredAt"|"originSource"|"actualSource"|"finalOutcome"|"isSwitched"|"totalDurationMs"|"timelineJson">):ClientLogEvent[]{
 if(!validId(record.traceId)||!time(record.occurredAt))return [];
 const result=record.finalOutcome==="cancelled"?"cancelled":record.finalOutcome==="no_available_source"?"unavailable":["origin_success","switched_success","physical_cache_hit","skipped_listen_together"].includes(record.finalOutcome)?"ok":"failed";
 const summary={...createDiagnosticEvent("source_match",result,{source:record.actualSource||record.originSource,switched:record.isSwitched},record.totalDurationMs,record.traceId),eventId:record.traceId,occurredAt:record.occurredAt+Math.max(0,Number(record.totalDurationMs)||0),elapsedMs:0,sessionId:null,spanId:record.traceId};
 let raw:unknown;try{raw=JSON.parse(record.timelineJson);}catch{}
 if(!Array.isArray(raw))return [summary];
 let elapsed=0;
 const events=raw.slice(0,100).flatMap((item,index):ClientLogEvent[]=>{
  if(!item||typeof item!=="object")return [];
  const stage=stages.has(item.stage)?item.stage:"other",outcome=outcomes.has(item.outcome)?item.outcome:"other";
  const duration=typeof item.durationMs==="number"&&Number.isFinite(item.durationMs)?Math.max(0,Math.min(2147483647,item.durationMs)):0;
  elapsed=Math.min(Math.max(0,record.totalDurationMs||0),elapsed+duration);
  const event=createDiagnosticEvent("source_match",["error","failed","invalid_url","timeout"].includes(outcome)?"failed":outcome==="cancelled"?"cancelled":"ok",{source:item.source},duration,record.traceId);
  return [{...event,eventId:stableId(record.traceId,index),occurredAt:record.occurredAt+elapsed,sessionId:null,spanId:stableId(record.traceId,index),parentSpanId:record.traceId,elapsedMs:elapsed,payloadJson:JSON.stringify({stage,stageOutcome:outcome,sequence:index})}];
 });
 return [...events,summary];
}
