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
    expect(JSON.parse(rows[0].payloadJson)).toEqual({method:"GET",host:"example.test",path:"/api/favorite",status:400});
    expect(JSON.stringify(rows)).not.toMatch(/secret|test body/);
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
