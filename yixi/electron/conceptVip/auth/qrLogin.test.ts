import { describe, expect, it, vi } from "vitest";
import { ConceptVipQrLogin } from "./qrLogin";
import { ConceptVipDirectClient } from "../api/directClient";
import type { ConceptVipAccount } from "../account/store";

const json=(data:unknown)=>new Response(JSON.stringify({status:1,data}),{headers:{"content-type":"application/json"}});
function setup(initial:ConceptVipAccount[]=[]){
  let now=0, accounts=initial;
  const fetcher=vi.fn<typeof fetch>()
    .mockImplementationOnce(async()=>json({qrcode:"test-key"}))
    .mockImplementationOnce(async()=>json({status:4,userid:"123",token:"test-token",dfid:"test-dfid-123"}));
  const save=vi.fn((account:ConceptVipAccount)=>{accounts=[...accounts.filter(a=>a.userid!==account.userid),account];return true;});
  const login=new ConceptVipQrLogin({read:()=>accounts,save},new ConceptVipDirectClient(fetcher,()=>now),()=>now);
  return {login,save,fetcher,advance:(ms:number)=>{now+=ms;}};
}
describe("local QR authorization",()=>{
  it("polls no faster than five seconds and never returns a token",async()=>{
    const s=setup(), q=await s.login.start();
    expect(q.qrUrl).toContain("qrcode=test-key");
    await s.login.poll(q.id);
    expect(s.fetcher).toHaveBeenCalledTimes(1);
    s.advance(5000);
    const result=await s.login.poll(q.id);
    expect(result).toMatchObject({state:"completed",userid:"123",hasDeviceBinding:true});
    expect(JSON.stringify(result)).not.toContain("test-token");
    expect(s.save).toHaveBeenCalledTimes(1);
  });
  it("expires without asking for a token",async()=>{
    const s=setup(), q=await s.login.start();s.advance(120000);
    expect((await s.login.poll(q.id)).state).toBe("expired");
    expect(s.save).not.toHaveBeenCalled();
  });
  it("does not overwrite another existing login with an untargeted QR",async()=>{
    const s=setup([{userid:"123",token:"existing",nickname:"",autoCheckinEnabled:false,credentialRevision:"rev"}]);
    const q=await s.login.start();s.advance(5000);
    await expect(s.login.poll(q.id)).rejects.toThrow("账号已存在");
    expect(s.save).not.toHaveBeenCalled();
  });
  it("cancellation prevents any later polling",async()=>{
    const s=setup(), q=await s.login.start();s.login.cancel(q.id);s.advance(5000);
    await expect(s.login.poll(q.id)).rejects.toThrow("登录会话已结束");
    expect(s.save).not.toHaveBeenCalled();
  });
});
