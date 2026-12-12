import { describe, expect, it } from "vitest";
import { buildCookie, mergeExtras, stableDeviceField } from "./cookie";
const a = { userid:"12345",token:"test-token",dfid:"test-dfid-123",extraCookieFields:{KUGOU_API_MID:"test-mid",vip_token:"test-vip"} };
describe("concept VIP credential contract",()=>{
  it("keeps DFID and all authentication fields",()=>{
    expect(buildCookie(a)).toContain("dfid=test-dfid-123");
    expect(buildCookie(a)).toContain("KUGOU_API_PLATFORM=lite");
    expect(buildCookie(a)).toContain("KUGOU_API_MID=test-mid");
    expect(buildCookie(a)).toContain("vip_token=test-vip");
  });
  it("preserves device fields during partial refresh",()=>{
    expect(stableDeviceField(a.dfid,undefined)).toBe(a.dfid);
    expect(mergeExtras(a.extraCookieFields,{vip_token:"new"})).toEqual({KUGOU_API_MID:"test-mid",vip_token:"new"});
    expect(()=>stableDeviceField(a.dfid,"different-dfid")).toThrow();
    expect(()=>mergeExtras(a.extraCookieFields,{kugou_api_mid:"changed"})).toThrow();
  });
  it("rejects conflicts and header injection",()=>{
    expect(()=>buildCookie({...a,extraCookieFields:{DFID:"different-dfid"}})).toThrow();
    expect(()=>buildCookie({...a,token:"test;userid=3"})).toThrow();
    expect(()=>buildCookie({...a,dfid:"-"})).toThrow();
  });
});
