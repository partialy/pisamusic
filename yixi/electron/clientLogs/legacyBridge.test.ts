import {describe,it,expect} from "vitest";
import {legacyNetworkEvent,sourceTraceEvents,LEGACY_SCOPE} from "./legacyBridge";
import {ClientLogRepository} from "./repository";
import {normalizeDiagnosticPolicy} from "./policy";
const id="50fe070d-60da-4233-8fd1-2835a9c26020";
const traceId="60fe070d-60da-4233-8fd1-2835a9c26020";
describe("legacy diagnostic bridge",()=>{
 it("copies only fixed technical fields and uses stable network identifiers",()=>{
  const row={clientLogId:id,requestScope:"gateway",httpStatus:502,occurredAt:Date.now(),uploaded:false,requestUrl:"https://secret.example?token=secret",errorMessage:"secret"};
  const event=legacyNetworkEvent(row)!;expect(event.eventId).toBe(id);expect(event.traceId).toBe(id);expect(event.errorCode).toBe("HTTP_502");expect(JSON.stringify(event)).not.toContain("secret");
 });
 it("generates stable same-trace stages without leaking arbitrary source fields",()=>{
  const record={traceId,occurredAt:Date.now(),originSource:"kg",actualSource:"wy",finalOutcome:"switched_success",isSwitched:true,totalDurationMs:25,timelineJson:JSON.stringify([{source:"kg",stage:"resolve_url",outcome:"error",durationMs:10,detail:"secret-cookie"},{source:"wy",stage:"search",outcome:"success",durationMs:15,candidateId:"private-song-id"},{source:"https://secret",stage:"secret-stage",outcome:"secret",durationMs:0}])};
  const events=sourceTraceEvents(record);expect(events).toHaveLength(4);expect(events.every(e=>e.traceId===traceId)).toBe(true);expect(events.map(e=>e.eventId)).toEqual(sourceTraceEvents(record).map(e=>e.eventId));expect(JSON.stringify(events)).not.toContain("secret");expect(JSON.stringify(events)).not.toContain("private-song-id");
  expect(JSON.parse(events[0].payloadJson)).toMatchObject({stage:"resolve_url",stageOutcome:"error"});
 });
 it("keeps imported history separate and does not reimport after a user clears it",()=>{
  const r=new ClientLogRepository(":memory:");
  try{
   const event=legacyNetworkEvent({clientLogId:id,requestScope:"system",httpStatus:500,occurredAt:Date.now(),uploaded:false})!;
   r.insert(LEGACY_SCOPE,[event]);r.insert(LEGACY_SCOPE,[event]);r.completeMigration("legacy-device-v1");
   expect(r.hasLegacyNetwork(id)).toBe(true);expect(r.stats(LEGACY_SCOPE).total).toBe(1);expect(r.detail("account:a",id)).toBeNull();
   expect(r.eligible("account:a",normalizeDiagnosticPolicy(null),"manual")).toHaveLength(0);
   r.clear(LEGACY_SCOPE);expect(r.hasMigration("legacy-device-v1")).toBe(true);expect(r.stats(LEGACY_SCOPE).total).toBe(0);
  }finally{r.close();}
 });
});
