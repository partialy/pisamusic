import {describe,it,expect,vi} from "vitest";
import {DeviceBinding} from "./deviceBinding";
import {desktopFacts,encryptRegistration,decryptRegistration,registrationRequest} from "./deviceRegistration";
import type {ConceptVipAccount} from "../account/store";
const sample:ConceptVipAccount={userid:"123",token:"fake-token",nickname:"",mid:"1234",credentialRevision:"r1",autoCheckinEnabled:false,extraCookieFields:{KUGOU_API_GUID:"test-guid",KUGOU_API_MID:"1234"}};
describe("real DFID binding",()=>{
  it("uses local facts without invented serial, MAC or sensor readings",()=>{
    const facts=desktopFacts("test-guid");
    expect(facts.uuid).toBe("test-guid");expect(facts.availableRamSize).toBeGreaterThan(0);
    expect(facts).not.toHaveProperty("imei");expect(facts).not.toHaveProperty("brand");
    const req=registrationRequest(sample,facts,1000,"test12");
    expect(req.url.origin).toBe("https://userservice.kugou.com");
    expect(req.url.pathname).toBe("/risk/v3/r_register_dev");
    expect(decryptRegistration(Buffer.from(req.body,"base64"),"test12")).toEqual(facts);
    expect(decryptRegistration(Buffer.from(encryptRegistration('{"status":1}',"test12"),"base64"),"test12")).toEqual({status:1});
  });
  it("stores a confirmed value exactly once",async()=>{
    let a={...sample};const register=vi.fn(async()=>"real-dfid-123");
    const binding=new DeviceBinding({read:()=>[a],save:(next)=>{a=next;return true;}},register);
    expect(await binding.ensure(a.userid)).toBe("bound");
    expect(await binding.ensure(a.userid)).toBe("already_bound");
    expect(register).toHaveBeenCalledTimes(1);expect(a.dfid).toBe("real-dfid-123");
  });
  it("refuses stale binding and duplicate DFID",async()=>{
    const save=vi.fn(()=>true);let accounts=[sample];
    const b=new DeviceBinding({read:()=>accounts,save},async()=>{accounts=[{...sample,credentialRevision:"r2"}];return "real-dfid-123";});
    expect(await b.ensure("123")).toBe("stale");
    const duplicate=new DeviceBinding({read:()=>[sample,{...sample,userid:"456",dfid:"real-dfid-123"}],save},async()=>"real-dfid-123");
    expect(await duplicate.ensure("123")).toBe("unconfirmed");expect(save).not.toHaveBeenCalled();
  });
  it("does not retry registration continuously",async()=>{
    const register=vi.fn(async()=>{throw Error("timeout");});
    const b=new DeviceBinding({read:()=>[sample],save:()=>true},register,()=>100);
    expect(await b.ensure("123")).toBe("unconfirmed");expect(await b.ensure("123")).toBe("busy");
    expect(register).toHaveBeenCalledTimes(1);
  });
});
