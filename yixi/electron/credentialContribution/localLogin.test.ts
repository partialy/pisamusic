import { beforeEach, describe, expect, it, vi } from "vitest";
const fixture=vi.hoisted(()=>({
  owner:"owner-1", attempt:1, calls:0,
  caps:{sources:[{source:"kg",qr:false,sms:false,loginModes:["client_login"],clientMethods:["qr","sms"]}],consentVersion:"v1",consentText:"test"},
  submit:vi.fn(),bind:vi.fn(),cancel:vi.fn(),verify:vi.fn(),identity:undefined as undefined|((event:{kind:string})=>void)
}));
vi.mock("../account/accountIdentity",()=>({currentAuthAttempt:()=>fixture.attempt,onAccountIdentityChanged:(fn:typeof fixture.identity)=>{fixture.identity=fn;}}));
vi.mock("../system/systemClient",()=>({getAccountSession:()=>({loggedIn:true,token:"synthetic-session",user:{id:fixture.owner}}),requestSystemWithStatus:fixture.submit}));
vi.mock("../system/serviceDiscovery",()=>({getServiceDiscoverySnapshot:()=>({apiBaseUrl:"https://example.invalid"})}));
vi.mock("./localKgLogin",()=>({createLocalKgLogin:()=>({
  qr:{start:async()=>({id:"qr-test",qrUrl:"https://h5.kugou.com/apps/loginQRCode/html/index.html?qrcode=test",expiresAt:Date.now()+120000}),poll:async()=>({state:"completed"})},
  sms:{send:async()=>({state:"sent"}),verify:fixture.verify},bind:fixture.bind,cancel:fixture.cancel
})}));
import { LocalContributionEngine } from "./localLogin";
import type { ContributionCapabilities, ContributionStart } from "../../src/types/credentialContribution";
const input:ContributionStart={source:"kg",method:"qr",loginMode:"client_login",consentVersion:"v1",consentAccepted:true};
const make=()=>new LocalContributionEngine(async()=>fixture.caps as ContributionCapabilities);
beforeEach(()=>{
  fixture.owner="owner-1";fixture.attempt=1;fixture.caps.consentVersion="v1";
  fixture.submit.mockReset().mockResolvedValue({httpStatus:200,body:{success:true,data:{submissionId:"sub-1",decision:"approved"}}});
  fixture.bind.mockReset().mockResolvedValue({userid:"123",cookie:"synthetic-cookie"});
  fixture.verify.mockReset();fixture.cancel.mockReset();
});
describe("local Firefly authorization",()=>{
  it("submits only after authorization and returns no cookie",async()=>{
    const engine=make(),s=await engine.start(input);
    expect(s.state).toBe("WAIT_SCAN");expect(fixture.submit).not.toHaveBeenCalled();
    const r=await engine.status(s.sessionId);
    expect(r.state).toBe("COMPLETED");
    expect(JSON.stringify(r)).not.toContain("synthetic-cookie");
    expect(fixture.submit.mock.calls[0][1].body).toMatchObject({loginMode:"client_login",submissionSource:"yixi",idempotencyKey:s.sessionId,consentAccepted:true});
    expect(fixture.cancel).toHaveBeenCalled();
  });
  it("requires current consent and stops on account switch",async()=>{
    const e=make();
    await expect(e.start({...input,consentVersion:"stale"})).rejects.toThrow();
    const s=await e.start(input);
    fixture.owner="owner-2";fixture.attempt++;
    await expect(e.status(s.sessionId)).rejects.toThrow();
    expect(fixture.submit).not.toHaveBeenCalled();
  });
  it("retries only on explicit request with the same idempotency key",async()=>{
    const e=make(),s=await e.start(input);
    fixture.submit.mockRejectedValueOnce(Error("uncertain"));
    expect((await e.status(s.sessionId)).state).toBe("SUBMIT_UNCERTAIN");
    expect((await e.status(s.sessionId)).state).toBe("SUBMIT_UNCERTAIN");
    expect(fixture.submit).toHaveBeenCalledTimes(1);
    expect((await e.status(s.sessionId,true)).state).toBe("COMPLETED");
    expect(fixture.submit.mock.calls[1][1].body.idempotencyKey).toBe(fixture.submit.mock.calls[0][1].body.idempotencyKey);
    expect(fixture.bind).toHaveBeenCalledTimes(1);
  });
  it("requires selecting a returned SMS account and binds after verification",async()=>{
    const e=make(),s=await e.start({...input,method:"sms"});
    expect((await e.sendSms(s.sessionId,"13800000000")).state).toBe("SMS_SENT");
    fixture.verify.mockResolvedValueOnce({state:"select_account",candidates:[{userid:"123",nickname:"test"}]}).mockResolvedValueOnce({state:"completed",userid:"123"});
    expect((await e.verifySms(s.sessionId,"1234")).state).toBe("SELECT_ACCOUNT");
    await expect(e.verifySms(s.sessionId,"","456")).rejects.toThrow();
    expect(fixture.submit).not.toHaveBeenCalled();
    expect((await e.verifySms(s.sessionId,"","123")).state).toBe("COMPLETED");
    expect(fixture.verify).toHaveBeenLastCalledWith("1234","123");
  });
});
