import { describe, expect, it, vi } from "vitest";
import { CheckinCoordinator, type BenefitState } from "./coordinator";
describe("concept VIP execution", () => {
  it.each(["claimed","not_eligible","invalid","unknown"] as const)("never mutates state %s",async status=>{
    const claimEligible=vi.fn(async()=>{});
    const runner=new CheckinCoordinator({inspect:async()=>status,claimEligible});
    await runner.run("123"); expect(claimEligible).not.toHaveBeenCalled();
  });
  it("checks the final result even if a mutation times out",async()=>{
    const inspect=vi.fn<()=>Promise<BenefitState>>().mockResolvedValueOnce("eligible").mockResolvedValueOnce("claimed");
    const claimEligible=vi.fn(async()=>{throw new Error("timeout")});
    expect(await new CheckinCoordinator({inspect,claimEligible}).run("123")).toBe("success");
    expect(claimEligible).toHaveBeenCalledTimes(1);
  });
  it("does not count an unconfirmed mutation as success",async()=>{
    const claimEligible=vi.fn(async()=>{});
    expect(await new CheckinCoordinator({inspect:async()=>"eligible",claimEligible}).run("123")).toBe("needs_verification");
    expect(claimEligible).toHaveBeenCalledTimes(1);
  });
  it("excludes concurrent runs of the same account",async()=>{
    let finish!: (v: BenefitState)=>void;
    const runner=new CheckinCoordinator({inspect:()=>new Promise(resolve=>{finish=resolve}),claimEligible:async()=>{}});
    const pending=runner.run("123");
    expect(await runner.run("123")).toBe("busy");
    finish("claimed"); expect(await pending).toBe("already_claimed");
  });
});
