import {describe,it,expect,vi} from "vitest";
import {ContributionFlow,MissingSubmission} from "./flow";
import type {ConceptVipAccount} from "../account/store";
const cap={sources:[{source:"kg-lite",clientLogin:true}],consentVersion:"v1",consentText:"test consent"};
function setup(){
  let owner={id:"pisa",generation:1,origin:"https://example.test"};
  let account:ConceptVipAccount={userid:"123",token:"fake-token",dfid:"test-dfid-123",nickname:"",credentialRevision:"r1",autoCheckinEnabled:false};
  let capability=cap;
  const req=vi.fn(async(_owner:unknown,path:string,_method:string,_body?:unknown)=>path==="/login/capabilities"?capability:{decision:"approved",credentialId:"test-id",enabled:true,revision:1,token:"must-not-leak"});
  const flow=new ContributionFlow(()=>owner,()=>account,req,()=>100);
  return {flow,req,changeOwner:()=>{owner={...owner,id:"other"};},changeAccount:()=>{account={...account,credentialRevision:"r2"};},close:()=>{capability={...cap,sources:[]};}};
}
describe("explicit local contribution",()=>{
  it("does not submit before consent and returns only safe fields",async()=>{
    const s=setup(), view=await s.flow.prepare("123");
    expect(s.req).toHaveBeenCalledTimes(1);
    expect(JSON.stringify(view)).not.toContain("fake-token");
    await expect(s.flow.submit(view.id,false)).rejects.toThrow();
    const result=await s.flow.submit(view.id,true);
    expect(result.decision).toBe("approved");expect(result).not.toHaveProperty("token");
    expect(s.req.mock.calls[2][3]).toMatchObject({idempotencyKey:view.id,autoSync:false,consentAccepted:true});
  });
  it("rejects owner or credential changes",async()=>{
    for(const change of ["changeOwner","changeAccount"] as const){const s=setup(),v=await s.flow.prepare("123");s[change]();await expect(s.flow.submit(v.id,true)).rejects.toThrow();expect(s.req).toHaveBeenCalledTimes(1);}
  });
  it("rechecks server mode before posting",async()=>{
    const s=setup(),v=await s.flow.prepare("123");s.close();await expect(s.flow.submit(v.id,true)).rejects.toThrow();expect(s.req).toHaveBeenCalledTimes(2);
  });
});

describe("submission journal recovery",()=>{
  it("uses the original request after a lost response and does not duplicate a confirmed application",async()=>{
    const o={id:"pisa",generation:1,origin:"https://example.test"};
    const a:ConceptVipAccount={userid:"123",token:"fixture-token",dfid:"fixture-dfid",nickname:"",credentialRevision:"r1",autoCheckinEnabled:false};
    let confirmed=false, posted=0;
    const request=vi.fn(async(_owner:unknown,path:string,_method:string,_body?:unknown)=>{
      if(path==="/login/capabilities")return cap;
      if(path.startsWith("/submissions/")){
        if(!confirmed)throw new MissingSubmission();
        return {decision:"pending",submissionId:"fixture-submission",enabled:false};
      }
      posted++;throw Error("lost response");
    });
    const f=new ContributionFlow(()=>o,()=>a,request,()=>100);
    const first=await f.prepare("123");
    await expect(f.submit(first.id,true)).rejects.toThrow("lost response");
    expect(await f.status("123")).toMatchObject({decision:"unknown"});
    const retry=await f.prepare("123");expect(retry.id).toBe(first.id);
    confirmed=true;
    expect(await f.status("123")).toMatchObject({decision:"pending"});
    await expect(f.prepare("123")).rejects.toThrow("已有投稿");
    expect(posted).toBe(1);
  });
});
