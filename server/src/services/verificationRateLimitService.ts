import { randomUUID } from "node:crypto";
import { getAppDb } from "../db/appDb";
import { authScopeKey, lockAuthScopes } from "../db/authGuardLockStore";
import { AuthGuardError } from "./authGuardError";
import type { SendContactCodeMeta, ContactChannel } from "./emailCodeService";

export async function reserveVerificationSend(channel: ContactChannel, contact: string, meta: SendContactCodeMeta, cooldownMs: number, now = Date.now()): Promise<number> {
  const scopes = [
    ["device", meta.deviceKey], ["ip",meta.clientIp], ["contact",channel+":"+contact], ["user",meta.userId],
  ].filter(([,value])=>Boolean(value)).map(([type,value])=>({type:String(type),key:authScopeKey(String(type),String(value))}));
  const windowMs=Math.max(1_800_000,cooldownMs);
  const result = await getAppDb().transaction(async tx=>{
    await lockAuthScopes(tx,scopes.map(s=>s.key),now);
    let wait=0, nextSendAt=now+cooldownMs;
    for (const scope of scopes) {
      const hits=await tx.query<{created_at:number}>("SELECT created_at FROM verification_rate_limit_events WHERE scope_key=? AND created_at>? ORDER BY created_at DESC",[scope.key,now-windowMs]);
      const timestamps=hits.map(h=>Number(h.created_at));
      const latest=timestamps[0];
      if (latest!==undefined) wait=Math.max(wait,latest+cooldownMs-now);
      const recent=timestamps.filter(t=>t>now-1_800_000);
      if (recent.length>=5) wait=Math.max(wait,recent[4]+1_800_000-now);
      if (recent.length>=4) nextSendAt=Math.max(nextSendAt,recent[3]+1_800_000);
    }
    if (wait>0) return {wait,nextSendAt};
    const requestId=randomUUID();
    for (const scope of scopes) await tx.execute("INSERT INTO verification_rate_limit_events(id,request_id,scope_type,scope_key,created_at) VALUES(?,?,?,?,?)",[randomUUID(),requestId,scope.type,scope.key,now]);
    return {wait:0,nextSendAt};
  });
  if (result.wait>0) {
    const seconds=Math.ceil(result.wait/1000);
    throw new AuthGuardError(429,"VERIFICATION_RATE_LIMITED",`验证码发送过于频繁，请 ${seconds} 秒后再试`,seconds);
  }
  return result.nextSendAt;
}
