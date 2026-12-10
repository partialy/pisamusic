import {describe,expect,it} from "vitest";
import {normalizeDiscoverNativeLayout,createDefaultDiscoverNativeLayout,extraQuotaSourceLabel} from "./discoverNative";
describe("discover layout compatibility",()=>{
  it("keeps dynamic order and visibility in new layout",()=>{
    const layout=normalizeDiscoverNativeLayout({modules:[{id:"firefly_top3",enabled:true,sortOrder:5},{id:"notice_strip",enabled:false,sortOrder:2}]});
    expect(layout.modules.filter(m=>m.enabled).map(m=>m.id)).toEqual(["firefly_top3"]);
    expect(layout.modules.map(m=>m.id)).not.toContain("checkin_quota");
  });
  it("ignores duplicated legacy checkin modules",()=>{
    const layout=normalizeDiscoverNativeLayout({modules:[{id:"checkin_quota",enabled:true},{id:"checkin_quota",enabled:false},{id:"new_songs",enabled:true}]});
    expect(layout.modules.filter(m=>m.enabled).map(m=>m.id)).toEqual(["new_songs"]);
  });
  it("falls back without dynamic checkin and without enabling unconfigured firefly",()=>{
    expect(normalizeDiscoverNativeLayout(null)).toEqual(createDefaultDiscoverNativeLayout());
    expect(createDefaultDiscoverNativeLayout().modules.map(m=>m.id)).not.toContain("checkin_quota");
    expect(createDefaultDiscoverNativeLayout().modules.find(m=>m.id==="firefly_top3")?.enabled).toBe(false);
  });
  it("uses Chinese ledger sources",()=>{expect(extraQuotaSourceLabel("daily_checkin")).toBe("每日签到");expect(extraQuotaSourceLabel("future")).toBe("其他来源");});
});
