import {describe,expect,it,vi} from "vitest";
import {mkdtempSync,rmSync,writeFileSync,readdirSync} from "node:fs";
import {tmpdir} from "node:os";
import {join} from "node:path";
import {CheckinCoordinator,type BenefitProvider,type BenefitState,type ClaimContext,type ClaimJournal,type ClaimAttempt} from "./coordinator";
import {FileClaimJournal} from "./journal";

const time=Date.parse("2026-12-12T10:00:00+08:00");
function fixture(journal?:ClaimJournal){
  let now=time,revision="r1",state:BenefitState="eligible";
  const records=new Map<string,ClaimAttempt>();
  const memory:ClaimJournal={
    read:(u,d)=>records.get(u+":"+d),
    reserve(a){const key=a.userid+":"+a.day;if(records.has(key))return false;records.set(key,a);return true;},
    confirm(u,d){const a=records.get(u+":"+d);if(!a)throw Error("missing");records.set(u+":"+d,{...a,state:"confirmed"});}
  };
  const inspect=vi.fn(async(c:ClaimContext)=>({...c,state,checkedAt:now,eligibilityRef:"fixture-grant"}));
  const claim=vi.fn(async()=>{state="claimed";});
  const provider:BenefitProvider={revision:()=>revision,inspect,claimEligible:claim};
  const store=journal??memory;
  return {inspect,claim,provider,store,runner:()=>new CheckinCoordinator(provider,store,()=>now),setState:(s:BenefitState)=>{state=s;},
    setTime:(n:number)=>{now=n;},renew:()=>{revision="r2";}};
}
describe("verified daily benefit coordination",()=>{
  it.each(["claimed","not_eligible","invalid","unknown"] as const)("never claims state %s",async state=>{
    const f=fixture();f.setState(state);await f.runner().run("123");expect(f.claim).not.toHaveBeenCalled();
  });
  it("requires explicit eligibility evidence and freshness",async()=>{
    const f=fixture();f.inspect.mockImplementationOnce(async c=>({...c,state:"eligible",checkedAt:time,eligibilityRef:""}));
    expect(await f.runner().run("123")).toBe("needs_verification");
    f.inspect.mockImplementationOnce(async c=>({...c,state:"eligible",checkedAt:time-31000,eligibilityRef:"fixture"}));
    expect(await f.runner().run("123")).toBe("needs_verification");
    expect(f.claim).not.toHaveBeenCalled();
  });
  it("checks receipt after an ambiguous mutation",async()=>{
    const f=fixture();f.claim.mockImplementationOnce(async()=>{f.setState("claimed");throw Error("timeout");});
    expect(await f.runner().run("123")).toBe("success");
    expect(f.store.read("123","2026-12-12")?.state).toBe("confirmed");
    expect(f.claim).toHaveBeenCalledTimes(1);
  });
  it("never repeats an unconfirmed mutation across runner recreation or login renewal",async()=>{
    const f=fixture();f.claim.mockResolvedValueOnce();
    expect(await f.runner().run("123")).toBe("needs_verification");
    f.renew();expect(await f.runner().run("123")).toBe("needs_verification");
    expect(f.claim).toHaveBeenCalledTimes(1);
    f.setState("claimed");expect(await f.runner().run("123")).toBe("success");
  });
  it("stores observed claims and prevents replay if upstream later contradicts them",async()=>{
    const f=fixture();f.setState("claimed");expect(await f.runner().run("123")).toBe("already_claimed");
    f.setState("eligible");expect(await f.runner().run("123")).toBe("needs_verification");expect(f.claim).not.toHaveBeenCalled();
  });
  it("rejects wrong account, revision and day evidence",async()=>{
    const f=fixture();
    for(const patch of [{userid:"456"},{revision:"old"},{day:"2026-12-11"}]){
      f.inspect.mockImplementationOnce(async c=>({...c,...patch,state:"eligible",checkedAt:time,eligibilityRef:"fixture"}));
      expect(await f.runner().run("123")).toBe("needs_verification");
    }
    expect(f.claim).not.toHaveBeenCalled();
  });
  it("rejects account changes or midnight rollover during qualification",async()=>{
    const f=fixture();
    f.inspect.mockImplementationOnce(async c=>{f.renew();return {...c,state:"eligible",checkedAt:time,eligibilityRef:"fixture"};});
    expect(await f.runner().run("123")).toBe("needs_verification");
    f.inspect.mockImplementationOnce(async c=>{f.setTime(time+86400000);return {...c,state:"eligible",checkedAt:time,eligibilityRef:"fixture"};});
    expect(await f.runner().run("123")).toBe("needs_verification");expect(f.claim).not.toHaveBeenCalled();
  });
  it("serializes a same-account run",async()=>{
    const f=fixture();let finish!:()=>void;
    f.inspect.mockImplementationOnce(c=>new Promise(resolve=>{finish=()=>resolve({...c,state:"claimed",checkedAt:time,eligibilityRef:"fixture"});}));
    const runner=f.runner(),pending=runner.run("123");expect(await runner.run("123")).toBe("busy");
    finish();expect(await pending).toBe("already_claimed");
  });
  it("fails closed on journal errors",async()=>{
    const f=fixture({read:()=>undefined,reserve:()=>{throw Error("disk full");},confirm:()=>{}});
    expect(await f.runner().run("123")).toBe("needs_verification");expect(f.claim).not.toHaveBeenCalled();
  });
  it("persists reservation and fails closed on a damaged journal",()=>{
    const dir=mkdtempSync(join(tmpdir(),"claim-journal-"));
    try{
      const a:ClaimAttempt={userid:"123",day:"2026-12-12",reservedAt:time,state:"pending"};
      expect(new FileClaimJournal(dir).reserve(a)).toBe(true);
      const next=new FileClaimJournal(dir);expect(next.reserve(a)).toBe(false);expect(next.read(a.userid,a.day)).toEqual(a);
      next.confirm(a.userid,a.day);expect(new FileClaimJournal(dir).read(a.userid,a.day)?.state).toBe("confirmed");
      writeFileSync(join(dir,readdirSync(dir)[0]),"");expect(()=>next.read(a.userid,a.day)).toThrow();expect(next.reserve(a)).toBe(false);
    }finally{rmSync(dir,{recursive:true,force:true});}
  });
});
