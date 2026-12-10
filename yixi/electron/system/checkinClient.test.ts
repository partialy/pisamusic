import { beforeEach, describe, expect, it, vi } from "vitest";
const mocks=vi.hoisted(()=>({session:{loggedIn:true,token:"jwt-a",user:{id:"a"}},attempt:1,request:vi.fn(),device:vi.fn(),refresh:vi.fn()}));
vi.mock("../account/accountIdentity",()=>({currentAuthAttempt:()=>mocks.attempt}));
vi.mock("./systemClient",()=>({
  getAccountSession:()=>mocks.session, getDesktopDeviceMessageToken:()=>"device-a",
  refreshDesktopDeviceMessageToken:mocks.device,refreshAccountSession:mocks.refresh,
  requestSystem:mocks.request, unwrapResponse:(r:{success:boolean;data:unknown})=>{if(!r.success)throw new Error("failed");return r.data;},
}));
import {getExtraQuotaHistory,getCheckinStatus,submitCheckin} from "./checkinClient";
const success=(data:unknown)=>({code:0,success:true,data});
beforeEach(()=>{mocks.session={loggedIn:true,token:"jwt-a",user:{id:"a"}};mocks.attempt=1;mocks.request.mockReset();mocks.device.mockReset();mocks.refresh.mockReset();});
describe("checkin and extra quota history",()=>{
  it("paginates private ledger using both credentials",async()=>{
    mocks.request.mockResolvedValueOnce(success({list:[{delta:2}],hasMore:true})).mockResolvedValueOnce(success({list:[{delta:-1}],hasMore:false}));
    expect((await getExtraQuotaHistory(0,20)).hasMore).toBe(true);
    expect((await getExtraQuotaHistory(20,20)).hasMore).toBe(false);
    expect(mocks.request.mock.calls.map(c=>c[0])).toEqual(["/api/song-downloads/extra-logs?offset=0&limit=20","/api/song-downloads/extra-logs?offset=20&limit=20"]);
    expect(mocks.request.mock.calls[1][1]).toMatchObject({token:"jwt-a",headers:{"x-pm-device-token":"device-a"}});
  });
  it("allows public status but refuses private ledger for guest",async()=>{
    mocks.session={loggedIn:false,token:"",user:{id:""}};
    mocks.request.mockResolvedValue(success({isLoggedIn:false}));
    expect((await getCheckinStatus()).isLoggedIn).toBe(false);
    await expect(getExtraQuotaHistory()).rejects.toThrow("请先登录");
    expect(mocks.request).toHaveBeenCalledTimes(1);
    expect(mocks.request.mock.calls[0][1].token).toBeNull();
  });
  it("refreshes credentials on 401",async()=>{
    mocks.request.mockResolvedValueOnce({code:401,success:false}).mockResolvedValueOnce(success({list:[]}));
    mocks.device.mockResolvedValue("device-b");
    mocks.refresh.mockImplementation(async()=>{mocks.session.token="jwt-new";});
    await getExtraQuotaHistory();
    expect(mocks.request.mock.calls[1][1]).toMatchObject({token:"jwt-new",headers:{"x-pm-device-token":"device-b"}});
  });
  it("does not retry checkin as another account",async()=>{
    mocks.request.mockResolvedValue({code:401,success:false});
    mocks.device.mockImplementation(async()=>{mocks.session={loggedIn:true,token:"jwt-b",user:{id:"b"}};mocks.attempt++;return "device-b";});
    await expect(submitCheckin()).rejects.toThrow("账号状态已变更");
    expect(mocks.request).toHaveBeenCalledTimes(1);
  });
});
