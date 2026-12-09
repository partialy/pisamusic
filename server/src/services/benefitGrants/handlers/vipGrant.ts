import {applyVipGrantInTx} from "../../../db/userStore";
import type {DbTransaction} from "../../../db/core/types";
import {BenefitError,type Benefit} from "../types";
export async function executeVip(tx:DbTransaction,userId:string,config:Extract<Benefit,{type:"vip"}>,nowMs:number){
 if(config.mode==="expires_at"&&config.expiresAt<=nowMs)throw new BenefitError("指定的 VIP 到期时间已过期",400,"VIP_EXPIRED");
 const result=await applyVipGrantInTx(tx,{userId,vipLevel:config.vipLevel,nowMs,...(config.mode==="duration_days"?{durationDays:config.durationDays}:{expiresAt:config.expiresAt})});
 if(!Number.isSafeInteger(result.vipExpiresAt)||result.vipExpiresAt>8640000000000000)throw new BenefitError("VIP 到期时间超出有效范围",400,"VIP_OVERFLOW");
 return result;
}
