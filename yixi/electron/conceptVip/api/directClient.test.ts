import { directPostRequest } from "./directClient";
import { KG_PROFILE, KL_PROFILE } from "../../music/native/protocol";
import { describe, expect, it, vi } from "vitest";
import { ConceptVipDirectClient, deviceFromGuid, directRequest } from "./directClient";
import { readQrKey, readQrPoll, readVip, parseVipTime } from "./response";

const now = Date.parse("2026-12-12T00:00:00Z");
const device = deviceFromGuid("test-installation-id");
describe("direct upstream account protocol",()=>{
  it("uses only the official host and concept login profile",()=>{
    const req=directRequest("qrKey",device,now);
    expect(req.url.origin).toBe("https://login-user.kugou.com");
    expect(req.url.pathname).toBe("/v2/qrcode");
    expect(req.url.searchParams.get("appid")).toBe("1001");
    expect(req.url.searchParams.get("qrcode_txt")).toContain("appid=3116");
    expect(req.url.searchParams.get("signature")).toMatch(/^[a-f0-9]{32}$/);
    expect(req.url.searchParams.get("token")).toBeNull();
    expect(directRequest("qrPoll",device,now,"test-key").url.searchParams.get("appid")).toBe("3116");
  });
  it("does not allow redirects or expose request credentials in failures",async()=>{
    const f=vi.fn<typeof fetch>().mockRejectedValue(new Error("test-token"));
    const client=new ConceptVipDirectClient(f,()=>now);
    await expect(client.get("unionVip",{...device,dfid:"test-dfid"},{credential:{userid:"123",token:"test-token"}})).rejects.toThrow("概念版接口请求失败");
    expect(f.mock.calls[0][1]?.redirect).toBe("error");
  });
  it("checks both outer business result and QR authorization",()=>{
    expect(readQrKey({status:1,data:{qrcode:"test-key"}})).toBe("test-key");
    expect(readQrPoll({status:0,data:{status:4,token:"test-token",userid:123}})).toEqual({state:"unknown"});
    expect(readQrPoll({status:1,data:{status:2}})).toEqual({state:"confirming"});
    expect(readQrPoll({status:1,data:{status:4,userid:123,token:"test-token"}})).toMatchObject({state:"authorized",userid:"123"});
    expect(readQrPoll({status:1,data:{status:4,userid:123}})).toEqual({state:"unknown"});
  });
  it("parses membership using Shanghai timezone, never considers unknown response no VIP",()=>{
    expect(parseVipTime("2026-12-13 08:00:00")).toBe(Date.parse("2026-12-13T00:00:00Z"));
    expect(parseVipTime("2026-02-30")).toBeNull();
    expect(readVip({status:1,data:{busi_vip:[{product_type:"svip",is_vip:1,vip_end_time:"2026-12-13 08:00:00"}]}},now)).toMatchObject({state:"known",entries:[{productType:"svip",active:true}]});
    expect(readVip({status:1,data:{busi_vip:[]}},now)).toMatchObject({state:"known",entries:[]});
    expect(readVip({status:1,data:{}},now)).toMatchObject({state:"unknown"});
    expect(readVip({status:1,data:{busi_vip:[{product_type:"svip",is_vip:1}]}},now)).toMatchObject({state:"unknown"});
  });
});

describe("KG and KL login profiles",()=> {
  it("keeps app identity and signatures separate",()=>{
    const device=deviceFromGuid("fixture-device");
    const kg=directRequest("qrKey",device,1700000000000,undefined,undefined,KG_PROFILE);
    const kl=directRequest("qrKey",device,1700000000000,undefined,undefined,KL_PROFILE);
    expect(kg.url.searchParams.get("qrcode_txt")).toContain("appid=1005");
    expect(kl.url.searchParams.get("qrcode_txt")).toContain("appid=3116");
    const a=directPostRequest("smsSend",device,1700000000000,"{}",undefined,{},KG_PROFILE);
    const b=directPostRequest("smsSend",device,1700000000000,"{}",undefined,{},KL_PROFILE);
    expect(a.url.searchParams.get("appid")).toBe("1005");
    expect(b.url.searchParams.get("appid")).toBe("3116");
    expect(a.url.searchParams.get("signature")).not.toBe(b.url.searchParams.get("signature"));
    expect(a.headers["kg-thash"]).toBeUndefined();
    expect(b.headers["kg-thash"]).toBeDefined();
  });
});
