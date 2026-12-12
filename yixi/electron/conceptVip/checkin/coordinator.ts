export type BenefitState = "eligible" | "claimed" | "not_eligible" | "unknown" | "invalid";
export type CheckinResult = "success" | "already_claimed" | "not_eligible" | "needs_verification" | "busy" | "login_required";
export interface BenefitProvider {
  inspect(userid: string, signal?: AbortSignal): Promise<BenefitState>;
  claimEligible(userid: string, signal?: AbortSignal): Promise<void>;
}
/** A single main-process instance is shared by all trigger paths. */
export class CheckinCoordinator {
  private active = new Set<string>();
  private readonly provider: BenefitProvider;
  constructor(provider: BenefitProvider) { this.provider=provider; }
  async run(userid: string, signal?: AbortSignal): Promise<CheckinResult> {
    if (this.active.has(userid)) return "busy";
    this.active.add(userid);
    try {
      signal?.throwIfAborted();
      const status = await this.provider.inspect(userid, signal);
      signal?.throwIfAborted();
      switch (status) {
        case "claimed": return "already_claimed";
        case "not_eligible": return "not_eligible";
        case "invalid": return "login_required";
        case "unknown": return "needs_verification";
        case "eligible": break;
        default: return "needs_verification";
      }
      try { await this.provider.claimEligible(userid, signal); }
      catch { signal?.throwIfAborted(); }
      // A mutation may have committed even if its response was lost. Verify, never blindly retry.
      signal?.throwIfAborted();
      const confirmed = await this.provider.inspect(userid, signal);
      signal?.throwIfAborted();
      return confirmed === "claimed" ? "success" : "needs_verification";
    } catch {
      signal?.throwIfAborted();
      return "needs_verification";
    } finally { this.active.delete(userid); }
  }
}
