import { describe, it, expect } from "vitest";
import { createDiagnosticEvent, setDiagnosticSink, withDiagnosticTrace } from "./capture";
import { diagnosticFetch } from "./diagnosticFetch";
const input={url:"https://example.test/qq/search?keyword=hello&token=privateToken",method:"POST",headers:{Accept:"application/json",Authorization:"Bearer privateHeader",Cookie:"privateCookie"},body:{page:1,nested:{code:123456}},responseHeaders:{"content-type":"application/json","set-cookie":"privateCookie"},response:{code:422,msg:"账号种子未配置",data:{token:"privateToken"}}};
describe("HTTP failure details",()=>{
 it("retains failed request details and redacts credentials and nested verification codes",()=>{
  const e=createDiagnosticEvent("network_gateway","failed",{status:422,httpFailure:input});
  const p=JSON.parse(e.payloadJson);
  expect(p.requestParams.query.keyword).toBe("hello");
  expect(p.requestParams.query.token).toBe("[REDACTED]");
  expect(p.requestHeaders.accept).toBe("application/json");
  expect(p.requestHeaders.authorization).toBe("[REDACTED]");
  expect(p.requestParams.body.nested.code).toBe("[REDACTED]");
  expect(p.response).toMatchObject({code:422,msg:"账号种子未配置"});
  expect(e.payloadJson).not.toMatch(/privateToken|privateHeader|privateCookie|123456/);
 });
 it("does not persist detail on successful requests",()=>{
  expect(JSON.parse(createDiagnosticEvent("network_gateway","ok",{status:200,httpFailure:input}).payloadJson)).toEqual({status:200});
 });
 it("retains HTTP failure response without consuming the caller's stream",async()=>{
  const events:ReturnType<typeof createDiagnosticEvent>[]=[];
  setDiagnosticSink({scope:()=>"test",write:(_,e)=>events.push(e)});
  try{
   const response=await withDiagnosticTrace(()=>diagnosticFetch("https://example.test/search?q=hello",{},async()=>new Response(JSON.stringify({code:502,msg:"upstream failed"}),{status:502,headers:{"content-type":"application/json"}})));
   expect(await response.json()).toEqual({code:502,msg:"upstream failed"});
   expect(JSON.parse(events[0].payloadJson).response.code).toBe(502);
  }finally{setDiagnosticSink(undefined);}
 });
});
