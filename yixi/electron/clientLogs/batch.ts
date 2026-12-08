import type { ClientLogEvent } from "../../src/types/clientLogs";
export function chooseLogBatch<T extends {events:ClientLogEvent[]}>(base:T,events:ClientLogEvent[],maxEvents:number,maxBytes:number):T {
 const result={...base,events:[] as ClientLogEvent[]};
 for(const event of events){if(result.events.length>=maxEvents)break;result.events.push(event);if(Buffer.byteLength(JSON.stringify(result),"utf8")>maxBytes)result.events.pop();}
 return result;
}
export function acknowledgedIds(sent:ClientLogEvent[],response:{acceptedIds?:unknown;duplicateIds?:unknown;rejectedIds?:unknown}){
 const allowed=new Set(sent.map(e=>e.eventId));const filter=(value:unknown)=>Array.isArray(value)?[...new Set(value.filter((id):id is string=>typeof id==="string"&&allowed.has(id)))]:[];
 const accepted=filter(response.acceptedIds),duplicate=filter(response.duplicateIds).filter(id=>!accepted.includes(id));
 const rejected=filter(response.rejectedIds).filter(id=>!accepted.includes(id)&&!duplicate.includes(id));
 return {accepted,duplicate,rejected};
}