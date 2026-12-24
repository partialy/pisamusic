import {afterEach,describe,expect,it,vi} from "vitest";
import {createDiagnosticEvent,setDiagnosticSink} from "./capture";
import {diagnosticFetch} from "./diagnosticFetch";

afterEach(() => {
  setDiagnosticSink(undefined);
  vi.unstubAllGlobals();
});

describe("business HTTP request capture", () => {
  it("captures one HTTP 400 summary without consuming the caller's response or storing credentials", async () => {
    const rows:ReturnType<typeof createDiagnosticEvent>[]=[];
    setDiagnosticSink({scope:()=>"guest",write:(_scope,row)=>rows.push(row)});
    const body = '{"msg":"test body"}';
    vi.stubGlobal("fetch", vi.fn(async()=>new Response(body,{status:400,headers:{"content-type":"application/json"}})));
    const response = await diagnosticFetch("https://example.test/api/favorite?token=secret", {
      headers:{Cookie:"secret"},
    });
    expect(await response.text()).toBe(body);
    expect(rows).toHaveLength(1);
    expect(rows[0]).toMatchObject({category:"network",level:"ERROR",errorCode:"HTTP_400"});
    const payload = JSON.parse(rows[0].payloadJson);
    expect(payload).toMatchObject({method:"GET",host:"example.test",path:"/api/favorite",status:400});
    expect(payload.response_body).toContain("test body");
    expect(JSON.stringify(rows)).not.toMatch(/secret/);
  });

  it("does not record response body for successful responses", async () => {
    const rows:ReturnType<typeof createDiagnosticEvent>[]=[];
    setDiagnosticSink({scope:()=>"guest",write:(_scope,row)=>rows.push(row)});
    vi.stubGlobal("fetch", vi.fn(async()=>new Response('{"ok":true}',{status:200,headers:{"content-type":"application/json"}})));
    const response = await diagnosticFetch("https://example.test/api/ok");
    expect(await response.text()).toBe('{"ok":true}');
    expect(rows).toHaveLength(1);
    expect(JSON.parse(rows[0].payloadJson)).not.toHaveProperty("response_body");
  });

  it("redacts credentials and bounds failure response body to 8 KiB", async () => {
    const rows:ReturnType<typeof createDiagnosticEvent>[]=[];
    setDiagnosticSink({scope:()=>"guest",write:(_scope,row)=>rows.push(row)});
    const body = JSON.stringify({code:50012,msg:"invalid",token:"tk456",password:"pw123",detail:"x".repeat(12000)});
    vi.stubGlobal("fetch", vi.fn(async()=>new Response(body,{status:500,headers:{"content-type":"application/json"}})));
    const response = await diagnosticFetch("https://example.test/api/fail");
    expect(await response.text()).toBe(body);
    expect(rows).toHaveLength(1);
    const payload = JSON.parse(rows[0].payloadJson);
    expect(payload.response_body).toContain("invalid");
    expect(payload.response_body).toContain("50012");
    expect(payload.response_body).not.toMatch(/tk456|pw123/);
    expect(Buffer.byteLength(payload.response_body, "utf8")).toBeLessThanOrEqual(8192);
  });

  it("truncates oversized failure response body", async () => {
    const rows:ReturnType<typeof createDiagnosticEvent>[]=[];
    setDiagnosticSink({scope:()=>"guest",write:(_scope,row)=>rows.push(row)});
    const body = JSON.stringify(Array.from({length:20},(_,i)=>Array.from({length:12},(_,j)=>`e${i}_${j}_`+"a".repeat(300))));
    vi.stubGlobal("fetch", vi.fn(async()=>new Response(body,{status:502,headers:{"content-type":"application/json"}})));
    const response = await diagnosticFetch("https://example.test/api/large");
    expect(await response.text()).toBe(body);
    expect(rows).toHaveLength(1);
    const responseBody = JSON.parse(rows[0].payloadJson).response_body;
    expect(responseBody.startsWith("[TRUNCATED]")).toBe(true);
    expect(Buffer.byteLength(responseBody, "utf8")).toBeLessThanOrEqual(8192);
  });

  it("ignores images, ranged media and internal uploads even when they fail", async () => {
    const rows:ReturnType<typeof createDiagnosticEvent>[]=[];
    setDiagnosticSink({scope:()=>"guest",write:(_scope,row)=>rows.push(row)});
    const mock = vi.fn(async()=>new Response("",{status:404,headers:{"content-type":"image/png"}}));
    vi.stubGlobal("fetch",mock);
    await diagnosticFetch("https://example.test/cover.png");
    await diagnosticFetch("https://example.test/stream",{headers:{Range:"bytes=0-"}});
    await diagnosticFetch("https://example.test/img-proxy");
    await diagnosticFetch("https://example.test/api/client-logs/batches",{method:"POST"});
    expect(mock).toHaveBeenCalledTimes(4);
    expect(rows).toEqual([]);
  });
});
