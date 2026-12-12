import { businessDay } from "../schedule/policy";

export type BenefitState = "eligible" | "claimed" | "not_eligible" | "unknown" | "invalid";
export type CheckinResult = "success" | "already_claimed" | "not_eligible" | "needs_verification" | "busy" | "login_required";
export type ClaimContext = { userid:string; revision:string; day:string };
export type BenefitSnapshot = ClaimContext & {state:BenefitState; checkedAt:number};
export type EligibleSnapshot = BenefitSnapshot & {state:"eligible"; eligibilityRef:string};
export type ClaimAttempt = {userid:string;day:string;reservedAt:number;state:"pending"|"confirmed"};
export interface BenefitProvider {
  // Context must be read from the device-local authenticated account, not renderer input.
  revision(userid:string):string|undefined;
  inspect(context:ClaimContext, signal?:AbortSignal):Promise<BenefitSnapshot|EligibleSnapshot>;
  // Only invoke an authorized claim endpoint for an explicitly confirmed entitlement.
  claimEligible(context:ClaimContext, eligibility:EligibleSnapshot, signal?:AbortSignal):Promise<void>;
}
export interface ClaimJournal {
  read(userid:string,day:string):ClaimAttempt|undefined;
  // Durable atomic insert, unique by (userid, Beijing day). Never release on uncertainty.
  reserve(attempt:ClaimAttempt):boolean;
  confirm(userid:string,day:string):void;
}
const same=(a:ClaimContext,b:ClaimContext)=>a.userid===b.userid&&a.revision===b.revision&&a.day===b.day;
const validUid=(uid:string)=>/^[1-9]\d{0,29}$/.test(uid);
function eligible(s:BenefitSnapshot|EligibleSnapshot):s is EligibleSnapshot{
  return s.state==="eligible"&&"eligibilityRef" in s&&typeof s.eligibilityRef==="string"&&s.eligibilityRef.trim().length>0&&s.eligibilityRef.length<=1024;
}
/** Shared across trigger paths. The journal must be persisted before any mutation. */
export class CheckinCoordinator {
  private active=new Set<string>();
  private readonly provider:BenefitProvider;
  private readonly journal:ClaimJournal;
  private readonly clock:()=>number;
  constructor(provider:BenefitProvider,journal:ClaimJournal,clock=Date.now){this.provider=provider;this.journal=journal;this.clock=clock;}
  private current(c:ClaimContext){
    return businessDay(this.clock())===c.day&&this.provider.revision(c.userid)===c.revision;
  }
  private async inspect(c:ClaimContext,signal?:AbortSignal){
    signal?.throwIfAborted();
    if(!this.current(c))return;
    const snapshot=await this.provider.inspect(c,signal),now=this.clock();
    signal?.throwIfAborted();
    if(!this.current(c)||!same(c,snapshot)||!Number.isSafeInteger(snapshot.checkedAt)||
       snapshot.checkedAt>now||now-snapshot.checkedAt>30_000||businessDay(snapshot.checkedAt)!==c.day)return;
    return snapshot;
  }
  async run(userid:string,signal?:AbortSignal):Promise<CheckinResult>{
    if(!validUid(userid))return "login_required";
    if(this.active.has(userid))return "busy";
    this.active.add(userid);
    try{
      signal?.throwIfAborted();
      const revision=this.provider.revision(userid);
      if(!revision)return "login_required";
      const c={userid,revision,day:businessDay(this.clock())};
      const prior=this.journal.read(userid,c.day);
      const snapshot=await this.inspect(c,signal);
      if(snapshot?.state==="claimed"){
        if(prior?.state==="pending"){this.journal.confirm(userid,c.day);return "success";}
        if(!prior)this.journal.reserve({userid,day:c.day,reservedAt:this.clock(),state:"confirmed"});
        return "already_claimed";
      }
      // A previous ambiguous mutation is verification-only, including after restart or re-login.
      if(prior)return "needs_verification";
      if(snapshot?.state==="invalid")return "login_required";
      if(snapshot?.state==="not_eligible")return "not_eligible";
      if(!snapshot||!eligible(snapshot)||!this.current(c))return "needs_verification";
      if(!this.journal.reserve({userid,day:c.day,reservedAt:this.clock(),state:"pending"}))return "busy";
      signal?.throwIfAborted();
      if(!this.current(c)||this.clock()-snapshot.checkedAt>30_000||this.clock()<snapshot.checkedAt)return "needs_verification";
      try{await this.provider.claimEligible(c,snapshot,signal);}
      catch{signal?.throwIfAborted();}
      const confirmed=await this.inspect(c,signal);
      if(confirmed?.state!=="claimed")return "needs_verification";
      this.journal.confirm(userid,c.day);
      return "success";
    }catch{signal?.throwIfAborted();return "needs_verification";}
    finally{this.active.delete(userid);}
  }
}
